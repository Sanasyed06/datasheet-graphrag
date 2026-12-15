package com.example.graphrag.ingest;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

/**
 * Converts a PDF into plain text with {@code [Page N]} markers.
 * Running headers/footers (multi-word lines repeated on most pages, "Page N ..." lines) are removed
 * so they don't turn into noisy entities; the first occurrence is kept once as document metadata.
 */
public class PdfTextExtractor {

    private static final Pattern PAGE_FOOTER = Pattern.compile("^Page\\s+\\d+\\b.*");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    public record ExtractedPdf(String title, int pageCount, String text) {
    }

    public ExtractedPdf extract(Path pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
            List<List<String>> pages = readPages(document);
            Set<String> repeated = repeatedLines(pages);

            String title = document.getDocumentInformation().getTitle();
            if (title == null || title.isBlank()) {
                title = pages.stream().flatMap(List::stream).filter(l -> !l.isBlank()).findFirst()
                        .orElse(pdf.getFileName().toString());
            }

            StringBuilder text = new StringBuilder("# ").append(title.strip()).append("\n\n");
            if (!repeated.isEmpty()) {
                text.append("Document header/footer: ").append(String.join(" | ", repeated)).append("\n");
            }
            for (int p = 0; p < pages.size(); p++) {
                text.append("\n[Page ").append(p + 1).append("]\n");
                for (String line : pages.get(p)) {
                    if (!repeated.contains(line) && !PAGE_FOOTER.matcher(line).matches()) {
                        text.append(line).append('\n');
                    }
                }
            }
            return new ExtractedPdf(title.strip(), pages.size(), text.toString());
        }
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
