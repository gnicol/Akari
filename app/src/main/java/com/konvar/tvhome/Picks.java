package com.konvar.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Picked by Claude and Trending for you. About once a day Claude reads the household's Trakt history and two lists
 * of candidates: Trakt's own recommendations plus titles related to shows and movies they loved, and trending,
 * anticipated, box office and this week's most watched. It answers with its picks and one-line reasons; titles it
 * names from outside the lists are looked up on Trakt. The rows are kept on disk like the others, so Home shows
 * them at once, and only the daily refresh costs a request. Your Trakt history is sent to Anthropic for this.
 */
final class Picks {

    private static final String TAG = "TvHomeClaude";
    private static final String PREFS = "claude";
    private static final String CACHE = "claude";
    private static final long REFRESH_MS = 20 * 3600 * 1000L;
    private static final long RETRY_MS = 3600 * 1000L;
    private static final int PICK_POOL = 120;
    private static final int TRENDING_POOL = 150;
    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    interface Done {
        void done(boolean ok);
    }

    private Picks() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean configured() {
        return Keys.has(Keys.CLAUDE);
    }

    static boolean running() {
        return RUNNING.get();
    }

    /** The last rows Claude picked; none without a Claude key. */
    static List<Rows.Row> rows(Context c) {
        return configured() ? RowCache.load(c, CACHE) : new ArrayList<>();
    }

    /** Changes whenever the rows do (a refresh, or the key added or removed), so Home knows to redraw them. */
    static long version(Context c) {
        return configured() ? prefs(c).getLong("at", 0) : -1;
    }

    /** True when the rows are a day old (or missing) and the last failed try was over an hour ago. */
    static boolean due(Context c) {
        if (!configured() || RUNNING.get()) return false;
        long now = System.currentTimeMillis();
        SharedPreferences p = prefs(c);
        return now - p.getLong("at", 0) >= REFRESH_MS && now - p.getLong("tried", 0) >= RETRY_MS;
    }

    static String notes(Context c) {
        return prefs(c).getString("notes", "");
    }

    static void setNotes(Context c, String notes) {
        String clean = notes == null ? "" : notes.replace("\r\n", "\n").replace('\r', '\n').trim();
        prefs(c).edit().putString("notes", clean).apply();
    }

    /** One line for the settings: when the rows were last made and what that cost, or why the last try failed. */
    static String status(Context c) {
        if (RUNNING.get()) return "Asking Claude now. This usually takes about a minute.";
        SharedPreferences p = prefs(c);
        long at = p.getLong("at", 0), tried = p.getLong("tried", 0);
        String error = p.getString("error", "");
        if (!error.isEmpty() && tried >= at) return "Last try failed: " + error + ". Press to try again.";
        if (at == 0) return "Not run yet. Runs by itself about once a day; press to run it now.";
        long in = p.getLong("in", 0), out = p.getLong("out", 0);
        double cost = in * Claude.INPUT_PRICE + out * Claude.OUTPUT_PRICE;
        return "Updated " + ago(at) + " · " + (in / 1000) + "k tokens in, " + (out / 1000) + "k out, about "
                + String.format(Locale.US, "$%.2f", cost) + ". Press to refresh now.";
    }

    /** Refreshes the rows on a thread of its own (it can take a minute); {@code done} runs on the main thread. */
    static void refreshAsync(Context c, Done done) {
        Context app = c.getApplicationContext();
        if (!RUNNING.compareAndSet(false, true)) return;
        prefs(app).edit().putLong("tried", System.currentTimeMillis()).apply();
        Thread t = new Thread(() -> {
            boolean ok = false;
            try {
                refresh(app);
                ok = true;
                prefs(app).edit().putString("error", "").apply();
            } catch (Exception e) {
                Log.w(TAG, "Claude's picks failed", e);
                String why = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                prefs(app).edit().putString("error", why).apply();
            } finally {
                RUNNING.set(false);
            }
            boolean result = ok;
            if (done != null) Net.MAIN.post(() -> done.done(result));
        }, "claude-picks");
        t.setDaemon(true);
        t.start();
    }

