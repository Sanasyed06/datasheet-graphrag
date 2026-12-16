package com.example.graphrag.query;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.model.GraphIndex.Community;
import com.example.graphrag.model.GraphIndex.Entity;
import com.example.graphrag.model.GraphIndex.Relationship;
import com.example.graphrag.model.GraphIndex.SourceDocument;
import com.example.graphrag.model.GraphIndex.TextUnit;

/**
 * Picks the PDF pages to show next to an answer: the pages behind the answer's citations
 * ({@code [Data: Sources (2); Entities (5)]}...), keeping only pages with figures when the index has
 * figure descriptions, and ranking pages whose figures mention words of the question first.
 */
public final class AnswerImages {

    /** A page to show; {@code url} is served by {@code GET /api/pages/{documentId}/{page}.png}. */
    public record PageImage(String documentId, String fileName, int page, String url) {
    }

    private static final Pattern CITATION =
            Pattern.compile("(?i)\\b(Sources|Entities|Relationships|Reports)\\s*\\(([^)]*)\\)");
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final Pattern FIGURES = Pattern.compile("\\[Figures on page (\\d+)]\\n(.*?)(?=\\n\\[Page \\d+]|\\z)",
            Pattern.DOTALL);
    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]*");
    private static final java.util.Set<String> STOP_WORDS = java.util.Set.of("what", "which", "does", "this",
            "that", "with", "from", "have", "show", "look", "like", "about", "there", "their", "when", "where",
            "tell", "into", "they", "them", "these", "those", "many", "much");

    private AnswerImages() {
    }

    public static List<PageImage> select(GraphIndex index, String question, String answer, int max) {
        if (answer == null || max <= 0) {
            return List.of();
        }
        Map<String, Integer> unitScores = citedTextUnits(index, answer);
        Map<String, TextUnit> units = index.textUnits().stream()
                .collect(Collectors.toMap(TextUnit::id, Function.identity()));
        Map<String, SourceDocument> documents = index.documents().stream()
                .collect(Collectors.toMap(SourceDocument::id, Function.identity()));

        Map<Page, Integer> pageScores = new HashMap<>();
        unitScores.forEach((unitId, score) -> {
            TextUnit unit = units.get(unitId);
            if (unit != null) {
                unit.pages().forEach(p -> pageScores.merge(new Page(unit.documentId(), p), score, Integer::sum));
            }
        });

        Map<String, Map<Integer, String>> figures = new HashMap<>();
        documents.values().forEach(d -> figures.put(d.id(), figureDescriptions(d.text())));
        List<String> questionWords = keywords(question);

        Map<Page, Integer> ranked = new LinkedHashMap<>();
        pageScores.forEach((page, score) -> {
            Map<Integer, String> docFigures = figures.getOrDefault(page.documentId(), Map.of());
            if (!docFigures.isEmpty() && !docFigures.containsKey(page.number())) {
                return; // the index knows this page has no figures
            }
            String figureText = docFigures.getOrDefault(page.number(), "").toLowerCase(Locale.ROOT);
            long overlap = questionWords.stream().filter(figureText::contains).count();
            ranked.put(page, score + 2 * (int) overlap);
        });

        return ranked.entrySet().stream()
                .sorted(Map.Entry.<Page, Integer>comparingByValue().reversed()
                        .thenComparing(e -> e.getKey().documentId())
                        .thenComparingInt(e -> e.getKey().number()))
                .limit(max)
                .map(e -> {
                    Page p = e.getKey();
                    SourceDocument doc = documents.get(p.documentId());
                    return new PageImage(p.documentId(), doc == null ? "" : doc.fileName(), p.number(),
                            "/api/pages/" + p.documentId() + "/" + p.number() + ".png");
                })
                .toList();
    }

    /** Text unit id → how often the answer points to it, directly or through entities, edges and reports. */
    private static Map<String, Integer> citedTextUnits(GraphIndex index, String answer) {
        Map<String, Entity> entities = index.entities().stream()
                .collect(Collectors.toMap(Entity::id, Function.identity()));
        Map<String, Relationship> relationships = index.relationships().stream()
                .collect(Collectors.toMap(Relationship::id, Function.identity()));
        Map<String, Community> communities = index.communities().stream()
                .collect(Collectors.toMap(Community::id, Function.identity()));

        Map<String, Integer> scores = new HashMap<>();
        Matcher m = CITATION.matcher(answer);
        while (m.find()) {
            String kind = m.group(1).toLowerCase(Locale.ROOT);
            Matcher ids = NUMBER.matcher(m.group(2));
            while (ids.find()) {
                String id = ids.group();
                switch (kind) {
                    case "sources" -> scores.merge(id, 3, Integer::sum);
                    case "entities" -> addAll(scores, entities.get(id) == null ? null : entities.get(id).textUnitIds());
                    case "relationships" -> addAll(scores,
                            relationships.get(id) == null ? null : relationships.get(id).textUnitIds());
                    default -> {
                        Community c = communities.get(id);
                        if (c != null) {
                            c.entityIds().stream().map(entities::get).filter(e -> e != null)
                                    .forEach(e -> addAll(scores, e.textUnitIds()));
                        }
                    }
                }
            }
        }
        return scores;
    }

    private static void addAll(Map<String, Integer> scores, List<String> unitIds) {
        if (unitIds != null) {
            unitIds.forEach(id -> scores.merge(id, 1, Integer::sum));
        }
    }

    /** Page number → figure description, parsed from the {@code [Figures on page N]} blocks. */
    static Map<Integer, String> figureDescriptions(String documentText) {
        Map<Integer, String> result = new HashMap<>();
        if (documentText != null) {
            Matcher m = FIGURES.matcher(documentText);
            while (m.find()) {
                result.put(Integer.parseInt(m.group(1)), m.group(2));
            }
        }
        return result;
    }

    /** Distinctive question words: part numbers and words of 4+ letters. */
    private static List<String> keywords(String question) {
        if (question == null) {
            return List.of();
        }
        return WORD.matcher(question.toLowerCase(Locale.ROOT)).results().map(r -> r.group())
                .filter(w -> (w.length() >= 4 && !STOP_WORDS.contains(w)) || w.chars().anyMatch(Character::isDigit))
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
    }

    private record Page(String documentId, int number) {
    }
}
