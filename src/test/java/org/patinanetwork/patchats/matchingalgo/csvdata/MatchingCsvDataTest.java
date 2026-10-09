package org.patinanetwork.patchats.matchingalgo.csvdata;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.patinanetwork.patchats.api.match.db.models.Match;
import org.patinanetwork.patchats.api.match.db.models.Match.MatchStatus;
import org.patinanetwork.patchats.api.member.db.models.Member;
import org.patinanetwork.patchats.matchingalgo.csvdata.MatchingCsvData.CsvDataException;
import org.patinanetwork.patchats.matchingalgo.csvdata.MatchingCsvData.Dataset;

class MatchingCsvDataTest {

    private static final String ID_A = "10000000-0000-4000-8000-000000000001";
    private static final String ID_B = "10000000-0000-4000-8000-000000000002";

    private static final String MEMBERS_HEADER =
            "uuid,firstName,lastName,email,linkedInUrl,introduction,referralSource,matchPref,industryPref,"
                    + "rolePref,topics,extraNotes,preferences,industry,patinaRole\n";
    private static final String PAST_MATCHES_HEADER = "memberAid,memberBid,match_score,status,created_at\n";
    private static final String PAST_MATCHES_HEADER_WITH_CYCLE =
            "memberAid,memberBid,cycleid,match_score,status,created_at\n";

    private static final String MEMBERS = MEMBERS_HEADER
            + ID_A + ",Avery,Chen,avery@example.com,https://linkedin.com/in/avery,"
            + "\"Designer who likes \"\"fintech\"\", tea\",Friend,Peer,Finance,Designer,\"Design, Money\",,,,\n"
            + ID_B + ",Jordan,Williams,jordan@example.com,https://linkedin.com/in/jordan,"
            + "Backend engineer,,Mentor,Technology,,,,,,\n";

    @Test
    void parsesMembersAndPastMatches() {
        Dataset data = MatchingCsvData.parse(
                MEMBERS, PAST_MATCHES_HEADER + ID_A + "," + ID_B + ",30,completed,2026-09-01T14:00:00Z\n");

        assertEquals(2, data.members().size());
        Member avery = data.members().getFirst();
        assertEquals(UUID.fromString(ID_A), avery.getId());
        assertEquals("Designer who likes \"fintech\", tea", avery.getIntroduction());
        assertEquals("Design, Money", avery.getTopics());
        assertEquals("Finance", avery.getIndustryPref());
        assertTrue(avery.isActive());
        assertNull(data.members().get(1).getReferralSource());

        Match match = data.pastMatches().getFirst();
        assertEquals(UUID.fromString(ID_A), match.getMemberAId());
        assertEquals(UUID.fromString(ID_B), match.getMemberBId());
        assertEquals(30.0, match.getMatchScore());
        assertEquals(MatchStatus.COMPLETED, match.getStatus());
        assertEquals(Instant.parse("2026-09-01T14:00:00Z"), match.getCreatedAt());
    }

    @Test
    void optionalColumnsCanBeLeftOutAndReordered() {
        Dataset data = MatchingCsvData.parse(
                "EMAIL,firstname,lastName,linkedinurl,introduction,matchPref,industryPref\n"
                        + "sam@example.com,Sam,Lee,https://linkedin.com/in/sam,Hi,Peer,Design\n",
                "memberBid,memberAid\n" + ID_B + "," + ID_A + "\n");

        Member sam = data.members().getFirst();
        assertEquals("sam@example.com", sam.getEmail());
        assertNotNull(sam.getId());
        Match match = data.pastMatches().getFirst();
        assertEquals(UUID.fromString(ID_A), match.getMemberAId());
        assertNull(match.getStatus());
        assertNull(match.getCreatedAt());
    }

    @Test
    void reportsEveryMissingRequiredFieldWithLineNumbers() {
        CsvDataException e = assertThrows(
                CsvDataException.class,
                () -> MatchingCsvData.parse(
                        MEMBERS_HEADER + ",Avery,,avery@example.com,,Hi,,Peer,,,,,,,\n",
                        PAST_MATCHES_HEADER + ID_A + ",,,,\n"));

        assertTrue(
                e.getMessage().contains("members.csv line 2: missing required industryPref, lastName"), e.getMessage());
        assertTrue(e.getMessage().contains("past-matches.csv line 2: missing required memberBid"), e.getMessage());
    }

    @Test
    void rejectsMissingRequiredColumnsAndUnknownColumns() {
        CsvDataException e = assertThrows(
                CsvDataException.class,
                () -> MatchingCsvData.parse(
                        "firstName,lastName,introduction,matchPref,industryPref,favoriteColor\n", "memberAid\n"));

        assertTrue(e.getMessage().contains("members.csv: missing required column email"), e.getMessage());
        assertTrue(e.getMessage().contains("members.csv: unknown column \"favoriteColor\""), e.getMessage());
        assertTrue(e.getMessage().contains("past-matches.csv: missing required column memberBid"), e.getMessage());
    }

