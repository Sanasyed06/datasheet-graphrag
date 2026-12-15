package com.example.graphrag.index;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ExtractionParserTest {

    @Test
    void parsesEntitiesAndRelationshipsAndToleratesNoise() {
        String output = """
                ("entity"<|>4098-9714<|>product<|>Photoelectric sensor (white), 0.2% to 3.7% sensitivity)
                ##
                ("entity"<|>"4098-9792"<|>ACCESSORY<|>Standard sensor base)
                ##
                ("relationship"<|>4098-9714<|>4098-9792<|>Sensor mounts in the base<|>9)
                ##
                ("relationship"<|>4098-9714<|>4098-9714<|>self loop is ignored<|>3)
                ##
                garbage line
                ##
                ("relationship"<|>4098-9714<|>UL 268<|>Listed to UL 268<|>not-a-number)
                <|COMPLETE|>""";

        var result = ExtractionParser.parse(output);

        assertThat(result.entities()).extracting(ExtractionParser.RawEntity::name)
                .containsExactly("4098-9714", "4098-9792");
        assertThat(result.entities().getFirst().type()).isEqualTo("PRODUCT");
        assertThat(result.entities().getFirst().description()).contains("(white)");
        assertThat(result.relationships()).hasSize(2);
        assertThat(result.relationships().getFirst().strength()).isEqualTo(9.0);
        assertThat(result.relationships().get(1).target()).isEqualTo("UL 268");
        assertThat(result.relationships().get(1).strength()).isEqualTo(1.0);
    }
}
