package com.example.graphrag.index;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Louvain modularity clustering for small undirected weighted graphs.
 * Deterministic: nodes are visited in index order and ties go to the lowest community id.
 * (Microsoft GraphRAG uses Leiden, a refinement of Louvain; for a single datasheet the results are equivalent.)
 */
public final class Louvain {

    public record Edge(int a, int b, double weight) {
    }

    private Louvain() {
    }

    /** @return community index (0..k-1) for each of the {@code n} nodes */
    public static int[] cluster(int n, List<Edge> edges) {
        List<Map<Integer, Double>> adj = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            adj.add(new TreeMap<>());
        }
        for (Edge e : edges) {
            if (e.weight() <= 0) {
                continue;
            }
            adj.get(e.a()).merge(e.b(), e.weight(), Double::sum);
            if (e.a() != e.b()) {
                adj.get(e.b()).merge(e.a(), e.weight(), Double::sum);
            }
        }

        int[] membership = new int[n];
        for (int i = 0; i < n; i++) {
            membership[i] = i;
        }

        while (true) {
            int size = adj.size();
            int[] community = moveNodes(adj);
            int[] renumbered = renumber(community);
            int count = 0;
            for (int c : renumbered) {
                count = Math.max(count, c + 1);
            }
            for (int i = 0; i < n; i++) {
                membership[i] = renumbered[membership[i]];
            }
            if (count == size) {
                return membership;
            }
            adj = aggregate(adj, renumbered, count);
        }
    }

    private static int[] moveNodes(List<Map<Integer, Double>> adj) {
        int n = adj.size();
        double[] k = new double[n];
        double m2 = 0;
        for (int i = 0; i < n; i++) {
            for (double w : adj.get(i).values()) {
                k[i] += w;
            }
            m2 += k[i];
        }
        int[] community = new int[n];
        double[] tot = new double[n];
        for (int i = 0; i < n; i++) {
            community[i] = i;
            tot[i] = k[i];
        }
        if (m2 == 0) {
            return community;
        }

        boolean moved = true;
        int passes = 0;
        while (moved && passes++ < 100) {
            moved = false;
            for (int i = 0; i < n; i++) {
                int current = community[i];
                tot[current] -= k[i];

                Map<Integer, Double> weightTo = new TreeMap<>();
                weightTo.put(current, 0.0);
                for (var neighbor : adj.get(i).entrySet()) {
                    if (neighbor.getKey() != i) {
                        weightTo.merge(community[neighbor.getKey()], neighbor.getValue(), Double::sum);
                    }
                }

                int best = current;
                double bestGain = weightTo.get(current) - tot[current] * k[i] / m2;
                for (var candidate : weightTo.entrySet()) {
                    double gain = candidate.getValue() - tot[candidate.getKey()] * k[i] / m2;
                    if (gain > bestGain + 1e-12) {
                        best = candidate.getKey();
                        bestGain = gain;
                    }
                }
                tot[best] += k[i];
                if (best != current) {
                    community[i] = best;
                    moved = true;
                }
            }
        }
        return community;
    }

    private static int[] renumber(int[] community) {
        Map<Integer, Integer> ids = new HashMap<>();
        int[] result = new int[community.length];
        for (int i = 0; i < community.length; i++) {
            result[i] = ids.computeIfAbsent(community[i], c -> ids.size());
        }
        return result;
    }

    private static List<Map<Integer, Double>> aggregate(List<Map<Integer, Double>> adj, int[] community, int count) {
        List<Map<Integer, Double>> next = new ArrayList<>(count);
        for (int c = 0; c < count; c++) {
            next.add(new TreeMap<>());
        }
        for (int i = 0; i < adj.size(); i++) {
            for (var e : adj.get(i).entrySet()) {
                next.get(community[i]).merge(community[e.getKey()], e.getValue(), Double::sum);
            }
        }
        return next;
    }
}