    @Test
    void rejectsInvalidValues() {
        CsvDataException e = assertThrows(
                CsvDataException.class,
                () -> MatchingCsvData.parse(
                        MEMBERS + "not-a-uuid,Sam,Lee,AVERY@example.com,https://x,Hi,,Peer,Design,,,,,,\n",
                        PAST_MATCHES_HEADER + ID_A + "," + ID_A + ",abc,MAYBE,yesterday\n"));

        String message = e.getMessage();
        assertTrue(message.contains("members.csv line 4: uuid is not a valid UUID"), message);
        assertTrue(message.contains("memberAid and memberBid are the same member"), message);
        assertTrue(message.contains("match_score is not a number: abc"), message);
        assertTrue(message.contains("status must be one of"), message);
        assertTrue(message.contains("created_at is not an ISO date or date-time: yesterday"), message);
    }

    @Test
    void rejectsDuplicateEmails() {
        CsvDataException e = assertThrows(
                CsvDataException.class,
                () -> MatchingCsvData.parse(
                        MEMBERS + ",Sam,Lee,AVERY@example.com,https://x,Hi,,Peer,Design,,,,,,\n", PAST_MATCHES_HEADER));

        assertTrue(e.getMessage().contains("duplicate email AVERY@example.com"), e.getMessage());
    }

    @Test
    void linkedInUrlAndIntroductionAreOptional() {
        Dataset data = MatchingCsvData.parse(
                MEMBERS_HEADER + ",Sam,Lee,sam@example.com,,,,Peer,Design,,,,,,\n", PAST_MATCHES_HEADER);

        Member sam = data.members().getFirst();
        assertNull(sam.getLinkedInUrl());
        assertNull(sam.getIntroduction());
    }

    @Test
    void readsActiveColumn() {
        Dataset data = MatchingCsvData.parse(
                "firstName,lastName,email,active,matchPref,industryPref\n"
                        + "Sam,Lee,sam@example.com,TRUE,Peer,Design\n"
                        + "Kim,Park,kim@example.com,false,Peer,Design\n",
                PAST_MATCHES_HEADER);

        assertTrue(data.members().get(0).isActive());
        assertFalse(data.members().get(1).isActive());
        assertEquals(List.of(data.members().get(0)), data.activeMembers());
    }

    @Test
    void rejectsBlankOrInvalidActive() {
        CsvDataException e = assertThrows(
                CsvDataException.class,
                () -> MatchingCsvData.parse(
                        "firstName,lastName,email,active,matchPref,industryPref\n"
                                + "Sam,Lee,sam@example.com,,Peer,Design\n"
                                + "Kim,Park,kim@example.com,yes,Peer,Design\n",
                        PAST_MATCHES_HEADER));

        assertTrue(e.getMessage().contains("line 2: active must be true or false: \"\""), e.getMessage());
        assertTrue(e.getMessage().contains("line 3: active must be true or false: \"yes\""), e.getMessage());
    }

    @Test
    void acceptsMonthInCycleIdColumn() {
        Dataset data = MatchingCsvData.parse(
                MEMBERS, PAST_MATCHES_HEADER_WITH_CYCLE + ID_A + "," + ID_B + ",2025-03,,COMPLETED,\n");

        assertEquals(MatchStatus.COMPLETED, data.pastMatches().getFirst().getStatus());
    }

    @Test
    void acceptsPlainDatesForCreatedAt() {
        Dataset data = MatchingCsvData.parse(MEMBERS, PAST_MATCHES_HEADER + ID_A + "," + ID_B + ",,,2026-09-01\n");

        assertEquals(
                Instant.parse("2026-09-01T00:00:00Z"),
                data.pastMatches().getFirst().getCreatedAt());
    }

    @Test
    void loadReportsMissingFiles(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve(MatchingCsvData.MEMBERS_FILE), MEMBERS);

        CsvDataException e = assertThrows(CsvDataException.class, () -> MatchingCsvData.load(dir));

        assertTrue(e.getMessage().contains("Missing file: " + dir.resolve("past-matches.csv")), e.getMessage());
    }

    @Test
    void loadReadsBothFiles(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve(MatchingCsvData.MEMBERS_FILE), MEMBERS);
        Files.writeString(dir.resolve(MatchingCsvData.PAST_MATCHES_FILE), PAST_MATCHES_HEADER);

        Dataset data = MatchingCsvData.load(dir);

        assertEquals(2, data.members().size());
        assertTrue(data.pastMatches().isEmpty());
    }
}
