package com.konvar.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.time.Instant;
import java.util.List;

public class TasteTest {

    private static final long NOW = Instant.parse("2026-11-12T12:00:00Z").toEpochMilli();
    private static final long DAY = 24 * 3600 * 1000L;

    private static JSONObject media(String imdb, String title, int year) throws Exception {
        return new JSONObject().put("title", title).put("year", year).put("ids", new JSONObject().put("imdb", imdb));
    }

    private static JSONObject watchedShow(String imdb, String title, int plays, int aired, long daysAgo) throws Exception {
        return new JSONObject().put("plays", plays)
                .put("last_watched_at", Instant.ofEpochMilli(NOW - daysAgo * DAY).toString())
                .put("show", media(imdb, title, 2020).put("aired_episodes", aired));
    }

    private static Taste.Profile sample() throws Exception {
        JSONArray shows = new JSONArray()
                .put(watchedShow("tt1", "Finished Show", 19, 19, 200))
                .put(watchedShow("tt2", "Rewatched Show", 40, 20, 300))
                .put(watchedShow("tt3", "Current Show", 5, 30, 3))
                .put(watchedShow("tt4", "Gave Up Show", 2, 40, 400))
                .put(watchedShow("tt5", "Mostly Show", 25, 40, 500))
                .put(watchedShow("tt6", "Halfway Show", 8, 30, 500));
        JSONArray movies = new JSONArray()
                .put(new JSONObject().put("plays", 1).put("last_watched_at", "2026-10-01T20:00:00.000Z").put("movie", media("tt20", "Plain Movie", 2024)))
                .put(new JSONObject().put("plays", 3).put("last_watched_at", "2026-09-01T20:00:00.000Z").put("movie", media("tt21", "Comfort Movie", 1999)));
        JSONArray showRatings = new JSONArray()
                .put(new JSONObject().put("rating", 9).put("show", media("tt7", "Rated Only Show", 2018)))
                .put(new JSONObject().put("rating", 4).put("show", media("tt5", "Mostly Show", 2020)));
        JSONArray movieRatings = new JSONArray()
                .put(new JSONObject().put("rating", 3).put("movie", media("tt22", "Bad Movie", 2021)));
        JSONArray dropped = new JSONArray().put(new JSONObject().put("show", media("tt8", "Dropped Show", 2019)));
        return Taste.build(shows, movies, showRatings, movieRatings, dropped, NOW);
    }

    private static boolean has(List<String> lines, String name) {
        if (lines == null) return false;
        for (String l : lines) if (l.startsWith(name + " (")) return true;
        return false;
    }

    @Test
    public void groupsShowsByHowMuchWasWatched() throws Exception {
        Taste.Profile p = sample();
        assertTrue(has(p.sections.get(Taste.LOVED), "Finished Show"));
        assertTrue(has(p.sections.get(Taste.LOVED), "Rewatched Show"));
        assertTrue(has(p.sections.get(Taste.LOVED), "Rated Only Show"));
        assertTrue(has(p.sections.get(Taste.WATCHING), "Current Show"));
        assertTrue(has(p.sections.get(Taste.DISLIKED), "Gave Up Show"));
        assertTrue(has(p.sections.get(Taste.DISLIKED), "Dropped Show"));
        // A low rating outweighs having watched most of it.
        assertTrue(has(p.sections.get(Taste.DISLIKED), "Mostly Show"));
        assertTrue(has(p.sections.get(Taste.PARTLY), "Halfway Show"));
    }

    @Test
    public void groupsMoviesByRatingAndRewatches() throws Exception {
        Taste.Profile p = sample();
        assertTrue(has(p.sections.get(Taste.LOVED_MOVIES), "Comfort Movie"));
        assertTrue(has(p.sections.get(Taste.RECENT_MOVIES), "Plain Movie"));
        assertTrue(has(p.sections.get(Taste.DISLIKED_MOVIES), "Bad Movie"));
    }

    @Test
    public void seenCoversEverythingWatchedRatedOrDropped() throws Exception {
        Taste.Profile p = sample();
        for (String id : new String[]{"tt1", "tt2", "tt3", "tt4", "tt5", "tt6", "tt7", "tt8", "tt20", "tt21", "tt22"}) {
            assertTrue(id, p.seen.contains(id));
        }
        assertFalse(p.seen.contains("tt99"));
    }

    @Test
    public void lovedShowsAreMostRecentFirst() throws Exception {
        Taste.Profile p = sample();
        assertEquals("tt1", p.lovedShows.get(0));
        assertEquals("tt2", p.lovedShows.get(1));
        assertEquals("tt21", p.lovedMovies.get(0));
    }

    @Test
    public void linesSayHowMuchWasWatched() throws Exception {
        String text = sample().text;
        assertTrue(text, text.contains("Finished Show (2020) · 19 of 19 episodes · last watched Apr 2026"));
        assertTrue(text, text.contains("Rewatched Show (2020) · 40 plays of 20 episodes (rewatched)"));
        assertTrue(text, text.contains("Mostly Show (2020) · 25 of 40 episodes · rated 4/10"));
        assertTrue(text, text.contains("Dropped Show (2019) · no episodes tracked · marked dropped"));
        assertTrue(text, text.contains("Comfort Movie (1999) · watched 3 times"));
    }

    @Test
    public void distinctEpisodesComeFromSeasonsWhenListed() throws Exception {
        JSONObject w = watchedShow("tt1", "Show", 30, 10, 400);
        JSONArray eps = new JSONArray();
        for (int i = 1; i <= 6; i++) eps.put(new JSONObject().put("number", i));
        w.put("seasons", new JSONArray().put(new JSONObject().put("number", 1).put("episodes", eps)));
        Taste.Profile p = Taste.build(new JSONArray().put(w), null, null, null, null, NOW);
        // 30 plays of 10 episodes reads as a rewatch, not as six episodes watched.
        assertTrue(has(p.sections.get(Taste.LOVED), "Show"));
    }

    @Test
    public void unknownShowsWithNothingWatchedAreLeftOut() {
        Taste.Title t = new Taste.Title();
        t.name = "Nothing";
        assertNull(Taste.tier(t, NOW));
    }

    @Test
    public void emptyHistoryStillBuilds() {
        Taste.Profile p = Taste.build(null, null, null, null, null, NOW);
        assertTrue(p.text.startsWith("Trakt history: 0 shows, 0 movies."));
        assertTrue(p.seen.isEmpty());
    }
}
