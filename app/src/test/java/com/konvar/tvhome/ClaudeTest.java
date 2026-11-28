package com.konvar.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;

public class ClaudeTest {

    @Test
    public void requestUsesOpusWithFallbackSchemaAndEffort() throws Exception {
        JSONObject r = Claude.request("sys", "hello", PickPrompt.schema(), "medium", 16000);
        assertEquals("claude-opus-5-5", r.getString("model"));
        assertEquals(16000, r.getInt("max_tokens"));
        assertEquals("default", r.getString("fallbacks"));
        assertEquals("sys", r.getString("system"));
        JSONObject out = r.getJSONObject("output_config");
        assertEquals("medium", out.getString("effort"));
        assertEquals("json_schema", out.getJSONObject("format").getString("type"));
        assertEquals("object", out.getJSONObject("format").getJSONObject("schema").getString("type"));
        JSONObject message = r.getJSONArray("messages").getJSONObject(0);
        assertEquals("user", message.getString("role"));
        assertEquals("hello", message.getString("content"));
        // Sampling settings are rejected by API version 2026-10-21; thinking stays at the model's default.
        assertFalse(r.has("temperature"));
        assertFalse(r.has("thinking"));
    }

    @Test
    public void headersCarryKeyVersionAndFallbackBeta() {
        Map<String, String> h = Claude.headers("sk-test");
        assertEquals("sk-test", h.get("x-api-key"));
        assertEquals("2026-10-21", h.get("anthropic-version"));
        assertEquals("server-side-fallback-2026-07-01", h.get("anthropic-beta"));
        assertEquals("application/json", h.get("Content-Type"));
    }

    private static String reply(String stop, String text) throws Exception {
        return new JSONObject()
                .put("model", "claude-opus-5-5")
                .put("stop_reason", stop)
                .put("content", new JSONArray()
                        .put(new JSONObject().put("type", "thinking").put("thinking", ""))
                        .put(new JSONObject().put("type", "text").put("text", text)))
                .put("usage", new JSONObject().put("input_tokens", 1200).put("cache_read_input_tokens", 300)
                        .put("output_tokens", 450))
                .toString();
    }

    @Test
    public void parseReadsJsonFromTextBlocksAndUsage() throws Exception {
        Claude.Reply r = Claude.parse(200, reply("end_turn", "{\"picks\":[],\"trending\":[{\"candidate\":\"t1\",\"reason\":\"x\"}]}"));
        assertEquals("t1", r.json.getJSONArray("trending").getJSONObject(0).getString("candidate"));
        assertEquals("claude-opus-5-5", r.model);
        assertEquals(1500, r.inputTokens);
        assertEquals(450, r.outputTokens);
    }

    @Test
    public void parseRejectsRefusalsAndCutOffReplies() throws Exception {
        for (String stop : Arrays.asList("refusal", "max_tokens")) {
            try {
                Claude.parse(200, reply(stop, "{}"));
                fail(stop + " should throw");
            } catch (IOException expected) {
                assertTrue(expected.getMessage(), expected.getMessage().startsWith("Claude"));
            }
        }
    }

    @Test
    public void parseExplainsApiErrors() throws Exception {
        String body = "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key\"}}";
        try {
            Claude.parse(401, body);
            fail("401 should throw");
        } catch (IOException e) {
            assertEquals("API key rejected: invalid x-api-key", e.getMessage());
        }
        assertEquals("HTTP 502", Claude.errorText(502, "<html>bad gateway</html>"));
        assertEquals("Claude is overloaded", Claude.errorText(529, ""));
    }

    @Test
    public void parseRejectsTextThatIsNotJson() throws Exception {
        try {
            Claude.parse(200, reply("end_turn", "Here are some shows you might like"));
            fail("non-JSON text should throw");
        } catch (IOException e) {
            assertTrue(e.getMessage(), e.getMessage().startsWith("unreadable reply"));
        }
    }
}
