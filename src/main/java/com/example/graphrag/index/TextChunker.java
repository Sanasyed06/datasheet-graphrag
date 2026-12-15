package com.example.graphrag.index;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits document text into overlapping word windows and records which PDF pages each chunk covers,
 * based on the {@code [Page N]} markers written by the PDF extractor.
 */
public class TextChunker {

    private static final Pattern PAGE_MARKER = Pattern.compile("^\\[Page (\\d+)]$");

    public record Chunk(String text, List<Integer> pages) {
    }

    private final int sizeWords;
    private final int overlapWords;

    public TextChunker(int sizeWords, int overlapWords) {
        if (sizeWords <= 0 || overlapWords < 0 || overlapWords >= sizeWords) {
            throw new IllegalArgumentException("Need sizeWords > overlapWords >= 0");
        }
        this.sizeWords = sizeWords;
        this.overlapWords = overlapWords;
    }

    public List<Chunk> chunk(String text) {
        // Keep line breaks as tokens so tables and bullet lists stay readable inside a chunk.
        List<String> words = new ArrayList<>();
        List<Integer> wordPages = new ArrayList<>();
        int page = 1;
        for (String line : text.split("\\R")) {
            Matcher marker = PAGE_MARKER.matcher(line.strip());
            if (marker.matches()) {
                page = Integer.parseInt(marker.group(1));
            }
            for (String word : line.strip().split("\\s+")) {
                if (!word.isEmpty()) {
                    words.add(word);
                    wordPages.add(page);
                }
            }
            if (!words.isEmpty() && !"\n".equals(words.getLast())) {
                words.add("\n");
                wordPages.add(page);
            }
        }

        List<Chunk> chunks = new ArrayList<>();
        int step = sizeWords - overlapWords;
        for (int start = 0; start < words.size(); start += step) {
            int end = Math.min(words.size(), start + sizeWords);
            StringBuilder sb = new StringBuilder();
            TreeSet<Integer> pages = new TreeSet<>();
            for (int i = start; i < end; i++) {
                String w = words.get(i);
                if ("\n".equals(w)) {
                    sb.append('\n');
                } else {
                    if (!sb.isEmpty() && sb.charAt(sb.length() - 1) != '\n') {
                        sb.append(' ');
                    }
                    sb.append(w);
                    pages.add(wordPages.get(i));
                }
            }
            String chunkText = sb.toString().strip();
            if (!chunkText.isEmpty()) {
                chunks.add(new Chunk(chunkText, List.copyOf(pages)));
            }
            if (end == words.size()) {
                break;
            }
        }
        return chunks;
    }
}
