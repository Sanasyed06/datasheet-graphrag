package com.example.graphrag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.example.graphrag.api.GraphRagController;
import com.example.graphrag.index.Indexer;
import com.example.graphrag.llm.LlmClient;
import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.query.QueryResult;
import com.example.graphrag.query.QueryService;
import com.example.graphrag.query.SearchMode;
import com.example.graphrag.store.IndexStore;

/** Runs the full pipeline on the real datasheet with the offline {@link FakeLlmClient}. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class GraphRagPipelineTest {

    private static final Path WORK_DIR;

    static {
        try {
            WORK_DIR = Files.createTempDirectory("graphrag-test");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("graphrag.output-dir", () -> WORK_DIR.resolve("output").toString());
        registry.add("graphrag.cache-dir", () -> WORK_DIR.resolve("cache").toString());
        registry.add("graphrag.communities.max-cluster-size", () -> "4");
    }

    @TestConfiguration
    static class FakeLlmConfig {
        @Bean
        @Primary
        LlmClient fakeLlmClient() {
            return new FakeLlmClient();
        }
    }

    @Autowired
    Indexer indexer;

    @Autowired
    QueryService queryService;

    @Autowired
    IndexStore store;

    @Autowired
    GraphRagController controller;

    @Test
    void indexesDatasheetAndAnswersWithAllSearchModes() throws IOException {
        assertThatThrownBy(() -> queryService.ask("anything", SearchMode.LOCAL, null))
                .hasMessageContaining("Run the 'index' command first");

        GraphIndex index = indexer.run();

        assertThat(index.documents()).hasSize(1);
        assertThat(index.textUnits()).allSatisfy(u -> assertThat(u.embedding()).isNotNull());
        assertThat(index.entities()).extracting(GraphIndex.Entity::name).contains("4098-9714", "4098-9792");
        assertThat(index.relationships()).isNotEmpty();
        assertThat(index.communities()).isNotEmpty();
        assertThat(index.communities()).anySatisfy(c -> assertThat(c.level()).isPositive());
        assertThat(index.reports()).isNotEmpty();
        assertThat(Files.readString(store.indexFile().resolveSibling(IndexStore.GRAPHML_FILE)))
                .contains("<graphml", "4098-9714");

        QueryResult local = queryService.ask("Which base does the 4098-9714 sensor mount in?", SearchMode.LOCAL,
                null);
        assertThat(local.answer()).startsWith("ANSWER FROM CONTEXT");
        assertThat(local.context()).contains("-----Entities-----", "|4098-9714|", "-----Sources-----");
        // A part number in the question is matched exactly and ranked first.
        String entities = local.context().substring(local.context().indexOf("-----Entities-----"));
        assertThat(entities.lines().skip(2).findFirst().orElseThrow()).contains("|4098-9714|");

        QueryResult global = queryService.ask("What are the main product families?", SearchMode.GLOBAL, null);
        assertThat(global.answer()).startsWith("REDUCED ANSWER").contains("Importance Score: 50");

        QueryResult basic = queryService.ask("heat sensor temperature thresholds", SearchMode.BASIC, null);
        assertThat(basic.context()).contains("-----Sources-----");

        // The index survives a reload from disk.
        GraphIndex reloaded = store.require();
        assertThat(reloaded.entities()).hasSameSizeAs(index.entities());
        assertThat(controller.entity("4098-9714").getBody().relatedTo()).isNotEmpty();

        // Page images for answers are rendered from the source PDF; unknown pages are 404.
        byte[] png = controller.page("0", 2).getBody();
        assertThat(png).startsWith(0x89, 'P', 'N', 'G');
        assertThat(controller.page("0", 99).getStatusCode().value()).isEqualTo(404);
        byte[] figure = controller.figure("0", 3, 2).getBody();
        assertThat(figure).startsWith(0x89, 'P', 'N', 'G');
        assertThat(figure.length).isLessThan(png.length);
        assertThat(controller.figure("0", 4, 1).getStatusCode().value()).isEqualTo(404);

        // The graph page gets every entity and relationship, each entity tagged with its community.
        var graph = controller.graph();
        assertThat(graph.nodes()).hasSameSizeAs(index.entities());
        assertThat(graph.edges()).hasSameSizeAs(index.relationships());
        assertThat(graph.nodes()).anyMatch(n -> n.community() != null);
    }
}
