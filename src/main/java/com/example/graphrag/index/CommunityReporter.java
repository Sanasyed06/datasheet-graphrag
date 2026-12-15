package com.example.graphrag.index;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import com.example.graphrag.json.Json;
import com.example.graphrag.llm.LlmClient;
import com.example.graphrag.llm.Parallel;
import com.example.graphrag.model.GraphIndex.Community;
import com.example.graphrag.model.GraphIndex.CommunityReport;
import com.example.graphrag.model.GraphIndex.CommunityReport.Finding;
import com.example.graphrag.model.GraphIndex.Entity;
import com.example.graphrag.model.GraphIndex.Relationship;
import com.example.graphrag.prompt.Prompts;

import tools.jackson.databind.JsonNode;

/**
 * Asks the LLM to write a report (title, summary, rating, findings) for each community.
 * Deeper levels are processed first, so a community whose data is too large can be described
 * through its children's reports instead.
 */
public class CommunityReporter {

    private final LlmClient llm;
    private final int maxInputChars;
    private final int concurrency;

    public CommunityReporter(LlmClient llm, int maxInputChars, int concurrency) {
        this.llm = llm;
        this.maxInputChars = maxInputChars;
        this.concurrency = concurrency;
    }

    public List<CommunityReport> report(List<Community> communities, List<Entity> entities,
                                        List<Relationship> relationships) {
        Map<String, Entity> entityById = entities.stream().collect(Collectors.toMap(Entity::id, e -> e));
        Map<String, Relationship> relById = relationships.stream()
                .collect(Collectors.toMap(Relationship::id, r -> r));
        Map<String, CommunityReport> reports = new ConcurrentHashMap<>();

        Map<Integer, List<Community>> byLevel = new HashMap<>();
        for (Community c : communities) {
            if (c.entityIds().size() >= 2) {
                byLevel.computeIfAbsent(c.level(), l -> new ArrayList<>()).add(c);
            }
        }
        List<Integer> levels = byLevel.keySet().stream().sorted(Comparator.reverseOrder()).toList();
        for (int level : levels) {
            Parallel.map(byLevel.get(level), concurrency, c -> {
                String context = buildContext(c, entityById, relById, reports);
                CommunityReport report = parse(c, llm.chatJson(
                        Prompts.render(Prompts.COMMUNITY_REPORT, Map.of("input_text", context))));
                reports.put(c.id(), report);
                return report;
            });
        }
        return communities.stream().map(c -> reports.get(c.id())).filter(r -> r != null).toList();
    }

    private String buildContext(Community c, Map<String, Entity> entityById, Map<String, Relationship> relById,
                                Map<String, CommunityReport> childReports) {
        String direct = entityTable(c, entityById) + "\n" + relationshipTable(c, relById);
        if (direct.length() <= maxInputChars) {
            return direct;
        }
        // Too large: summarize through child reports, then fill the rest with the highest-degree data.
        StringBuilder sb = new StringBuilder("-----Sub-community reports-----\nid|title|summary\n");
        for (String childId : c.childIds()) {
            CommunityReport child = childReports.get(childId);
            if (child != null) {
                sb.append(childId).append('|').append(oneLine(child.title())).append('|')
                        .append(oneLine(child.summary())).append('\n');
            }
        }
        sb.append('\n').append(direct);
        return truncate(sb.toString());
    }

    private static String entityTable(Community c, Map<String, Entity> entityById) {
        StringBuilder sb = new StringBuilder("-----Entities-----\nid|entity|type|description|degree\n");
        c.entityIds().stream().map(entityById::get)
                .sorted(Comparator.comparingInt(Entity::degree).reversed())
                .forEach(e -> sb.append(e.id()).append('|').append(e.name()).append('|').append(e.type())
                        .append('|').append(oneLine(e.description())).append('|').append(e.degree()).append('\n'));
        return sb.toString();
    }

    private static String relationshipTable(Community c, Map<String, Relationship> relById) {
        StringBuilder sb = new StringBuilder("-----Relationships-----\nid|source|target|description|weight\n");
        c.relationshipIds().stream().map(relById::get)
                .sorted(Comparator.comparingDouble(Relationship::weight).reversed())
                .forEach(r -> sb.append(r.id()).append('|').append(r.source()).append('|').append(r.target())
                        .append('|').append(oneLine(r.description())).append('|').append(r.weight()).append('\n'));
        return sb.toString();
    }

    private String truncate(String text) {
        return text.length() <= maxInputChars ? text : text.substring(0, text.lastIndexOf('\n', maxInputChars) + 1);
    }

    static String oneLine(String text) {
        return text == null ? "" : text.replace('\n', ' ').replace('|', '/');
    }

    private static CommunityReport parse(Community c, String reply) {
        JsonNode node;
        try {
            node = Json.MAPPER.readTree(Json.extractObject(reply));
        } catch (RuntimeException e) {
            return new CommunityReport(c.id(), c.level(), "Community " + c.id(), reply.strip(), 0, "", List.of(),
                    reply.strip());
        }
        String title = node.path("title").asString("Community " + c.id());
        String summary = node.path("summary").asString("");
        double rating = node.path("rating").asDouble(0);
        String explanation = node.path("rating_explanation").asString("");
        List<Finding> findings = new ArrayList<>();
        for (JsonNode f : node.path("findings")) {
            findings.add(new Finding(f.path("summary").asString(""), f.path("explanation").asString("")));
        }
        StringBuilder full = new StringBuilder("# ").append(title).append("\n\n").append(summary).append("\n\n");
        for (Finding f : findings) {
            full.append("## ").append(f.summary()).append("\n\n").append(f.explanation()).append("\n\n");
        }
        return new CommunityReport(c.id(), c.level(), title, summary, rating, explanation, List.copyOf(findings),
                full.toString().strip());
    }
}
