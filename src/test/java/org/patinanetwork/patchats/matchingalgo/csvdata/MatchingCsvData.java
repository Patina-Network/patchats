package org.patinanetwork.patchats.matchingalgo.csvdata;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.patinanetwork.patchats.api.match.db.models.Match;
import org.patinanetwork.patchats.api.match.db.models.Match.MatchStatus;
import org.patinanetwork.patchats.api.member.db.models.Member;

/**
 * Loads matching input from {@code members.csv} and {@code past-matches.csv} in a folder, as an alternative to
 * {@link org.patinanetwork.patchats.matchingalgo.mockdata.MatchingMockData}. Header names are matched
 * case-insensitively and columns may be in any order. {@code active} must be true or false when the column is present;
 * without it, every member is active. All problems in both files are collected and reported together in one
 * {@link CsvDataException}.
 *
 * <p>{@code preferences}, {@code industry} and {@code patinaRole} are accepted but not read: {@link Member} has no
 * fields for them yet, and the scorers use {@code industryPref}.
 */
public final class MatchingCsvData {

    public static final String MEMBERS_FILE = "members.csv";
    public static final String PAST_MATCHES_FILE = "past-matches.csv";

    static final List<String> MEMBER_COLUMNS = List.of(
            "uuid",
            "firstName",
            "lastName",
            "email",
            "linkedInUrl",
            "introduction",
            "referralSource",
            "active",
            "matchPref",
            "industryPref",
            "rolePref",
            "topics",
            "extraNotes",
            "preferences",
            "industry",
            "patinaRole");
    static final Set<String> REQUIRED_MEMBER_COLUMNS =
            Set.of("firstName", "lastName", "email", "matchPref", "industryPref");

    /** {@code cycleid} is accepted but not read: it holds the cycle's month (e.g. 2026-09), not a numeric cycle id. */
    static final List<String> PAST_MATCH_COLUMNS =
            List.of("memberAid", "memberBid", "cycleid", "match_score", "status", "created_at");

    static final Set<String> REQUIRED_PAST_MATCH_COLUMNS = Set.of("memberAid", "memberBid");

    /** The members to pair this cycle and every past match, for the history scorer. */
    public record Dataset(List<Member> members, List<Match> pastMatches) {

        /** The members to include in this cycle's matching. */
        public List<Member> activeMembers() {
            return members.stream().filter(Member::isActive).toList();
        }
    }

    /** Thrown when a file is missing or has invalid rows; the message lists every problem found. */
    public static class CsvDataException extends RuntimeException {
        CsvDataException(String message) {
            super(message);
        }
    }

    private MatchingCsvData() {}

    /** Reads {@value #MEMBERS_FILE} and {@value #PAST_MATCHES_FILE} from {@code dir}. */
    public static Dataset load(Path dir) {
        List<String> errors = new ArrayList<>();
        String members = readFile(dir.resolve(MEMBERS_FILE), errors);
        String pastMatches = readFile(dir.resolve(PAST_MATCHES_FILE), errors);
        if (!errors.isEmpty()) {
            throw new CsvDataException(String.join("\n", errors));
        }
        return parse(members, pastMatches);
    }

    /** Parses file contents directly, so tests don't need to touch the filesystem. */
    static Dataset parse(String membersCsv, String pastMatchesCsv) {
        List<String> errors = new ArrayList<>();
        List<Member> members = parseMembers(membersCsv, errors);
        List<Match> pastMatches = parsePastMatches(pastMatchesCsv, errors);
        if (!errors.isEmpty()) {
            throw new CsvDataException(String.join("\n", errors));
        }
        return new Dataset(members, pastMatches);
    }

