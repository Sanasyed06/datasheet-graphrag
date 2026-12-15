package com.example.graphrag.index;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class LouvainTest {

    @Test
    void separatesTwoCliquesJoinedByOneWeakEdge() {
        List<Louvain.Edge> edges = new ArrayList<>();
        for (int base : new int[] {0, 4}) {
            for (int i = 0; i < 4; i++) {
                for (int j = i + 1; j < 4; j++) {
                    edges.add(new Louvain.Edge(base + i, base + j, 1));
                }
            }
        }
        edges.add(new Louvain.Edge(3, 4, 0.1));

        int[] membership = Louvain.cluster(8, edges);

        assertThat(membership[0]).isEqualTo(membership[1]).isEqualTo(membership[2]).isEqualTo(membership[3]);
        assertThat(membership[4]).isEqualTo(membership[5]).isEqualTo(membership[6]).isEqualTo(membership[7]);
        assertThat(membership[0]).isNotEqualTo(membership[4]);
    }

    @Test
    void graphWithoutEdgesKeepsEveryNodeAlone() {
        assertThat(Louvain.cluster(3, List.of())).containsExactly(0, 1, 2);
    }
}
