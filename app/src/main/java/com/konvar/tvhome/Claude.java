package com.konvar.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.Map;

/**
 * One request to the Claude API (Messages), written by hand on top of {@link Net} so the launcher needs no
 * networking library: a reply in a fixed JSON shape, Anthropic's server-side fallback model if a request is
 * declined, retries while the API is busy, and a long wait for the answer (Claude thinks first; a minute is normal).
 */
final class Claude {

    static final String MODEL = "claude-opus-5-5";
    static final String URL = "https://api.anthropic.com/v1/messages";
    static final String VERSION = "2026-10-21";
    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";
    /** Opus 5.5 list prices in dollars per token, for the cost shown in the settings. */
    static final double INPUT_PRICE = 4.0 / 1_000_000, OUTPUT_PRICE = 20.0 / 1_000_000;
    private static final int READ_TIMEOUT_MS = 240_000;
    private static final int ATTEMPTS = 3;

    static final class Reply {
        JSONObject json;
        String model;
        long inputTokens;
        long outputTokens;
    }

    private Claude() {
    }

    /** The request body: one user message, a system prompt, and the JSON schema the reply must follow. */
    static JSONObject request(String system, String user, JSONObject schema, String effort, int maxTokens)
            throws JSONException {
        JSONObject format = new JSONObject().put("type", "json_schema").put("schema", schema);
        return new JSONObject()
                .put("model", MODEL)
                .put("max_tokens", maxTokens)
                // A declined request is re-run on Anthropic's recommended fallback model inside the same call.
                .put("fallbacks", "default")
                .put("system", system)
                .put("output_config", new JSONObject().put("effort", effort).put("format", format))
                .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", user)));
    }

    static Map<String, String> headers(String apiKey) {
        Map<String, String> h = new HashMap<>();
        h.put("Content-Type", "application/json");
        h.put("x-api-key", apiKey);
        h.put("anthropic-version", VERSION);
        h.put("anthropic-beta", FALLBACK_BETA);
        return h;
    }

    /**
     * Sends the request and returns the parsed reply. Retries when the API is rate limited, overloaded or
     * unreachable, but not after a timeout: the request may still be running, and paid for, on the server.
     */
    static Reply ask(String apiKey, JSONObject request) throws IOException {
        if (apiKey == null || apiKey.isEmpty()) throw new IOException("no Claude API key");
        String body = request.toString();
        IOException last = null;
        long wait = 0;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            if (attempt > 0) pause(wait > 0 ? wait : 5000L * attempt);
            wait = 0;
            Net.Response r;
            try {
                r = Net.jsonOnce("POST", URL, headers(apiKey), body, READ_TIMEOUT_MS);
            } catch (SocketTimeoutException e) {
                throw new IOException("Claude did not answer in time", e);
            } catch (IOException e) {
                last = e;
                continue;
            }
            if (retryable(r.code) && attempt < ATTEMPTS - 1) {
                last = new IOException(errorText(r.code, r.body));
                wait = retryAfterMs(r.retryAfter);
                continue;
            }
            return parse(r.code, r.body);
        }
        throw last != null ? last : new IOException("Claude request failed");
    }

    /** The reply's JSON (from its text blocks), after checking that it finished normally. */
    static Reply parse(int code, String body) throws IOException {
        if (code != 200) throw new IOException(errorText(code, body));
        try {
            JSONObject r = new JSONObject(body);
            String stop = r.optString("stop_reason");
            if ("refusal".equals(stop)) throw new IOException("Claude declined the request");
            if ("max_tokens".equals(stop)) throw new IOException("Claude's reply was cut off");
            StringBuilder text = new StringBuilder();
            JSONArray content = r.optJSONArray("content");
            for (int i = 0; content != null && i < content.length(); i++) {
                JSONObject block = content.optJSONObject(i);
                if (block != null && "text".equals(block.optString("type"))) text.append(block.optString("text"));
            }
            Reply out = new Reply();
            out.json = new JSONObject(text.toString().trim());
            out.model = r.optString("model");
            JSONObject usage = r.optJSONObject("usage");
            if (usage != null) {
                out.inputTokens = usage.optLong("input_tokens") + usage.optLong("cache_creation_input_tokens")
                        + usage.optLong("cache_read_input_tokens");
                out.outputTokens = usage.optLong("output_tokens");
            }
            return out;
        } catch (JSONException e) {
            throw new IOException("unreadable reply from Claude: " + e.getMessage(), e);
        }
    }

    static String errorText(int code, String body) {
        String message = null;
        try {
            JSONObject error = new JSONObject(body).optJSONObject("error");
            if (error != null) message = error.optString("message", null);
        } catch (JSONException ignored) {
        }
        String what = code == 401 ? "API key rejected" : code == 429 ? "rate limited"
                : code == 529 ? "Claude is overloaded" : "HTTP " + code;
        return message == null || message.isEmpty() ? what : what + ": " + message;
    }

    private static boolean retryable(int code) {
        return code == 429 || code == 500 || code == 502 || code == 503 || code == 504 || code == 529;
    }

    private static long retryAfterMs(String header) {
        if (header == null) return 0;
        try {
            return Math.min(60_000L, (long) (Double.parseDouble(header.trim()) * 1000));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void pause(long ms) throws IOException {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }
}
