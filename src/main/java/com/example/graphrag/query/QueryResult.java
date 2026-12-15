package com.example.graphrag.query;

/**
 * @param context the data tables that were given to the LLM, returned so answers can be audited
 */
public record QueryResult(SearchMode mode, String question, String answer, String context) {
}
