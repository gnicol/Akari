package com.konvar.tvhome;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class WatchlistResultTest {
    @Test public void showAndMovieBodiesUseCorrectCollections() throws Exception {
        JSONObject show = WatchlistResult.body("tt37196475", false);
        assertFalse(show.has("movies"));
        assertEquals("tt37196475", show.getJSONArray("shows").getJSONObject(0).getJSONObject("ids").getString("imdb"));
        assertTrue(WatchlistResult.body("tt0133093", true).has("movies"));
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsInvalidTitleIds() throws Exception {
        WatchlistResult.body("not-an-imdb-id", false);
    }
    @Test public void successfulAdditionAndIdempotentRetryAreAccepted() {
        assertTrue(WatchlistResult.accepted(201, "{\"added\":{\"shows\":1}}", true, false));
        assertTrue(WatchlistResult.accepted(201, "{\"added\":{\"shows\":0},\"existing\":{\"shows\":1}}", true, false));
    }
    @Test public void notFoundAndEmptySuccessAreNotSaved() {
        assertFalse(WatchlistResult.accepted(201, "{\"added\":{\"shows\":0},\"not_found\":{\"shows\":[{\"ids\":{\"imdb\":\"tt37196475\"}}]}}", true, false));
        assertFalse(WatchlistResult.accepted(201, "{}", true, false));
        assertFalse(WatchlistResult.accepted(201, "{\"added\":{\"movies\":1}}", true, false));
    }
    @Test public void deletionIsIdempotentButNeedsAValidResponse() {
        assertTrue(WatchlistResult.accepted(200, "{\"deleted\":{\"shows\":1}}", false, false));
        assertTrue(WatchlistResult.accepted(200, "{\"deleted\":{\"shows\":0}}", false, false));
        assertFalse(WatchlistResult.accepted(200, "{}", false, false));
    }
    @Test public void networkAuthAndQuotaFailuresAreNotSuccess() {
        for (int code : new int[]{401,403,420,429,500})
            assertFalse(WatchlistResult.accepted(code, "{\"added\":{\"shows\":1}}", true, false));
        assertFalse(WatchlistResult.accepted(201, "not JSON", true, false));
    }
}
