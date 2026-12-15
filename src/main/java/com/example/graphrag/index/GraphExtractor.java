package com.example.graphrag.index;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.example.graphrag.llm.LlmClient;
import com.example.graphrag.llm.LlmClient.ChatMessage;
import com.example.graphrag.prompt.Prompts;

/**
 * Asks the LLM for entities and relationships in one text unit, then "gleans" more with follow-up turns
 * (the same multi-turn loop Microsoft GraphRAG uses), because a single pass usually misses some.
 */
public class GraphExtractor {

    private final LlmClient llm;
    private final String entityTypes;
    private final int maxGleanings;

    public GraphExtractor(LlmClient llm, List<String> entityTypes, int maxGleanings) {
        this.llm = llm;
        this.entityTypes = String.join(",", entityTypes.stream().map(t -> t.toUpperCase(Locale.ROOT)).toList());
        this.maxGleanings = maxGleanings;
    }

    public ExtractionParser.Result extract(String text) {
        List<ChatMessage> conversation = new ArrayList<>();
        conversation.add(ChatMessage.user(Prompts.render(Prompts.EXTRACT_GRAPH,
                Map.of("entity_types", entityTypes, "input_text", text))));
        String reply = llm.chat(conversation, false);
        conversation.add(ChatMessage.assistant(reply));
        StringBuilder all = new StringBuilder(reply);

        for (int i = 0; i < maxGleanings; i++) {
            conversation.add(ChatMessage.user(Prompts.get(Prompts.EXTRACT_CONTINUE)));
            String more = llm.chat(conversation, false);
            conversation.add(ChatMessage.assistant(more));
            all.append(ExtractionParser.RECORD_DELIMITER).append(more);
            if (i == maxGleanings - 1) {
                break;
            }
            conversation.add(ChatMessage.user(Prompts.get(Prompts.EXTRACT_LOOP)));
            String answer = llm.chat(conversation, false).strip().toUpperCase(Locale.ROOT);
            conversation.removeLast();
            if (!answer.startsWith("Y")) {
                break;
            }
        }
        return ExtractionParser.parse(all.toString());
    }
}
