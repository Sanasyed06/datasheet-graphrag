package com.example.graphrag.store;

import java.util.HashMap;
import java.util.Map;

import com.example.graphrag.model.GraphIndex;
import com.example.graphrag.model.GraphIndex.Community;

/** Writes the knowledge graph as GraphML so it can be opened in Gephi, yEd or imported into Neo4j. */
public final class GraphMlExporter {

    private GraphMlExporter() {
    }

    public static String toGraphMl(GraphIndex index) {
        // Deepest community per entity, for colouring in graph tools.
        Map<String, Community> communityOf = new HashMap<>();
        for (Community c : index.communities()) {
            for (String entityId : c.entityIds()) {
                Community existing = communityOf.get(entityId);
                if (existing == null || c.level() > existing.level()) {
                    communityOf.put(entityId, c);
                }
            }
        }
        Map<String, String> idByName = new HashMap<>();
        index.entities().forEach(e -> idByName.put(e.name(), e.id()));

        StringBuilder sb = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?>
                <graphml xmlns="http://graphml.graphdrawing.org/xmlns">
                  <key id="name" for="node" attr.name="name" attr.type="string"/>
                  <key id="type" for="node" attr.name="type" attr.type="string"/>
                  <key id="description" for="node" attr.name="description" attr.type="string"/>
                  <key id="community" for="node" attr.name="community" attr.type="string"/>
                  <key id="degree" for="node" attr.name="degree" attr.type="int"/>
                  <key id="label" for="edge" attr.name="description" attr.type="string"/>
                  <key id="weight" for="edge" attr.name="weight" attr.type="double"/>
                  <graph id="G" edgedefault="undirected">
                """);
        for (var e : index.entities()) {
            Community c = communityOf.get(e.id());
            sb.append("    <node id=\"n").append(e.id()).append("\">")
                    .append(data("name", e.name())).append(data("type", e.type()))
                    .append(data("description", e.description()))
                    .append(data("community", c == null ? "" : c.id()))
                    .append(data("degree", String.valueOf(e.degree())))
                    .append("</node>\n");
        }
        for (var r : index.relationships()) {
            sb.append("    <edge id=\"e").append(r.id()).append("\" source=\"n").append(idByName.get(r.source()))
                    .append("\" target=\"n").append(idByName.get(r.target())).append("\">")
                    .append(data("label", r.description())).append(data("weight", String.valueOf(r.weight())))
                    .append("</edge>\n");
        }
        return sb.append("  </graph>\n</graphml>\n").toString();
    }

    private static String data(String key, String value) {
        return "<data key=\"" + key + "\">" + escape(value) + "</data>";
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
