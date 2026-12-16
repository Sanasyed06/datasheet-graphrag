package com.example.graphrag.cli;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.example.graphrag.api.GraphRagController.Stats;
import com.example.graphrag.index.Indexer;
import com.example.graphrag.json.Json;
import com.example.graphrag.query.QueryResult;
import com.example.graphrag.query.QueryService;
import com.example.graphrag.query.SearchMode;
import com.example.graphrag.store.IndexStore;
import com.example.graphrag.store.PageRenderer;

/**
 * Command-line mode:
 * <pre>
 *   index
 *   query [--mode=local|global|basic] [--response-type="Single paragraph"] [--show-context] "question"
 *   stats
 * </pre>
 */
@Component
@ConditionalOnProperty(name = "graphrag.cli.enabled", havingValue = "true")
public class CliRunner implements ApplicationRunner, ExitCodeGenerator {

    public static final List<String> COMMANDS = List.of("index", "query", "stats");

    private final Indexer indexer;
    private final QueryService queryService;
    private final IndexStore store;
    private final PageRenderer pageRenderer;
    private int exitCode;

    public CliRunner(Indexer indexer, QueryService queryService, IndexStore store, PageRenderer pageRenderer) {
        this.indexer = indexer;
        this.queryService = queryService;
        this.store = store;
        this.pageRenderer = pageRenderer;
    }

    @Override
    public void run(ApplicationArguments args) {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        List<String> positional = args.getNonOptionArgs();
        String command = positional.isEmpty() ? "" : positional.getFirst();
        try {
            switch (command) {
                case "index" -> out.println(Json.MAPPER.writeValueAsString(Stats.of(indexer.run())));
                case "stats" -> out.println(Json.MAPPER.writeValueAsString(Stats.of(store.require())));
                case "query" -> {
                    String question = String.join(" ", positional.subList(1, positional.size()));
                    SearchMode mode = SearchMode.parse(option(args, "mode"));
                    QueryResult result = queryService.ask(question, mode, option(args, "response-type"));
                    if (args.containsOption("show-context")) {
                        out.println("=== Context (" + mode + ") ===\n" + result.context() + "\n=== Answer ===");
                    }
                    out.println(result.answer());
                    if (!result.images().isEmpty()) {
                        out.println("\nImages (the datasheet figures showing what you asked about):");
                        var index = store.require();
                        for (var image : result.images()) {
                            var file = image.figure() > 0
                                    ? pageRenderer.renderFigure(index, image.documentId(), image.page(), image.figure())
                                    : pageRenderer.render(index, image.documentId(), image.page());
                            String label = image.caption().isBlank() ? "Page " + image.page()
                                    : image.caption() + " (page " + image.page() + ")";
                            out.println("  " + label + ": " + file.toAbsolutePath());
                        }
                    }
                }
                default -> {
                    System.err.println("Unknown command. Use one of: " + COMMANDS);
                    exitCode = 2;
                }
            }
        } catch (RuntimeException e) {
            Throwable root = e;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            System.err.println("ERROR: " + (root.getMessage() != null ? root.getMessage()
                    : root.getClass().getSimpleName() + (root != e && e.getMessage() != null
                            ? " (" + e.getMessage() + ")" : "")));
            exitCode = 1;
        }
    }

    private static String option(ApplicationArguments args, String name) {
        List<String> values = args.getOptionValues(name);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }
}
