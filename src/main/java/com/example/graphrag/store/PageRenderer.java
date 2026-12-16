package com.example.graphrag.store;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Component;

import com.example.graphrag.config.GraphRagProperties;
import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.model.GraphIndex.SourceDocument;

/**
 * Renders a page of an indexed PDF to {@code output/pages/<document>-p<page>.png}, re-rendering only
 * when the PDF is newer than the image. Pages are looked up through the index, never by a raw path.
 */
@Component
public class PageRenderer {

    private static final int DPI = 110;

    private final Path dataDir;
    private final Path pagesDir;

    public PageRenderer(GraphRagProperties properties) {
        this.dataDir = properties.dataDir();
        this.pagesDir = properties.outputDir().resolve("pages");
    }

    public synchronized Path render(GraphIndex index, String documentId, int page) {
        SourceDocument doc = index.documents().stream().filter(d -> d.id().equals(documentId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown document " + documentId));
        if (page < 1 || page > doc.pageCount()) {
            throw new IllegalArgumentException(doc.fileName() + " has no page " + page);
        }
        Path pdf = dataDir.resolve(doc.fileName());
        Path image = pagesDir.resolve(doc.id() + "-p" + page + ".png");
        try {
            if (!Files.exists(pdf)) {
                throw new IllegalStateException("Source PDF not found: " + pdf.toAbsolutePath());
            }
            if (Files.exists(image)
                    && Files.getLastModifiedTime(image).compareTo(Files.getLastModifiedTime(pdf)) >= 0) {
                return image;
            }
            Files.createDirectories(pagesDir);
            try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
                var rendered = new PDFRenderer(document).renderImageWithDPI(page - 1, DPI, ImageType.RGB);
                Path tmp = Files.createTempFile(pagesDir, "page", ".part");
                ImageIO.write(rendered, "png", tmp.toFile());
                Files.move(tmp, image, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return image;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot render page " + page + " of " + doc.fileName(), e);
        }
    }
}
