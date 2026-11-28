package com.konvar.tvhome;

import org.json.JSONArray;
import org.json.JSONObject;

/** Trakt can return HTTP 201 with not_found items: never report those as successfully saved. */
final class WatchlistResult {
    static JSONObject body(String imdb, boolean movie) throws Exception {
        if (imdb == null || !imdb.matches("tt[0-9]+")) throw new IllegalArgumentException("Invalid IMDb id");
        return new JSONObject().put(movie ? "movies" : "shows", new JSONArray().put(
                new JSONObject().put("ids", new JSONObject().put("imdb", imdb))));
    }

    static boolean accepted(int code, String body, boolean add, boolean movie) {
        if (code / 100 != 2) return false;
        try {
            JSONObject r = new JSONObject(body);
            String kind = movie ? "movies" : "shows";
            JSONObject missing = r.optJSONObject("not_found");
            JSONArray notFound = missing != null ? missing.optJSONArray(kind) : null;
            if (notFound != null && notFound.length() > 0) return false;
            JSONObject added = r.optJSONObject(add ? "added" : "deleted");
            if (!add) return added != null && added.has(kind); // zero also means already absent
            JSONObject existing = r.optJSONObject("existing");
            return (added != null && added.optInt(kind) > 0) || (existing != null && existing.optInt(kind) > 0);
        } catch (Exception e) { return false; }
    }
}
