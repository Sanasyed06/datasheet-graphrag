package com.example.graphrag.index;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.example.graphrag.model.GraphIndex.Community;
import com.example.graphrag.model.GraphIndex.Entity;
import com.example.graphrag.model.GraphIndex.Relationship;

/**
 * Builds the community hierarchy: Louvain on the whole graph gives level 0, and any community larger than
 * {@code maxClusterSize} is clustered again into child communities on the next level.
 * Entities without relationships are not assigned to a community.
 */
public class CommunityDetector {

    private static final int MAX_LEVELS = 4;

    private final int maxClusterSize;

    public CommunityDetector(int maxClusterSize) {
        this.maxClusterSize = Math.max(2, maxClusterSize);
    }

    private record Pending(int level, String parentId, List<String> entityNames) {
    }

    public List<Community> detect(List<Entity> entities, List<Relationship> relationships) {
        Map<String, Entity> byName = GraphMerger.byName(entities);
        List<String> connected = entities.stream().filter(e -> e.degree() > 0).map(Entity::name).toList();

        List<Community> result = new ArrayList<>();
        Map<String, List<String>> childIds = new HashMap<>();
        List<Pending> queue = new ArrayList<>();
        for (List<String> group : split(connected, relationships)) {
            queue.add(new Pending(0, null, group));
        }

        // Breadth-first so ids are ordered by level.
        for (int q = 0; q < queue.size(); q++) {
            Pending p = queue.get(q);
            String id = String.valueOf(result.size());
            Set<String> members = Set.copyOf(p.entityNames());
            List<String> relIds = relationships.stream()
                    .filter(r -> members.contains(r.source()) && members.contains(r.target()))
                    .map(Relationship::id).toList();
            List<String> entityIds = p.entityNames().stream().map(n -> byName.get(n).id()).toList();
            List<String> children = new ArrayList<>();
            childIds.put(id, children);
            result.add(new Community(id, p.level(), p.parentId(), children, entityIds, relIds));
            if (p.parentId() != null) {
                childIds.get(p.parentId()).add(id);
            }

            if (p.entityNames().size() > maxClusterSize && p.level() + 1 < MAX_LEVELS) {
                List<List<String>> parts = split(p.entityNames(), relationships);
                if (parts.size() > 1) {
                    for (List<String> part : parts) {
                        queue.add(new Pending(p.level() + 1, id, part));
                    }
                }
            }
        }
        return result.stream()
                .map(c -> new Community(c.id(), c.level(), c.parentId(), List.copyOf(c.childIds()), c.entityIds(),
                        c.relationshipIds()))
                .toList();
    }

    /** Clusters the subgraph induced by {@code names}. */
    private static List<List<String>> split(List<String> names, List<Relationship> relationships) {
        Map<String, Integer> index = new LinkedHashMap<>();
        for (String name : names) {
            index.put(name, index.size());
        }
        List<Louvain.Edge> edges = new ArrayList<>();
        for (Relationship r : relationships) {
            Integer a = index.get(r.source());
            Integer b = index.get(r.target());
            if (a != null && b != null) {
                edges.add(new Louvain.Edge(a, b, Math.max(r.weight(), 1e-6)));
            }
        }
        int[] membership = Louvain.cluster(names.size(), edges);
        Map<Integer, List<String>> groups = new TreeMap<>();
        for (int i = 0; i < membership.length; i++) {
            groups.computeIfAbsent(membership[i], k -> new ArrayList<>()).add(names.get(i));
        }
        return new ArrayList<>(groups.values());
    }
}
