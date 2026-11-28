package com.konvar.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;

public class PickPromptTest {

    /** Structured outputs need every object closed and every property required. */
    private static void assertStrict(JSONObject schema) throws Exception {
        if ("object".equals(schema.optString("type"))) {
            assertFalse(schema.getBoolean("additionalProperties"));
            JSONObject props = schema.getJSONObject("properties");
            JSONArray required = schema.getJSONArray("required");
            assertEquals(props.length(), required.length());
            for (Iterator<String> it = props.keys(); it.hasNext(); ) assertStrict(props.getJSONObject(it.next()));
        } else if ("array".equals(schema.optString("type"))) {
            assertStrict(schema.getJSONObject("items"));
        }
    }

    @Test
    public void schemaIsStrict() throws Exception {
        JSONObject s = PickPrompt.schema();
        assertStrict(s);
        JSONObject pick = s.getJSONObject("properties").getJSONObject("picks").getJSONObject("items");
        assertEquals("[\"movie\",\"show\"]", pick.getJSONObject("properties").getJSONObject("type").getJSONArray("enum").toString());
    }

    @Test
    public void candidateLineHasWhatClaudeNeedsForUnknownTitles() throws Exception {
        String overview = "A long overview. " + String.join("", Collections.nCopies(30, "More words here. "));
        JSONObject show = new JSONObject().put("title", "New Show").put("year", 2026).put("network", "HBO")
                .put("country", "us").put("language", "en").put("genres", new JSONArray().put("drama").put("mystery"))
                .put("status", "returning series").put("aired_episodes", 8).put("rating", 8.04).put("votes", 12345)
                .put("overview", overview);
        String line = PickPrompt.candidateLine("t3", show, false);
        assertTrue(line, line.startsWith("t3 · New Show (2026) · show · HBO · us/en · drama, mystery · returning series, 8 eps · Trakt 8.0 (12k votes) · A long overview."));
        assertTrue(line, line.endsWith("…"));
        assertTrue(line, line.length() < 400);
    }

    @Test
    public void candidateLineSkipsMissingFields() throws Exception {
        JSONObject movie = new JSONObject().put("title", "Old Movie").put("network", JSONObject.NULL).put("overview", JSONObject.NULL);
        assertEquals("p1 · Old Movie · movie", PickPrompt.candidateLine("p1", movie, true));
    }

    @Test
    public void userMessageHasNotesHistoryAndBothLists() {
        String m = PickPrompt.user("2026-11-12", "We like mysteries.", "## Loved shows\n- A (2020)",
                Arrays.asList("p1 · X", "p2 · Y"), Collections.singletonList("t1 · Z"));
        assertTrue(m.startsWith("Today is 2026-11-12."));
        assertTrue(m.contains("# Household notes\nWe like mysteries."));
        assertTrue(m.contains("# Viewing history\n## Loved shows"));
        assertTrue(m.contains("# Candidates for picks\np1 · X\np2 · Y\n"));
        assertTrue(m.contains("# Trending candidates\nt1 · Z\n"));
    }

    @Test
    public void userMessageWithoutNotesOrCandidates() {
        String m = PickPrompt.user("2026-11-12", "  ", "history", Collections.emptyList(), Collections.emptyList());
        assertFalse(m.contains("Household notes"));
        assertTrue(m.contains("(none today: suggest titles of your own)"));
        assertTrue(m.contains("(none today: return an empty trending list)"));
    }
}
