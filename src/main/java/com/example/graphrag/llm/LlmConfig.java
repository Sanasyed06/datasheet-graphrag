package com.example.graphrag.llm;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import com.example.graphrag.config.GraphRagProperties;

@Configuration
public class LlmConfig {

    /** Lazy so the app (and `stats`) can start without an API key; the key is only needed for LLM calls. */
    @Bean
    @Lazy
    public LlmClient llmClient(GraphRagProperties properties) {
        var llm = properties.llm();
        return new CachingLlmClient(new OpenAiCompatibleClient(llm), properties.cacheDir(),
                llm.baseUrl() + "|" + llm.chatModel(), llm.baseUrl() + "|" + llm.embeddingModel(),
                llm.baseUrl() + "|" + llm.effectiveVisionModel());
    }
}
