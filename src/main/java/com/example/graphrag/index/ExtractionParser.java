package com.example.graphrag.index;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Parses the GraphRAG tuple format produced by the extraction prompt:
 * {@code ("entity"<|>NAME<|>TYPE<|>DESCRIPTION)##("relationship"<|>SOURCE<|>TARGET<|>DESCRIPTION<|>STRENGTH)<|COMPLETE|>}.
 * Malformed records are skipped rather than failing the whole chunk.
 */
public final class ExtractionParser {

    public static final String TUPLE_DELIMITER = "<|>";
    public static final String RECORD_DELIMITER = "##";
    public static final String COMPLETION_DELIMITER = "<|COMPLETE|>";

    public record RawEntity(String name, String type, String description) {
    }

    public record RawRelationship(String source, String target, String description, double strength) {
    }

    public record Result(List<RawEntity> entities, List<RawRelationship> relationships) {
    }

    private ExtractionParser() {
    }

    public static Result parse(String output) {
        List<RawEntity> entities = new ArrayList<>();
        List<RawRelationship> relationships = new ArrayList<>();
        String body = output.replace(COMPLETION_DELIMITER, RECORD_DELIMITER);
        for (String record : body.split(Pattern.quote(RECORD_DELIMITER))) {
            int open = record.indexOf('(');
            int close = record.lastIndexOf(')');
            if (open < 0 || close <= open) {
                continue;
            }
            String[] fields = record.substring(open + 1, close).split(Pattern.quote(TUPLE_DELIMITER), -1);
            String kind = clean(fields[0]).toLowerCase(Locale.ROOT);
            if ("entity".equals(kind) && fields.length >= 4) {
                String name = normalizeName(fields[1]);
                if (!name.isEmpty()) {
                    entities.add(new RawEntity(name, clean(fields[2]).toUpperCase(Locale.ROOT), clean(fields[3])));
                }
            } else if ("relationship".equals(kind) && fields.length >= 4) {
                String source = normalizeName(fields[1]);
                String target = normalizeName(fields[2]);
                if (!source.isEmpty() && !target.isEmpty() && !source.equals(target)) {
                    double strength = fields.length >= 5 ? parseStrength(fields[4]) : 1.0;
                    relationships.add(new RawRelationship(source, target, clean(fields[3]), strength));
                }
            }
        }
        return new Result(entities, relationships);
    }

    public static String normalizeName(String name) {
        return clean(name).toUpperCase(Locale.ROOT);
    }

    private static String clean(String value) {
        String v = value.strip();
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            v = v.substring(1, v.length() - 1).strip();
        }
        return v;
    }

    private static double parseStrength(String value) {
        try {
            return Double.parseDouble(clean(value));
        } catch (NumberFormatException e) {
            return 1.0;
        }
    }
}
