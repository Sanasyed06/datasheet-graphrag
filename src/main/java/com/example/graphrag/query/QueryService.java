package com.example.graphrag.query;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import com.example.graphrag.config.GraphRagProperties;
import com.example.graphrag.llm.LlmClient;
import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.store.IndexStore;

/** Entry point for questions; picks the search strategy for the requested mode. */
@Service
public class QueryService {

    private final GraphRagProperties properties;
    private final IndexStore store;
    private final LocalSearch local;
    private final GlobalSearch global;
    private final BasicSearch basic;

    public QueryService(GraphRagProperties properties, @Lazy LlmClient llm, IndexStore store) {
        this.properties = properties;
        this.store = store;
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
                properties.query().maxImages()));
    }
}
