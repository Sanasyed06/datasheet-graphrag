package com.example.graphrag.query;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.example.graphrag.config.GraphRagProperties;
import com.example.graphrag.llm.LlmClient;
import com.example.graphrag.llm.LlmClient.ChatMessage;
import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.model.GraphIndex.Community;
import com.example.graphrag.model.GraphIndex.CommunityReport;
import com.example.graphrag.model.GraphIndex.Entity;
import com.example.graphrag.model.GraphIndex.Relationship;
import com.example.graphrag.model.GraphIndex.TextUnit;
import com.example.graphrag.prompt.Prompts;

/**
 * GraphRAG local search: find the entities closest to the question, then gather their relationships,
 * the reports of their communities and the original text they came from, and answer from that context.
 */
public class LocalSearch {

    private final LlmClient llm;
    private final GraphRagProperties.Query settings;

    public LocalSearch(LlmClient llm, GraphRagProperties.Query settings) {
        this.llm = llm;
        this.settings = settings;
    }

    public QueryResult search(GraphIndex index, String question, String responseType) {
        String context = buildContext(index, question);
        String answer = llm.chat(List.of(
                ChatMessage.system(Prompts.render(Prompts.LOCAL_SEARCH,
                        Map.of("context_data", context, "response_type", responseType))),
                ChatMessage.user(question)), false);
        return new QueryResult(SearchMode.LOCAL, question, answer, context);
    }

    String buildContext(GraphIndex index, String question) {
        List<Entity> entities = selectEntities(index, question);
        Set<String> selectedNames = entities.stream().map(Entity::name).collect(Collectors.toSet());

        List<Relationship> relationships = index.relationships().stream()
                .filter(r -> selectedNames.contains(r.source()) || selectedNames.contains(r.target()))
                .sorted(Comparator
                        .comparing((Relationship r) -> !(selectedNames.contains(r.source())
                                && selectedNames.contains(r.target())))
                        .thenComparing(Comparator.comparingDouble(Relationship::weight).reversed()))
                .limit(settings.maxRelationships())
                .toList();

        List<CommunityReport> reports = selectReports(index, entities);
        List<TextUnit> units = selectTextUnits(index, entities, relationships);

        StringBuilder sb = new StringBuilder();
        if (!reports.isEmpty()) {
            sb.append("-----Reports-----\nid|title|content\n");
            reports.forEach(r -> sb.append(r.communityId()).append('|').append(r.title()).append('|')
                    .append(r.fullContent().replace('\n', ' ')).append('\n'));
            sb.append('\n');
        }
        sb.append("-----Entities-----\nid|entity|type|description|number of relationships\n");
        entities.forEach(e -> sb.append(e.id()).append('|').append(e.name()).append('|').append(e.type()).append('|')
                .append(oneLine(e.description())).append('|').append(e.degree()).append('\n'));
        sb.append("\n-----Relationships-----\nid|source|target|description|weight\n");
        relationships.forEach(r -> sb.append(r.id()).append('|').append(r.source()).append('|').append(r.target())
                .append('|').append(oneLine(r.description())).append('|').append(r.weight()).append('\n'));
        sb.append("\n-----Sources-----\nid|pages|text\n");
        units.forEach(u -> sb.append(u.id()).append('|').append(u.pages()).append('|')
                .append(oneLine(u.text())).append('\n'));
        return sb.toString();
    }

    /**
     * Entities whose name appears literally in the question (e.g. a part number) come first,
     * then the rest by embedding similarity.
     */
    private List<Entity> selectEntities(GraphIndex index, String question) {
        String upper = question.toUpperCase(Locale.ROOT);
        LinkedHashMap<String, Entity> selected = new LinkedHashMap<>();
        index.entities().stream()
                .filter(e -> e.name().length() >= 3 && containsWord(upper, e.name()))
                .sorted(Comparator.comparingInt((Entity e) -> e.name().length()).reversed())
                .limit(settings.topEntities())
                .forEach(e -> selected.put(e.id(), e));

        float[] q = llm.embed(question);
        index.entities().stream()
                .sorted(Comparator.comparingDouble((Entity e) -> Vectors.cosine(q, e.embedding())).reversed())
                .filter(e -> !selected.containsKey(e.id()))
                .limit(Math.max(0, settings.topEntities() - selected.size()))
                .forEach(e -> selected.put(e.id(), e));
        return new ArrayList<>(selected.values());
    }

    private static boolean containsWord(String text, String word) {
        return Pattern.compile("(?<![\\w-])" + Pattern.quote(word) + "(?![\\w-])").matcher(text).find();
    }

    private List<CommunityReport> selectReports(GraphIndex index, List<Entity> entities) {
        Set<String> entityIds = entities.stream().map(Entity::id).collect(Collectors.toSet());
        Map<String, CommunityReport> reportById = index.reports().stream()
                .collect(Collectors.toMap(CommunityReport::communityId, r -> r));
        Map<String, Long> hits = new HashMap<>();
        for (Community c : index.communities()) {
            long count = c.entityIds().stream().filter(entityIds::contains).count();
            if (count > 0 && reportById.containsKey(c.id())) {
                hits.put(c.id(), count);
            }
        }
        return hits.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(e -> -reportById.get(e.getKey()).rating()))
                .limit(settings.maxReports())
                .map(e -> reportById.get(e.getKey()))
                .toList();
    }

    /** Text units of the selected entities, most connected to the selected relationships first. */
    private List<TextUnit> selectTextUnits(GraphIndex index, List<Entity> entities, List<Relationship> relationships) {
        Map<String, TextUnit> unitById = index.textUnits().stream().collect(Collectors.toMap(TextUnit::id, u -> u));
        Map<String, Long> relCount = relationships.stream().flatMap(r -> r.textUnitIds().stream())
                .collect(Collectors.groupingBy(id -> id, Collectors.counting()));
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        for (Entity e : entities) {
            e.textUnitIds().stream()
                    .sorted(Comparator.comparingLong((String id) -> relCount.getOrDefault(id, 0L)).reversed())
                    .forEach(ordered::add);
        }
        return ordered.stream().limit(settings.maxTextUnits()).map(unitById::get).filter(u -> u != null).toList();
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replace('\n', ' ').replace('|', '/');
    }
}
