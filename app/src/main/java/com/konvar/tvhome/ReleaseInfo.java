package com.konvar.tvhome;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** Only explicit release evidence can mark a title upcoming; missing episode data is not evidence. */
final class ReleaseInfo {
    final String date;
    final String status;
    final int airedEpisodes;

    ReleaseInfo(String date, String status, int airedEpisodes) {
        this.date = date == null ? "" : date;
        this.status = status == null ? "" : status.toLowerCase(Locale.ROOT);
        this.airedEpisodes = airedEpisodes;
    }

    long at() {
        try { return Instant.parse(date).toEpochMilli(); }
        catch (DateTimeParseException ignored) { }
        try { return LocalDate.parse(date).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(); }
        catch (DateTimeParseException ignored) { return 0; }
    }

    boolean upcoming(long now) {
        if (airedEpisodes > 0) return false;
        long at = at();
        if (at > 0) return at > now;
        return status.equals("in production") || status.equals("planned") || status.equals("pilot")
                || status.equals("post production") || status.equals("rumored");
    }
}
