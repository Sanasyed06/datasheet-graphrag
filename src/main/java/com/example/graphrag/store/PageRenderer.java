package com.example.graphrag.store;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Component;

import com.example.graphrag.config.GraphRagProperties;
import com.example.graphrag.ingest.PdfFigureFinder;
import com.example.graphrag.ingest.PdfFigureFinder.Figure;
import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.model.GraphIndex.SourceDocument;

/**
 * Renders pages and single figures of an indexed PDF to PNG files:
 * {@code output/pages/<document>-p<page>.png} and {@code output/figures/<document>-p<page>-f<figure>.png}.
 * Images are re-rendered only when the PDF is newer. Documents are looked up through the index, never by
 * a raw path.
 */
@Component
public class PageRenderer {

    private static final int PAGE_DPI = 110;
    private static final int FIGURE_DPI = 160;

    private final Path dataDir;
    private final Path pagesDir;
    private final Path figuresDir;
    private final Map<String, CachedFigures> figureCache = new ConcurrentHashMap<>();

    private record CachedFigures(FileTime pdfModified, List<List<Figure>> pages) {
    }

    public PageRenderer(GraphRagProperties properties) {
        this.dataDir = properties.dataDir();
        this.pagesDir = properties.outputDir().resolve("pages");
        this.figuresDir = properties.outputDir().resolve("figures");
    }

    /** The whole page as a PNG. */
    public synchronized Path render(GraphIndex index, String documentId, int page) {
        SourceDocument doc = document(index, documentId, page);
        Path image = pagesDir.resolve(doc.id() + "-p" + page + ".png");
        return renderIfStale(doc, image, document -> new PDFRenderer(document)
                .renderImageWithDPI(page - 1, PAGE_DPI, ImageType.RGB));
    }

    /** The figures (picture + caption) found on a page; empty when the page has only text or vector drawings. */
    public List<Figure> figures(GraphIndex index, String documentId, int page) {
        SourceDocument doc = document(index, documentId, page);
        Path pdf = pdf(doc);
        try {
            FileTime modified = Files.getLastModifiedTime(pdf);
            CachedFigures cached = figureCache.get(doc.id());
            if (cached == null || !cached.pdfModified().equals(modified)) {
                try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
                    List<List<Figure>> pages = new java.util.ArrayList<>();
                    for (int i = 0; i < document.getNumberOfPages(); i++) {
                        pages.add(List.copyOf(PdfFigureFinder.find(document, i)));
                    }
                    cached = new CachedFigures(modified, pages);
                    figureCache.put(doc.id(), cached);
                }
            }
            return page <= cached.pages().size() ? cached.pages().get(page - 1) : List.of();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read figures of " + doc.fileName(), e);
        }
    }

    /** One figure of a page, cropped from the rendered page. */
    public synchronized Path renderFigure(GraphIndex index, String documentId, int page, int figureNumber) {
        SourceDocument doc = document(index, documentId, page);
        Figure figure = figures(index, documentId, page).stream().filter(f -> f.number() == figureNumber)
                .findFirst().orElseThrow(() -> new IllegalArgumentException(
                        "Page " + page + " of " + doc.fileName() + " has no figure " + figureNumber));
        Path image = figuresDir.resolve(doc.id() + "-p" + page + "-f" + figureNumber + ".png");
        return renderIfStale(doc, image, document -> {
            BufferedImage full = new PDFRenderer(document).renderImageWithDPI(page - 1, FIGURE_DPI, ImageType.RGB);
            double scale = FIGURE_DPI / 72.0;
            int x = clamp((int) Math.floor(figure.x() * scale), full.getWidth() - 1);
            int y = clamp((int) Math.floor(figure.y() * scale), full.getHeight() - 1);
            int w = Math.max(1, Math.min(full.getWidth() - x, (int) Math.ceil(figure.width() * scale)));
            int h = Math.max(1, Math.min(full.getHeight() - y, (int) Math.ceil(figure.height() * scale)));
            return full.getSubimage(x, y, w, h);
        });
    }

    private static int clamp(int value, int max) {
        return Math.max(0, Math.min(max, value));
    }

    private interface Renderer {
        BufferedImage render(PDDocument document) throws IOException;
    }

    private Path renderIfStale(SourceDocument doc, Path image, Renderer renderer) {
        Path pdf = pdf(doc);
        try {
            if (Files.exists(image)
                    && Files.getLastModifiedTime(image).compareTo(Files.getLastModifiedTime(pdf)) >= 0) {
                return image;
            }
            Files.createDirectories(image.getParent());
            try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
                BufferedImage rendered = renderer.render(document);
                Path tmp = Files.createTempFile(image.getParent(), "render", ".part");
                ImageIO.write(rendered, "png", tmp.toFile());
                Files.move(tmp, image, StandardCopyOption.REPLACE_EXISTING);
            }
            return image;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot render " + image.getFileName() + " from " + doc.fileName(), e);
        }
    }

    private static SourceDocument document(GraphIndex index, String documentId, int page) {
        SourceDocument doc = index.documents().stream().filter(d -> d.id().equals(documentId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown document " + documentId));
        if (page < 1 || page > doc.pageCount()) {
            throw new IllegalArgumentException(doc.fileName() + " has no page " + page);
        }
        return doc;
    }

    private Path pdf(SourceDocument doc) {
        Path pdf = dataDir.resolve(doc.fileName());
        if (!Files.exists(pdf)) {
            throw new IllegalStateException("Source PDF not found: " + pdf.toAbsolutePath());
        }
        return pdf;
    }
}