    private static List<Member> parseMembers(String csv, List<String> errors) {
        List<Member> members = new ArrayList<>();
        Table table = Table.parse(MEMBERS_FILE, csv, MEMBER_COLUMNS, REQUIRED_MEMBER_COLUMNS, errors);
        if (table == null) {
            return members;
        }
        Set<UUID> ids = new HashSet<>();
        Set<String> emails = new HashSet<>();
        for (CsvReader.Row row : table.rows()) {
            String where = MEMBERS_FILE + " line " + row.lineNumber();
            if (!table.checkRequired(row, where, errors)) {
                continue;
            }
            String uuid = table.get(row, "uuid");
            UUID id;
            if (uuid.isEmpty()) {
                id = UUID.randomUUID();
            } else {
                try {
                    id = UUID.fromString(uuid);
                } catch (IllegalArgumentException e) {
                    errors.add(where + ": uuid is not a valid UUID: " + uuid);
                    continue;
                }
            }
            if (!ids.add(id)) {
                errors.add(where + ": duplicate uuid " + id);
                continue;
            }
            Boolean active = parseActive(table, row, where, errors);
            if (active == null) {
                continue;
            }
            String email = table.get(row, "email");
            if (!emails.add(email.toLowerCase(Locale.ROOT))) {
                errors.add(where + ": duplicate email " + email);
                continue;
            }
            members.add(Member.builder()
                    .id(id)
                    .firstName(table.get(row, "firstName"))
                    .lastName(table.get(row, "lastName"))
                    .email(email)
                    .linkedInUrl(table.getOrNull(row, "linkedInUrl"))
                    .introduction(table.getOrNull(row, "introduction"))
                    .referralSource(table.getOrNull(row, "referralSource"))
                    .active(active)
                    .matchPref(table.get(row, "matchPref"))
                    .industryPref(table.get(row, "industryPref"))
                    .rolePref(table.getOrNull(row, "rolePref"))
                    .topics(table.getOrNull(row, "topics"))
                    .extraNotes(table.getOrNull(row, "extraNotes"))
                    .build());
        }
        return members;
    }

    private static List<Match> parsePastMatches(String csv, List<String> errors) {
        List<Match> matches = new ArrayList<>();
        Table table = Table.parse(PAST_MATCHES_FILE, csv, PAST_MATCH_COLUMNS, REQUIRED_PAST_MATCH_COLUMNS, errors);
        if (table == null) {
            return matches;
        }
        for (CsvReader.Row row : table.rows()) {
            String where = PAST_MATCHES_FILE + " line " + row.lineNumber();
            if (!table.checkRequired(row, where, errors)) {
                continue;
            }
            int errorsBefore = errors.size();
            UUID memberA = parseUuid(table.get(row, "memberAid"), "memberAid", where, errors);
            UUID memberB = parseUuid(table.get(row, "memberBid"), "memberBid", where, errors);
            Double score = parseScore(table.get(row, "match_score"), where, errors);
            MatchStatus status = parseStatus(table.get(row, "status"), where, errors);
            Instant createdAt = parseCreatedAt(table.get(row, "created_at"), where, errors);
            if (memberA != null && memberA.equals(memberB)) {
                errors.add(where + ": memberAid and memberBid are the same member");
            }
            if (errors.size() > errorsBefore) {
                continue;
            }
            matches.add(Match.builder()
                    .memberAId(memberA)
                    .memberBId(memberB)
                    .matchScore(score)
                    .status(status)
                    .createdAt(createdAt)
                    .build());
        }
        return matches;
    }

    /** True when the column is absent; otherwise the cell must be true or false. Returns null after an error. */
    private static Boolean parseActive(Table table, CsvReader.Row row, String where, List<String> errors) {
        if (!table.columnIndex().containsKey("active")) {
            return true;
        }
        String value = table.get(row, "active");
        if (value.equalsIgnoreCase("true")) {
            return true;
        }
        if (value.equalsIgnoreCase("false")) {
            return false;
        }
        errors.add(where + ": active must be true or false: \"" + value + "\"");
        return null;
    }

