package com.example.graphrag.ingest;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;

import com.example.graphrag.llm.Parallel;

/**
 * Converts a PDF into plain text with {@code [Page N]} markers.
 * Running headers/footers (multi-word lines repeated on most pages, "Page N ..." lines) are removed
 * so they don't turn into noisy entities; the first occurrence is kept once as document metadata.
 * With a {@link FigureDescriber}, each page is also rendered as an image and the description of its
 * figures is added under a {@code [Figures on page N]} heading, so pictures become searchable text.
 */
public class PdfTextExtractor {

    private static final Pattern PAGE_FOOTER = Pattern.compile("^Page\\s+\\d+\\b.*");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern NO_FIGURES = Pattern.compile("(?i)^\\W*none\\W*$");

    /** Describes the figures on one rendered page (PNG), or returns "NONE". */
    @FunctionalInterface
    public interface FigureDescriber {
        String describe(int pageNumber, byte[] png);
    }

    public record ExtractedPdf(String title, int pageCount, String text, int pagesWithFigures) {
    }

    private final FigureDescriber describer;
    private final int imageDpi;
    private final int concurrency;

    /** Text only. */
    public PdfTextExtractor() {
        this(null, 0, 1);
    }

    public PdfTextExtractor(FigureDescriber describer, int imageDpi, int concurrency) {
        this.describer = describer;
        this.imageDpi = imageDpi;
        this.concurrency = concurrency;
    }

    public ExtractedPdf extract(Path pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
            List<List<String>> pages = readPages(document);
            Set<String> repeated = repeatedLines(pages);
            List<String> figures = describeFigures(document);

            String title = document.getDocumentInformation().getTitle();
            if (title == null || title.isBlank()) {
                title = pages.stream().flatMap(List::stream).filter(l -> !l.isBlank()).findFirst()
                        .orElse(pdf.getFileName().toString());
            }

            StringBuilder text = new StringBuilder("# ").append(title.strip()).append("\n\n");
            if (!repeated.isEmpty()) {
                text.append("Document header/footer: ").append(String.join(" | ", repeated)).append("\n");
            }
            int pagesWithFigures = 0;
            for (int p = 0; p < pages.size(); p++) {
                text.append("\n[Page ").append(p + 1).append("]\n");
                for (String line : pages.get(p)) {
                    if (!repeated.contains(line) && !PAGE_FOOTER.matcher(line).matches()) {
                        text.append(line).append('\n');
                    }
                }
                String figure = figures.get(p);
                if (!figure.isEmpty()) {
                    text.append("[Figures on page ").append(p + 1).append("]\n").append(figure).append('\n');
                    pagesWithFigures++;
                }
            }
            return new ExtractedPdf(title.strip(), pages.size(), text.toString(), pagesWithFigures);
        }
    }

    /** One entry per page: the cleaned figure description, or "" when disabled or the page has none. */
    private List<String> describeFigures(PDDocument document) throws IOException {
        int pageCount = document.getNumberOfPages();
        if (describer == null) {
            return Collections.nCopies(pageCount, "");
        }
        // PDFBox rendering isn't thread-safe, so render first, then call the model in parallel.
        PDFRenderer renderer = new PDFRenderer(document);
        List<Integer> pageNumbers = new ArrayList<>();
        List<byte[]> images = new ArrayList<>();
        for (int p = 0; p < pageCount; p++) {
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(renderer.renderImageWithDPI(p, imageDpi, ImageType.RGB), "png", png);
            pageNumbers.add(p + 1);
            images.add(png.toByteArray());
        }
        return Parallel.map(pageNumbers, concurrency, n -> {
            String description = describer.describe(n, images.get(n - 1));
            description = description == null ? "" : description.strip();
            return NO_FIGURES.matcher(description).matches() ? "" : description;
        });
    }

    private static List<List<String>> readPages(PDDocument document) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        List<List<String>> pages = new ArrayList<>();
        for (int p = 1; p <= document.getNumberOfPages(); p++) {
            stripper.setStartPage(p);
            stripper.setEndPage(p);
            List<String> lines = new ArrayList<>();
            for (String raw : stripper.getText(document).split("\\R")) {
                String line = WHITESPACE.matcher(raw).replaceAll(" ").strip();
                if (!line.isEmpty()) {
                    lines.add(line);
                }
            }
            pages.add(lines);
        }
        return pages;
    }

    private static Set<String> repeatedLines(List<List<String>> pages) {
        Map<String, Integer> counts = new HashMap<>();
        for (List<String> page : pages) {
            for (String line : new HashSet<>(page)) {
                counts.merge(line, 1, Integer::sum);
            }
        }
        int threshold = Math.max(2, (int) (pages.size() * 0.6));
        Set<String> repeated = new LinkedHashSet<>();
        for (List<String> page : pages) {
            for (String line : page) {
                if (counts.get(line) >= threshold && line.split(" ").length >= 3) {
                    repeated.add(line);
                }
            }
        }
        return repeated;
    }
}
