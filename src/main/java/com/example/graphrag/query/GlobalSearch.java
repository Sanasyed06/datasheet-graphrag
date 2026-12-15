package com.example.graphrag.query;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import com.example.graphrag.config.GraphRagProperties;
import com.example.graphrag.json.Json;
import com.example.graphrag.llm.LlmClient;
import com.example.graphrag.llm.LlmClient.ChatMessage;
import com.example.graphrag.llm.Parallel;
import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.model.GraphIndex.CommunityReport;
import com.example.graphrag.prompt.Prompts;

import tools.jackson.databind.JsonNode;

/**
 * GraphRAG global search: a map step asks the LLM for scored key points from each batch of community
 * reports, and a reduce step merges the best points into one answer.
 */
public class GlobalSearch {

    static final String NO_DATA_ANSWER = "I am sorry but I am unable to answer this question given the provided data.";

    private record Point(String description, int score) {
    }

    private final LlmClient llm;
    private final GraphRagProperties.Query settings;
    private final int concurrency;

    public GlobalSearch(LlmClient llm, GraphRagProperties.Query settings, int concurrency) {
        this.llm = llm;
        this.settings = settings;
        this.concurrency = concurrency;
    }

    public QueryResult search(GraphIndex index, String question, String responseType) {
        List<String> batches = batches(index.reports());
        List<List<Point>> mapped = Parallel.map(batches, concurrency, batch -> map(question, batch));
        List<Point> points = mapped.stream().flatMap(List::stream)
                .filter(p -> p.score() > 0)
                .sorted(Comparator.comparingInt(Point::score).reversed())
                .toList();
        if (points.isEmpty()) {
            return new QueryResult(SearchMode.GLOBAL, question, NO_DATA_ANSWER, String.join("\n", batches));
        }

        StringBuilder reportData = new StringBuilder();
        for (int i = 0; i < points.size(); i++) {
            String block = "----Analyst " + (i + 1) + "----\nImportance Score: " + points.get(i).score() + "\n"
                    + points.get(i).description() + "\n\n";
            if (reportData.length() + block.length() > settings.globalBatchChars()) {
                break;
            }
            reportData.append(block);
        }
        String answer = llm.chat(List.of(
                ChatMessage.system(Prompts.render(Prompts.GLOBAL_REDUCE, Map.of(
                        "question", question, "response_type", responseType,
                        "report_data", reportData.toString()))),
                ChatMessage.user(question)), false);
        return new QueryResult(SearchMode.GLOBAL, question, answer, reportData.toString());
    }

    /** Groups reports (most important first) into batches that fit the map prompt. */
    private List<String> batches(List<CommunityReport> reports) {
        List<CommunityReport> eligible = reports.stream()
                .filter(r -> r.level() <= settings.globalMaxLevel())
                .sorted(Comparator.comparingDouble(CommunityReport::rating).reversed())
                .toList();
        List<String> batches = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        String header = "id|title|rating|content\n";
        for (CommunityReport r : eligible) {
            String row = r.communityId() + "|" + r.title() + "|" + r.rating() + "|"
                    + r.fullContent().replace('\n', ' ') + "\n";
            if (!current.isEmpty() && current.length() + row.length() > settings.globalBatchChars()) {
                batches.add(current.toString());
                current.setLength(0);
            }
            if (current.isEmpty()) {
                current.append(header);
            }
            current.append(row);
        }
        if (!current.isEmpty()) {
            batches.add(current.toString());
        }
        return batches;
    }

    private List<Point> map(String question, String batch) {
        String reply = llm.chatJson(Prompts.render(Prompts.GLOBAL_MAP,
                Map.of("question", question, "context_data", batch)));
        List<Point> points = new ArrayList<>();
        try {
            JsonNode root = Json.MAPPER.readTree(Json.extractObject(reply));
            for (JsonNode p : root.path("points")) {
                String description = p.path("description").asString("");
                if (!description.isBlank()) {
                    points.add(new Point(description, p.path("score").asInt(0)));
                }
            }
        } catch (RuntimeException e) {
            // An unparseable map reply only loses that batch.
        }
        return points;
    }
}
