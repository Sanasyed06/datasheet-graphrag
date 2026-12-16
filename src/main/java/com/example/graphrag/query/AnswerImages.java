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
 * Picks the PDF pages to show next to an answer, but only when the question needs a picture (appearance,
 * diagrams, dimensions, wiring, mounting). Candidates are the pages behind the answer's citations
 * ({@code [Data: Sources (2); Entities (5)]}...), keeping only pages with figures when the index has figure
 * descriptions. If the question names a part number, only pages whose figures show that part are kept.
 */
public final class AnswerImages {

    /**
     * An image to show: one figure of a page ({@code figure} ≥ 1, served by
     * {@code GET /api/figures/{documentId}/{page}/{figure}.png}) or, when the page has no separate figures,
     * the whole page ({@code figure} = 0, served by {@code GET /api/pages/{documentId}/{page}.png}).
     */
    public record PageImage(String documentId, String fileName, int page, int figure, String caption, String url) {

        static PageImage fullPage(String documentId, String fileName, int page) {
            return new PageImage(documentId, fileName, page, 0, "",
                    "/api/pages/" + documentId + "/" + page + ".png");
        }

        static PageImage figure(String documentId, String fileName, int page, int figure, String caption) {
            return new PageImage(documentId, fileName, page, figure, caption,
                    "/api/figures/" + documentId + "/" + page + "/" + figure + ".png");
        }
    }

    /** A figure found on a page: its number on that page and its caption. */
    public record FigureInfo(int number, String caption) {
    }

    /** Lists the figures of a page; an empty list means "show the whole page". */
    @FunctionalInterface
    public interface FigureLookup {
        List<FigureInfo> figures(String documentId, int page);
    }

