package com.example.graphrag.index;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import com.example.graphrag.config.GraphRagProperties;
import com.example.graphrag.ingest.PdfTextExtractor;
import com.example.graphrag.llm.LlmClient;
import com.example.graphrag.llm.Parallel;
import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.model.GraphIndex.Community;
import com.example.graphrag.model.GraphIndex.CommunityReport;
import com.example.graphrag.model.GraphIndex.Entity;
import com.example.graphrag.model.GraphIndex.SourceDocument;
import com.example.graphrag.model.GraphIndex.TextUnit;
import com.example.graphrag.prompt.Prompts;
import com.example.graphrag.store.IndexStore;

/**
 * The GraphRAG indexing pipeline:
 * PDF → text → chunks → entity/relationship extraction → merged graph → communities → community reports
 * → embeddings → {@code output/index.json}.
 */
@Service
public class Indexer {

    private static final Logger log = LoggerFactory.getLogger(Indexer.class);

    private final GraphRagProperties properties;
    private final LlmClient llm;
    private final IndexStore store;

    public Indexer(GraphRagProperties properties, @Lazy LlmClient llm, IndexStore store) {
        this.properties = properties;
        this.llm = llm;
        this.store = store;
    }

    public synchronized GraphIndex run() {
        int concurrency = properties.llm().concurrency();

        List<SourceDocument> documents = loadDocuments();
        log.info("1/6 Loaded {} PDF(s) from {}", documents.size(), properties.dataDir().toAbsolutePath());

        TextChunker chunker = new TextChunker(properties.chunking().sizeWords(), properties.chunking().overlapWords());
        List<TextUnit> units = new ArrayList<>();
        for (SourceDocument doc : documents) {
            for (TextChunker.Chunk chunk : chunker.chunk(doc.text())) {
                units.add(new TextUnit(String.valueOf(units.size()), doc.id(), chunk.text(), chunk.pages(), null));
            }
        }
        log.info("2/6 Split into {} text units", units.size());

        var extraction = properties.extraction();
        GraphExtractor extractor = new GraphExtractor(llm, extraction.entityTypes(), extraction.maxGleanings());
        List<GraphMerger.UnitExtraction> extractions = Parallel.map(units, concurrency,
                u -> new GraphMerger.UnitExtraction(u.id(), extractor.extract(u.text())));
        GraphMerger.MergedGraph graph = new GraphMerger(llm, extraction.summaryMaxWords(), concurrency)
                .merge(extractions);
        log.info("3/6 Extracted graph: {} entities, {} relationships",
                graph.entities().size(), graph.relationships().size());

        List<Community> communities = new CommunityDetector(properties.communities().maxClusterSize())
                .detect(graph.entities(), graph.relationships());
        log.info("4/6 Detected {} communities in {} level(s)", communities.size(),
                communities.stream().mapToInt(Community::level).max().orElse(-1) + 1);

        List<CommunityReport> reports = new CommunityReporter(llm,
                properties.communities().reportMaxInputChars(), concurrency)
                .report(communities, graph.entities(), graph.relationships());
        log.info("5/6 Wrote {} community reports", reports.size());

        List<float[]> unitVectors = embedAll(units.stream().map(TextUnit::text).toList());
        List<TextUnit> embeddedUnits = new ArrayList<>();
        for (int i = 0; i < units.size(); i++) {
            TextUnit u = units.get(i);
            embeddedUnits.add(new TextUnit(u.id(), u.documentId(), u.text(), u.pages(), unitVectors.get(i)));
        }
        List<float[]> entityVectors = embedAll(graph.entities().stream()
                .map(e -> e.name() + ": " + e.description()).toList());
        List<Entity> embeddedEntities = new ArrayList<>();
        for (int i = 0; i < graph.entities().size(); i++) {
            Entity e = graph.entities().get(i);
            embeddedEntities.add(new Entity(e.id(), e.name(), e.type(), e.description(), e.textUnitIds(), e.degree(),
                    entityVectors.get(i)));
        }
        log.info("6/6 Embedded {} text units and {} entities", embeddedUnits.size(), embeddedEntities.size());

        GraphIndex index = new GraphIndex(Instant.now(), documents, embeddedUnits, embeddedEntities,
                graph.relationships(), communities, reports);
        store.save(index);
        log.info("Index saved to {}", store.indexFile().toAbsolutePath());
        return index;
    }

    private List<SourceDocument> loadDocuments() {
        Path dataDir = properties.dataDir();
        List<Path> pdfs;
        try (Stream<Path> files = Files.list(dataDir)) {
            pdfs = files.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".pdf")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read data directory " + dataDir.toAbsolutePath(), e);
        }
        if (pdfs.isEmpty()) {
            throw new IllegalStateException("No PDF files found in " + dataDir.toAbsolutePath());
        }
        PdfTextExtractor extractor = createPdfExtractor();
        List<SourceDocument> documents = new ArrayList<>();
        for (Path pdf : pdfs) {
            try {
                var extracted = extractor.extract(pdf);
                if (properties.ingest().describeImages()) {
                    log.info("Described figures on {} of {} page(s) of {}", extracted.pagesWithFigures(),
                            extracted.pageCount(), pdf.getFileName());
                }
                documents.add(new SourceDocument(String.valueOf(documents.size()), pdf.getFileName().toString(),
                        extracted.title(), extracted.pageCount(), extracted.text()));
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot read " + pdf, e);
            }
        }
        return documents;
    }

    private PdfTextExtractor createPdfExtractor() {
        var ingest = properties.ingest();
        if (!ingest.describeImages()) {
            return new PdfTextExtractor();
        }
        return new PdfTextExtractor(
                (page, png) -> llm.describeImage(Prompts.render(Prompts.DESCRIBE_PAGE_FIGURES,
                        Map.of("page_number", String.valueOf(page))), png),
                ingest.imageDpi(), properties.llm().concurrency());
    }

    private List<float[]> embedAll(List<String> texts) {
        int batchSize = Math.max(1, properties.llm().embeddingBatchSize());
        List<List<String>> batches = new ArrayList<>();
        for (int i = 0; i < texts.size(); i += batchSize) {
            batches.add(texts.subList(i, Math.min(texts.size(), i + batchSize)));
        }
        List<float[]> vectors = new ArrayList<>(texts.size());
        Parallel.map(batches, properties.llm().concurrency(), batch -> llm.embed(batch)).forEach(vectors::addAll);
        return vectors;
    }
}
