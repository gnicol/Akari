package com.konvar.tvhome;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

/** Direct Trakt watchlist controls; all methods are called off the UI thread. */
final class Watchlist {
    static boolean contains(Context c, Catalog.Item item) throws Exception {
        boolean movie = "movie".equals(item.type);
        JSONArray list = Trakt.authedAll(c, "/sync/watchlist/" + (movie ? "movies" : "shows"));
        for (int i = 0; i < list.length(); i++) {
            JSONObject title = list.getJSONObject(i).optJSONObject(movie ? "movie" : "show");
            JSONObject ids = title == null ? null : title.optJSONObject("ids");
            if (ids != null && item.id.equals(ids.optString("imdb"))) return true;
        }
        return false;
    }

    static boolean change(Context c, Catalog.Item item, boolean add) {
        if (!Tracking.TRAKT.equals(Tracking.active(c))) return false;
        try {
            boolean movie = "movie".equals(item.type);
            Net.Response r = Trakt.authedPostResponse(c, add ? "/sync/watchlist" : "/sync/watchlist/remove",
                    WatchlistResult.body(item.id, movie));
            if (!WatchlistResult.accepted(r.code, r.body, add, movie)) return false;
            // Keep the home row easy to find when explicitly saving a title.
            if (add) RowPrefs.setHidden(c, c.getString(R.string.watchlist), false);
            c.getSharedPreferences("rows", Context.MODE_PRIVATE).edit()
                    .putLong("watchlist_changed", System.currentTimeMillis()).apply();
            return true;
        } catch (Exception e) { return false; }
    }
}