    private static void refresh(Context c) throws Exception {
        long started = System.currentTimeMillis();
        // History, recommendations and the trending lists, all at the same time.
        Future<JSONArray> showsF = Trakt.POOL.submit(() -> Trakt.authedAll(c, "/sync/watched/shows?extended=full"));
        Future<JSONArray> moviesF = Trakt.POOL.submit(() -> Trakt.authedAll(c, "/sync/watched/movies"));
        Future<JSONArray> showRatingsF = Trakt.POOL.submit(() -> Trakt.authedAll(c, "/sync/ratings/shows"));
        Future<JSONArray> movieRatingsF = Trakt.POOL.submit(() -> Trakt.authedAll(c, "/sync/ratings/movies"));
        Future<JSONArray> droppedF = Trakt.POOL.submit(() -> Trakt.authedAll(c, "/users/hidden/dropped?type=show"));
        Future<JSONArray> recShowsF = Trakt.POOL.submit(() -> Trakt.authedArray(c,
                "/recommendations/shows?limit=40&ignore_collected=true&extended=full,images"));
        Future<JSONArray> recMoviesF = Trakt.POOL.submit(() -> Trakt.authedArray(c,
                "/recommendations/movies?limit=25&ignore_collected=true&extended=full,images"));
        String[][] trendingSources = {
                {"shows", "trending", "40"}, {"movies", "trending", "40"},
                {"shows", "anticipated", "20"}, {"movies", "anticipated", "20"},
                {"movies", "boxoffice", "10"},
                {"shows", "watched/weekly", "20"}, {"movies", "watched/weekly", "20"},
        };
        List<Future<JSONArray>> trendingF = new ArrayList<>();
        for (String[] s : trendingSources) {
            trendingF.add(Trakt.POOL.submit(() -> new JSONArray(Trakt.publicGet(
                    "/" + s[0] + "/" + s[1] + "?extended=full,images&limit=" + s[2]))));
        }

        JSONArray watchedShows;
        try {
            watchedShows = showsF.get(90, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            // The history is the one part that cannot be skipped: report Trakt's own error.
            throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
        }
        Taste.Profile taste = Taste.build(watchedShows, optional(moviesF, "watched movies"),
                optional(showRatingsF, "show ratings"), optional(movieRatingsF, "movie ratings"),
                optional(droppedF, "dropped shows"), System.currentTimeMillis());

        // Titles related to the shows and movies loved most recently.
        List<Future<JSONArray>> relatedShowsF = new ArrayList<>(), relatedMoviesF = new ArrayList<>();
        for (int i = 0; i < taste.lovedShows.size() && i < 8; i++) {
            String id = taste.lovedShows.get(i);
            relatedShowsF.add(Trakt.POOL.submit(() -> new JSONArray(Trakt.publicGet(
                    "/shows/" + id + "/related?extended=full,images&limit=10"))));
        }
        for (int i = 0; i < taste.lovedMovies.size() && i < 4; i++) {
            String id = taste.lovedMovies.get(i);
            relatedMoviesF.add(Trakt.POOL.submit(() -> new JSONArray(Trakt.publicGet(
                    "/movies/" + id + "/related?extended=full,images&limit=8"))));
        }

        Pool picks = new Pool("p", taste.seen, PICK_POOL);
        picks.addAll(optional(recShowsF, "recommended shows"), false);
        picks.addAll(optional(recMoviesF, "recommended movies"), true);
        for (Future<JSONArray> f : relatedShowsF) picks.addAll(optional(f, "related shows"), false);
        for (Future<JSONArray> f : relatedMoviesF) picks.addAll(optional(f, "related movies"), true);
        Pool trending = new Pool("t", taste.seen, TRENDING_POOL);
        for (int i = 0; i < trendingSources.length; i++) {
            trending.addAll(optional(trendingF.get(i), trendingSources[i][0] + " " + trendingSources[i][1]),
                    "movies".equals(trendingSources[i][0]));
        }

        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date());
        String user = PickPrompt.user(today, notes(c), taste.text, picks.lines, trending.lines);
        JSONObject request = Claude.request(PickPrompt.system(), user, PickPrompt.schema(), "medium", 16000);
        Log.i(TAG, "asking Claude: " + picks.lines.size() + " pick candidates, " + trending.lines.size()
                + " trending, " + user.length() + " chars");
        Claude.Reply reply = Claude.ask(Keys.get(Keys.CLAUDE), request);

        // Picks: from the candidate lists, or looked up on Trakt when Claude named something else.
        JSONArray ps = reply.json.optJSONArray("picks");
        Map<Integer, Future<Catalog.Item>> lookups = new HashMap<>();
        for (int i = 0; ps != null && i < ps.length(); i++) {
            JSONObject p = ps.optJSONObject(i);
            if (p == null || picks.has(p.optString("candidate").trim()) || trending.has(p.optString("candidate").trim())) continue;
            String name = p.optString("title").trim();
            int year = p.optInt("year");
            boolean movie = "movie".equals(p.optString("type"));
            if (!name.isEmpty() && lookups.size() < PickPrompt.FREE_PICKS + 2) {
                lookups.put(i, Trakt.POOL.submit(() -> lookup(name, year, movie)));
            }
        }
        List<Catalog.Item> pickItems = new ArrayList<>();
        Set<String> used = new HashSet<>();
        List<String> missed = new ArrayList<>();
        for (int i = 0; ps != null && i < ps.length(); i++) {
            JSONObject p = ps.optJSONObject(i);
            if (p == null) continue;
            String key = p.optString("candidate").trim();
            Catalog.Item it = picks.has(key) ? picks.item(key) : trending.has(key) ? trending.item(key) : null;
            if (it == null && lookups.containsKey(i)) {
                try {
                    it = lookups.get(i).get(30, TimeUnit.SECONDS);
                } catch (Exception e) {
                    Log.w(TAG, "lookup failed: " + p.optString("title") + ": " + e);
                }
            }
            if (it == null) {
                missed.add(p.optString("title") + " (" + p.optInt("year") + ")");
                continue;
            }
            if (taste.seen.contains(it.id) || !used.add(it.id)) continue;
            it.reason = p.optString("reason").trim();
            pickItems.add(it);
        }

        // Trending for you: only titles from the trending list.
        JSONArray ts = reply.json.optJSONArray("trending");
        List<Catalog.Item> trendItems = new ArrayList<>();
        Set<String> usedTrending = new HashSet<>();
        for (int i = 0; ts != null && i < ts.length(); i++) {
            JSONObject t = ts.optJSONObject(i);
            String key = t != null ? t.optString("candidate").trim() : "";
            if (!trending.has(key)) continue;
            Catalog.Item it = trending.item(key);
            if (!usedTrending.add(it.id)) continue;
            it.reason = t.optString("reason").trim();
            trendItems.add(it);
        }

        List<Rows.Row> rows = new ArrayList<>();
        if (!pickItems.isEmpty()) rows.add(new Rows.Row(c.getString(R.string.claude_picks), pickItems));
        if (!trendItems.isEmpty()) rows.add(new Rows.Row(c.getString(R.string.claude_trending), trendItems));
        if (rows.isEmpty()) throw new IOException("Claude's answer had no titles that could be found");
        RowCache.save(c, CACHE, rows);
        prefs(c).edit().putLong("at", System.currentTimeMillis()).putLong("in", reply.inputTokens)
                .putLong("out", reply.outputTokens).putString("model", reply.model).apply();
        Log.i(TAG, "Claude's picks: " + pickItems.size() + " picks, " + trendItems.size() + " trending, "
                + reply.inputTokens + " tokens in, " + reply.outputTokens + " out, " + reply.model + ", "
                + (System.currentTimeMillis() - started) + " ms" + (missed.isEmpty() ? "" : "; not found: " + missed));
    }