    private static final Pattern CITATION =
            Pattern.compile("(?i)\\b(Sources|Entities|Relationships|Reports)\\s*\\(([^)]*)\\)");
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final Pattern FIGURES = Pattern.compile("\\[Figures on page (\\d+)]\\n(.*?)(?=\\n\\[Page \\d+]|\\z)",
            Pattern.DOTALL);
    private static final Pattern PAGE_SECTION = Pattern.compile("(?m)^\\[Page (\\d+)]$(.*?)(?=^\\[Page \\d+]$|\\z)",
            Pattern.DOTALL);
    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]*");
    private static final Pattern PART_NUMBER = Pattern.compile("\\d{3,}-\\d{3,}");
    /** Questions that ask for something visual; other questions get no images. */
    private static final Pattern NEEDS_IMAGE = Pattern.compile("(?i)\\b(look|looks|looking|appear|appears|appearance"
            + "|picture|pictures|photo|photos|image|images|diagram|diagrams|drawing|drawings|figure|figures|show|shown"
            + "|illustrat\\w*|dimension|dimensions|how big|how tall|how wide|height|width|diameter|thickness"
            + "|wiring|wired|mount|mounts|mounted|mounting|shape)\\b");
    private static final java.util.Set<String> STOP_WORDS = java.util.Set.of("what", "which", "does", "this",
            "that", "with", "from", "have", "show", "look", "like", "about", "there", "their", "when", "where",
            "tell", "into", "they", "them", "these", "those", "many", "much", "dimensions", "dimension", "picture",
            "image", "diagram", "drawing", "figure", "looks");

    private AnswerImages() {
    }

    /** True when the question asks about something that is best answered with a picture. */
    public static boolean needsImage(String question) {
        return question != null && NEEDS_IMAGE.matcher(question).find();
    }

    public static List<PageImage> select(GraphIndex index, String question, String answer, int max) {
        return select(index, question, answer, max, (documentId, page) -> List.of());
    }

    /**
     * Like {@link #select(GraphIndex, String, String, int)}, but each chosen page is narrowed to the figures
     * the question is about: figures whose caption names the question's part number, else those whose caption
     * matches the most question words, else all figures of the page.
     */
    public static List<PageImage> select(GraphIndex index, String question, String answer, int max,
            FigureLookup figureLookup) {
        if (answer == null || max <= 0 || !needsImage(question)) {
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

        Map<Page, String> figurePages = new HashMap<>();
        Map<Page, String> pageTexts = new HashMap<>();
        documents.values().forEach(d -> {
            figureDescriptions(d.text())
                    .forEach((page, text) -> figurePages.put(new Page(d.id(), page), text.toLowerCase(Locale.ROOT)));
            pageTexts(d.text()).forEach((page, text) -> pageTexts.put(new Page(d.id(), page), text.toLowerCase(Locale.ROOT)));
        });
        java.util.Set<String> docsWithFigures = figurePages.keySet().stream().map(Page::documentId)
                .collect(Collectors.toSet());

        Map<Page, Integer> candidates = new HashMap<>();
        pageScores.forEach((page, score) -> {
            if (!docsWithFigures.contains(page.documentId()) || figurePages.containsKey(page)) {
                candidates.put(page, score);
            }
        });
        if (candidates.isEmpty()) {
            // The answer's sources have no figures; fall back to any page whose figures match the question.
            figurePages.keySet().forEach(page -> candidates.put(page, 0));
        }

        List<String> parts = keywords(question).stream().filter(w -> PART_NUMBER.matcher(w).matches()).toList();
        List<String> words = keywords(question).stream().filter(w -> !parts.contains(w)).toList();
        // A part number counts for a page when the page (its text or figures) mentions it.
        boolean anyPartShown = candidates.keySet().stream()
                .anyMatch(p -> parts.stream().anyMatch(pageTexts.getOrDefault(p, "")::contains));

        Map<Page, Integer> relevance = new HashMap<>();
        candidates.keySet().forEach(page -> {
            String pageText = pageTexts.getOrDefault(page, "");
            String figureText = figurePages.getOrDefault(page, "");
            long partMatches = parts.stream().filter(pageText::contains).count();
            long wordMatches = words.stream().filter(figureText::contains).count();
            if (!anyPartShown || partMatches > 0) {
                relevance.put(page, 5 * (int) partMatches + 2 * (int) wordMatches);
            }
        });
        int best = relevance.values().stream().mapToInt(Integer::intValue).max().orElse(0);

        Map<Page, Integer> ranked = new LinkedHashMap<>();
        relevance.forEach((page, rel) -> {
            int score = candidates.get(page);
            if (score == 0 && rel == 0) {
                return; // fallback page unrelated to the question
            }
            if (best > 0 && rel * 2 < best) {
                return; // another page matches the question much better
            }
            ranked.put(page, score + rel);
        });

        return ranked.entrySet().stream()
                .sorted(Map.Entry.<Page, Integer>comparingByValue().reversed()
                        .thenComparing(e -> e.getKey().documentId())
                        .thenComparingInt(e -> e.getKey().number()))
                .flatMap(e -> {
                    Page p = e.getKey();
                    SourceDocument doc = documents.get(p.documentId());
                    String fileName = doc == null ? "" : doc.fileName();
                    List<FigureInfo> figures = matchingFigures(figureLookup.figures(p.documentId(), p.number()),
                            parts, words);
                    if (figures.isEmpty()) {
                        return java.util.stream.Stream.of(PageImage.fullPage(p.documentId(), fileName, p.number()));
                    }
                    return figures.stream()
                            .map(f -> PageImage.figure(p.documentId(), fileName, p.number(), f.number(), f.caption()));
                })
                .limit(max)
                .toList();
    }

    /** The figures of a page that the question is about. */
    static List<FigureInfo> matchingFigures(List<FigureInfo> figures, List<String> parts, List<String> words) {
        if (figures == null || figures.size() <= 1) {
            return figures == null ? List.of() : figures;
        }
        List<FigureInfo> withPart = figures.stream()
                .filter(f -> parts.stream().anyMatch(f.caption().toLowerCase(Locale.ROOT)::contains))
                .toList();
        if (!withPart.isEmpty()) {
            return withPart;
        }
        Map<FigureInfo, Long> matches = new LinkedHashMap<>();
        figures.forEach(f -> matches.put(f,
                words.stream().filter(f.caption().toLowerCase(Locale.ROOT)::contains).count()));
        long best = matches.values().stream().mapToLong(Long::longValue).max().orElse(0);
        if (best == 0) {
            return figures;
        }
        return matches.entrySet().stream().filter(e -> e.getValue() == best).map(Map.Entry::getKey).toList();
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

    /** Page number → that page's text (including its figure descriptions), split on {@code [Page N]} markers. */
    static Map<Integer, String> pageTexts(String documentText) {
        Map<Integer, String> result = new HashMap<>();
        if (documentText != null) {
            Matcher m = PAGE_SECTION.matcher(documentText);
            while (m.find()) {
                result.put(Integer.parseInt(m.group(1)), m.group(2));
            }
        }
        return result;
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
