package com.example.graphrag;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.example.graphrag.llm.LlmClient;

/**
 * Deterministic offline stand-in for the LLM, so the whole pipeline can be tested without an API key.
 * It recognises each prompt by a marker and answers in the expected format:
 * extraction turns part numbers into entities, embeddings are hashed bags of words.
 */
public class FakeLlmClient implements LlmClient {

    private static final Pattern SKU = Pattern.compile("\\b\\d{4}-\\d{4}\\b");
    private static final int DIMENSIONS = 256;

    public final AtomicInteger chatCalls = new AtomicInteger();

    @Override
    public String chat(List<ChatMessage> messages, boolean jsonMode) {
        chatCalls.incrementAndGet();
        String first = messages.getFirst().content();
        String last = messages.getLast().content();

        if (last.contains("MANY entities and relationships were missed")) {
            return "<|COMPLETE|>";
        }
        if (last.contains("Answer Y if there are still entities")) {
            return "N";
        }
        if (first.contains("-Real Data-")) {
            return extract(first.substring(first.indexOf("-Real Data-")));
        }
        if (first.contains("Description List:")) {
            String list = first.substring(first.indexOf("Description List:") + "Description List:".length(),
                    first.indexOf("#######", first.indexOf("Description List:")));
            return list.lines().map(String::strip).filter(l -> l.startsWith("- "))
                    .map(l -> l.substring(2)).collect(Collectors.joining(" "));
        }
        if (first.contains("# Report Structure")) {
            List<String> names = SKU.matcher(first.substring(first.indexOf("# Data"))).results()
                    .map(MatchResult::group).distinct().limit(3).toList();
            return """
                    {"title": "Community of %s", "summary": "Products %s are related.", "rating": 7.5,
                     "rating_explanation": "Relevant products.",
                     "findings": [{"summary": "Compatibility", "explanation": "%s work together [Data: Entities (0)]"}]}
                    """.formatted(names, names, names);
        }
        if (first.contains("---Community reports---")) {
            return "{\"points\": [{\"description\": \"Point from reports [Data: Reports (0)]\", \"score\": 50}]}";
        }
        if (first.contains("---Analyst points---")) {
            return "REDUCED ANSWER\n" + first.substring(first.indexOf("---Analyst points---"));
        }
        if (first.contains("---Data tables---") || first.contains("---Excerpts---")) {
            return "ANSWER FROM CONTEXT\n" + first;
        }
        throw new IllegalArgumentException("FakeLlmClient: unexpected prompt " + first.substring(0, 80));
    }

    private static String extract(String text) {
        Set<String> entities = new LinkedHashSet<>();
        List<String> records = new ArrayList<>();
        for (String line : text.split("\\R")) {
            List<String> skus = SKU.matcher(line).results().map(MatchResult::group).distinct().toList();
            for (String sku : skus) {
                if (entities.add(sku)) {
                    records.add("(\"entity\"<|>" + sku + "<|>PRODUCT<|>Part number mentioned in: "
                            + line.strip().replace("<|>", " ") + ")");
                }
            }
            for (int i = 1; i < skus.size(); i++) {
                records.add("(\"relationship\"<|>" + skus.get(0) + "<|>" + skus.get(i)
                        + "<|>Mentioned together: " + line.strip() + "<|>5)");
            }
        }
        return String.join("\n##\n", records) + "\n<|COMPLETE|>";
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        return texts.stream().map(FakeLlmClient::hashEmbedding).toList();
    }

    private static float[] hashEmbedding(String text) {
        float[] v = new float[DIMENSIONS];
        for (String token : text.toLowerCase(Locale.ROOT).split("[^a-z0-9-]+")) {
            if (token.length() > 2) {
                v[Math.floorMod(token.hashCode(), DIMENSIONS)] += 1;
            }
        }
        return v;
    }
}
