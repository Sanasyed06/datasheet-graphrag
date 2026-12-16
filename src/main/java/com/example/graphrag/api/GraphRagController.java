package com.example.graphrag.api;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.graphrag.index.Indexer;
import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.query.QueryResult;
import com.example.graphrag.query.QueryService;
import com.example.graphrag.query.SearchMode;
import com.example.graphrag.store.IndexStore;
import com.example.graphrag.store.PageRenderer;

@RestController
@RequestMapping("/api")
public class GraphRagController {

    public record QueryRequest(String question, String mode, String responseType) {
    }

    public record EntityView(String id, String name, String type, String description, int degree,
                             List<String> relatedTo) {
    }

    /** The knowledge graph for the graph page: entities as nodes, relationships as edges (no embeddings). */
    public record GraphView(List<Node> nodes, List<Edge> edges, List<CommunityView> communities) {

        public record Node(String id, String name, String type, String description, int degree,
                           String community) {
        }

        public record Edge(String id, String source, String target, String description, double weight) {
        }

        public record CommunityView(String id, int level, String parentId, String title, String summary,
                                    List<String> entityIds) {
        }
    }

    private final QueryService queryService;
    private final Indexer indexer;
    private final IndexStore store;
    private final PageRenderer pageRenderer;

    public GraphRagController(QueryService queryService, Indexer indexer, IndexStore store,
            PageRenderer pageRenderer) {
        this.queryService = queryService;
        this.indexer = indexer;
        this.store = store;
        this.pageRenderer = pageRenderer;
    }

    @PostMapping("/query")
    public QueryResult query(@RequestBody QueryRequest request) {
        return queryService.ask(request.question(), SearchMode.parse(request.mode()), request.responseType());
    }

    /** A rendered PDF page, shown when the page has no separate figures. */
    @GetMapping("/pages/{documentId}/{page}.png")
    public ResponseEntity<byte[]> page(@PathVariable String documentId, @PathVariable int page) throws IOException {
        Path image;
        try {
            image = pageRenderer.render(store.require(), documentId, page);
        } catch (IllegalArgumentException unknownPage) {
            return ResponseEntity.notFound().build();
        }
        return png(image);
    }

    /** One figure (picture and caption) cropped from a PDF page, used to show the figure behind an answer. */
    @GetMapping("/figures/{documentId}/{page}/{figure}.png")
    public ResponseEntity<byte[]> figure(@PathVariable String documentId, @PathVariable int page,
            @PathVariable int figure) throws IOException {
        Path image;
        try {
            image = pageRenderer.renderFigure(store.require(), documentId, page, figure);
        } catch (IllegalArgumentException unknownFigure) {
            return ResponseEntity.notFound().build();
        }
        return png(image);
    }

    private static ResponseEntity<byte[]> png(Path image) throws IOException {
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)))
                .body(Files.readAllBytes(image));
    }

    @PostMapping("/index")
    public Map<String, Object> index() {
        return Stats.of(indexer.run());
    }

    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return Stats.of(store.require());
    }

    @GetMapping("/entities/{name}")
    public ResponseEntity<EntityView> entity(@PathVariable String name) {
        GraphIndex index = store.require();
        String key = name.strip().toUpperCase(Locale.ROOT);
        return index.entities().stream().filter(e -> e.name().equals(key)).findFirst()
                .map(e -> ResponseEntity.ok(new EntityView(e.id(), e.name(), e.type(), e.description(), e.degree(),
                        index.relationships().stream()
                                .filter(r -> r.source().equals(key) || r.target().equals(key))
                                .sorted(Comparator.comparingDouble(GraphIndex.Relationship::weight).reversed())
                                .map(r -> (r.source().equals(key) ? r.target() : r.source()) + ": " + r.description())
                                .toList())))
                .orElse(ResponseEntity.notFound().build());
    }

    /** The whole knowledge graph, drawn by {@code graph.html}. Each node carries its top-level community. */
    @GetMapping("/graph")
    public GraphView graph() {
        GraphIndex index = store.require();
        Map<String, String> titles = index.reports().stream()
                .collect(Collectors.toMap(GraphIndex.CommunityReport::communityId,
                        GraphIndex.CommunityReport::title, (a, b) -> a));
        Map<String, String> summaries = index.reports().stream()
                .collect(Collectors.toMap(GraphIndex.CommunityReport::communityId,
                        GraphIndex.CommunityReport::summary, (a, b) -> a));
        int topLevel = index.communities().stream().mapToInt(GraphIndex.Community::level).min().orElse(0);
        Map<String, String> topCommunity = new LinkedHashMap<>();
        index.communities().stream().filter(c -> c.level() == topLevel)
                .forEach(c -> c.entityIds().forEach(id -> topCommunity.putIfAbsent(id, c.id())));
        return new GraphView(
                index.entities().stream()
                        .map(e -> new GraphView.Node(e.id(), e.name(), e.type(), e.description(), e.degree(),
                                topCommunity.get(e.id())))
                        .toList(),
                index.relationships().stream()
                        .map(r -> new GraphView.Edge(r.id(), r.source(), r.target(), r.description(), r.weight()))
                        .toList(),
                index.communities().stream()
                        .map(c -> new GraphView.CommunityView(c.id(), c.level(), c.parentId(),
                                titles.getOrDefault(c.id(), "Community " + c.id()),
                                summaries.getOrDefault(c.id(), ""), c.entityIds()))
                        .toList());
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ResponseEntity<Map<String, String>> badRequest(RuntimeException e) {
        HttpStatus status = e instanceof IllegalArgumentException ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT;
        return ResponseEntity.status(status).body(Map.of("error", String.valueOf(e.getMessage())));
    }

    /** Summary numbers of an index, shared by the REST API and the CLI. */
    public static final class Stats {

        private Stats() {
        }

        public static Map<String, Object> of(GraphIndex index) {
            Map<String, Object> stats = new LinkedHashMap<>();
            stats.put("createdAt", index.createdAt().toString());
            stats.put("documents", index.documents().stream().map(GraphIndex.SourceDocument::fileName).toList());
            stats.put("textUnits", index.textUnits().size());
            stats.put("entities", index.entities().size());
            stats.put("relationships", index.relationships().size());
            stats.put("communities", index.communities().size());
            stats.put("communityReports", index.reports().size());
            stats.put("entityTypes", index.entities().stream()
                    .collect(Collectors.groupingBy(GraphIndex.Entity::type, java.util.TreeMap::new,
                            Collectors.counting())));
            stats.put("topEntities", index.entities().stream()
                    .sorted(Comparator.comparingInt(GraphIndex.Entity::degree).reversed())
                    .limit(10).map(e -> e.name() + " (" + e.degree() + ")").toList());
            return stats;
        }
    }
}
