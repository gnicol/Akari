package com.konvar.tvhome;

import org.junit.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import static org.junit.Assert.*;

public class ReleaseInfoTest {
    private final long now = Instant.parse("2026-11-28T20:00:00Z").toEpochMilli();

    @Test public void futurePremiereIsUpcomingUntilItsActualTime() {
        ReleaseInfo r = new ReleaseInfo("2026-12-18T08:00:00.000Z", "in production", 0);
        assertTrue(r.upcoming(now));
        assertTrue(r.upcoming(r.at() - 1));
        assertFalse(r.upcoming(r.at()));
    }
    @Test public void missingEpisodeDataDoesNotMeanUnreleased() {
        assertFalse(new ReleaseInfo("", "returning series", -1).upcoming(now));
        assertFalse(new ReleaseInfo(null, null, 0).upcoming(now));
        assertFalse(new ReleaseInfo("2026", "", -1).upcoming(now));
        assertFalse(new ReleaseInfo("garbage", "", -1).upcoming(now));
    }
    @Test public void knownAiredEpisodesOverrideContradictoryFutureDate() {
        assertFalse(new ReleaseInfo("2026-12-18", "in production", 1).upcoming(now));
    }
    @Test public void explicitProductionStatusCanHaveNoDateYet() {
        assertTrue(new ReleaseInfo("", "In Production", 0).upcoming(now));
        assertTrue(new ReleaseInfo("null", "Planned", -1).upcoming(now));
        assertFalse(new ReleaseInfo("", "Canceled", 0).upcoming(now));
    }
    @Test public void pastPremiereOverridesStaleProductionStatus() {
        assertFalse(new ReleaseInfo("2025-01-01", "in production", 0).upcoming(now));
    }
    @Test public void dateOnlyUsesCalendarDayWithoutInventingAnAirTime() {
        ReleaseInfo r = new ReleaseInfo("2026-12-18", "", -1);
        assertEquals(LocalDate.parse("2026-12-18").atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), r.at());
        assertTrue(r.upcoming(now));
    }
}
