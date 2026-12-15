package com.example.graphrag.llm;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import com.example.graphrag.json.Json;

/**
 * Disk cache in front of an {@link LlmClient}: identical requests are answered from {@code cache/},
 * so re-running the indexer after a failure or a code change costs (almost) nothing.
 */
public class CachingLlmClient implements LlmClient {

    private final LlmClient delegate;
    private final Path chatDir;
    private final Path embeddingDir;
    private final String chatModel;
    private final String embeddingModel;
    private final String visionModel;

    public CachingLlmClient(LlmClient delegate, Path cacheDir, String chatModel, String embeddingModel,
            String visionModel) {
        this.delegate = delegate;
        this.chatDir = cacheDir.resolve("chat");
        this.embeddingDir = cacheDir.resolve("embeddings");
        this.chatModel = chatModel;
        this.embeddingModel = embeddingModel;
        this.visionModel = visionModel;
    }

    @Override
    public String describeImage(String prompt, byte[] png) {
        String imageHash;
        try {
            imageHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        Path file = chatDir.resolve(hash(visionModel + "|image|" + imageHash + "|" + prompt) + ".txt");
        if (Files.exists(file)) {
            return read(file);
        }
        String response = delegate.describeImage(prompt, png);
        write(file, response);
        return response;
    }

    @Override
    public String chat(List<ChatMessage> messages, boolean jsonMode) {
        Path file = chatDir.resolve(hash(chatModel + "|" + jsonMode + "|" + Json.MAPPER.writeValueAsString(messages))
                + ".txt");
        if (Files.exists(file)) {
            return read(file);
        }
        String response = delegate.chat(messages, jsonMode);
        write(file, response);
        return response;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        float[][] result = new float[texts.size()][];
        List<Integer> missing = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            Path file = embeddingFile(texts.get(i));
            if (Files.exists(file)) {
                result[i] = Json.MAPPER.readValue(read(file), float[].class);
            } else {
                missing.add(i);
            }
        }
        if (!missing.isEmpty()) {
            List<float[]> fresh = delegate.embed(missing.stream().map(texts::get).toList());
            for (int j = 0; j < missing.size(); j++) {
                int i = missing.get(j);
                result[i] = fresh.get(j);
                write(embeddingFile(texts.get(i)), Json.MAPPER.writeValueAsString(result[i]));
            }
        }
        return List.of(result);
    }

    private Path embeddingFile(String text) {
        return embeddingDir.resolve(hash(embeddingModel + "|" + text) + ".json");
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void write(Path file, String content) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = Files.createTempFile(file.getParent(), "tmp", ".part");
            Files.writeString(tmp, content);
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
