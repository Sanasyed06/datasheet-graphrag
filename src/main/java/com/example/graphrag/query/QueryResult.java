package com.example.graphrag.query;

import java.util.List;

import com.example.graphrag.query.AnswerImages.PageImage;

/**
 * @param context the data tables that were given to the LLM, returned so answers can be audited
 * @param images  the PDF pages (with figures) that the answer's citations point to
 */
public record QueryResult(SearchMode mode, String question, String answer, String context, List<PageImage> images) {

    public QueryResult(SearchMode mode, String question, String answer, String context) {
        this(mode, question, answer, context, List.of());
    }

    public QueryResult withImages(List<PageImage> pageImages) {
        return new QueryResult(mode, question, answer, context, List.copyOf(pageImages));
    }
}
