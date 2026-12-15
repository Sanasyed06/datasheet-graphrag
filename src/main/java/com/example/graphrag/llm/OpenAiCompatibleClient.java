package com.example.graphrag.llm;

import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.example.graphrag.config.GraphRagProperties;
import com.example.graphrag.json.Json;

import tools.jackson.databind.JsonNode;

/**
 * Client for any OpenAI-compatible API: OpenAI, Azure OpenAI (v1 endpoint) or Ollama ({@code /v1}).
 * Retries rate limits (429), server errors and network failures with exponential backoff.
 */
public class OpenAiCompatibleClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleClient.class);

    private final GraphRagProperties.Llm config;
    private final RestClient http;

    public OpenAiCompatibleClient(GraphRagProperties.Llm config) {
        if (config.apiKey() == null || config.apiKey().isBlank() || config.apiKey().startsWith("<")) {
            throw new IllegalStateException(
                    "No LLM API key configured. Set OPENAI_API_KEY (or GEMINI_API_KEY with the gemini profile)"
                            + " in .env or as an environment variable.");
        }
        this.config = config;
        var requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(config.timeout()).build());
        requestFactory.setReadTimeout(config.timeout());
        String authValue = "Authorization".equalsIgnoreCase(config.authHeader())
                ? "Bearer " + config.apiKey()
                : config.apiKey();
        this.http = RestClient.builder()
                .baseUrl(config.baseUrl().replaceAll("/+$", ""))
                .requestFactory(requestFactory)
                .defaultHeader(config.authHeader(), authValue)
                .build();
    }

    @Override
    public String chat(List<ChatMessage> messages, boolean jsonMode) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.chatModel());
        body.put("messages", messages);
        addGenerationOptions(body);
        if (jsonMode) {
            body.put("response_format", Map.of("type", "json_object"));
        }
        JsonNode response = post("/chat/completions", body);
        return response.path("choices").path(0).path("message").path("content").asString("");
    }

    @Override
    public String describeImage(String prompt, byte[] png) {
        String dataUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.effectiveVisionModel());
        body.put("messages", List.of(Map.of("role", "user", "content", List.of(
                Map.of("type", "text", "text", prompt),
                Map.of("type", "image_url", "image_url", Map.of("url", dataUrl))))));
        addGenerationOptions(body);
        JsonNode response = post("/chat/completions", body);
        return response.path("choices").path(0).path("message").path("content").asString("");
    }

    private void addGenerationOptions(Map<String, Object> body) {
        body.put("temperature", config.temperature());
        if (config.maxOutputTokens() > 0) {
            body.put("max_tokens", config.maxOutputTokens());
        }
        if (config.reasoningEffort() != null && !config.reasoningEffort().isBlank()) {
            body.put("reasoning_effort", config.reasoningEffort());
        }
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        JsonNode response = post("/embeddings", Map.of("model", config.embeddingModel(), "input", texts));
        float[][] vectors = new float[texts.size()][];
        for (JsonNode item : response.path("data")) {
            JsonNode values = item.path("embedding");
            float[] vector = new float[values.size()];
            for (int i = 0; i < vector.length; i++) {
                vector[i] = (float) values.get(i).asDouble();
            }
            vectors[item.path("index").asInt()] = vector;
        }
        return new ArrayList<>(List.of(vectors));
    }

    private JsonNode post(String path, Object body) {
        String json = Json.MAPPER.writeValueAsString(body);
        for (int attempt = 0; ; attempt++) {
            try {
                String response = http.post().uri(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(json)
                        .retrieve()
                        .body(String.class);
                return Json.MAPPER.readTree(response);
            } catch (RestClientResponseException e) {
                if (!isRetryable(e.getStatusCode()) || attempt >= config.maxRetries()) {
                    throw new LlmException("LLM call " + path + " failed: HTTP " + e.getStatusCode().value()
                            + " " + e.getResponseBodyAsString(), e);
                }
                backoff(path, attempt, "HTTP " + e.getStatusCode().value() + errorMessage(e));
            } catch (ResourceAccessException e) {
                if (attempt >= config.maxRetries()) {
                    throw new LlmException("LLM call " + path + " failed: " + e.getMessage(), e);
                }
                backoff(path, attempt, e.getClass().getSimpleName());
            }
        }
    }

    private static boolean isRetryable(HttpStatusCode status) {
        return status.value() == 429 || status.is5xxServerError();
    }

    /** The provider's error text (e.g. "The model is overloaded"), shortened, for retry log lines. */
    private static String errorMessage(RestClientResponseException e) {
        String message;
        try {
            JsonNode root = Json.MAPPER.readTree(e.getResponseBodyAsString());
            JsonNode error = root.isArray() ? root.path(0).path("error") : root.path("error");
            message = error.path("message").asString("");
        } catch (RuntimeException notJson) {
            message = e.getResponseBodyAsString();
        }
        message = message.replaceAll("\\s+", " ").strip();
        if (message.length() > 120) {
            message = message.substring(0, 120) + "...";
        }
        return message.isEmpty() ? "" : ": " + message;
    }

    private static void backoff(String path, int attempt, String reason) {
        long delayMs = (long) Math.min(60_000, 1000 * Math.pow(2, attempt));
        log.warn("LLM call {} failed ({}), retry {} in {} ms", path, reason, attempt + 1, delayMs);
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new LlmException("Interrupted while retrying " + path, ie);
        }
    }

    public static class LlmException extends RuntimeException {
        public LlmException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
