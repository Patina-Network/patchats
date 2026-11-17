package org.patinanetwork.patchats.matchingalgo.csvdata;

import java.util.ArrayList;
import java.util.List;

/**
 * Minimal RFC 4180 CSV parser: comma-separated, fields optionally wrapped in double quotes, {@code ""} as an escaped
 * quote inside a quoted field, and line breaks allowed inside quoted fields. Enough for spreadsheet exports, so the
 * matching CLI doesn't need a CSV dependency.
 */
final class CsvReader {

    /** One parsed record and the 1-based line it starts on, for error messages. */
    record Row(int lineNumber, List<String> fields) {}

    private CsvReader() {}

    /** Parses every record in {@code content}. Blank lines are skipped. */
    static List<Row> parse(String content) {
        if (content.startsWith("﻿")) {
            content = content.substring(1);
        }
        List<Row> rows = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        int line = 1;
        int rowStartLine = 1;

        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < content.length() && content.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    if (c == '\n') {
                        line++;
                    }
                    field.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                fields.add(field.toString());
                field.setLength(0);
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < content.length() && content.charAt(i + 1) == '\n') {
                    i++;
                }
                fields.add(field.toString());
                field.setLength(0);
                addUnlessBlank(rows, rowStartLine, fields);
                fields = new ArrayList<>();
                line++;
                rowStartLine = line;
            } else {
                field.append(c);
            }
        }
        if (inQuotes) {
            throw new IllegalArgumentException("Unclosed quote in record starting on line " + rowStartLine);
        }
        fields.add(field.toString());
        addUnlessBlank(rows, rowStartLine, fields);
        return rows;
    }

    private static void addUnlessBlank(List<Row> rows, int lineNumber, List<String> fields) {
        boolean blank = fields.stream().allMatch(String::isBlank);
        if (!blank) {
            rows.add(new Row(lineNumber, fields));
        }
    }
}
