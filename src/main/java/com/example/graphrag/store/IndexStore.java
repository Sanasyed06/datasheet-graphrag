package com.example.graphrag.store;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.example.graphrag.config.GraphRagProperties;
import com.example.graphrag.json.Json;
import com.example.graphrag.model.GraphIndex;

/**
 * Persists the index as {@code output/index.json} (plus {@code graph.graphml} for Gephi/yEd/Neo4j)
 * and caches it in memory, reloading when the file changes (e.g. after re-indexing from the CLI).
 */
@Component
public class IndexStore {

    public static final String INDEX_FILE = "index.json";
    public static final String GRAPHML_FILE = "graph.graphml";

    private final Path outputDir;
    private GraphIndex cached;
    private FileTime cachedTime;

    public IndexStore(GraphRagProperties properties) {
        this.outputDir = properties.outputDir();
    }

    public Path indexFile() {
        return outputDir.resolve(INDEX_FILE);
    }

    public synchronized void save(GraphIndex index) {
        try {
            Files.createDirectories(outputDir);
            Path tmp = outputDir.resolve(INDEX_FILE + ".tmp");
            Json.MAPPER.writeValue(tmp.toFile(), index);
            Files.move(tmp, indexFile(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            Files.writeString(outputDir.resolve(GRAPHML_FILE), GraphMlExporter.toGraphMl(index));
            for (var doc : index.documents()) {
                Files.writeString(outputDir.resolve("document-" + doc.id() + ".txt"), doc.text());
            }
            cached = index;
            cachedTime = Files.getLastModifiedTime(indexFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public synchronized Optional<GraphIndex> load() {
        Path file = indexFile();
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        try {
            FileTime time = Files.getLastModifiedTime(file);
            if (cached == null || !time.equals(cachedTime)) {
                cached = Json.MAPPER.readValue(file.toFile(), GraphIndex.class);
                cachedTime = time;
            }
            return Optional.of(cached);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public GraphIndex require() {
        return load().orElseThrow(() -> new IllegalStateException(
                "No index found at " + indexFile().toAbsolutePath() + ". Run the 'index' command first."));
    }
}
