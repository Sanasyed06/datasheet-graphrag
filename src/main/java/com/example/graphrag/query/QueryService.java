package com.example.graphrag.query;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import com.example.graphrag.config.GraphRagProperties;
import com.example.graphrag.llm.LlmClient;
import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.store.IndexStore;
import com.example.graphrag.store.PageRenderer;

/** Entry point for questions; picks the search strategy for the requested mode. */
@Service
public class QueryService {

    private final GraphRagProperties properties;
    private final IndexStore store;
    private final LocalSearch local;
    private final GlobalSearch global;
    private final BasicSearch basic;
    private final PageRenderer pageRenderer;

    public QueryService(GraphRagProperties properties, @Lazy LlmClient llm, IndexStore store,
            PageRenderer pageRenderer) {
        this.properties = properties;
        this.store = store;
        this.pageRenderer = pageRenderer;
        this.local = new LocalSearch(llm, properties.query());
        this.global = new GlobalSearch(llm, properties.query(), properties.llm().concurrency());
        this.basic = new BasicSearch(llm, properties.query());
    }

    public QueryResult ask(String question, SearchMode mode, String responseType) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("Question must not be empty");
        }
        GraphIndex index = store.require();
        String format = responseType == null || responseType.isBlank()
                ? properties.query().responseType() : responseType;
        QueryResult result = switch (mode) {
            case LOCAL -> local.search(index, question, format);
            case GLOBAL -> global.search(index, question, format);
            case BASIC -> basic.search(index, question, format);
        };
        return result.withImages(AnswerImages.select(index, question, result.answer(),
                properties.query().maxImages(), (documentId, page) -> figures(index, documentId, page)));
    }

    private java.util.List<AnswerImages.FigureInfo> figures(GraphIndex index, String documentId, int page) {
        try {
            return pageRenderer.figures(index, documentId, page).stream()
                    .map(f -> new AnswerImages.FigureInfo(f.number(), f.caption()))
                    .toList();
        } catch (RuntimeException e) {
            return java.util.List.of(); // e.g. the PDF moved: fall back to the whole page
        }
    }
}