package com.example.graphrag.llm;

import java.util.List;

/** Minimal LLM abstraction: chat completions and embeddings. */
public interface LlmClient {

    record ChatMessage(String role, String content) {
        public static ChatMessage system(String content) {
            return new ChatMessage("system", content);
        }

        public static ChatMessage user(String content) {
            return new ChatMessage("user", content);
        }

        public static ChatMessage assistant(String content) {
            return new ChatMessage("assistant", content);
        }
    }

    /**
     * @param jsonMode ask the model to return a single JSON object
     */
    String chat(List<ChatMessage> messages, boolean jsonMode);

    List<float[]> embed(List<String> texts);

    default String chat(String userPrompt) {
        return chat(List.of(ChatMessage.user(userPrompt)), false);
    }

    default String chatJson(String userPrompt) {
        return chat(List.of(ChatMessage.user(userPrompt)), true);
    }

    default float[] embed(String text) {
        return embed(List.of(text)).getFirst();
    }

    /** Answers {@code prompt} about a PNG image. Needs a vision-capable model. */
    default String describeImage(String prompt, byte[] png) {
        throw new UnsupportedOperationException(getClass().getSimpleName() + " cannot read images");
    }
}
