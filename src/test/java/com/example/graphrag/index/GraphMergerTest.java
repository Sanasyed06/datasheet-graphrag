package com.example.graphrag.index;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.example.graphrag.llm.LlmClient;

class GraphMergerTest {

    /** Fails if called, proving short descriptions are merged without the LLM. */
    private static final LlmClient NO_LLM = new LlmClient() {
        @Override
        public String chat(List<ChatMessage> messages, boolean jsonMode) {
            throw new AssertionError("LLM should not be called");
        }

        @Override
        public List<float[]> embed(List<String> texts) {
            throw new AssertionError("LLM should not be called");
        }
    };

    @Test
    void mergesDuplicatesAndJoinsShortDescriptionsWithoutLlm() {
        var first = new ExtractionParser.Result(
                List.of(new ExtractionParser.RawEntity("4098-9714", "PRODUCT", "Photoelectric sensor")),
                List.of(new ExtractionParser.RawRelationship("4098-9714", "4098-9792", "Mounts in base", 8)));
        var second = new ExtractionParser.Result(
                List.of(new ExtractionParser.RawEntity("4098-9714", "PRODUCT", "White housing")),
                List.of(new ExtractionParser.RawRelationship("4098-9792", "4098-9714", "Base for sensor", 2)));

        var graph = new GraphMerger(NO_LLM, 150, 1).merge(List.of(
                new GraphMerger.UnitExtraction("0", first), new GraphMerger.UnitExtraction("1", second)));

        assertThat(graph.entities()).extracting(e -> e.name()).containsExactly("4098-9714", "4098-9792");
        assertThat(graph.entities().getFirst().description()).isEqualTo("Photoelectric sensor White housing");
        assertThat(graph.entities().getFirst().textUnitIds()).containsExactly("0", "1");
        assertThat(graph.relationships()).hasSize(1);
        assertThat(graph.relationships().getFirst().weight()).isEqualTo(10.0);
    }
}
