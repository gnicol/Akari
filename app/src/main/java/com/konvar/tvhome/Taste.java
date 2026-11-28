package com.konvar.tvhome;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What the household likes, from its Trakt history, as compact text for Claude. Shows are grouped by how much of
 * them was watched against what has aired (finished or rewatched, most of it, watching now, stopped part-way,
 * dropped or given up early) and movies by rating, rewatches and recency. Also collects every IMDb id already
 * watched, rated or dropped, so suggestions can leave them out. Plain Java: no Android calls, unit tested.
 */
final class Taste {

    static final String LOVED = "Loved shows (finished, rewatched or rated 8+)";
    static final String LIKED = "Liked shows (watched most of what has aired)";
    static final String WATCHING = "Watching now (last 45 days)";
    static final String PARTLY = "Stopped part-way";
    static final String DISLIKED = "Dropped, gave up after a few episodes, or rated 5 or lower";
    static final String LOVED_MOVIES = "Loved movies (rated 8+ or rewatched)";
    static final String RECENT_MOVIES = "Other movies watched, most recent first";
    static final String DISLIKED_MOVIES = "Disliked movies (rated 5 or lower)";

    private static final long DAY = 24 * 3600 * 1000L;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US).withZone(ZoneOffset.UTC);

    static final class Title {
        String imdb;
        String name;
        int year;
        boolean movie;
        /** Distinct episodes watched (plays when Trakt does not list them), and episodes aired so far. */
        int watched;
        int aired;
        int plays;
        int rating;
        long last;
        boolean dropped;
    }

    static final class Profile {
        String text = "";
        /** Everything already watched, rated or dropped (IMDb ids). */
        final Set<String> seen = new HashSet<>();
        /** Loved shows and movies, most recently watched first: seeds for "related titles" candidates. */
        final List<String> lovedShows = new ArrayList<>();
        final List<String> lovedMovies = new ArrayList<>();
        /** Lines per section, for tests and logging. */
        final Map<String, List<String>> sections = new LinkedHashMap<>();
    }

    private Taste() {
    }

    /**
     * @param watchedShows  /sync/watched/shows?extended=full
     * @param watchedMovies /sync/watched/movies
     * @param showRatings   /sync/ratings/shows
     * @param movieRatings  /sync/ratings/movies
     * @param droppedShows  /users/hidden/dropped?type=show
     */
    static Profile build(JSONArray watchedShows, JSONArray watchedMovies, JSONArray showRatings,
                         JSONArray movieRatings, JSONArray droppedShows, long now) {
        Profile p = new Profile();
        Map<String, Title> shows = new LinkedHashMap<>();
        for (JSONObject w : objects(watchedShows)) {
            JSONObject show = w.optJSONObject("show");
            Title t = title(show, false);
            if (t == null) continue;
            t.plays = w.optInt("plays");
            t.last = time(w.optString("last_watched_at", ""));
            t.aired = show.optInt("aired_episodes");
            int distinct = 0;
            JSONArray seasons = w.optJSONArray("seasons");
            for (JSONObject s : objects(seasons)) {
                if (s.optInt("number") == 0) continue;
                JSONArray eps = s.optJSONArray("episodes");
                if (eps != null) distinct += eps.length();
            }
            t.watched = seasons != null && distinct > 0 ? distinct : t.plays;
            shows.put(t.imdb, t);
        }
        for (JSONObject r : objects(showRatings)) {
            Title t = title(r.optJSONObject("show"), false);
            if (t == null) continue;
            Title known = shows.get(t.imdb);
            if (known == null) shows.put(t.imdb, known = t);
            known.rating = r.optInt("rating");
        }
        for (JSONObject d : objects(droppedShows)) {
            Title t = title(d.optJSONObject("show"), false);
            if (t == null) continue;
            Title known = shows.get(t.imdb);
            if (known == null) shows.put(t.imdb, known = t);
            known.dropped = true;
        }

        Map<String, List<Title>> showTiers = new LinkedHashMap<>();
        for (String s : new String[]{LOVED, LIKED, WATCHING, PARTLY, DISLIKED}) showTiers.put(s, new ArrayList<>());
        for (Title t : shows.values()) {
            p.seen.add(t.imdb);
            String tier = tier(t, now);
            if (tier != null) showTiers.get(tier).add(t);
        }

        Map<String, Title> movies = new LinkedHashMap<>();
        for (JSONObject w : objects(watchedMovies)) {
            Title t = title(w.optJSONObject("movie"), true);
            if (t == null) continue;
            t.plays = w.optInt("plays");
            t.last = time(w.optString("last_watched_at", ""));
            movies.put(t.imdb, t);
        }
        for (JSONObject r : objects(movieRatings)) {
            Title t = title(r.optJSONObject("movie"), true);
            if (t == null) continue;
            Title known = movies.get(t.imdb);
            if (known == null) movies.put(t.imdb, known = t);
            known.rating = r.optInt("rating");
        }
        Map<String, List<Title>> movieTiers = new LinkedHashMap<>();
        for (String s : new String[]{LOVED_MOVIES, RECENT_MOVIES, DISLIKED_MOVIES}) movieTiers.put(s, new ArrayList<>());
        for (Title t : movies.values()) {
            p.seen.add(t.imdb);
            if (t.rating > 0 && t.rating <= 5) movieTiers.get(DISLIKED_MOVIES).add(t);
            else if (t.rating >= 8 || t.plays >= 2) movieTiers.get(LOVED_MOVIES).add(t);
            else if (t.plays > 0) movieTiers.get(RECENT_MOVIES).add(t);
        }

        Comparator<Title> recentFirst = (a, b) -> {
            int byTime = Long.compare(b.last, a.last);
            return byTime != 0 ? byTime : Integer.compare(b.rating, a.rating);
        };
        Map<String, Integer> caps = new HashMap<>();
        caps.put(LOVED, 50);
        caps.put(LIKED, 40);
        caps.put(WATCHING, 20);
        caps.put(PARTLY, 25);
        caps.put(DISLIKED, 30);
        caps.put(LOVED_MOVIES, 30);
        caps.put(RECENT_MOVIES, 40);
        caps.put(DISLIKED_MOVIES, 15);

        StringBuilder text = new StringBuilder();
        text.append("Trakt history: ").append(shows.size()).append(" shows, ").append(movies.size()).append(" movies.\n");
        for (Map<String, List<Title>> tiers : java.util.Arrays.asList(showTiers, movieTiers)) {
            for (Map.Entry<String, List<Title>> e : tiers.entrySet()) {
                List<Title> list = e.getValue();
                list.sort(recentFirst);
                if (LOVED.equals(e.getKey())) for (Title t : list) p.lovedShows.add(t.imdb);
                if (LOVED_MOVIES.equals(e.getKey())) for (Title t : list) p.lovedMovies.add(t.imdb);
                if (list.isEmpty()) continue;
                List<String> lines = new ArrayList<>();
                int cap = caps.get(e.getKey());
                for (int i = 0; i < list.size() && i < cap; i++) lines.add(line(list.get(i)));
                p.sections.put(e.getKey(), lines);
                text.append("\n## ").append(e.getKey());
                if (list.size() > cap) text.append(" (").append(cap).append(" most recent of ").append(list.size()).append(")");
                text.append('\n');
                for (String l : lines) text.append("- ").append(l).append('\n');
            }
        }
        p.text = text.toString();
        return p;
    }

    /** Which group a show belongs to; null when there is nothing to say about it. */
    static String tier(Title t, long now) {
        double share = t.aired > 0 ? Math.min(1.0, t.watched / (double) t.aired) : -1;
        boolean rewatched = t.aired > 0 && t.plays >= 6 && t.plays >= t.aired * 1.5;
        if (t.dropped || (t.rating > 0 && t.rating <= 5)) return DISLIKED;
        if (t.rating >= 8 || rewatched || (share >= 0.9 && t.watched >= 4)) return LOVED;
        if (t.watched == 0) return t.rating > 0 ? LIKED : null;
        if (t.last > 0 && now - t.last < 45 * DAY) return WATCHING;
        if (share >= 0.5 || t.watched >= 12) return LIKED;
        if (t.aired >= 6 && t.watched <= 3) return DISLIKED;
        return PARTLY;
    }

    static String line(Title t) {
        StringBuilder sb = new StringBuilder(t.name);
        if (t.year > 0) sb.append(" (").append(t.year).append(')');
        if (!t.movie) {
            if (t.watched == 0) sb.append(" · no episodes tracked");
            else if (t.aired > 0 && t.plays >= 6 && t.plays >= t.aired * 1.5) {
                sb.append(" · ").append(t.plays).append(" plays of ").append(t.aired).append(" episodes (rewatched)");
            } else if (t.aired > 0) {
                sb.append(" · ").append(Math.min(t.watched, t.aired)).append(" of ").append(t.aired).append(" episodes");
            } else {
                sb.append(" · ").append(t.watched).append(" episodes");
            }
        } else if (t.plays >= 2) {
            sb.append(" · watched ").append(t.plays).append(" times");
        }
        if (t.rating > 0) sb.append(" · rated ").append(t.rating).append("/10");
        if (t.dropped) sb.append(" · marked dropped");
        if (t.last > 0) sb.append(" · last watched ").append(MONTH.format(Instant.ofEpochMilli(t.last)));
        return sb.toString();
    }

    private static Title title(JSONObject media, boolean movie) {
        if (media == null) return null;
        JSONObject ids = media.optJSONObject("ids");
        String imdb = ids != null ? ids.optString("imdb", "") : "";
        if (!imdb.startsWith("tt")) return null;
        Title t = new Title();
        t.imdb = imdb;
        t.name = media.optString("title", imdb);
        t.year = media.optInt("year");
        t.movie = movie;
        return t;
    }

    static List<JSONObject> objects(JSONArray a) {
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) out.add(o);
        }
        return out;
    }

    static long time(String iso) {
        try {
            return iso == null || iso.isEmpty() ? 0 : Instant.parse(iso).toEpochMilli();
        } catch (RuntimeException e) {
            return 0;
        }
    }
}
