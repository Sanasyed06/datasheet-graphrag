package com.example.graphrag.prompt;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Loads prompt templates from {@code src/main/resources/prompts} and fills {@code {placeholder}} values.
 * Only the given keys are replaced, so JSON examples inside prompts are left untouched.
 */
public final class Prompts {

    public static final String EXTRACT_GRAPH = "extract_graph";
    public static final String EXTRACT_CONTINUE = "extract_continue";
    public static final String EXTRACT_LOOP = "extract_loop";
    public static final String SUMMARIZE_DESCRIPTIONS = "summarize_descriptions";
    public static final String COMMUNITY_REPORT = "community_report";
    public static final String LOCAL_SEARCH = "local_search";
    public static final String GLOBAL_MAP = "global_map";
    public static final String GLOBAL_REDUCE = "global_reduce";
    public static final String BASIC_SEARCH = "basic_search";
    public static final String DESCRIBE_PAGE_FIGURES = "describe_page_figures";

    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

    private Prompts() {
    }

    public static String render(String name, Map<String, String> values) {
        String text = CACHE.computeIfAbsent(name, Prompts::load);
        for (var entry : values.entrySet()) {
            text = text.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return text;
    }

    public static String get(String name) {
        return render(name, Map.of());
    }

    private static String load(String name) {
        try (InputStream in = Prompts.class.getResourceAsStream("/prompts/" + name + ".txt")) {
            if (in == null) {
                throw new IllegalArgumentException("Prompt not found: " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
