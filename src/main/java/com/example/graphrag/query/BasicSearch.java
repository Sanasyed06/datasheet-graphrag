package com.example.graphrag.query;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import com.example.graphrag.config.GraphRagProperties;
import com.example.graphrag.llm.LlmClient;
import com.example.graphrag.llm.LlmClient.ChatMessage;
import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.model.GraphIndex.TextUnit;
import com.example.graphrag.prompt.Prompts;

/** Classic vector RAG (top-k chunks), kept as a baseline to compare against the graph-based searches. */
public class BasicSearch {

    private final LlmClient llm;
    private final GraphRagProperties.Query settings;

    public BasicSearch(LlmClient llm, GraphRagProperties.Query settings) {
        this.llm = llm;
        this.settings = settings;
    }

    public QueryResult search(GraphIndex index, String question, String responseType) {
        float[] q = llm.embed(question);
        List<TextUnit> top = index.textUnits().stream()
                .sorted(Comparator.comparingDouble((TextUnit u) -> Vectors.cosine(q, u.embedding())).reversed())
                .limit(settings.basicTopK())
                .toList();
        StringBuilder context = new StringBuilder("-----Sources-----\nid|pages|text\n");
        top.forEach(u -> context.append(u.id()).append('|').append(u.pages()).append('|')
                .append(u.text().replace('\n', ' ')).append('\n'));
        String answer = llm.chat(List.of(
                ChatMessage.system(Prompts.render(Prompts.BASIC_SEARCH,
                        Map.of("context_data", context.toString(), "response_type", responseType))),
                ChatMessage.user(question)), false);
        return new QueryResult(SearchMode.BASIC, question, answer, context.toString());
    }
}