    private static UUID parseUuid(String value, String column, String where, List<String> errors) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            errors.add(where + ": " + column + " is not a valid UUID: " + value);
            return null;
        }
    }

    private static Double parseScore(String value, String where, List<String> errors) {
        if (value.isEmpty()) {
            return null;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            errors.add(where + ": match_score is not a number: " + value);
            return null;
        }
    }

    private static MatchStatus parseStatus(String value, String where, List<String> errors) {
        if (value.isEmpty()) {
            return null;
        }
        try {
            return MatchStatus.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            errors.add(where + ": status must be one of " + List.of(MatchStatus.values()) + ": " + value);
            return null;
        }
    }

    /** Accepts an ISO instant ({@code 2026-09-01T14:00:00Z}), an offset date-time, or a plain date (midnight UTC). */
    private static Instant parseCreatedAt(String value, String where, List<String> errors) {
        if (value.isEmpty()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException ignored) {
            // Fall through to a plain date.
        }
        try {
            return LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException e) {
            errors.add(where + ": created_at is not an ISO date or date-time: " + value);
            return null;
        }
    }

    private static String readFile(Path path, List<String> errors) {
        if (!Files.isRegularFile(path)) {
            errors.add("Missing file: " + path);
            return null;
        }
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            errors.add("Could not read " + path + ": " + e.getMessage());
            return null;
        }
    }

    /** A parsed file with its header resolved to column indexes. */
    private record Table(Map<String, Integer> columnIndex, Set<String> required, List<CsvReader.Row> rows) {

        /** Returns null, after recording why, when the file can't be parsed or its header is unusable. */
        static Table parse(
                String fileName, String csv, List<String> knownColumns, Set<String> required, List<String> errors) {
            List<CsvReader.Row> rows;
            try {
                rows = CsvReader.parse(csv);
            } catch (IllegalArgumentException e) {
                errors.add(fileName + ": " + e.getMessage());
                return null;
            }
            if (rows.isEmpty()) {
                errors.add(fileName + ": file is empty; it needs at least a header row");
                return null;
            }

            Map<String, String> canonicalByLower = new HashMap<>();
            for (String column : knownColumns) {
                canonicalByLower.put(column.toLowerCase(Locale.ROOT), column);
            }
            Map<String, Integer> columnIndex = new HashMap<>();
            List<String> header = rows.getFirst().fields();
            int errorsBefore = errors.size();
            for (int i = 0; i < header.size(); i++) {
                String canonical = canonicalByLower.get(header.get(i).trim().toLowerCase(Locale.ROOT));
                if (canonical == null) {
                    errors.add(fileName + ": unknown column \"" + header.get(i).trim() + "\". Expected: "
                            + String.join(", ", knownColumns));
                } else if (columnIndex.putIfAbsent(canonical, i) != null) {
                    errors.add(fileName + ": column " + canonical + " appears more than once");
                }
            }
            for (String column : knownColumns) {
                if (required.contains(column) && !columnIndex.containsKey(column)) {
                    errors.add(fileName + ": missing required column " + column);
                }
            }
            if (errors.size() > errorsBefore) {
                return null;
            }
            return new Table(columnIndex, required, rows.subList(1, rows.size()));
        }

        /** The trimmed value of {@code column} in {@code row}, or "" if the column or cell is absent. */
        String get(CsvReader.Row row, String column) {
            Integer index = columnIndex.get(column);
            if (index == null || index >= row.fields().size()) {
                return "";
            }
            return row.fields().get(index).trim();
        }

        String getOrNull(CsvReader.Row row, String column) {
            String value = get(row, column);
            return value.isEmpty() ? null : value;
        }

        /** Records an error for each blank required field and returns whether the row has them all. */
        boolean checkRequired(CsvReader.Row row, String where, List<String> errors) {
            List<String> missing = columnIndex.keySet().stream()
                    .filter(column ->
                            required.contains(column) && get(row, column).isEmpty())
                    .sorted()
                    .toList();
            if (!missing.isEmpty()) {
                errors.add(where + ": missing required " + String.join(", ", missing));
            }
            return missing.isEmpty();
        }
    }
}
