package com.example.graphrag.query;

import java.util.Locale;

public enum SearchMode {
    /** Entity-centric: best for specific questions (a part number, a rating, compatibility). */
    LOCAL,
    /** Map-reduce over community reports: best for broad questions ("summarize the product families"). */
    GLOBAL,
    /** Plain vector RAG over text chunks, useful as a baseline to compare against GraphRAG. */
    BASIC;

    public static SearchMode parse(String value) {
        return value == null || value.isBlank() ? LOCAL : valueOf(value.strip().toUpperCase(Locale.ROOT));
    }
}
