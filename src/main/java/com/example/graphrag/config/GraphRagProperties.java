package com.example.graphrag.config;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * All tunables of the pipeline, bound from {@code graphrag.*} in application.yml.
 */
@ConfigurationProperties(prefix = "graphrag")
public record GraphRagProperties(
        @DefaultValue("data") Path dataDir,
        @DefaultValue("output") Path outputDir,
        @DefaultValue("cache") Path cacheDir,
        @DefaultValue Llm llm,
        @DefaultValue Ingest ingest,
        @DefaultValue Chunking chunking,
        @DefaultValue Extraction extraction,
        @DefaultValue Communities communities,
        @DefaultValue Query query) {

    public record Llm(
            @DefaultValue("https://api.openai.com/v1") String baseUrl,
            String apiKey,
            /** "Authorization" sends "Bearer <key>" (OpenAI, Ollama); "api-key" sends the raw key (Azure OpenAI). */
            @DefaultValue("Authorization") String authHeader,
            @DefaultValue("gpt-4.1") String chatModel,
            @DefaultValue("text-embedding-3-small") String embeddingModel,
            @DefaultValue("0") double temperature,
            /** Caps each reply, so a small local model that starts repeating itself stops early. 0 = no cap. */
            @DefaultValue("4000") int maxOutputTokens,
            /** Optional "reasoning_effort" for thinking models (e.g. "low" for Gemini). Blank = not sent. */
            String reasoningEffort,
            /** Model that reads page images when ingest.describe-images is on. Blank = chat-model. */
            String visionModel,
            @DefaultValue("120s") Duration timeout,
            @DefaultValue("5") int maxRetries,
            @DefaultValue("4") int concurrency,
            @DefaultValue("32") int embeddingBatchSize) {
        public String effectiveVisionModel() {
            return visionModel == null || visionModel.isBlank() ? chatModel : visionModel;
        }
    }

    public record Ingest(
            /** Render each PDF page and let a vision model describe its figures (photos, diagrams, drawings). */
            @DefaultValue("false") boolean describeImages,
            /** Resolution of the rendered page images. */
            @DefaultValue("120") int imageDpi) {
    }

    public record Chunking(
            @DefaultValue("450") int sizeWords,
            @DefaultValue("90") int overlapWords) {
    }

    public record Extraction(
            @DefaultValue({"product", "product_family", "accessory", "control_unit", "communication_protocol",
                    "feature", "specification", "standard", "certification", "organization", "document"})
            List<String> entityTypes,
            @DefaultValue("1") int maxGleanings,
            @DefaultValue("150") int summaryMaxWords) {
    }

    public record Communities(
            @DefaultValue("10") int maxClusterSize,
            @DefaultValue("16000") int reportMaxInputChars) {
    }

    public record Query(
            @DefaultValue("10") int topEntities,
            @DefaultValue("30") int maxRelationships,
            @DefaultValue("3") int maxReports,
            @DefaultValue("8") int maxTextUnits,
            @DefaultValue("10") int basicTopK,
            @DefaultValue("2") int globalMaxLevel,
            @DefaultValue("12000") int globalBatchChars,
            /** Maximum number of page images returned with an answer (0 = none). */
            @DefaultValue("3") int maxImages,
            @DefaultValue("Multiple paragraphs") String responseType) {
    }
}
