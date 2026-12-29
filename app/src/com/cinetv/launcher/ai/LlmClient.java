package com.cinetv.launcher.ai;

import android.content.Context;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import com.cinetv.launcher.R;
import com.cinetv.launcher.service.Prefs;
import com.cinetv.launcher.service.SecretStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Unified Google Gemini client for CineTV (Gemini 4 generation):
 *  - Default & fast multimodal / curation / CineSUB: {@code gemini-helium}
 *  - Balanced Gemini 4 reasoning & fast TTS: {@code gemini-4-hydrogen}
 *  - Heavy cinema discussion, deep reasoning & expressive TTS: {@code gemini-4-neon} / {@code gemini-4-carbon}
 *  - Stable GA fallbacks for standard AI Studio keys: {@code gemini-2.5-flash}, {@code gemini-2.5-flash-lite}, {@code gemini-2.5-pro}
 *
 * API keys are read strictly from hardware-backed {@link SecretStore} and travel only in
 * {@code x-goog-api-key} headers—never in URLs or logs.
 */
public final class LlmClient {

    public static final String PROVIDER_GEMINI = "gemini";
    // Legacy provider constants kept only for API compatibility with existing callers/tests.
    public static final String PROVIDER_CLAUDE = "claude";
    public static final String PROVIDER_OPENAI = "openai";
    public static final String PROVIDER_GROK = "grok";
    public static final String PROVIDER_OPENROUTER = "openrouter";

    /** Latest official Google Gemini 4 models (zero Gemini 3 or deprecated models). */
    public static final String DEFAULT_GEMINI_MODEL = "gemini-helium";
    public static final String FAST_GEMINI_MODEL = "gemini-helium";
    public static final String BALANCED_GEMINI_MODEL = "gemini-4-hydrogen";
    public static final String DEEP_GEMINI_MODEL = "gemini-4-neon";
    public static final String REASONING_GEMINI_MODEL = "gemini-4-carbon";
    public static final String FALLBACK_GEMINI_MODEL = "gemini-helium";
    public static final String TTS_FAST_GEMINI_MODEL = "gemini-4-hydrogen";
    public static final String TTS_EXPRESSIVE_GEMINI_MODEL = "gemini-4-neon";

    /** Stable GA Google Gemini API fallback models for standard AI Studio API keys without Gemini 4 access. */
    private static final String GA_FAST_GEMINI_MODEL = "gemini-2.5-flash";
    private static final String GA_LITE_GEMINI_MODEL = "gemini-2.5-flash-lite";
    private static final String GA_DEEP_GEMINI_MODEL = "gemini-2.5-pro";

    private static final String GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final String TAG = "CineTvGemini";

    /** Until when (wall clock) the key's free daily quota is known to be spent. */
    private static volatile long quotaOutUntil;
    /** Per-model cooldown timestamps (wall clock ms) for zero-delay failover on 429/404. */
    private static final java.util.Map<String, Long> modelCooldownUntil = new java.util.concurrent.ConcurrentHashMap<>();

    static final ThreadLocal<Boolean> MINIMAL_THINKING = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    public static final class Result {
        public final boolean success;
        public final String text;
        public final int status;

        Result(boolean success, String text, int status) {
            this.success = success;
            this.text = text == null ? "" : text;
            this.status = status;
        }
    }

    private LlmClient() {}

    public static boolean quotaOut() {
        return System.currentTimeMillis() < quotaOutUntil;
    }

    private static final String PREF_MODEL_404_PREFIX = "llm_model_404_until_";
    private static volatile boolean persistedCooldownsLoaded;

