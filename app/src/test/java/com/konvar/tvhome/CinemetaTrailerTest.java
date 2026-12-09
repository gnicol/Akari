package com.konvar.tvhome;

import static org.junit.Assert.assertEquals;

import org.json.JSONObject;
import org.junit.Test;

public class CinemetaTrailerTest {

    @Test
    public void prefersTypedTrailer() throws Exception {
        JSONObject meta = new JSONObject("{\"trailers\":[{\"source\":\"teaser12345\",\"type\":\"Teaser\"},"
                + "{\"source\":\"cdx31ak4KbQ\",\"type\":\"Trailer\"}]}");
        assertEquals("cdx31ak4KbQ", Tmdb.cinemetaTrailer(meta));
    }

    @Test
    public void fallsBackToAnyVideoThenTrailerStreams() throws Exception {
        assertEquals("teaser12345", Tmdb.cinemetaTrailer(new JSONObject(
                "{\"trailers\":[{\"source\":\"teaser12345\",\"type\":\"Teaser\"}]}")));
        assertEquals("VFkjBy2b50Q", Tmdb.cinemetaTrailer(new JSONObject(
                "{\"trailerStreams\":[{\"title\":\"x\",\"ytId\":\"VFkjBy2b50Q\"}]}")));
    }

    @Test
    public void ignoresMissingOrUnsafeKeys() throws Exception {
        assertEquals("", Tmdb.cinemetaTrailer(null));
        assertEquals("", Tmdb.cinemetaTrailer(new JSONObject("{}")));
        assertEquals("", Tmdb.cinemetaTrailer(new JSONObject(
                "{\"trailers\":[{\"source\":\"x'+alert(1)+'\",\"type\":\"Trailer\"}]}")));
    }
}
