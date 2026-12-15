package com.example.graphrag.model;

import java.time.Instant;
import java.util.List;

/**
 * The complete knowledge-graph index produced by {@code Indexer} and consumed by the searches.
 * Ids are short sequential numbers so the LLM can cite them, e.g. {@code [Data: Entities (3, 7)]}.
 */
public record GraphIndex(
        Instant createdAt,
        List<SourceDocument> documents,
        List<TextUnit> textUnits,
        List<Entity> entities,
        List<Relationship> relationships,
        List<Community> communities,
        List<CommunityReport> reports) {

    /** A source PDF converted to text, with {@code [Page N]} markers. */
    public record SourceDocument(String id, String fileName, String title, int pageCount, String text) {
    }

    /** A chunk of a document; the unit the LLM extracts entities from. */
    public record TextUnit(String id, String documentId, String text, List<Integer> pages, float[] embedding) {
    }

    public record Entity(String id, String name, String type, String description, List<String> textUnitIds,
                         int degree, float[] embedding) {
    }

    public record Relationship(String id, String source, String target, String description, double weight,
                               List<String> textUnitIds) {
    }

    /** A cluster of closely related entities; level 0 is the top (coarsest) level. */
    public record Community(String id, int level, String parentId, List<String> childIds, List<String> entityIds,
                            List<String> relationshipIds) {
    }

    public record CommunityReport(String communityId, int level, String title, String summary, double rating,
                                  String ratingExplanation, List<Finding> findings, String fullContent) {

        public record Finding(String summary, String explanation) {
        }
    }
}
