package com.example.graphrag.ingest;

import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;

/**
 * Finds the figures on a PDF page: each embedded picture plus its "Figure N: ..." caption, so a single
 * figure can be cropped out instead of showing the whole page. Coordinates are PDF points with the origin
 * at the top-left of the page. Pages whose drawings are vector graphics (no embedded pictures) have none.
 */
public final class PdfFigureFinder {

    /** A figure's region (picture and caption) on the page, numbered 1.. in reading order. */
    public record Figure(int number, String caption, double x, double y, double width, double height) {
    }

    private static final double MIN_SIZE = 40;        // ignore icons, logos and bullets
    private static final double CAPTION_GAP = 60;     // max distance between a picture and its caption
    private static final double PADDING = 6;
    private static final Pattern CAPTION = Pattern.compile("^(Figure|Fig\\.)\\s*\\d+.*", Pattern.CASE_INSENSITIVE);

    private PdfFigureFinder() {
    }

    public static List<Figure> find(PDDocument document, int pageIndex) throws IOException {
        PDPage page = document.getPage(pageIndex);
        double pageWidth = page.getCropBox().getWidth();
        double pageHeight = page.getCropBox().getHeight();
        List<Rectangle2D> pictures = pictures(page, pageHeight);
        List<Line> lines = lines(document, pageIndex);

        List<Figure> figures = new ArrayList<>();
        pictures.sort(Comparator.comparingDouble((Rectangle2D r) -> r.getX() > pageWidth / 2 ? 1 : 0)
                .thenComparingDouble(Rectangle2D::getY));
        for (Rectangle2D picture : pictures) {
            Rectangle2D region = (Rectangle2D) picture.clone();
            StringBuilder caption = new StringBuilder();
            Line captionLine = nearestCaption(lines, picture);
            List<Line> included = new ArrayList<>();
            if (captionLine != null) {
                boolean above = captionLine.box.getMaxY() <= picture.getMinY() + 2;
                for (Line line : lines) {
                    boolean partOfCaption = line == captionLine || overlapsHorizontally(line.box, picture)
                            && (above
                                    ? line.box.getMinY() > captionLine.box.getMinY() && line.box.getMaxY() <= picture.getMinY() + 2
                                    : line.box.getMinY() > captionLine.box.getMinY()
                                            && line.box.getMinY() - captionLine.box.getMaxY() < captionLine.box.getHeight());
                    if (partOfCaption) {
                        caption.append(caption.isEmpty() ? "" : " ").append(line.text.strip());
                        region.add(line.box);
                        included.add(line);
                    }
                }
            }
            // Pad the region, but never into neighbouring text (e.g. the next figure's caption).
            double top = region.getMinY() - PADDING;
            double bottom = region.getMaxY() + PADDING;
            for (Line line : lines) {
                if (included.contains(line) || !overlapsHorizontally(line.box, region)) {
                    continue;
                }
                if (line.box.getMaxY() <= region.getMinY() + 1) {
                    top = Math.max(top, line.box.getMaxY() + 3); // + descenders
                } else if (line.box.getMinY() >= region.getMaxY() - 1) {
                    bottom = Math.min(bottom, line.box.getMinY() - 1);
                }
            }
            double x = Math.max(0, region.getMinX() - PADDING);
            double y = Math.max(0, Math.min(top, region.getMinY()));
            figures.add(new Figure(figures.size() + 1, caption.toString().replaceAll("\\s+", " "), x, y,
                    Math.min(pageWidth, region.getMaxX() + PADDING) - x,
                    Math.min(pageHeight, Math.max(bottom, region.getMaxY())) - y));
        }
        return figures;
    }

    /** The caption just above the picture, or else just below it. */
    private static Line nearestCaption(List<Line> lines, Rectangle2D picture) {
        Line above = null;
        Line below = null;
        double aboveDistance = CAPTION_GAP;
        double belowDistance = CAPTION_GAP;
        for (Line line : lines) {
            if (!CAPTION.matcher(line.text.strip()).matches() || !overlapsHorizontally(line.box, picture)) {
                continue;
            }
            if (line.box.getMaxY() <= picture.getMinY() + 2) {
                double distance = picture.getMinY() - line.box.getMaxY();
                if (distance < aboveDistance) {
                    above = line;
                    aboveDistance = distance;
                }
            } else {
                double distance = line.box.getMinY() - picture.getMaxY();
                if (distance > -2 && distance < belowDistance) {
                    below = line;
                    belowDistance = distance;
                }
            }
        }
        return above != null ? above : below;
    }

    private static boolean overlapsHorizontally(Rectangle2D a, Rectangle2D b) {
        return a.getMinX() < b.getMaxX() + 20 && b.getMinX() < a.getMaxX() + 20;
    }

    /** Bounding boxes of the embedded pictures drawn on the page. */
    private static List<Rectangle2D> pictures(PDPage page, double pageHeight) throws IOException {
        List<Rectangle2D> result = new ArrayList<>();
        new PDFGraphicsStreamEngine(page) {
            {
                processPage(page);
            }

            @Override
            public void drawImage(PDImage image) {
                Matrix ctm = getGraphicsState().getCurrentTransformationMatrix();
                Rectangle2D box = null;
                for (double[] corner : new double[][] {{0, 0}, {1, 0}, {0, 1}, {1, 1}}) {
                    Point2D.Float p = ctm.transformPoint((float) corner[0], (float) corner[1]);
                    Point2D topLeft = new Point2D.Double(p.x, pageHeight - p.y);
                    if (box == null) {
                        box = new Rectangle2D.Double(topLeft.getX(), topLeft.getY(), 0, 0);
                    } else {
                        box.add(topLeft);
                    }
                }
                if (box != null && box.getWidth() >= MIN_SIZE && box.getHeight() >= MIN_SIZE) {
                    result.add(box);
                }
            }

            @Override public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) { }
            @Override public void clip(int windingRule) { }
            @Override public void moveTo(float x, float y) { }
            @Override public void lineTo(float x, float y) { }
            @Override public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) { }
            @Override public Point2D getCurrentPoint() { return new Point2D.Float(); }
            @Override public void closePath() { }
            @Override public void endPath() { }
            @Override public void strokePath() { }
            @Override public void fillPath(int windingRule) { }
            @Override public void fillAndStrokePath(int windingRule) { }
            @Override public void shadingFill(COSName shadingName) { }
        };
        return result;
    }

    private record Line(String text, Rectangle2D box) {
    }

    /** Text lines of the page with their boxes (top-left origin). */
    private static List<Line> lines(PDDocument document, int pageIndex) throws IOException {
        List<Line> result = new ArrayList<>();
        PDFTextStripper stripper = new PDFTextStripper() {
            @Override
            protected void writeString(String text, List<TextPosition> positions) {
                if (text.isBlank() || positions.isEmpty()) {
                    return;
                }
                Rectangle2D box = null;
                for (TextPosition t : positions) {
                    Rectangle2D r = new Rectangle2D.Double(t.getXDirAdj(), t.getYDirAdj() - t.getHeightDir(),
                            t.getWidthDirAdj(), t.getHeightDir());
                    if (box == null) {
                        box = r;
                    } else {
                        box.add(r);
                    }
                }
                result.add(new Line(text, box));
            }
        };
        stripper.setSortByPosition(true);
        stripper.setStartPage(pageIndex + 1);
        stripper.setEndPage(pageIndex + 1);
        stripper.getText(document);
        return result;
    }
}
