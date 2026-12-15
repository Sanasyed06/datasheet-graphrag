package com.example.graphrag.index;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

class TextChunkerTest {

    @Test
    void overlapsChunksAndTracksPages() {
        String text = "[Page 1]\none two three four five\n[Page 2]\nsix seven eight nine ten";

        List<TextChunker.Chunk> chunks = new TextChunker(6, 2).chunk(text);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks.getFirst().text()).startsWith("[Page 1]\none two");
        assertThat(chunks.getFirst().pages()).containsExactly(1);
        assertThat(chunks.getLast().pages()).contains(2);
        assertThat(chunks.getLast().text()).endsWith("ten");
        List<String> secondWords = List.of(chunks.get(1).text().split("\\s+"));
        String[] firstWords = chunks.get(0).text().split("\\s+");
        assertThat(secondWords).contains(firstWords[firstWords.length - 1]);
    }

    @Test
    void rejectsOverlapNotSmallerThanSize() {
        assertThatThrownBy(() -> new TextChunker(5, 5)).isInstanceOf(IllegalArgumentException.class);
    }
}
