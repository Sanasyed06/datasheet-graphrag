package com.example.graphrag.index;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.example.graphrag.llm.LlmClient;
import com.example.graphrag.llm.Parallel;
import com.example.graphrag.model.GraphIndex.Entity;
import com.example.graphrag.model.GraphIndex.Relationship;
import com.example.graphrag.prompt.Prompts;

/**
 * Merges per-chunk extractions into one graph: entities with the same name become one node,
 * relationships between the same pair (either direction) become one edge with summed weight,
 * and multiple descriptions are summarized by the LLM into one.
 */
public class GraphMerger {

    public record MergedGraph(List<Entity> entities, List<Relationship> relationships) {
    }

    /** Extraction result of one text unit. */
    public record UnitExtraction(String textUnitId, ExtractionParser.Result result) {
    }

    private final LlmClient llm;
    private final int summaryMaxWords;
    private final int concurrency;

    public GraphMerger(LlmClient llm, int summaryMaxWords, int concurrency) {
        this.llm = llm;
        this.summaryMaxWords = summaryMaxWords;
        this.concurrency = concurrency;
    }

    private static final class EntityAcc {
        final String name;
        final Map<String, Integer> typeCounts = new HashMap<>();
        final LinkedHashSet<String> descriptions = new LinkedHashSet<>();
        final LinkedHashSet<String> textUnitIds = new LinkedHashSet<>();

        EntityAcc(String name) {
            this.name = name;
        }
    }

    private static final class RelAcc {
        final String source;
        final String target;
        double weight;
        final LinkedHashSet<String> descriptions = new LinkedHashSet<>();
        final LinkedHashSet<String> textUnitIds = new LinkedHashSet<>();

        RelAcc(String source, String target) {
            this.source = source;
            this.target = target;
        }
    }

    public MergedGraph merge(List<UnitExtraction> extractions) {
        Map<String, EntityAcc> entities = new LinkedHashMap<>();
        Map<String, RelAcc> relationships = new LinkedHashMap<>();

        for (UnitExtraction unit : extractions) {
            for (var e : unit.result().entities()) {
                EntityAcc acc = entities.computeIfAbsent(e.name(), EntityAcc::new);
                acc.typeCounts.merge(e.type(), 1, Integer::sum);
                if (!e.description().isBlank()) {
                    acc.descriptions.add(e.description());
                }
                acc.textUnitIds.add(unit.textUnitId());
            }
            for (var r : unit.result().relationships()) {
                String key = r.source().compareTo(r.target()) <= 0
                        ? r.source() + "\u0000" + r.target()
                        : r.target() + "\u0000" + r.source();
                RelAcc acc = relationships.computeIfAbsent(key, k -> new RelAcc(r.source(), r.target()));
                acc.weight += r.strength();
                if (!r.description().isBlank()) {
                    acc.descriptions.add(r.description());
                }
                acc.textUnitIds.add(unit.textUnitId());
                // The LLM sometimes relates an entity it did not declare; keep the edge by adding a bare node.
                for (String endpoint : List.of(r.source(), r.target())) {
                    entities.computeIfAbsent(endpoint, EntityAcc::new).textUnitIds.add(unit.textUnitId());
                }
            }
        }

        List<EntityAcc> entityAccs = new ArrayList<>(entities.values());
        List<String> entityDescriptions = Parallel.map(entityAccs, concurrency,
                acc -> summarize(acc.name, acc.descriptions));
        List<RelAcc> relAccs = new ArrayList<>(relationships.values());
        List<String> relDescriptions = Parallel.map(relAccs, concurrency,
                acc -> summarize(acc.source + ", " + acc.target, acc.descriptions));

        Map<String, Integer> degree = new HashMap<>();
        for (RelAcc r : relAccs) {
            degree.merge(r.source, 1, Integer::sum);
            degree.merge(r.target, 1, Integer::sum);
        }

        List<Entity> mergedEntities = new ArrayList<>();
        for (int i = 0; i < entityAccs.size(); i++) {
            EntityAcc acc = entityAccs.get(i);
            String type = acc.typeCounts.entrySet().stream()
                    .max(Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                    .map(Map.Entry::getKey).orElse("UNKNOWN");
            mergedEntities.add(new Entity(String.valueOf(i), acc.name, type, entityDescriptions.get(i),
                    List.copyOf(acc.textUnitIds), degree.getOrDefault(acc.name, 0), null));
        }

        List<Relationship> mergedRelationships = new ArrayList<>();
        for (int i = 0; i < relAccs.size(); i++) {
            RelAcc acc = relAccs.get(i);
            mergedRelationships.add(new Relationship(String.valueOf(i), acc.source, acc.target,
                    relDescriptions.get(i), acc.weight, List.copyOf(acc.textUnitIds)));
        }
        return new MergedGraph(mergedEntities, mergedRelationships);
    }

    private String summarize(String name, LinkedHashSet<String> descriptions) {
        if (descriptions.isEmpty()) {
            return "";
        }
        if (descriptions.size() == 1) {
            return descriptions.getFirst();
        }
        List<String> sorted = descriptions.stream().sorted().toList();
        String joined = String.join(" ", sorted);
        if (joined.split("\\s+").length <= summaryMaxWords) {
            // Already short enough: no need to spend an LLM call on it.
            return joined;
        }
        String list = sorted.stream().map(d -> "- " + d).collect(Collectors.joining("\n"));
        return llm.chat(Prompts.render(Prompts.SUMMARIZE_DESCRIPTIONS, Map.of(
                "entity_name", name,
                "description_list", list,
                "max_words", String.valueOf(summaryMaxWords)))).strip();
    }

    /** Lookup helper used by later stages. */
    public static Map<String, Entity> byName(List<Entity> entities) {
        return entities.stream().collect(Collectors.toMap(Entity::name, Function.identity(), (a, b) -> a,
                LinkedHashMap::new));
    }
}