    /** A title Claude named that was not in the lists: Trakt search, same type, release year within one. */
    private static Catalog.Item lookup(String name, int year, boolean movie) throws Exception {
        String kind = movie ? "movie" : "show";
        JSONArray a = new JSONArray(Trakt.publicGet("/search/" + kind + "?query=" + android.net.Uri.encode(name)
                + "&extended=full,images&limit=8"));
        JSONObject best = null;
        String wanted = simple(name);
        for (JSONObject e : Taste.objects(a)) {
            JSONObject m = e.optJSONObject(kind);
            if (m == null || Trakt.imdbOf(m) == null) continue;
            int y = m.optInt("year");
            boolean yearOk = year <= 0 || (y > 0 && Math.abs(y - year) <= 1);
            if (!yearOk) continue;
            if (simple(m.optString("title")).equals(wanted)) return Trakt.titleOf(m, movie);
            if (best == null) best = m;
        }
        return best != null ? Trakt.titleOf(best, movie) : null;
    }

    private static String simple(String s) {
        return s == null ? "" : s.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
    }

    private static JSONArray optional(Future<JSONArray> f, String what) {
        try {
            JSONArray a = f.get(90, TimeUnit.SECONDS);
            return a != null ? a : new JSONArray();
        } catch (Exception e) {
            Log.w(TAG, what + " failed: " + e);
            return new JSONArray();
        }
    }

    private static String ago(long at) {
        long minutes = Math.max(0, (System.currentTimeMillis() - at) / 60_000);
        if (minutes < 2) return "just now";
        if (minutes < 120) return minutes + " minutes ago";
        long hours = minutes / 60;
        if (hours < 48) return hours + " hours ago";
        return (hours / 24) + " days ago";
    }

    /** Numbered candidates (p1, p2… or t1, t2…), leaving out anything already seen; first come, first kept. */
    private static final class Pool {
        final String prefix;
        final Set<String> seen;
        final int cap;
        final Map<String, JSONObject> media = new LinkedHashMap<>();
        final Map<String, Boolean> movie = new HashMap<>();
        final Set<String> ids = new HashSet<>();
        final List<String> lines = new ArrayList<>();

        Pool(String prefix, Set<String> seen, int cap) {
            this.prefix = prefix;
            this.seen = seen;
            this.cap = cap;
        }

        void addAll(JSONArray a, boolean movies) {
            for (JSONObject e : Taste.objects(a)) {
                if (media.size() >= cap) return;
                // Trending, anticipated, weekly and box office wrap the title; recommendations and related do not.
                JSONObject m = e.optJSONObject(movies ? "movie" : "show");
                if (m == null) m = e;
                String imdb = Trakt.imdbOf(m);
                if (imdb == null || seen.contains(imdb) || !ids.add(imdb)) continue;
                String key = prefix + (media.size() + 1);
                media.put(key, m);
                movie.put(key, movies);
                lines.add(PickPrompt.candidateLine(key, m, movies));
            }
        }

        boolean has(String key) {
            return key != null && media.containsKey(key);
        }

        /** A new card for the candidate (each row gets its own, with its own reason). */
        Catalog.Item item(String key) {
            return Trakt.titleOf(media.get(key), Boolean.TRUE.equals(movie.get(key)));
        }
    }
}
