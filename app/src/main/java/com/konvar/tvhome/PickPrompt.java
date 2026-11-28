package com.konvar.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/**
 * What Claude is asked for Claude's picks and Trending for you: the instructions, the JSON shape of the answer,
 * and the message with the household's history and the two numbered candidate lists. Plain Java, unit tested.
 */
final class PickPrompt {

    static final int PICKS = 20;
    static final int FREE_PICKS = 6;
    static final int TRENDING = 15;
    private static final int OVERVIEW_CHARS = 220;

    private PickPrompt() {
    }

    static String system() {
        return "You choose movies and TV shows for one household's TV home screen. You get their Trakt viewing "
                + "history, grouped by how much of each title they watched, and two numbered lists of candidate titles. "
                + "Reply in the JSON format requested.\n\n"
                + "Reading the history:\n"
                + "- Shows they finished, rewatched or rated highly are the strongest signal of what they enjoy. Recent "
                + "viewing says more about their current mood than older viewing.\n"
                + "- Shows they dropped, gave up on after a few episodes, or rated low matter just as much: avoid titles "
                + "that share whatever probably put them off (tone, pacing, premise), not merely the same genre label.\n"
                + "- This may be one account shared by people with different tastes. Household notes, when present, come "
                + "from the household itself and outrank your own inferences.\n\n"
                + "picks: the " + PICKS + " titles they are most likely to enjoy next, best first. Take them from the "
                + "candidates for picks when you can, giving the candidate id. You may add up to " + FREE_PICKS
                + " titles from outside the list when they are clearly better fits; for those leave candidate empty and give "
                + "the exact title, release year and type so they can be looked up. Never suggest anything that appears in "
                + "their history. Balance shows and movies roughly the way they watch.\n\n"
                + "trending: from the trending candidates only, the titles likely to appeal to this household, best first, "
                + "at most " + TRENDING + ". Leave out anything that does not fit; returning only a few is fine.\n\n"
                + "The two lists appear as separate rows on the same screen, so never put a title in both: anything you "
                + "choose for trending stays out of picks, and picks still has " + PICKS + " titles.\n\n"
                + "reason: one short sentence, under 90 characters, shown on the TV under the title. When their history is "
                + "the reason, name one or two titles from it, for example \"Same slow-burn dread as Severance and Dark.\" "
                + "No plot spoilers.";
    }

    /** The JSON schema the reply must follow (structured outputs: every object closed, every field required). */
    static JSONObject schema() {
        try {
            JSONObject pick = object(new String[]{"candidate", "title", "year", "type", "reason"},
                    new JSONObject()
                            .put("candidate", type("string"))
                            .put("title", type("string"))
                            .put("year", type("integer"))
                            .put("type", type("string").put("enum", new JSONArray().put("movie").put("show")))
                            .put("reason", type("string")));
            JSONObject trend = object(new String[]{"candidate", "reason"},
                    new JSONObject().put("candidate", type("string")).put("reason", type("string")));
            return object(new String[]{"picks", "trending"}, new JSONObject()
                    .put("picks", type("array").put("items", pick))
                    .put("trending", type("array").put("items", trend)));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static String user(String today, String notes, String history, List<String> pickCandidates,
                       List<String> trendingCandidates) {
        StringBuilder sb = new StringBuilder();
        sb.append("Today is ").append(today).append(".\n\n");
        if (notes != null && !notes.trim().isEmpty()) {
            sb.append("# Household notes\n").append(notes.trim()).append("\n\n");
        }
        sb.append("# Viewing history\n").append(history.trim()).append("\n\n");
        sb.append("# Candidates for picks\n");
        for (String l : pickCandidates) sb.append(l).append('\n');
        if (pickCandidates.isEmpty()) sb.append("(none today: suggest titles of your own)\n");
        sb.append("\n# Trending candidates\n");
        for (String l : trendingCandidates) sb.append(l).append('\n');
        if (trendingCandidates.isEmpty()) sb.append("(none today: return an empty trending list)\n");
        return sb.toString();
    }

    /**
     * One candidate on one line: id, title, year, type, network or country, genres, Trakt rating and votes, and the
     * start of the overview. Many trending titles are newer than Claude's training, so the overview matters.
     */
    static String candidateLine(String key, JSONObject m, boolean movie) {
        StringBuilder sb = new StringBuilder(key).append(" · ").append(m.optString("title", "?"));
        int year = m.optInt("year");
        if (year > 0) sb.append(" (").append(year).append(')');
        sb.append(" · ").append(movie ? "movie" : "show");
        String network = clean(m.optString("network", ""));
        if (!movie && !network.isEmpty()) sb.append(" · ").append(network);
        String country = clean(m.optString("country", "")), language = clean(m.optString("language", ""));
        if (!country.isEmpty() || !language.isEmpty()) {
            sb.append(" · ").append(country).append(country.isEmpty() || language.isEmpty() ? "" : "/").append(language);
        }
        JSONArray genres = m.optJSONArray("genres");
        if (genres != null && genres.length() > 0) {
            sb.append(" · ");
            for (int g = 0; g < genres.length() && g < 3; g++) sb.append(g > 0 ? ", " : "").append(genres.optString(g));
        }
        if (!movie) {
            String status = clean(m.optString("status", ""));
            int aired = m.optInt("aired_episodes");
            if (!status.isEmpty()) sb.append(" · ").append(status);
            if (aired > 0) sb.append(", ").append(aired).append(" eps");
        }
        double rating = m.optDouble("rating", 0);
        int votes = m.optInt("votes");
        if (rating > 0 && votes > 0) {
            sb.append(" · Trakt ").append(String.format(Locale.US, "%.1f", rating)).append(" (").append(votes(votes)).append(" votes)");
        }
        String overview = clean(m.optString("overview", "")).replaceAll("\\s+", " ");
        if (overview.length() > OVERVIEW_CHARS) overview = overview.substring(0, OVERVIEW_CHARS).trim() + "…";
        if (!overview.isEmpty()) sb.append(" · ").append(overview);
        return sb.toString();
    }

    private static String votes(int n) {
        return n >= 1000 ? (n / 1000) + "k" : String.valueOf(n);
    }

    private static String clean(String s) {
        return s == null || "null".equals(s) ? "" : s.trim();
    }

    private static JSONObject type(String t) throws JSONException {
        return new JSONObject().put("type", t);
    }

    private static JSONObject object(String[] required, JSONObject properties) throws JSONException {
        JSONArray req = new JSONArray();
        for (String r : required) req.put(r);
        return new JSONObject().put("type", "object").put("properties", properties).put("required", req)
                .put("additionalProperties", false);
    }
}