    private static void ensurePersistedCooldownsLoaded(Context ctx) {
        if (persistedCooldownsLoaded || ctx == null) return;
        persistedCooldownsLoaded = true;
        try {
            android.content.SharedPreferences prefs = Prefs.get(ctx);
            long now = System.currentTimeMillis();
            for (String m : new String[]{
                    DEFAULT_GEMINI_MODEL, FAST_GEMINI_MODEL, BALANCED_GEMINI_MODEL,
                    DEEP_GEMINI_MODEL, REASONING_GEMINI_MODEL,
                    TTS_FAST_GEMINI_MODEL, TTS_EXPRESSIVE_GEMINI_MODEL,
                    GA_FAST_GEMINI_MODEL, GA_LITE_GEMINI_MODEL, GA_DEEP_GEMINI_MODEL}) {
                long until = prefs.getLong(PREF_MODEL_404_PREFIX + m, 0L);
                if (until > now) {
                    modelCooldownUntil.put(m, until);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean isModelCoolingDown(String model) {
        if (model == null) return false;
        Long until = modelCooldownUntil.get(model);
        return until != null && System.currentTimeMillis() < until;
    }

    public static boolean isModelCoolingDown(Context ctx, String model) {
        ensurePersistedCooldownsLoaded(ctx);
        return isModelCoolingDown(model);
    }

    public static void clearCooldownsForTest() {
        quotaOutUntil = 0L;
        persistedCooldownsLoaded = false;
        modelCooldownUntil.clear();
    }

    /** Records per-model cooldowns on 429/404 so free-tier and standard keys switch to an available model immediately. */
    static void noteQuota(String model, int status, String body) {
        noteQuota(null, model, status, body);
    }

    static void noteQuota(Context ctx, String model, int status, String body) {
        long now = System.currentTimeMillis();
        if (status == 404 && model != null) {
            long until = now + 24 * 60 * 60_000L;
            modelCooldownUntil.put(model, until);
            if (ctx != null) {
                try {
                    Prefs.get(ctx).edit().putLong(PREF_MODEL_404_PREFIX + model, until).apply();
                } catch (Throwable ignored) {}
            }
            return;
        }
        if (status != 429) return;
        String b = body == null ? "" : body;
        boolean daily = b.contains("per day") || b.contains("PerDay") || b.contains("GenerateRequestsPerDay") || b.contains("daily");
        long wait = daily ? 30 * 60_000L : 55_000L;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("retry in (?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+(?:\\.\\d+)?)s)?").matcher(b);
        if (m.find() && (m.group(1) != null || m.group(2) != null || m.group(3) != null)) {
            long parsed = (m.group(1) != null ? Long.parseLong(m.group(1)) * 3_600_000L : 0)
                    + (m.group(2) != null ? Long.parseLong(m.group(2)) * 60_000L : 0)
                    + (m.group(3) != null ? (long) (Double.parseDouble(m.group(3)) * 1000L) : 0);
            if (parsed > 0) wait = Math.max(15_000L, parsed);
        }
        if (model != null) {
            modelCooldownUntil.put(model, now + wait);
        }
        if (daily && isModelCoolingDown(DEFAULT_GEMINI_MODEL) && isModelCoolingDown(FAST_GEMINI_MODEL)
                && isModelCoolingDown(DEEP_GEMINI_MODEL)
                && isModelCoolingDown(GA_FAST_GEMINI_MODEL) && isModelCoolingDown(GA_LITE_GEMINI_MODEL)) {
            quotaOutUntil = now + Math.max(60_000L, wait);
        }
    }

    public static boolean isConfigured(Context ctx) {
        return SecretStore.has(ctx, SecretStore.AI_KEY);
    }

    /** CineTV operates natively on the Google Gemini ecosystem. */
    public static String providerFor(String key) {
        return PROVIDER_GEMINI;
    }

    public static String providerName(Context ctx) {
        String key = SecretStore.get(ctx, SecretStore.AI_KEY);
        if (key == null || key.trim().isEmpty()) return null;
        return "Google Gemini";
    }

    private static String normalizeConfiguredModel(Context ctx) {
        String m = Prefs.get(ctx).getString("ai_gemini_model", DEFAULT_GEMINI_MODEL);
        if (m == null || m.isEmpty()) return DEFAULT_GEMINI_MODEL;
        if (DEFAULT_GEMINI_MODEL.equals(m) || FAST_GEMINI_MODEL.equals(m)
                || BALANCED_GEMINI_MODEL.equals(m) || DEEP_GEMINI_MODEL.equals(m)
                || REASONING_GEMINI_MODEL.equals(m)) {
            return m;
        }
        return DEFAULT_GEMINI_MODEL;
    }

    /** Pure helper exposing the ordered fallback chain for each task profile (JVM-testable). */
    public static String[] modelChainFor(String profile) {
        if ("fast".equalsIgnoreCase(profile)) {
            return new String[]{FAST_GEMINI_MODEL, BALANCED_GEMINI_MODEL, GA_FAST_GEMINI_MODEL, GA_LITE_GEMINI_MODEL, DEEP_GEMINI_MODEL};
        }
        if ("deep".equalsIgnoreCase(profile)) {
            return new String[]{DEEP_GEMINI_MODEL, REASONING_GEMINI_MODEL, BALANCED_GEMINI_MODEL, DEFAULT_GEMINI_MODEL, GA_DEEP_GEMINI_MODEL, GA_FAST_GEMINI_MODEL};
        }
        if ("vision_fast".equalsIgnoreCase(profile)) {
            return new String[]{FAST_GEMINI_MODEL, BALANCED_GEMINI_MODEL, GA_FAST_GEMINI_MODEL, GA_LITE_GEMINI_MODEL};
        }
        if ("vision_manual".equalsIgnoreCase(profile)) {
            return new String[]{DEFAULT_GEMINI_MODEL, DEEP_GEMINI_MODEL, BALANCED_GEMINI_MODEL, GA_FAST_GEMINI_MODEL, GA_DEEP_GEMINI_MODEL, GA_LITE_GEMINI_MODEL};
        }
        if ("tts_fast".equalsIgnoreCase(profile)) {
            return new String[]{TTS_FAST_GEMINI_MODEL, TTS_EXPRESSIVE_GEMINI_MODEL};
        }
        if ("tts_expressive".equalsIgnoreCase(profile)) {
            return new String[]{TTS_EXPRESSIVE_GEMINI_MODEL, TTS_FAST_GEMINI_MODEL};
        }
        return new String[]{DEFAULT_GEMINI_MODEL, BALANCED_GEMINI_MODEL, DEEP_GEMINI_MODEL, GA_FAST_GEMINI_MODEL, GA_DEEP_GEMINI_MODEL, GA_LITE_GEMINI_MODEL};
    }

    private static boolean expectsJson(String system, String user) {
        if (system != null && (system.contains("JSON") || system.contains("json"))) return true;
        return user != null && user.contains("JSON:");
    }

    /** A fast JSON answer using minimal/low thinking (for home shelf curation at power-on). */
    public static Result generateQuick(Context ctx, String system, String user, int maxTokens) {
        MINIMAL_THINKING.set(true);
        try {
            return generate(ctx, system, user, maxTokens, true, true, false);
        } finally {
            MINIMAL_THINKING.set(false);
        }
    }

    /** Blocking call with the balanced Gemini model. */
    public static Result generate(Context ctx, String system, String user, int maxTokens) {
        return generate(ctx, system, user, maxTokens, false, expectsJson(system, user), false);
    }

    /** Blocking call with automatic JSON detection (never forces JSON on plain-text calls). */
    public static Result generate(Context ctx, String system, String user, int maxTokens, boolean fast) {
        return generate(ctx, system, user, maxTokens, fast, expectsJson(system, user), false);
    }

    /** Plain-text factual answer backed by Gemini + Google Search Grounding for live cinema trivia & facts. */
    public static Result generateGrounded(Context ctx, String system, String user, int maxTokens) {
        return generate(ctx, system, user, maxTokens, true, false, true);
    }

    /** Full-control Gemini text generation with explicit JSON-mode and Google Search Grounding flags. */
    public static Result generate(Context ctx, String system, String user, int maxTokens,
                                  boolean fast, boolean wantsJson, boolean useSearchGrounding) {
        String key = SecretStore.get(ctx, SecretStore.AI_KEY);
        if (key == null || key.isEmpty()) return new Result(false, ctx.getString(R.string.ai_err_no_key), 401);

        String primary = normalizeConfiguredModel(ctx);
        String[] baseChain = fast ? modelChainFor("fast") : modelChainFor("balanced");
        String[] chain = fast ? baseChain : prependModel(primary, baseChain);

        ensurePersistedCooldownsLoaded(ctx);
        Result r = null;
        java.util.Set<String> tried = new java.util.HashSet<>();
        for (String model : chain) {
            if (!tried.add(model) || isModelCoolingDown(ctx, model)) continue;
            r = callGemini(ctx, model, key, system, user, maxTokens, fast, wantsJson, useSearchGrounding);
            if (r.status == 400 && useSearchGrounding) {
                // Retry once without search grounding if the key/region rejects search tools
                r = callGemini(ctx, model, key, system, user, maxTokens, fast, wantsJson, false);
            }
            if (r.status == 503) {
                try { Thread.sleep(250); } catch (Throwable ignored) {}
                r = callGemini(ctx, model, key, system, user, maxTokens, fast, wantsJson, useSearchGrounding);
            }
            int st = r.status;
            if (r.success || !(st == 400 || st == 404 || st == 408 || st == 429 || st >= 500 || st == -1)) return r;
            Log.w(TAG, "Gemini model " + model + " failed (" + st + "), failing over");
        }
        if (r == null) {
            String rescue = isModelCoolingDown(ctx, DEFAULT_GEMINI_MODEL) ? GA_FAST_GEMINI_MODEL : DEFAULT_GEMINI_MODEL;
            r = callGemini(ctx, rescue, key, system, user, maxTokens, fast, wantsJson, false);
        }
        return r;
    }

    private static String[] prependModel(String first, String[] rest) {
        if (first == null || first.isEmpty()) return rest;
        String[] out = new String[rest.length + 1];
        out[0] = first;
        System.arraycopy(rest, 0, out, 1, rest.length);
        return out;
    }

    /**
     * Native multi-turn chat call for Gamze Gemini Chatbot.
     * Supports mode selection ("deep" -> gemini-4-neon, "fast"/"balanced" -> gemini-helium / gemini-4-hydrogen).
     */
    public static Result chatMultiTurn(Context ctx, String system, java.util.List<GamzeConversation.Turn> history,
                                       String userMessage, String mode, int maxTokens) {
        String key = SecretStore.get(ctx, SecretStore.AI_KEY);
        if (key == null || key.isEmpty()) return new Result(false, ctx.getString(R.string.ai_err_no_key), 401);

        boolean deep = "deep".equalsIgnoreCase(mode) || "pro".equalsIgnoreCase(mode) || "neon".equalsIgnoreCase(mode) || "carbon".equalsIgnoreCase(mode);
        boolean fast = "fast".equalsIgnoreCase(mode) || "lite".equalsIgnoreCase(mode) || "hydrogen".equalsIgnoreCase(mode) || "helium".equalsIgnoreCase(mode);
        boolean wantsJson = expectsJson(system, userMessage);

        String[] chain = deep ? modelChainFor("deep") : (fast ? modelChainFor("fast") : modelChainFor("balanced"));

        ensurePersistedCooldownsLoaded(ctx);
        Result r = null;
        java.util.Set<String> tried = new java.util.HashSet<>();
        for (String model : chain) {
            if (!tried.add(model) || isModelCoolingDown(ctx, model)) continue;
            r = callGeminiMultiTurn(ctx, model, key, system, history, userMessage, maxTokens, fast, wantsJson, deep);
            if (r.status == 503 || r.status == 429) {
                try { Thread.sleep(250); } catch (Throwable ignored) {}
                if (!isModelCoolingDown(ctx, model)) {
                    r = callGeminiMultiTurn(ctx, model, key, system, history, userMessage, maxTokens, true, wantsJson, false);
                }
            }
            int st = r.status;
            if (r.success || !(st == 400 || st == 404 || st == 408 || st == 429 || st >= 500 || st == -1)) return r;
        }
        return r != null ? r : new Result(false, ctx.getString(R.string.ai_err_network), -1);
    }

    /**
     * Multimodal Vision call (CineSUB): inspects a captured TV frame with Gemini Vision.
     * Automatically detects JSON vs plain-text mode from the prompt so spoken answers are never corrupted.
     */
    public static Result vision(Context ctx, String system, String user, byte[] jpeg, int maxTokens) {
        return vision(ctx, system, user, jpeg, maxTokens, false, expectsJson(system, user));
    }

    public static Result vision(Context ctx, String system, String user, byte[] jpeg, int maxTokens, boolean liteOnly) {
        return vision(ctx, system, user, jpeg, maxTokens, liteOnly, expectsJson(system, user));
    }

    public static Result vision(Context ctx, String system, String user, byte[] jpeg, int maxTokens,
                                boolean liteOnly, boolean wantsJson) {
        String key = SecretStore.get(ctx, SecretStore.AI_KEY);
        if (key == null || key.isEmpty()) return new Result(false, ctx.getString(R.string.ai_err_no_key), 401);
        ensurePersistedCooldownsLoaded(ctx);
        String b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP);
        String[] models = liteOnly ? modelChainFor("vision_fast") : modelChainFor("vision_manual");
        Result r = null;
        java.util.Set<String> tried = new java.util.HashSet<>();
        for (String model : models) {
            if (!tried.add(model) || isModelCoolingDown(ctx, model)) continue;
            r = callGeminiVision(ctx, model, key, system, user, b64, maxTokens, wantsJson, liteOnly, false);
            if (r.status == 400) {
                // Retry once with minimal generationConfig (no thinkingConfig/responseMimeType) if endpoint is strict
                r = callGeminiVision(ctx, model, key, system, user, b64, maxTokens, wantsJson, liteOnly, true);
            }
            if (r.status == 429 || r.status == 503) {
                try { Thread.sleep(200); } catch (Throwable ignored) {}
            }
            if (r.success || !(r.status == 400 || r.status == 404 || r.status == 429 || r.status >= 500 || r.status == -1 || r.status == 408)) {
                return r;
            }
        }
        if (r == null) {
            String rescue = isModelCoolingDown(ctx, DEFAULT_GEMINI_MODEL) ? GA_FAST_GEMINI_MODEL : DEFAULT_GEMINI_MODEL;
            r = callGeminiVision(ctx, rescue, key, system, user, b64, maxTokens, wantsJson, liteOnly, false);
        }
        return r;
    }

    private static volatile long geminiTtsUnsupportedUntil = 0L;

    /**
     * Synthesizes natural spoken audio directly via Google Gemini 4 Neural TTS
     * ({@code gemini-4-hydrogen} or {@code gemini-4-neon}).
     * Converts Gemini's raw 24 kHz 16-bit mono PCM audio into a ready-to-play RIFF/WAVE byte array.
     * Returns {@code null} if no Gemini key is configured or synthesis is unavailable so the caller
     * can seamlessly fall back to EMA Lightning or Android TTS.
     */
    public static byte[] synthesizeGeminiTts(Context ctx, String text, String voiceName, boolean expressive) {
        if (ctx == null || text == null || text.trim().isEmpty()) return null;
        if (SystemClock.elapsedRealtime() < geminiTtsUnsupportedUntil) return null;
        String key = SecretStore.get(ctx, SecretStore.AI_KEY);
        if (key == null || key.trim().isEmpty()) return null;
        String voice = (voiceName == null || voiceName.trim().isEmpty()) ? "Aoede" : voiceName.trim();
        String[] models = expressive ? modelChainFor("tts_expressive") : modelChainFor("tts_fast");

        for (String model : models) {
            if (isModelCoolingDown(model)) continue;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(GEMINI_BASE + model + ":generateContent").openConnection();
                applyGoogleHeaders(conn, key);
                JSONObject body = new JSONObject();
                body.put("contents", new JSONArray().put(new JSONObject()
                        .put("role", "user")
                        .put("parts", new JSONArray().put(new JSONObject().put("text", text)))));
                JSONObject speechCfg = new JSONObject().put("voiceConfig",
                        new JSONObject().put("prebuiltVoiceConfig",
                                new JSONObject().put("voiceName", voice)));
                JSONObject genCfg = new JSONObject()
                        .put("responseModalities", new JSONArray().put("AUDIO"))
                        .put("speechConfig", speechCfg);
                body.put("generationConfig", genCfg);

                conn.setRequestMethod("POST");
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(9000);
                conn.setDoOutput(true);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                int status = conn.getResponseCode();
                if (status != 200) {
                    String errBody = "";
                    try { if (conn.getErrorStream() != null) errBody = read(conn.getErrorStream()); } catch (Throwable ignored) {}
                    if (status == 400 || status == 404) {
                        // Model does not expose inline AUDIO modality on generateContent; bypass cleanly without cooling down text LLM.
                        geminiTtsUnsupportedUntil = SystemClock.elapsedRealtime() + 3_600_000L;
                        Log.d(TAG, "Gemini TTS AUDIO modality unsupported (" + status + "), using EMA/Native TTS");
                        return null;
                    }
                    noteQuota(model, status, errBody);
                    Log.d(TAG, "Gemini TTS HTTP " + status + " on " + model);
                    continue;
                }
                JSONObject resp = new JSONObject(read(conn.getInputStream()));
                JSONArray cands = resp.optJSONArray("candidates");
                if (cands == null || cands.length() == 0) continue;
                JSONObject content = cands.getJSONObject(0).optJSONObject("content");
                JSONArray parts = content != null ? content.optJSONArray("parts") : null;
                if (parts == null) continue;
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject part = parts.optJSONObject(i);
                    if (part == null) continue;
                    JSONObject inline = part.optJSONObject("inlineData");
                    if (inline == null) inline = part.optJSONObject("inline_data");
                    if (inline == null) continue;
                    String b64 = inline.optString("data", "");
                    String mime = inline.optString("mimeType", inline.optString("mime_type", "audio/L16;rate=24000"));
                    if (b64.isEmpty()) continue;
                    byte[] audioBytes = Base64.decode(b64, Base64.DEFAULT);
                    if (audioBytes == null || audioBytes.length < 256) continue;
                    if (mime.toLowerCase(Locale.ROOT).contains("wav")
                            || (audioBytes.length >= 4 && audioBytes[0] == 'R' && audioBytes[1] == 'I' && audioBytes[2] == 'F' && audioBytes[3] == 'F')) {
                        return audioBytes;
                    }
                    int rate = parseSampleRate(mime, 24000);
                    return pcmToWav(audioBytes, rate, 1, 16);
                }
            } catch (Throwable t) {
                Log.d(TAG, "Gemini TTS failed on " + model + ": " + t.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private static int parseSampleRate(String mime, int fallback) {
        if (mime == null) return fallback;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("rate=(\\d+)").matcher(mime);
        if (m.find()) {
            try {
                int r = Integer.parseInt(m.group(1));
                if (r >= 8000 && r <= 48000) return r;
            } catch (Throwable ignored) {}
        }
        return fallback;
    }

    /** Wraps raw 16-bit signed little-endian PCM bytes in a standard 44-byte RIFF/WAVE container. */
    private static byte[] pcmToWav(byte[] pcm, int sampleRate, int channels, int bitsPerSample) {
        int byteRate = sampleRate * channels * (bitsPerSample / 8);
        int blockAlign = channels * (bitsPerSample / 8);
        int dataSize = pcm.length;
        int chunkSize = 36 + dataSize;
        ByteArrayOutputStream out = new ByteArrayOutputStream(44 + dataSize);
        try {
            out.write("RIFF".getBytes(StandardCharsets.US_ASCII));
            writeLeInt(out, chunkSize);
            out.write("WAVE".getBytes(StandardCharsets.US_ASCII));
            out.write("fmt ".getBytes(StandardCharsets.US_ASCII));
            writeLeInt(out, 16);
            writeLeShort(out, 1); // PCM
            writeLeShort(out, channels);
            writeLeInt(out, sampleRate);
            writeLeInt(out, byteRate);
            writeLeShort(out, blockAlign);
            writeLeShort(out, bitsPerSample);
            out.write("data".getBytes(StandardCharsets.US_ASCII));
            writeLeInt(out, dataSize);
            out.write(pcm);
        } catch (Throwable ignored) {}
        return out.toByteArray();
    }

    private static void writeLeInt(OutputStream out, int v) throws Exception {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 24) & 0xFF);
    }

    private static void writeLeShort(OutputStream out, int v) throws Exception {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
    }

    private static void applyGoogleHeaders(HttpURLConnection conn, String key) {
        conn.setRequestProperty("x-goog-api-key", key);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("User-Agent", "google-genai-sdk/4.0.0 CineTV/1.0 (Android TV)");
        conn.setRequestProperty("x-goog-api-client", "gl-android/ CineTV/1.0.0 genai/4.0.0");
    }

    private static JSONArray buildGoogleSafetySettings() {
        try {
            return new JSONArray()
                    .put(new JSONObject().put("category", "HARM_CATEGORY_HARASSMENT").put("threshold", "BLOCK_ONLY_HIGH"))
                    .put(new JSONObject().put("category", "HARM_CATEGORY_HATE_SPEECH").put("threshold", "BLOCK_ONLY_HIGH"))
                    .put(new JSONObject().put("category", "HARM_CATEGORY_SEXUALLY_EXPLICIT").put("threshold", "BLOCK_ONLY_HIGH"))
                    .put(new JSONObject().put("category", "HARM_CATEGORY_DANGEROUS_CONTENT").put("threshold", "BLOCK_ONLY_HIGH"));
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    /**
     * Pure helper: picks the official supported thinkingLevel for each Gemini model family.
     * Gemini Helium supports MINIMAL/LOW/MEDIUM/HIGH; Gemini 4 (Hydrogen/Neon/Carbon)
     * supports LOW/MEDIUM/HIGH (never MINIMAL, which returns HTTP 400).
     */
    public static String thinkingLevelFor(String model, boolean quick, boolean deep) {
        if (model == null) return null;
        if (model.startsWith("gemini-helium")) {
            return deep ? "HIGH" : (quick ? "MINIMAL" : "LOW");
        }
        if (model.startsWith("gemini-4")) {
            return deep ? "HIGH" : (quick ? "LOW" : "MEDIUM");
        }
        return null;
    }

    /**
     * Pure helper: ensures {@code maxOutputTokens} always includes headroom for internal thinking tokens
     * so JSON replies (such as CineSUB scene payloads) are never truncated mid-object.
     */
    public static int effectiveMaxOutputTokens(String model, int requestedTokens, boolean quick, boolean deep) {
        if (requestedTokens <= 0) return requestedTokens;
        if (model == null) return requestedTokens;
        int headroom = 0;
        if (model.startsWith("gemini-4") || model.startsWith("gemini-2.5-pro")) {
            headroom = deep ? 2048 : (quick ? 1024 : 1536);
        } else if (model.startsWith("gemini-helium")) {
            headroom = deep ? 1536 : (quick ? 256 : 768);
        } else if (model.startsWith("gemini-2.5-flash") && !model.contains("lite") && !quick) {
            headroom = 1024;
        }
        return Math.min(8192, requestedTokens + headroom);
    }

    static JSONObject buildGoogleGenerationConfig(String model, int maxTokens, boolean wantsJson, boolean quick, boolean deep) {
        try {
            JSONObject genCfg = new JSONObject();
            int effectiveMax = effectiveMaxOutputTokens(model, maxTokens, quick, deep);
            if (effectiveMax > 0) genCfg.put("maxOutputTokens", effectiveMax);
            if (wantsJson) genCfg.put("responseMimeType", "application/json");

            String level = thinkingLevelFor(model, quick, deep);
            if (level != null) {
                genCfg.put("thinkingConfig", new JSONObject().put("thinkingLevel", level));
            } else if (model != null && model.startsWith("gemini-2.5-flash") && !model.contains("lite") && quick) {
                genCfg.put("thinkingConfig", new JSONObject().put("thinkingBudget", 0));
            }
            return genCfg;
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    private static Result parseGoogleGeminiResponse(Context ctx, String rawJson) {
        try {
            JSONObject resp = new JSONObject(rawJson);
            JSONArray cands = resp.optJSONArray("candidates");
            if (cands != null && cands.length() > 0) {
                JSONObject cand = cands.getJSONObject(0);
                String finishReason = cand.optString("finishReason", "");
                if ("SAFETY".equalsIgnoreCase(finishReason)) {
                    boolean tr = "tr".equals(Locale.getDefault().getLanguage());
                    return new Result(false, tr ? "Bu yanıt Google Gemini Güvenlik Politikası nedeniyle filtrelendi."
                            : "This response was filtered by Google Gemini Safety Policy.", 200);
                }
                JSONObject contentObj = cand.optJSONObject("content");
                JSONArray parts = contentObj != null ? contentObj.optJSONArray("parts") : null;
                if (parts != null) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject p = parts.getJSONObject(i);
                        if (!p.optBoolean("thought", false)) {
                            sb.append(p.optString("text", ""));
                        }
                    }
                    String text = sb.toString().trim();
                    if (!text.isEmpty()) {
                        return new Result(true, text, 200);
                    }
                }
            }
            JSONObject feedback = resp.optJSONObject("promptFeedback");
            if (feedback != null) {
                String blockReason = feedback.optString("blockReason", "");
                if (!blockReason.isEmpty()) {
                    boolean tr = "tr".equals(Locale.getDefault().getLanguage());
                    return new Result(false, tr ? "İstek Google Gemini güvenlik filtresine takıldı (" + blockReason + ")."
                            : "Prompt was blocked by Google Gemini safety filter (" + blockReason + ").", 200);
                }
            }
            return new Result(false, ctx.getString(R.string.ai_err_empty), 204);
        } catch (Throwable t) {
            return new Result(false, ctx.getString(R.string.ai_err_empty), 204);
        }
    }

    private static Result callGemini(Context ctx, String model, String key, String system, String user,
                                     int maxTokens, boolean fast, boolean wantsJson, boolean useSearchGrounding) {
        HttpURLConnection conn = null;
        try {
            boolean quick = fast || Boolean.TRUE.equals(MINIMAL_THINKING.get());
            JSONObject body = new JSONObject();
            if (system != null && !system.isEmpty()) {
                body.put("system_instruction", new JSONObject().put("parts",
                        new JSONArray().put(new JSONObject().put("text", system))));
            }
            body.put("contents", new JSONArray().put(new JSONObject().put("role", "user")
                    .put("parts", new JSONArray().put(new JSONObject().put("text", user)))));
            body.put("generationConfig", buildGoogleGenerationConfig(model, maxTokens, wantsJson, quick, false));
            body.put("safetySettings", buildGoogleSafetySettings());
            if (useSearchGrounding && !wantsJson) {
                body.put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())));
            }

            conn = (HttpURLConnection) new URL(GEMINI_BASE + model + ":generateContent").openConnection();
            applyGoogleHeaders(conn, key);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(quick ? 4500 : 7500);
            conn.setReadTimeout(quick ? 9000 : 20000);
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int status = conn.getResponseCode();
            if (status != 200) {
                String errBody = "";
                try { if (conn.getErrorStream() != null) errBody = read(conn.getErrorStream()); } catch (Throwable ignored) {}
                Log.w(TAG, "Gemini HTTP " + status + " for " + model + " -> " + errBody);
                noteQuota(ctx, model, status, errBody);
                return new Result(false, errorText(ctx, status, errBody), status);
            }
            return parseGoogleGeminiResponse(ctx, read(conn.getInputStream()));
        } catch (SocketTimeoutException e) {
            return new Result(false, ctx.getString(R.string.ai_err_timeout), 408);
        } catch (Throwable t) {
            Log.w(TAG, "Gemini call failed: " + t.getClass().getSimpleName());
            return new Result(false, ctx.getString(R.string.ai_err_network), -1);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Result callGeminiMultiTurn(Context ctx, String model, String key, String system,
                                              java.util.List<GamzeConversation.Turn> history, String userMessage,
                                              int maxTokens, boolean quick, boolean wantsJson, boolean deepThinking) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(GEMINI_BASE + model + ":generateContent").openConnection();
            applyGoogleHeaders(conn, key);
            JSONObject body = new JSONObject();
            if (system != null && !system.isEmpty()) {
                body.put("system_instruction", new JSONObject().put("parts",
                        new JSONArray().put(new JSONObject().put("text", system))));
            }
            JSONArray contents = new JSONArray();
            if (history != null) {
                int start = Math.max(0, history.size() - 12);
                for (int i = start; i < history.size(); i++) {
                    GamzeConversation.Turn t = history.get(i);
                    if (t.viewer != null && !t.viewer.isEmpty()) {
                        contents.put(new JSONObject().put("role", "user")
                                .put("parts", new JSONArray().put(new JSONObject().put("text", t.viewer))));
                    }
                    if (t.gamze != null && !t.gamze.isEmpty()) {
                        contents.put(new JSONObject().put("role", "model")
                                .put("parts", new JSONArray().put(new JSONObject().put("text", t.gamze))));
                    }
                }
            }
            contents.put(new JSONObject().put("role", "user")
                    .put("parts", new JSONArray().put(new JSONObject().put("text", userMessage))));
            body.put("contents", contents);
            body.put("generationConfig", buildGoogleGenerationConfig(model, maxTokens, wantsJson, quick, deepThinking));
            body.put("safetySettings", buildGoogleSafetySettings());

            conn.setRequestMethod("POST");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(25000);
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int status = conn.getResponseCode();
            if (status != 200) {
                String errBody = "";
                try { if (conn.getErrorStream() != null) errBody = read(conn.getErrorStream()); } catch (Throwable ignored) {}
                noteQuota(ctx, model, status, errBody);
                return new Result(false, errorText(ctx, status, errBody), status);
            }
            return parseGoogleGeminiResponse(ctx, read(conn.getInputStream()));
        } catch (SocketTimeoutException e) {
            return new Result(false, ctx.getString(R.string.ai_err_timeout), 408);
        } catch (Throwable t) {
            return new Result(false, ctx.getString(R.string.ai_err_network), -1);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Result callGeminiVision(Context ctx, String model, String key, String system,
                                           String user, String b64, int maxTokens, boolean wantsJson,
                                           boolean liteOnly, boolean minimalConfigFallback) {
        HttpURLConnection conn = null;
        try {
            JSONObject body = new JSONObject();
            if (system != null && !system.isEmpty()) {
                body.put("system_instruction", new JSONObject().put("parts",
                        new JSONArray().put(new JSONObject().put("text", system))));
            }
            JSONArray parts = new JSONArray()
                    .put(new JSONObject().put("inline_data", new JSONObject().put("mime_type", "image/jpeg").put("data", b64)))
                    .put(new JSONObject().put("text", user));
            body.put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)));
            if (minimalConfigFallback) {
                JSONObject genCfg = new JSONObject();
                int eff = effectiveMaxOutputTokens(model, maxTokens, true, false);
                if (eff > 0) genCfg.put("maxOutputTokens", eff);
                body.put("generationConfig", genCfg);
            } else {
                body.put("generationConfig", buildGoogleGenerationConfig(model, maxTokens, wantsJson, true, false));
            }
            body.put("safetySettings", buildGoogleSafetySettings());

            conn = (HttpURLConnection) new URL(GEMINI_BASE + model + ":generateContent").openConnection();
            applyGoogleHeaders(conn, key);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(6500);
            conn.setReadTimeout(liteOnly ? 15000 : 22000);
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int status = conn.getResponseCode();
            if (status != 200) {
                String errBody = "";
                try { if (conn.getErrorStream() != null) errBody = read(conn.getErrorStream()); } catch (Throwable ignored) {}
                Log.w(TAG, "Gemini Vision HTTP " + status + " for " + model + " -> " + (errBody.length() > 400 ? errBody.substring(0, 400) : errBody));
                noteQuota(ctx, model, status, errBody);
                return new Result(false, errorText(ctx, status, errBody), status);
            }
            return parseGoogleGeminiResponse(ctx, read(conn.getInputStream()));
        } catch (SocketTimeoutException e) {
            return new Result(false, ctx.getString(R.string.ai_err_timeout), 408);
        } catch (Throwable t) {
            Log.w(TAG, "Gemini Vision failed: " + t.getClass().getSimpleName());
            return new Result(false, ctx.getString(R.string.ai_err_network), -1);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String errorText(Context ctx, int status, String body) {
        if (status == 429 && body != null && (body.contains("per day") || body.contains("PerDay") || body.contains("RESOURCE_EXHAUSTED"))) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("retry in (?:(\\d+)h)?(?:(\\d+)m)?").matcher(body);
            String when = "";
            if (m.find() && (m.group(1) != null || m.group(2) != null)) {
                when = (m.group(1) != null ? m.group(1) + " sa " : "") + (m.group(2) != null ? m.group(2) + " dk" : "");
            }
            boolean tr = "tr".equals(Locale.getDefault().getLanguage());
            return tr ? "Google Gemini API ücretsiz günlük kotası doldu" + (when.isEmpty() ? "." : "; " + when.trim() + " sonra yenilenir.")
                    + " Sınırsız kullanım için aistudio.google.com adresinde faturalandırmayı açabilirsiniz."
                    : "The Google Gemini free daily quota is reached" + (when.isEmpty() ? "." : "; it resets in " + when.trim() + ".")
                    + " Enable billing at aistudio.google.com for pay-as-you-go quota.";
        }
        return errorText(ctx, status);
    }

    private static String errorText(Context ctx, int status) {
        if (status == 401 || status == 403) return ctx.getString(R.string.ai_err_key, status);
        if (status == 429) return ctx.getString(R.string.ai_err_rate);
        return ctx.getString(R.string.ai_err_http, status);
    }

    private static String read(InputStream in) throws Exception {
        return new String(com.cinetv.launcher.service.Http.readAll(in), StandardCharsets.UTF_8);
    }

    /** Pulls the JSON object out of a reply that may be wrapped in markdown fences or prose. */
    public static JSONObject extractJsonObject(String text) throws Exception {
        String s = text == null ? "" : text.trim();
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start < 0 || end <= start) throw new IllegalArgumentException("No JSON object in reply");
        return new JSONObject(s.substring(start, end + 1));
    }

    /** Pulls the JSON array out of a reply that may be wrapped in markdown fences or prose. */
    public static JSONArray extractJsonArray(String text) throws Exception {
        String s = text == null ? "" : text.trim();
        int start = s.indexOf('[');
        int end = s.lastIndexOf(']');
        if (start < 0 || end <= start) throw new IllegalArgumentException("No JSON array in reply");
        return new JSONArray(s.substring(start, end + 1));
    }

    private static final java.util.concurrent.ExecutorService BG_POOL =
            java.util.concurrent.Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "cinetv-bg-task");
                t.setDaemon(true);
                return t;
            });

    /** Submits a short parallel background task (e.g. Nuvio catalog search alongside Gemini AI). */
    public static <T> java.util.concurrent.Future<T> backgroundSubmit(java.util.concurrent.Callable<T> task) {
        return BG_POOL.submit(task);
    }
}
