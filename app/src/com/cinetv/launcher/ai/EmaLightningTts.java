package com.cinetv.launcher.ai;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import com.cinetv.launcher.service.Prefs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Gamze's voice: Turkish neural speech from {@code github.com/canberk7/ema-lightning}
 * ({@code canberkkkkkk/ema-lightning}, 48 kHz flow matching), synthesised directly for every CineTV
 * device with multi-space failover and Android native TTS as an offline emergency safety net.
 *
 * <ul>
 *   <li><b>Talks like a person, not a page:</b> a reply is split into sentences and synthesised in parallel;
 *       the first sentence plays as soon as it is ready while the remaining sentences finish in the background.</li>
 *   <li><b>Instant fillers &amp; game pre-warming:</b> short phrases and game announcements are synthesised ahead of time
 *       and cached on disk so they play with zero latency.</li>
 *   <li><b>Knows when she's done:</b> {@link #speak(Context, CharSequence, Runnable)} calls back after
 *       the last word, so a question can reopen the microphone or advance the game.</li>
 * </ul>
 */
public final class EmaLightningTts {

    private static final String TAG = "CineTvEmaTts";
    public static final String SOURCE_REPO_URL = "https://github.com/canberk7/ema-lightning";
    public static final String MODEL_ID = "canberkkkkkk/ema-lightning";
    public static final String MODEL_URL = "https://huggingface.co/canberkkkkkk/ema-lightning";

    /** Official EMA Lightning Space from canberk7/ema-lightning (ZeroGPU, native 48 kHz). */
    public static final String OFFICIAL_SPACE = "https://canberkkkkkk-ema-lightning.hf.space/gradio_api/call/synthesize";
    /** Fast CPU mirror with zero GPU quota limit (48 kHz). */
    private static final String MIRROR_CPU_SPACE = "https://mrfakename-ema-lightning.hf.space/gradio_api/call/speak";
    /** Secondary ZeroGPU backup mirror (48 kHz). */
    private static final String MIRROR_BACKUP_SPACE = "https://yavuzmtr-ema-lightning.hf.space/gradio_api/call/speak";

    private static final String[] SPACE_URLS = {MIRROR_CPU_SPACE, OFFICIAL_SPACE, MIRROR_BACKUP_SPACE};
    private static final boolean[] SPACE_OFFICIAL = {false, true, false};
    /** Short cooldown so a transient HF Space hiccup never locks out EMA-Lightning for a full minute. */
    public static final long SKIP_FAILED_MS = 15_000L;
    private static final long[] SPACE_FAILED_AT = {-SKIP_FAILED_MS, -SKIP_FAILED_MS, -SKIP_FAILED_MS};
    /** Dedicated thread pool for hedged parallel Space racing so synthesis never stalls behind a slow Space. */
    private static final ExecutorService SPACE_RACE = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "cinetv-ema-race");
        t.setDaemon(true);
        return t;
    });

    /**
     * Pure deterministic Space ordering helper: returns healthy Spaces first (in priority order),
     * followed by cooled-down Spaces sorted by oldest failure first. Never returns empty so live speech
     * always gives EMA-Lightning a fresh attempt instead of immediately dropping to Android default TTS.
     */
    public static int[] selectCandidateSpaceIndices(long[] failedAtMs, long nowMs, long cooldownMs) {
        if (failedAtMs == null || failedAtMs.length == 0) return new int[0];
        int n = failedAtMs.length;
        int[] order = new int[n];
        int pos = 0;
        List<Integer> cooled = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            long age = nowMs - failedAtMs[i];
            if (age >= cooldownMs) {
                order[pos++] = i;
            } else {
                cooled.add(i);
            }
        }
        cooled.sort(Comparator.comparingLong(idx -> failedAtMs[idx]));
        for (int idx : cooled) {
            order[pos++] = idx;
        }
        return order;
    }

    public static final int SAMPLE_RATE = 48000;
    private static final int MAX_CACHE_FILES = 128;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Synthesis orchestration runs here; never shared with background pre-warming so speech never queues behind prewarm. */
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cinetv-gamze-voice");
        t.setPriority(Thread.NORM_PRIORITY);
        return t;
    });
    /** Background low-priority pre-warming executor, completely isolated from live speech playback. */
    private static final ExecutorService PREWARM = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cinetv-tts-prewarm");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final AtomicInteger GENERATION = new AtomicInteger(0);
    private static final Object PLAYER_LOCK = new Object();
    private static MediaPlayer activePlayer;
    private static volatile boolean speaking;
    private static volatile Runnable activeMeterRunnable;
    private static volatile float smoothedEnergy = 0f;

    // AudioFocus transient ducking (API 23-25 & API 26+) so trailers/background video lower cleanly while Gamze speaks
    private static final Object FOCUS_LOCK = new Object();
    private static AudioManager focusAudioManager;
    private static Object focusRequestObj; // android.media.AudioFocusRequest on API 26+
    private static final AudioManager.OnAudioFocusChangeListener FOCUS_LISTENER = change -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            stop();
        }
    };

    // Offline safety net: Android native TextToSpeech (used only if EMA Lightning remote synthesis fails/offline)
    private static final Object NATIVE_LOCK = new Object();
    private static volatile TextToSpeech nativeTts;
    private static volatile boolean nativeReady;
    private static volatile CountDownLatch nativeInitLatch;

    /** What Gamze says while she thinks; synthesised once and kept. */
    public static final String[] FILLERS_TR = {"Hemen bakıyorum.", "Bir saniye, rafları tarıyorum.", "Hmm, güzel soru, hemen bakayım.",
            "Tamam, hemen açıyorum.", "Şuna bir göz atayım.", "Harika fikir, hemen buluyorum.", "Tamamdır, senin için araştırıyorum."};

    /** Returns configured speech speed (0.85x .. 1.30x, default 1.0x). */
    public static float speechSpeed(Context ctx) {
        if (ctx == null) return 1.0f;
        float v = Prefs.get(ctx).getFloat("tts_speed", 1.0f);
        return Math.max(0.85f, Math.min(1.30f, v));
    }

    /** Returns voice engine mode: "ema" (canberk7/ema-lightning, default) or "system" (offline TV TTS). */
    public static String engineMode(Context ctx) {
        if (ctx == null) return "ema";
        String m = Prefs.get(ctx).getString("tts_engine", "ema");
        if ("system".equalsIgnoreCase(m)) return "system";
        return "ema";
    }

    /**
     * Strict engine routing policy: Android's default system TTS is ONLY allowed when the user
     * explicitly chose {@code "system"} in Settings. In {@code "ema"} mode, CineTV never silently
     * switches to Android's robotic default voice on transient network/Space hiccups.
     */
    public static boolean shouldUseNativeSystemTts(String engineMode) {
        return "system".equalsIgnoreCase(engineMode);
    }

    private EmaLightningTts() {}

    /** Every TV with CineTV installed uses EMA directly (synthesis is remote, playback is a lightweight WAV stream). */
    public static boolean isSupportedHardware(Context ctx) {
        return true;
    }

    public static boolean isEnabled(Context ctx) {
        return ctx != null && Prefs.emaTts(ctx);
    }

    /** True while Gamze is talking (or about to). */
    public static boolean isSpeaking() {
        return speaking;
    }

    public enum ProactiveMoment {
        SEARCH,                  // Level >= 1: Voice & written searches (TV & phone remote)
        SYSTEM,                  // Level >= 2: Background update completion
        GREETING,                // Level >= 2: TV wakeup greeting
        DVD_OPEN,                // Level >= 2: Warm conversational remark when opening a DVD case
        SHELF_SWITCH,            // Level >= 2: Lively remark when browsing a new shelf
        THEME_CHANGE,            // Level >= 3: Atmospheric comment when changing the room theme
        SCREENSAVER_WAKE,        // Level >= 3: Welcome-back line when waking from screensaver
        PROACTIVE_RECOMMENDATION // Level >= 3: Spontaneous movie remark when resting on a shelf DVD
    }

    private static final java.util.Set<String> ACTIVE_SCREENSAVERS =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    /** Tracks active screensavers (home, daydream, standalone); halts any playing TTS when entered. */
    public static void setScreensaverActive(String source, boolean active) {
        String key = (source == null || source.isEmpty()) ? "default" : source;
        if (active) {
            ACTIVE_SCREENSAVERS.add(key);
            stop();
        } else {
            ACTIVE_SCREENSAVERS.remove(key);
        }
    }

    public static void clearScreensaversForTest() {
        ACTIVE_SCREENSAVERS.clear();
    }

    public static boolean isScreensaverActive() {
        return !ACTIVE_SCREENSAVERS.isEmpty();
    }

    public static boolean shouldSuppressSpeech(boolean screensaverActive, boolean screenInteractive) {
        return screensaverActive || !screenInteractive;
    }

    public static boolean isScreenInteractive(Context ctx) {
        if (ctx == null) return true;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Throwable ignored) {
            return true;
        }
    }

    public static boolean isSpeechSuppressedByScreenState(Context ctx) {
        return shouldSuppressSpeech(isScreensaverActive(), isScreenInteractive(ctx));
    }

    public static boolean allowsMoment(Context ctx, ProactiveMoment moment) {
        if (!isEnabled(ctx) || isSpeechSuppressedByScreenState(ctx)) return false;
        int level = Prefs.ttsLevel(ctx);
        switch (moment) {
            case SEARCH:
                return level >= Prefs.TTS_LEVEL_SEARCH_ONLY;
            case GREETING:
            case SYSTEM:
            case DVD_OPEN:
            case SHELF_SWITCH:
                return level >= Prefs.TTS_LEVEL_BALANCED;
            case THEME_CHANGE:
            case SCREENSAVER_WAKE:
            case PROACTIVE_RECOMMENDATION:
                return level >= Prefs.TTS_LEVEL_PROACTIVE;
            default:
                return false;
        }
    }

    /** Speaks only if the user's activity level allows this kind of moment. */
    public static void speakMoment(final Context ctx, final ProactiveMoment moment, final CharSequence rawText) {
        if (!allowsMoment(ctx, moment)) return;
        speak(ctx, rawText, null);
    }

    public static void speakMoment(final Context ctx, final ProactiveMoment moment, final CharSequence rawText, Runnable onDone) {
        if (!allowsMoment(ctx, moment)) {
            if (onDone != null) MAIN.post(onDone);
            return;
        }
        speak(ctx, rawText, onDone);
    }

    /** Game narration: always speaks directly with EMA (unless game voice is switched off). */
    public static void speakGame(final Context ctx, final CharSequence rawText) {
        speakGame(ctx, rawText, null);
    }

    /** Game narration that tells the game when EMA has finished ({@code onDone} runs even with the voice off). */
    public static void speakGame(final Context ctx, final CharSequence rawText, final Runnable onDone) {
        if (ctx == null || rawText == null || !Prefs.get(ctx).getBoolean("game_voice", true)
                || isSpeechSuppressedByScreenState(ctx)) {
            if (onDone != null) MAIN.post(onDone);
            return;
        }
        start(ctx.getApplicationContext(), rawText.toString(), onDone);
    }

    private static final ExecutorService SYNTH = Executors.newFixedThreadPool(6, r -> {
        Thread t = new Thread(r, "cinetv-tts-synth");
        t.setDaemon(true);
        return t;
    });

    /** Pre-synthesises and caches the EMA audio for {@code rawText} on the isolated prewarm queue so live speech never blocks. */
    public static void prewarmText(final Context ctx, final CharSequence rawText) {
        if (ctx == null || rawText == null) return;
        final Context app = ctx.getApplicationContext();
        final String clean = normalizeForSpeech(rawText.toString());
        if (clean.isEmpty()) return;
        PREWARM.execute(() -> {
            try {
                for (String part : sentences(clean)) {
                    if (speaking) return;
                    getOrSynthesizeWav(app, part, GENERATION.get(), true);
                }
            } catch (Throwable ignored) {
            }
        });
    }

    public static void speak(final Context ctx, final CharSequence rawText) {
        speak(ctx, rawText, null);
    }

    /** Speaks with EMA, cancelling whatever she was saying; {@code onDone} runs on the main thread after the last word. */
    public static void speak(final Context ctx, final CharSequence rawText, final Runnable onDone) {
        if (ctx == null || rawText == null || !isEnabled(ctx) || isSpeechSuppressedByScreenState(ctx)) {
            if (onDone != null) MAIN.post(onDone);
            return;
        }
        start(ctx.getApplicationContext(), rawText.toString(), onDone);
    }

    /** Always speaks with EMA regardless of proactive settings (e.g. for user-initiated voice CineSUB queries). */
    public static void speakAlways(final Context ctx, final CharSequence rawText, final Runnable onDone) {
        if (ctx == null || rawText == null || isSpeechSuppressedByScreenState(ctx)) {
            if (onDone != null) MAIN.post(onDone);
            return;
        }
        start(ctx.getApplicationContext(), rawText.toString(), onDone);
    }

    private static void start(final Context app, String raw, final Runnable onDone) {
        final String clean = normalizeForSpeech(raw);
        final int gen = GENERATION.incrementAndGet();
        stopActivePlayback();
        if (clean.isEmpty() || isSpeechSuppressedByScreenState(app)) {
            if (onDone != null) MAIN.post(onDone);
            return;
        }
        speaking = true;
        requestTransientDucking(app);
        WORKER.execute(() -> {
            try {
                if (isSpeechSuppressedByScreenState(app)) return;
                String mode = engineMode(app);
                if (shouldUseNativeSystemTts(mode)) {
                    speakWithNativeFallback(app, clean, gen);
                    return;
                }
                List<String> parts = sentences(clean);
                if (parts.isEmpty()) return;
                List<Future<File>> futures = new ArrayList<>(parts.size());
                for (final String part : parts) {
                    futures.add(SYNTH.submit(() -> getOrSynthesizeWav(app, part, gen, false)));
                }
                CountDownLatch previous = null;
                for (int i = 0; i < futures.size(); i++) {
                    if (gen != GENERATION.get() || isSpeechSuppressedByScreenState(app)) {
                        cancelRemainingFutures(futures, i);
                        return;
                    }
                    File wav = null;
                    try {
                        wav = futures.get(i).get(28, TimeUnit.SECONDS);
                    } catch (Throwable ignored) {
                        futures.get(i).cancel(true);
                    }
                    if (gen != GENERATION.get() || isSpeechSuppressedByScreenState(app)) {
                        cancelRemainingFutures(futures, i + 1);
                        return;
                    }
                    if (previous != null) previous.await(25, TimeUnit.SECONDS);
                    if (gen != GENERATION.get() || isSpeechSuppressedByScreenState(app)) {
                        cancelRemainingFutures(futures, i + 1);
                        return;
                    }
                    // Resilient EMA-only retries with brief backoff so Wi-Fi wakeups or transient HF Space hiccups
                    // recover cleanly in EMA-Lightning's voice instead of ever falling back to Android default TTS.
                    int maxRetries = (i == 0) ? 2 : 1;
                    long[] retryBackoffMs = {700L, 1400L};
                    for (int attempt = 0; attempt < maxRetries && (wav == null || !wav.exists() || wav.length() <= 512); attempt++) {
                        if (gen != GENERATION.get() || isSpeechSuppressedByScreenState(app)) {
                            cancelRemainingFutures(futures, i + 1);
                            return;
                        }
                        try {
                            Thread.sleep(retryBackoffMs[Math.min(attempt, retryBackoffMs.length - 1)]);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            cancelRemainingFutures(futures, i + 1);
                            return;
                        }
                        if (gen != GENERATION.get() || isSpeechSuppressedByScreenState(app)) {
                            cancelRemainingFutures(futures, i + 1);
                            return;
                        }
                        // Clear transient Space cooldowns before retrying so CPU mirror & official Space both race fresh
                        Arrays.fill(SPACE_FAILED_AT, -SKIP_FAILED_MS);
                        wav = getOrSynthesizeWav(app, parts.get(i), gen, false);
                    }
                    if (wav != null && wav.exists() && wav.length() > 512) {
                        previous = playWavFile(app, wav, gen);
                    } else {
                        Log.w(TAG, "EMA-Lightning synthesis unavailable for chunk " + i + "; staying silent (default system TTS disabled in EMA mode)");
                    }
                }
                if (previous != null) previous.await(25, TimeUnit.SECONDS);
            } catch (Throwable t) {
                Log.w(TAG, "Voice failed: " + t.getMessage());
            } finally {
                if (gen == GENERATION.get()) {
                    speaking = false;
                    stopVoiceMeter(true);
                    abandonTransientDucking();
                    if (onDone != null) MAIN.post(onDone);
                }
            }
        });
    }

    private static void cancelRemainingFutures(List<Future<File>> futures, int fromIdx) {
        for (int k = fromIdx; k < futures.size(); k++) {
            try { futures.get(k).cancel(true); } catch (Throwable ignored) {}
        }
    }

    /**
     * Splits text into natural sentence chunks: the first sentence is kept short (~36..110 chars) so EMA
     * starts speaking almost immediately, while remaining sentences are grouped up to ~160 chars and synthesised in parallel.
     */
    static List<String> sentences(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String piece : text.split("(?<=[.!?…])\\s+")) {
            int maxLen = out.isEmpty() ? 105 : 165;
            if (cur.length() > 0 && (cur.length() + piece.length() > maxLen || (out.isEmpty() && cur.length() >= 36))) {
                String candidate = cur.toString().trim();
                if (hasSpeakableContent(candidate)) out.add(candidate);
                cur.setLength(0);
            }
            cur.append(piece).append(' ');
        }
        String tail = cur.toString().trim();
        if (hasSpeakableContent(tail)) out.add(tail);
        return out;
    }

    private static boolean hasSpeakableContent(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetterOrDigit(s.charAt(i))) return true;
        }
        return false;
    }

    public static void stop() {
        GENERATION.incrementAndGet();
        speaking = false;
        stopVoiceMeter(true);
        stopActivePlayback();
        abandonTransientDucking();
    }

    private static void stopActivePlayback() {
        stopVoiceMeter(false);
        synchronized (PLAYER_LOCK) {
            if (activePlayer != null) {
                try {
                    if (activePlayer.isPlaying()) activePlayer.stop();
                } catch (Throwable ignored) {}
                try {
                    activePlayer.release();
                } catch (Throwable ignored) {}
                activePlayer = null;
            }
        }
        synchronized (NATIVE_LOCK) {
            if (nativeTts != null) {
                try { nativeTts.stop(); } catch (Throwable ignored) {}
            }
        }
    }

    private static void requestTransientDucking(Context ctx) {
        synchronized (FOCUS_LOCK) {
            try {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                if (am == null) return;
                focusAudioManager = am;
                if (Build.VERSION.SDK_INT >= 26) {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build();
                    AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                            .setAudioAttributes(attrs)
                            .setOnAudioFocusChangeListener(FOCUS_LISTENER)
                            .build();
                    focusRequestObj = req;
                    am.requestAudioFocus(req);
                } else {
                    //noinspection deprecation
                    am.requestAudioFocus(FOCUS_LISTENER, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static void abandonTransientDucking() {
        synchronized (FOCUS_LOCK) {
            try {
                if (focusAudioManager == null) return;
                if (Build.VERSION.SDK_INT >= 26 && focusRequestObj instanceof AudioFocusRequest) {
                    focusAudioManager.abandonAudioFocusRequest((AudioFocusRequest) focusRequestObj);
                } else {
                    //noinspection deprecation
                    focusAudioManager.abandonAudioFocus(FOCUS_LISTENER);
                }
            } catch (Throwable ignored) {
            } finally {
                focusRequestObj = null;
            }
        }
    }

    /**
     * Cleans UI symbols, punctuation and excessive length so the neural flow-matching model
     * produces crisp, natural Turkish prosody. Also smooths common English cinema title phonetics
     * when read by Turkish TTS engines.
     */
    public static String normalizeForSpeech(String text) {
        if (text == null) return "";
        String s = transliterateAndSanitizeNonLatin(text)
                .replace("“", "")
                .replace("”", "")
                .replace("\"", "")
                .replace("’", "'")
                .replace("ʼ", "'")
                .replace("‘", "'")
                .replace("`", "'")
                .replace("·", ", ")
                .replace("•", ", ")
                .replace("★", " yıldız ")
                .replace("✓", "")
                .replace("%", "yüzde ")
                .replaceAll("<[^>]+>", " ")
                // Drop empty parentheses left after non-Latin script cleanup (e.g. "Parazit (기생충)" -> "Parazit")
                .replaceAll("\\(\\s*\\)", " ")
                // Turn parenthetical remarks into smooth comma pauses instead of raw brackets
                .replaceAll("\\(\\s*([^()]+?)\\s*\\)", ", $1, ")
                .replace("[", ", ")
                .replace("]", ", ")
                // Brand & feature names (match before apostrophe or word boundary)
                .replaceAll("(?i)\\bCineTV(?='|\\b)", "Sine Tivi")
                .replaceAll("(?i)\\bCine\\s*TV(?='|\\b)", "Sine Tivi")
                .replaceAll("(?i)\\bCineSub(?='|\\b)", "Sine Sab")
                .replaceAll("(?i)\\bCineQuiz(?='|\\b)", "Sine Kviz")
                .replaceAll("(?i)\\bCineRoulette(?='|\\b)", "Sine Rulet")
                .replaceAll("(?i)\\bCineSessiz(?='|\\b)", "Sine Sessiz")
                .replaceAll("(?i)\\bCineParty(?='|\\b)", "Sine Parti")
                .replaceAll("(?i)\\bCine(?='|\\b)", "Sine")
                // Common abbreviations & technical acronyms (including when suffixed with an apostrophe, e.g. DVD'nin)
                .replaceAll("(?i)\\bDVD(?='|\\b)", "Di Vi Di")
                .replaceAll("(?i)\\bBlu-?ray(?='|\\b)", "Blu Rey")
                .replaceAll("(?i)\\bVHS(?='|\\b)", "Vi Eyç Es")
                .replaceAll("(?i)\\bTV(?='|\\b)", "Tivi")
                .replaceAll("(?i)\\bIMDb(?='|\\b)", "Ay Em Di Bi")
                .replaceAll("(?i)\\bTMDB(?='|\\b)", "Ti Em Di Bi")
                .replaceAll("(?i)\\bHDR10\\+", "Eyç Di Ar On Plus")
                .replaceAll("(?i)\\bHDR10(?='|\\b)", "Eyç Di Ar On")
                .replaceAll("(?i)\\bHDR(?='|\\b)", "Eyç Di Ar")
                .replaceAll("(?i)\\bSDR(?='|\\b)", "Es Di Ar")
                .replaceAll("(?i)\\bUHD(?='|\\b)", "Yu Eyç Di")
                .replaceAll("(?i)\\bFHD(?='|\\b)", "Ful Eyç Di")
                .replaceAll("(?i)\\bHD(?='|\\b)", "Eyç Di")
                .replaceAll("(?i)\\b4K(?='|\\b)", "Dört Ka")
                .replaceAll("(?i)\\b8K(?='|\\b)", "Sekiz Ka")
                .replaceAll("(?i)\\b3D(?='|\\b)", "Üç De")
                .replaceAll("(?i)\\b2D(?='|\\b)", "İki De")
                .replaceAll("(?i)\\b1080p(?='|\\b)", "Bin Seksen Pi")
                .replaceAll("(?i)\\b720p(?='|\\b)", "Yedi Yüz Yirmi Pi")
                .replaceAll("(?i)\\bOLED(?='|\\b)", "Oled")
                .replaceAll("(?i)\\bQLED(?='|\\b)", "Kyuled")
                .replaceAll("(?i)\\bLED(?='|\\b)", "Led")
                .replaceAll("(?i)\\bHDMI(?='|\\b)", "Eyç Di Em Ay")
                .replaceAll("(?i)\\bUSB(?='|\\b)", "Yu Es Bi")
                .replaceAll("(?i)\\bDNS(?='|\\b)", "Di En Es")
                .replaceAll("(?i)\\bzRAM(?='|\\b)", "Zet Ram")
                .replaceAll("(?i)\\bRAM(?='|\\b)", "Ram")
                .replaceAll("(?i)\\bCPU(?='|\\b)", "Si Pi Yu")
                .replaceAll("(?i)\\bGPU(?='|\\b)", "Ci Pi Yu")
                .replaceAll("(?i)\\bFPS(?='|\\b)", "Ef Pi Es")
                .replaceAll("(?i)\\bAPK(?='|\\b)", "A Pe Ka")
                .replaceAll("(?i)\\bADB(?='|\\b)", "A De Be")
                .replaceAll("(?i)\\bQR(?='|\\b)", "Kyu Ar")
                .replaceAll("(?i)\\bAI(?='|\\b)", "Ey Ay")
                .replaceAll("(?i)\\bTTS(?='|\\b)", "Ti Ti Es")
                .replaceAll("(?i)\\bDRM(?='|\\b)", "Di Ar Em")
                .replaceAll("(?i)\\bVIP(?='|\\b)", "Vi Ay Pi")
                .replaceAll("(?i)\\bIMAX(?='|\\b)", "Aymeks")
                .replaceAll("(?i)\\bCGI(?='|\\b)", "Si Ci Ay")
                .replaceAll("(?i)\\bVFX(?='|\\b)", "Vi Ef Eks")
                .replaceAll("(?i)\\bSFX(?='|\\b)", "Es Ef Eks")
                .replaceAll("(?i)\\bOST(?='|\\b)", "O Es Ti")
                .replaceAll("(?i)\\bWi-?Fi(?='|\\b)", "Vay Fay")
                .replaceAll("(?i)\\bSci-?Fi(?='|\\b)", "Say Fay")
                .replaceAll("(?i)\\bAirPlay(?='|\\b)", "Eır Pley")
                .replaceAll("(?i)\\bTizenTube(?='|\\b)", "Tayzın Tub")
                .replaceAll("(?i)\\bNuvio(?='|\\b)", "Nuvyo")
                .replaceAll("(?i)\\bEMA[-\\s]?Lightning\\b", "Ema Laytning")
                .replaceAll("(?i)\\beARC(?='|\\b)", "i Ark")
                .replaceAll("(?i)\\bMini-?LED(?='|\\b)", "Mini Led")
                .replaceAll("(?i)\\bApple\\s*TV\\+", "Epıl Tivi Plas")
                .replaceAll("(?i)\\bDisney\\+", "Dizni Plas")
                .replaceAll("(?i)\\bABD(?='|\\b)", "A Be De")
                .replaceAll("(?i)\\bBBC(?='|\\b)", "Bi Bi Si")
                .replaceAll("(?i)\\bHBO(?='|\\b)", "Eyç Bi O")
                .replaceAll("(?i)\\bSearching for\\b", "")
                .replaceAll("(?i)\\bThe Green Mile\\b", "Yeşil Yol")
                .replaceAll("(?i)\\bThe Godfather\\b", "Baba")
                .replaceAll("(?i)\\bThe Dark Knight\\b", "Kara Şövalye")
                .replaceAll("(?i)\\bFight Club\\b", "Dövüş Kulübü")
                .replaceAll("(?i)\\bPulp Fiction\\b", "Ucuz Roman")
                .replaceAll("(?i)\\bInception\\b", "Başlangıç")
                .replaceAll("(?i)\\bInterstellar\\b", "Yıldızlararası")
                .replaceAll("(?i)\\bBreaking Bad\\b", "Bıreyking Bed")
                .replaceAll("(?i)\\bBlade Runner\\b", "Bıleyd Ranır")
                .replaceAll("(?i)\\bLord of the Rings\\b", "Yüzüklerin Efendisi")
                .replaceAll("(?i)\\bStar Wars\\b", "Yıldız Savaşları")
                .replaceAll("(?i)\\bThe Matrix\\b", "Metriks")
                .replaceAll("(?i)\\bMatrix\\b", "Metriks")
                .replaceAll("(?i)\\bGame of Thrones\\b", "Taht Oyunları")
                .replaceAll("(?i)\\bThe Shawshank Redemption\\b", "Esaretin Bedeli")
                .replaceAll("(?i)\\bSchindler'?s List\\b", "Şindlerin Listesi")
                .replaceAll("(?i)\\bForrest Gump\\b", "Forıst Gamp")
                .replaceAll("(?i)\\bThe Silence of the Lambs\\b", "Kuzuların Sessizliği")
                .replaceAll("(?i)\\bSaving Private Ryan\\b", "Er Rayını Kurtarmak")
                .replaceAll("(?i)\\bShutter Island\\b", "Zindan Adası")
                .replaceAll("(?i)\\bNo Country for Old Men\\b", "İhtiyarlara Yer Yok")
                .replaceAll("(?i)\\bDead Poets Society\\b", "Ölü Ozanlar Derneği")
                .replaceAll("(?i)\\bThe Truman Show\\b", "Trumın Şov")
                .replaceAll("(?i)\\bSpider-?Man\\b", "Spaydır Men")
                .replaceAll("(?i)\\bIron\\s*Man\\b", "Ayırn Men")
                .replaceAll("(?i)\\bJohn Wick\\b", "Con Vik")
                .replaceAll("(?i)\\bMad Max\\b", "Med Meks")
                .replaceAll("(?i)\\bLa La Land\\b", "La La Lend")
                .replaceAll("(?i)\\bStranger Things\\b", "Streyncır Tings")
                .replaceAll("(?i)\\bPeaky Blinders\\b", "Piki Blayndırs")
                .replaceAll("(?i)\\bBlack Mirror\\b", "Blek Mirır")
                .replaceAll("(?i)\\bthe\\b", "dı");
        s = expandNumbersToTurkishWords(s);
        s = turkishPhonetics(s);
        // Join apostrophes inside words/numbers (e.g. "Nolın'ın" -> "Nolının", "Di Vi Di'nin" -> "Di Vi Dinin", "bin dokuz yüz otuz'larda" -> "bin dokuz yüz otuzlarda")
        // so Turkish neural TTS reads the suffix smoothly instead of pausing or spelling after the apostrophe.
        s = s.replaceAll("([\\p{L}\\p{N}])'([\\p{L}\\p{N}])", "$1$2")
                .replace("'", "")
                .replaceAll("\\s*,\\s*,+", ", ")
                .replaceAll("^\\s*,\\s*", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (s.length() > 300) {
            int cut = s.lastIndexOf('.', 300);
            if (cut < 120) cut = s.lastIndexOf(' ', 300);
            if (cut > 0) s = s.substring(0, cut + 1).trim();
            else s = s.substring(0, 300).trim();
        }
        return s;
    }

    private static final String[] TR_ONES = {"", "bir", "iki", "üç", "dört", "beş", "altı", "yedi", "sekiz", "dokuz"};
    private static final String[] TR_TENS = {"", "on", "yirmi", "otuz", "kırk", "elli", "altmış", "yetmiş", "seksen", "doksan"};
    private static final java.util.Map<String, String> TR_ORDINAL_LAST = new java.util.HashMap<>();
    static {
        String[] ord = {
                "sıfır", "sıfırıncı", "bir", "birinci", "iki", "ikinci", "üç", "üçüncü", "dört", "dördüncü",
                "beş", "beşinci", "altı", "altıncı", "yedi", "yedinci", "sekiz", "sekizinci", "dokuz", "dokuzuncu",
                "on", "onuncu", "yirmi", "yirminci", "otuz", "otuzuncu", "kırk", "kırkıncı", "elli", "ellinci",
                "altmış", "altmışıncı", "yetmiş", "yetmişinci", "seksen", "sekseninci", "doksan", "doksanıncı",
                "yüz", "yüzüncü", "bin", "bininci", "milyon", "milyonuncu", "milyar", "milyarıncı"
        };
        for (int i = 0; i + 1 < ord.length; i += 2) TR_ORDINAL_LAST.put(ord[i], ord[i + 1]);
    }

    private static final java.util.regex.Pattern P_APOS_ORDINAL =
            java.util.regex.Pattern.compile("(?i)\\b(\\d{1,6})'(?:inci|ıncı|uncu|üncü|nci|ncı)\\b");
    private static final java.util.regex.Pattern P_DOT_ORDINAL_NOUN =
            java.util.regex.Pattern.compile("(?i)\\b(\\d{1,3})\\.\\s+(?=(?:yüzyıl|sezon|bölüm|sınıf|dünya|kısım|perde|baskı|sıra|tur|adım|kuşak|nesil|dalga|film|gün|ay|yıl|hafta|çeyrek|yarı|derece|kat|cadde|sokak|madde|sayfa|kanal|lig|kupa|festival|ödül|oscar|altın)\\b)");
    private static final java.util.regex.Pattern P_DOT_ORDINAL_LOWER =
            java.util.regex.Pattern.compile("\\b([1-9]\\d?)\\.\\s+(?=[a-zçğıöşü])");
    private static final java.util.regex.Pattern P_THOUSANDS_DOT =
            java.util.regex.Pattern.compile("\\b(\\d{1,3}(?:\\.\\d{3})+)\\b");
    private static final java.util.regex.Pattern P_TIME_HHMM =
            java.util.regex.Pattern.compile("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b");
    private static final java.util.regex.Pattern P_DECIMAL =
            java.util.regex.Pattern.compile("(?<!\\d)(\\d{1,3})[.,](\\d{1,2})(?!\\d)");
    private static final java.util.regex.Pattern P_NUMBER_RANGE =
            java.util.regex.Pattern.compile("(\\d)\\s*[-–—]\\s*(\\d)");
    private static final java.util.regex.Pattern P_INTEGER =
            java.util.regex.Pattern.compile("(?<!\\d)(\\d{1,12})(?!\\d)");

    /**
     * Converts years (e.g. 1930 -> "bin dokuz yüz otuz", 1930'larda -> "bin dokuz yüz otuz'larda"),
     * decimals (8.6 -> "sekiz nokta altı"), ordinals (2. Dünya -> "ikinci Dünya"), times (09:05 -> "dokuz sıfır beş"),
     * and integers into natural Turkish words so TTS engines never spell digits one by one.
     */
    public static String expandNumbersToTurkishWords(String text) {
        if (text == null || text.isEmpty()) return "";
        String s = text;

        // 1. Apostrophe ordinals: 2'nci, 4'üncü, 20'nci
        java.util.regex.Matcher mAposOrd = P_APOS_ORDINAL.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (mAposOrd.find()) {
            try {
                long n = Long.parseLong(mAposOrd.group(1));
                mAposOrd.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(ordinalToTurkishWords(n)));
            } catch (Throwable ignored) {}
        }
        mAposOrd.appendTail(sb);
        s = sb.toString();

        // 2. Dot ordinals before known ordinal nouns: "20. yüzyıl", "2. Dünya Savaşı", "103. Yılı", "1. Sezon"
        java.util.regex.Matcher mDotNoun = P_DOT_ORDINAL_NOUN.matcher(s);
        sb.setLength(0);
        while (mDotNoun.find()) {
            try {
                long n = Long.parseLong(mDotNoun.group(1));
                mDotNoun.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(ordinalToTurkishWords(n) + " "));
            } catch (Throwable ignored) {}
        }
        mDotNoun.appendTail(sb);
        s = sb.toString();

        // 3. Dot ordinals (1..99) before lowercase continuation word: "3. sırada"
        java.util.regex.Matcher mDotLower = P_DOT_ORDINAL_LOWER.matcher(s);
        sb.setLength(0);
        while (mDotLower.find()) {
            try {
                long n = Long.parseLong(mDotLower.group(1));
                mDotLower.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(ordinalToTurkishWords(n) + " "));
            } catch (Throwable ignored) {}
        }
        mDotLower.appendTail(sb);
        s = sb.toString();

        // 4. Turkish thousands-separated numbers: 10.000 -> 10000
        java.util.regex.Matcher mTh = P_THOUSANDS_DOT.matcher(s);
        sb.setLength(0);
        while (mTh.find()) {
            String rawDigits = mTh.group(1).replace(".", "");
            try {
                long n = Long.parseLong(rawDigits);
                mTh.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(numberToTurkishWords(n)));
            } catch (Throwable ignored) {}
        }
        mTh.appendTail(sb);
        s = sb.toString();

        // 5. Clock times: 09:05 -> "dokuz sıfır beş", 23:00 -> "yirmi üç sıfır sıfır"
        java.util.regex.Matcher mTime = P_TIME_HHMM.matcher(s);
        sb.setLength(0);
        while (mTime.find()) {
            try {
                int hh = Integer.parseInt(mTime.group(1));
                int mm = Integer.parseInt(mTime.group(2));
                String hWords = numberToTurkishWords(hh);
                String mWords = mm == 0 ? "sıfır sıfır" : (mm < 10 ? "sıfır " + numberToTurkishWords(mm) : numberToTurkishWords(mm));
                mTime.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(hWords + " " + mWords));
            } catch (Throwable ignored) {}
        }
        mTime.appendTail(sb);
        s = sb.toString();

        // 6. Decimals (ratings, scores): 8.6 or 8,6 -> "sekiz nokta altı"
        java.util.regex.Matcher mDec = P_DECIMAL.matcher(s);
        sb.setLength(0);
        while (mDec.find()) {
            try {
                long whole = Long.parseLong(mDec.group(1));
                String fracStr = mDec.group(2);
                long frac = Long.parseLong(fracStr);
                String fracWords;
                if (fracStr.length() == 2 && fracStr.startsWith("0")) {
                    fracWords = "sıfır " + numberToTurkishWords(frac);
                } else {
                    fracWords = numberToTurkishWords(frac);
                }
                String rep = numberToTurkishWords(whole) + " nokta " + fracWords;
                mDec.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(rep));
            } catch (Throwable ignored) {}
        }
        mDec.appendTail(sb);
        s = sb.toString();

        // 7. Number ranges with dash: 1930-1940 -> 1930, 1940
        s = P_NUMBER_RANGE.matcher(s).replaceAll("$1, $2");

        // 8. All remaining integers & years (e.g. 1930 -> "bin dokuz yüz otuz", 1930'larda -> "bin dokuz yüz otuz'larda")
        java.util.regex.Matcher mInt = P_INTEGER.matcher(s);
        sb.setLength(0);
        while (mInt.find()) {
            String numStr = mInt.group(1);
            try {
                long n = Long.parseLong(numStr);
                String words = numberToTurkishWords(n);
                // Separate from adjacent Latin letters if no space/apostrophe exists (unless it is a Turkish suffix)
                int start = mInt.start();
                int end = mInt.end();
                boolean prevLetter = start > 0 && Character.isLetter(s.charAt(start - 1));
                boolean nextLetter = end < s.length() && Character.isLetter(s.charAt(end));
                String prefix = prevLetter ? " " : "";
                String suffix = "";
                if (nextLetter) {
                    String rest = s.substring(end).toLowerCase(new Locale("tr"));
                    if (!rest.matches("^(?:lar|ler|da|de|ta|te|dan|den|tan|ten|in|ın|un|ün|nin|nın|nun|nün|li|lı|lu|lü|lik|lık|luk|lük|a|e|ya|ye|i|ı|u|ü)\\b.*")) {
                        suffix = " ";
                    }
                }
                mInt.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(prefix + words + suffix));
            } catch (Throwable ignored) {}
        }
        mInt.appendTail(sb);
        return sb.toString();
    }

    /** Converts a non-negative integer into natural spoken Turkish words (e.g. 1930 -> "bin dokuz yüz otuz"). */
    public static String numberToTurkishWords(long n) {
        if (n == 0) return "sıfır";
        if (n < 0) return "eksi " + numberToTurkishWords(-n);
        StringBuilder sb = new StringBuilder();
        long billions = (n / 1_000_000_000L) % 1000L;
        long millions = (n / 1_000_000L) % 1000L;
        long thousands = (n / 1_000L) % 1000L;
        long ones = n % 1000L;

        if (billions > 0) {
            sb.append(underThousandToTurkish((int) billions)).append(" milyar");
        }
        if (millions > 0) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(underThousandToTurkish((int) millions)).append(" milyon");
        }
        if (thousands > 0) {
            if (sb.length() > 0) sb.append(' ');
            if (thousands == 1) {
                sb.append("bin");
            } else {
                sb.append(underThousandToTurkish((int) thousands)).append(" bin");
            }
        }
        if (ones > 0) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(underThousandToTurkish((int) ones));
        }
        return sb.toString();
    }

    private static String underThousandToTurkish(int n) {
        StringBuilder sb = new StringBuilder();
        int h = n / 100;
        int rem = n % 100;
        int t = rem / 10;
        int u = rem % 10;
        if (h == 1) {
            sb.append("yüz");
        } else if (h > 1) {
            sb.append(TR_ONES[h]).append(" yüz");
        }
        if (t > 0) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(TR_TENS[t]);
        }
        if (u > 0) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(TR_ONES[u]);
        }
        return sb.toString();
    }

    /** Converts an integer into its spoken Turkish ordinal form (e.g. 1 -> "birinci", 2 -> "ikinci", 4 -> "dördüncü", 20 -> "yirminci"). */
    public static String ordinalToTurkishWords(long n) {
        String cardinal = numberToTurkishWords(n);
        int lastSpace = cardinal.lastIndexOf(' ');
        String prefix = lastSpace >= 0 ? cardinal.substring(0, lastSpace + 1) : "";
        String lastWord = lastSpace >= 0 ? cardinal.substring(lastSpace + 1) : cardinal;
        String ordLast = TR_ORDINAL_LAST.get(lastWord);
        return prefix + (ordLast != null ? ordLast : lastWord + "inci");
    }

    private static File getOrSynthesizeWav(Context ctx, String text, int gen) {
        return getOrSynthesizeWav(ctx, text, gen, false);
    }

    private static File getOrSynthesizeWav(Context ctx, String text, int gen, boolean prewarm) {
        File dir = new File(ctx.getCacheDir(), "ema_tts");
        if (!dir.exists()) //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        if ("system".equalsIgnoreCase(engineMode(ctx))) return null;

        File cached = new File(dir, sha256("ema48_" + text) + ".wav");
        if (cached.exists() && cached.length() > 512) {
            //noinspection ResultOfMethodCallIgnored
            cached.setLastModified(System.currentTimeMillis());
            return cached;
        }
        if (gen != GENERATION.get()) return null;
        if (prewarm) {
            if (!online(ctx)) return null;
        } else if (!online(ctx)) {
            // Android TV Wi-Fi/Ethernet often reports disconnected briefly right after standby wake;
            // wait briefly for the interface to settle and still attempt synthesis instead of aborting.
            for (int w = 0; w < 8 && !online(ctx) && gen == GENERATION.get(); w++) {
                try {
                    Thread.sleep(300L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
            if (gen != GENERATION.get()) return null;
        }

        // Primary & exclusive neural TTS source: canberk7/ema-lightning (48 kHz flow matching)
        long now = SystemClock.elapsedRealtime();
        int[] order = selectCandidateSpaceIndices(SPACE_FAILED_AT, now, SKIP_FAILED_MS);
        byte[] wavBytes = prewarm
                ? synthesizeSequential(text, order, gen, false)
                : synthesizeHedged(text, order, gen);

        if (!isValidWaveAudio(wavBytes) || gen != GENERATION.get()) return null;
        File tmp = new File(dir, cached.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(wavBytes);
        } catch (Throwable t) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return null;
        }
        if (!tmp.renameTo(cached)) return tmp;
        trimCacheDir(dir);
        return cached;
    }

    private static byte[] synthesizeSequential(String text, int[] order, int gen, boolean recordFailure) {
        for (int idx : order) {
            if (gen != GENERATION.get() || Thread.currentThread().isInterrupted()) return null;
            byte[] wav = trySpaceAudio(SPACE_URLS[idx], payload(text, SPACE_OFFICIAL[idx]), gen);
            if (isValidWaveAudio(wav)) {
                SPACE_FAILED_AT[idx] = -SKIP_FAILED_MS;
                return wav;
            }
            if (recordFailure && gen == GENERATION.get()) {
                SPACE_FAILED_AT[idx] = SystemClock.elapsedRealtime();
            }
        }
        return null;
    }

    /**
     * Hedged parallel Space racing: fires the fastest healthy Space first, hedges to the 2nd Space
     * after 750ms and 3rd Space after 2200ms if still pending, and returns the first valid 48 kHz WAV.
     */
    private static byte[] synthesizeHedged(final String text, final int[] order, final int gen) {
        if (order == null || order.length == 0) return null;
        final java.util.concurrent.atomic.AtomicReference<byte[]> winner = new java.util.concurrent.atomic.AtomicReference<>(null);
        final CountDownLatch anyWin = new CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicInteger remaining = new java.util.concurrent.atomic.AtomicInteger(order.length);
        final List<Future<?>> jobs = new ArrayList<>(order.length);
        final long[] hedgeDelaysMs = {0L, 750L, 2200L};

        for (int k = 0; k < order.length; k++) {
            final int spaceIdx = order[k];
            final long delay = k < hedgeDelaysMs.length ? hedgeDelaysMs[k] : 2200L;
            jobs.add(SPACE_RACE.submit(() -> {
                try {
                    if (delay > 0L) {
                        if (anyWin.await(delay, TimeUnit.MILLISECONDS)) return;
                    }
                    if (winner.get() != null || gen != GENERATION.get() || Thread.currentThread().isInterrupted()) return;
                    byte[] wav = trySpaceAudio(SPACE_URLS[spaceIdx], payload(text, SPACE_OFFICIAL[spaceIdx]), gen);
                    if (isValidWaveAudio(wav)) {
                        SPACE_FAILED_AT[spaceIdx] = -SKIP_FAILED_MS;
                        if (winner.compareAndSet(null, wav)) {
                            anyWin.countDown();
                        }
                    } else if (winner.get() == null && gen == GENERATION.get()) {
                        SPACE_FAILED_AT[spaceIdx] = SystemClock.elapsedRealtime();
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                } finally {
                    if (remaining.decrementAndGet() == 0) anyWin.countDown();
                }
            }));
        }

        try {
            anyWin.await(25, TimeUnit.SECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } finally {
            for (Future<?> f : jobs) {
                try { f.cancel(true); } catch (Throwable ignored) {}
            }
        }
        return winner.get();
    }

    private static byte[] trySpaceAudio(String callUrl, String jsonPayload, int gen) {
        String wavUrl = callGradioSpace(callUrl, jsonPayload, gen);
        if (wavUrl == null || gen != GENERATION.get() || Thread.currentThread().isInterrupted()) return null;
        byte[] wavBytes = downloadBytes(wavUrl, 15_000, gen);
        return isValidWaveAudio(wavBytes) ? wavBytes : null;
    }

    private static boolean online(Context ctx) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * Official canberk7/ema-lightning (/synthesize) takes [text, speed, seed, sample_rate];
     * community /speak mirrors add a "randomize" boolean before sample_rate.
     */
    private static String payload(String text, boolean official) {
        try {
            JSONArray data = new JSONArray().put(text).put(1.0).put(0);
            if (!official) data.put(false);
            data.put(SAMPLE_RATE);
            return new JSONObject().put("data", data).toString();
        } catch (Throwable t) {
            return official
                    ? "{\"data\":[\"Merhaba\",1.0,0,48000]}"
                    : "{\"data\":[\"Merhaba\",1.0,0,false,48000]}";
        }
    }

    /** Synthesises the thinking fillers once on the isolated prewarm queue so live speech never blocks. */
    public static void prewarmFillers(final Context ctx) {
        if (ctx == null || !isEnabled(ctx) || !"tr".equals(Locale.getDefault().getLanguage())) return;
        final Context app = ctx.getApplicationContext();
        PREWARM.execute(() -> {
            for (String f : FILLERS_TR) {
                if (speaking) return;
                getOrSynthesizeWav(app, normalizeForSpeech(f), GENERATION.get(), true);
            }
        });
    }

    /** A varied non-repeating filler; cached clips play instantly. */
    public static String filler(String query) {
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        return VoiceCompanion.thinkingFiller(query, tr);
    }

    private static String callGradioSpace(String callUrl, String jsonPayload, int gen) {
        HttpURLConnection postConn = null;
        HttpURLConnection sseConn = null;
        try {
            if (gen != GENERATION.get() || Thread.currentThread().isInterrupted()) return null;
            URL url = new URL(callUrl);
            postConn = (HttpURLConnection) url.openConnection();
            postConn.setRequestMethod("POST");
            postConn.setConnectTimeout(7000);
            postConn.setReadTimeout(12000);
            postConn.setDoOutput(true);
            postConn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            postConn.setRequestProperty("Accept", "application/json");
            postConn.setRequestProperty("User-Agent", "CineTV-EMA-Lightning/1.0 (" + MODEL_ID + ")");

            byte[] body = jsonPayload.getBytes(StandardCharsets.UTF_8);
            postConn.setFixedLengthStreamingMode(body.length);
            try (OutputStream os = postConn.getOutputStream()) {
                os.write(body);
            }

            if (postConn.getResponseCode() != 200) return null;
            String postResp = readStream(postConn.getInputStream());
            JSONObject eventObj = new JSONObject(postResp);
            String eventId = eventObj.optString("event_id", "").trim();
            if (eventId.isEmpty() || gen != GENERATION.get() || Thread.currentThread().isInterrupted()) return null;

            URL streamUrl = new URL(callUrl + "/" + eventId);
            sseConn = (HttpURLConnection) streamUrl.openConnection();
            sseConn.setRequestMethod("GET");
            sseConn.setConnectTimeout(7000);
            sseConn.setReadTimeout(22000);
            sseConn.setRequestProperty("Accept", "text/event-stream");
            sseConn.setRequestProperty("User-Agent", "CineTV-EMA-Lightning/1.0 (" + MODEL_ID + ")");

            if (sseConn.getResponseCode() != 200) return null;
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(sseConn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                String lastEvent = "";
                while ((line = br.readLine()) != null) {
                    if (gen != GENERATION.get() || Thread.currentThread().isInterrupted()) return null;
                    if (line.startsWith("event:")) {
                        lastEvent = line.substring(6).trim();
                        if ("error".equalsIgnoreCase(lastEvent)) return null;
                    } else if (line.startsWith("data:")) {
                        String dataStr = line.substring(5).trim();
                        if (dataStr.startsWith("[")) {
                            JSONArray arr = new JSONArray(dataStr);
                            if (arr.length() > 0) {
                                JSONObject first = arr.optJSONObject(0);
                                if (first != null) {
                                    String audioUrl = first.optString("url", "").trim();
                                    if (!audioUrl.isEmpty()) return audioUrl;
                                    String path = first.optString("path", "").trim();
                                    if (!path.isEmpty()) {
                                        int apiIdx = callUrl.indexOf("/gradio_api/");
                                        String origin = apiIdx > 0 ? callUrl.substring(0, apiIdx) : "";
                                        if (!origin.isEmpty()) {
                                            return origin + "/gradio_api/file=" + path;
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.d(TAG, "Gradio space call skipped (" + callUrl + "): " + t.getMessage());
        } finally {
            if (postConn != null) postConn.disconnect();
            if (sseConn != null) sseConn.disconnect();
        }
        return null;
    }

    /**
     * Pure JVM-testable 16-bit PCM WAV amplitude envelope extractor: computes normalized RMS
     * energy buckets in {@code [0, 1]} so room glows, bokeh orbs, and focused halos pulse in
     * tight visual harmony with Gamze's voice.
     */
    public static float[] extractWavEnvelope(byte[] wavBytes, int defaultSampleRate, int bucketMs) {
        if (wavBytes == null || wavBytes.length < 48 || bucketMs <= 0) return new float[0];
        int sampleRate = Math.max(8000, defaultSampleRate);
        int channels = 1;
        int dataOffset = 44;
        int dataLen = wavBytes.length - 44;
        // Parse RIFF/WAVE chunks cleanly so extra metadata chunks never shift sample reads
        if (wavBytes[0] == 'R' && wavBytes[1] == 'I' && wavBytes[2] == 'F' && wavBytes[3] == 'F') {
            int pos = 12;
            while (pos + 8 <= wavBytes.length) {
                int c0 = wavBytes[pos] & 0xFF, c1 = wavBytes[pos + 1] & 0xFF,
                        c2 = wavBytes[pos + 2] & 0xFF, c3 = wavBytes[pos + 3] & 0xFF;
                int chunkSize = (wavBytes[pos + 4] & 0xFF)
                        | ((wavBytes[pos + 5] & 0xFF) << 8)
                        | ((wavBytes[pos + 6] & 0xFF) << 16)
                        | ((wavBytes[pos + 7] & 0xFF) << 24);
                if (chunkSize < 0) break;
                int bodyPos = pos + 8;
                if (c0 == 'f' && c1 == 'm' && c2 == 't' && c3 == ' ' && bodyPos + 16 <= wavBytes.length) {
                    int ch = (wavBytes[bodyPos + 2] & 0xFF) | ((wavBytes[bodyPos + 3] & 0xFF) << 8);
                    int sr = (wavBytes[bodyPos + 4] & 0xFF)
                            | ((wavBytes[bodyPos + 5] & 0xFF) << 8)
                            | ((wavBytes[bodyPos + 6] & 0xFF) << 16)
                            | ((wavBytes[bodyPos + 7] & 0xFF) << 24);
                    if (ch >= 1 && ch <= 2) channels = ch;
                    if (sr >= 8000 && sr <= 96000) sampleRate = sr;
                } else if (c0 == 'd' && c1 == 'a' && c2 == 't' && c3 == 'a') {
                    dataOffset = bodyPos;
                    dataLen = Math.min(chunkSize, wavBytes.length - bodyPos);
                    break;
                }
                pos = bodyPos + chunkSize + (chunkSize & 1);
            }
        }
        int bytesPerFrame = Math.max(2, channels * 2);
        int totalFrames = Math.max(0, dataLen / bytesPerFrame);
        int framesPerBucket = Math.max(1, (sampleRate * bucketMs) / 1000);
        int bucketCount = (totalFrames + framesPerBucket - 1) / framesPerBucket;
        if (bucketCount <= 0) return new float[0];
        float[] env = new float[bucketCount];
        float peak = 0.001f;
        for (int b = 0; b < bucketCount; b++) {
            int fStart = b * framesPerBucket;
            int fEnd = Math.min(totalFrames, fStart + framesPerBucket);
            double sumSq = 0d;
            int count = 0;
            // Subsample every 4th frame for ultra-fast O(N/4) analysis (<1ms on TV CPU)
            for (int f = fStart; f < fEnd; f += 4) {
                int off = dataOffset + f * bytesPerFrame;
                if (off + 1 >= wavBytes.length) break;
                short s = (short) ((wavBytes[off] & 0xFF) | (wavBytes[off + 1] << 8));
                double norm = s / 32768.0;
                sumSq += norm * norm;
                count++;
            }
            float rms = count > 0 ? (float) Math.sqrt(sumSq / count) : 0f;
            env[b] = rms;
            if (rms > peak) peak = rms;
        }
        float invPeak = peak > 0.02f ? (1f / peak) : 1f;
        for (int b = 0; b < bucketCount; b++) {
            // Slight perceptual gamma curve (pow 0.72) so natural speech syllables glow expressively
            float v = Math.min(1f, env[b] * invPeak);
            env[b] = v < 0.03f ? 0f : (float) Math.pow(v, 0.72);
        }
        return env;
    }

    private static float[] readEnvelopeFromFile(File wavFile) {
        try {
            long len = wavFile.length();
            if (len < 64 || len > 4 * 1024 * 1024) return new float[0];
            byte[] data = new byte[(int) len];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(wavFile)) {
                int off = 0, n;
                while (off < data.length && (n = fis.read(data, off, data.length - off)) > 0) off += n;
            }
            return extractWavEnvelope(data, SAMPLE_RATE, 50);
        } catch (Throwable ignored) {
            return new float[0];
        }
    }

    private static void startWavVoiceMeter(final MediaPlayer mp, final float[] envelope, final int gen) {
        stopVoiceMeter(false);
        Runnable r = new Runnable() {
            @Override
            public void run() {
                if (gen != GENERATION.get() || activeMeterRunnable != this) return;
                float target = 0f;
                try {
                    synchronized (PLAYER_LOCK) {
                        if (activePlayer == mp && mp.isPlaying()) {
                            int posMs = mp.getCurrentPosition();
                            if (envelope != null && envelope.length > 0) {
                                int idx = Math.max(0, Math.min(envelope.length - 1, posMs / 50));
                                target = envelope[idx];
                            } else {
                                double sec = posMs * 0.001;
                                target = (float) (0.34 + 0.50 * Math.abs(Math.sin(sec * 7.4) * Math.cos(sec * 3.1)));
                            }
                        } else {
                            stopVoiceMeter(true);
                            return;
                        }
                    }
                } catch (Throwable ignored) {
                    stopVoiceMeter(true);
                    return;
                }
                smoothedEnergy = com.cinetv.launcher.ui.SpatialOptics.smoothSpeechEnergy(target, smoothedEnergy);
                com.cinetv.launcher.ui.SpatialOptics.setSpeechEnergy(smoothedEnergy);
                MAIN.postDelayed(this, 33L);
            }
        };
        activeMeterRunnable = r;
        MAIN.post(r);
    }

    private static void startNativeVoiceMeter(final int gen) {
        stopVoiceMeter(false);
        final long startMs = SystemClock.uptimeMillis();
        Runnable r = new Runnable() {
            @Override
            public void run() {
                if (gen != GENERATION.get() || activeMeterRunnable != this || !speaking) {
                    stopVoiceMeter(true);
                    return;
                }
                double sec = (SystemClock.uptimeMillis() - startMs) * 0.001;
                float target = (float) (0.28 + 0.58 * Math.abs(Math.sin(sec * 7.2) * Math.cos(sec * 3.1 + 0.4)));
                smoothedEnergy = com.cinetv.launcher.ui.SpatialOptics.smoothSpeechEnergy(target, smoothedEnergy);
                com.cinetv.launcher.ui.SpatialOptics.setSpeechEnergy(smoothedEnergy);
                MAIN.postDelayed(this, 33L);
            }
        };
        activeMeterRunnable = r;
        MAIN.post(r);
    }

    private static void stopVoiceMeter(boolean decayToZero) {
        Runnable prev = activeMeterRunnable;
        activeMeterRunnable = null;
        if (prev != null) MAIN.removeCallbacks(prev);
        if (decayToZero) {
            Runnable decay = new Runnable() {
                @Override
                public void run() {
                    if (activeMeterRunnable != null) return;
                    smoothedEnergy = com.cinetv.launcher.ui.SpatialOptics.smoothSpeechEnergy(0f, smoothedEnergy);
                    com.cinetv.launcher.ui.SpatialOptics.setSpeechEnergy(smoothedEnergy);
                    if (smoothedEnergy > 0.005f) MAIN.postDelayed(this, 33L);
                }
            };
            MAIN.post(decay);
        }
    }

    /** Starts a clip; the returned latch opens when it has finished (or failed). */
    private static CountDownLatch playWavFile(Context ctx, File wavFile, int gen) {
        final CountDownLatch done = new CountDownLatch(1);
        if (gen != GENERATION.get()) {
            done.countDown();
            return done;
        }
        final float[] envelope = readEnvelopeFromFile(wavFile);
        synchronized (PLAYER_LOCK) {
            try {
                MediaPlayer mp = new MediaPlayer();
                // Always route through USAGE_MEDIA + CONTENT_TYPE_SPEECH: USAGE_ASSISTANT is muted on many Android TV ROMs.
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
                mp.setDataSource(wavFile.getAbsolutePath());
                mp.setOnCompletionListener(player -> {
                    synchronized (PLAYER_LOCK) {
                        try {
                            player.release();
                        } catch (Throwable ignored) {}
                        if (activePlayer == player) activePlayer = null;
                    }
                    stopVoiceMeter(true);
                    done.countDown();
                });
                mp.setOnErrorListener((player, what, extra) -> {
                    synchronized (PLAYER_LOCK) {
                        try {
                            player.release();
                        } catch (Throwable ignored) {}
                        if (activePlayer == player) activePlayer = null;
                    }
                    stopVoiceMeter(true);
                    done.countDown();
                    return true;
                });
                mp.prepare();
                if (gen != GENERATION.get()) {
                    mp.release();
                    done.countDown();
                    return done;
                }
                float leftVol = 1.0f, rightVol = 1.0f;
                if (Prefs.spatial3d(ctx)) {
                    // Her voice comes from where the light is on screen.
                    com.cinetv.launcher.ui.SpatialEnvironment env = com.cinetv.launcher.ui.SpatialEnvironment.current();
                    if (env != null && env.getWidth() > 0) {
                        float relX = Math.max(0.12f, Math.min(0.88f, env.glowX() / (float) env.getWidth()));
                        if (relX < 0.5f) rightVol = 0.74f + 0.52f * relX;
                        else leftVol = 0.74f + 0.52f * (1.0f - relX);
                    }
                }
                mp.setVolume(leftVol, rightVol);
                float rate = speechSpeed(ctx);
                if (Math.abs(rate - 1.0f) > 0.02f) {
                    try {
                        PlaybackParams pp = mp.getPlaybackParams();
                        pp.setSpeed(rate);
                        mp.setPlaybackParams(pp);
                    } catch (Throwable ignored) {}
                }
                activePlayer = mp;
                mp.start();
                startWavVoiceMeter(mp, envelope, gen);
            } catch (Throwable t) {
                Log.w(TAG, "Clip failed: " + t.getMessage());
                stopVoiceMeter(true);
                done.countDown();
            }
        }
        return done;
    }

    /** Offline safety fallback via Android native TextToSpeech when remote neural synthesis is unreachable. */
    private static void speakWithNativeFallback(Context ctx, String text, int gen) {
        if (gen != GENERATION.get() || text == null || text.isEmpty()) return;
        try {
            ensureNativeTts(ctx);
            if (nativeInitLatch != null) {
                nativeInitLatch.await(3, TimeUnit.SECONDS);
            }
            TextToSpeech tts = nativeTts;
            if (!nativeReady || tts == null || gen != GENERATION.get()) return;
            Locale loc = "tr".equals(Locale.getDefault().getLanguage()) ? new Locale("tr", "TR") : Locale.US;
            try { tts.setLanguage(loc); } catch (Throwable ignored) {}
            try { tts.setSpeechRate(speechSpeed(ctx)); } catch (Throwable ignored) {}
            try {
                tts.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build());
            } catch (Throwable ignored) {}
            final String uid = "cinetv-" + gen;
            final CountDownLatch done = new CountDownLatch(1);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String utteranceId) {
                    if (uid.equals(utteranceId)) startNativeVoiceMeter(gen);
                }
                @Override public void onDone(String utteranceId) {
                    if (uid.equals(utteranceId)) {
                        stopVoiceMeter(true);
                        done.countDown();
                    }
                }
                @Override public void onError(String utteranceId) {
                    if (uid.equals(utteranceId)) {
                        stopVoiceMeter(true);
                        done.countDown();
                    }
                }
            });
            startNativeVoiceMeter(gen);
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, uid);
            done.await(25, TimeUnit.SECONDS);
            stopVoiceMeter(true);
        } catch (Throwable t) {
            stopVoiceMeter(true);
            Log.d(TAG, "Native TTS fallback skipped: " + t.getMessage());
        }
    }

    private static void ensureNativeTts(Context ctx) {
        synchronized (NATIVE_LOCK) {
            if (nativeTts != null) return;
            nativeInitLatch = new CountDownLatch(1);
            final Context app = ctx.getApplicationContext();
            try {
                nativeTts = new TextToSpeech(app, status -> {
                    nativeReady = (status == TextToSpeech.SUCCESS);
                    if (nativeInitLatch != null) nativeInitLatch.countDown();
                });
            } catch (Throwable t) {
                nativeReady = false;
                if (nativeInitLatch != null) nativeInitLatch.countDown();
            }
        }
    }

    public static void prewarmNativeFallback(final Context ctx) {
        if (ctx != null && shouldUseNativeSystemTts(engineMode(ctx))) {
            ensureNativeTts(ctx);
        }
        prewarmFillers(ctx);
    }

    /** Verifies RIFF/WAVE header and minimum audio payload length so proxy/HTML errors are never cached. */
    public static boolean isValidWaveAudio(byte[] bytes) {
        return bytes != null
                && bytes.length > 512
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'A' && bytes[10] == 'V' && bytes[11] == 'E';
    }

    private static byte[] downloadBytes(String urlStr, int timeoutMs, int gen) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestProperty("User-Agent", "CineTV-EMA-Lightning/2.0 (" + SOURCE_REPO_URL + ")");
            if (conn.getResponseCode() != 200) return null;
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream(65536)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (gen != GENERATION.get() || Thread.currentThread().isInterrupted()) return null;
                    out.write(buf, 0, n);
                    if (out.size() > 8 * 1024 * 1024) return null;
                }
                return out.toByteArray();
            }
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readStream(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }

    private static void trimCacheDir(File dir) {
        try {
            File[] files = dir.listFiles((d, name) -> name.endsWith(".wav"));
            if (files == null || files.length <= MAX_CACHE_FILES) return;
            Arrays.sort(files, Comparator.comparingLong(File::lastModified));
            int toDelete = files.length - MAX_CACHE_FILES;
            for (int i = 0; i < toDelete; i++) {
                //noinspection ResultOfMethodCallIgnored
                files[i].delete();
            }
        } catch (Throwable ignored) {}
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (int i = 0; i < 16; i++) {
                sb.append(String.format(Locale.US, "%02x", d[i] & 0xFF));
            }
            return sb.toString();
        } catch (Throwable t) {
            return String.valueOf(s.hashCode() & 0x7FFFFFFF);
        }
    }

    /** Foreign proper names and cinema terms she would otherwise read letter by letter the Turkish way. */
    private static final java.util.Map<String, String> SAYS = new java.util.HashMap<>();
    static {
        String[] pairs = {
                "christopher", "kristofır", "nolan", "nolın", "steven", "stiivın", "spielberg", "şpilbörg", "quentin", "kuentin",
                "tarantino", "tarantino", "martin", "martin", "scorsese", "skorsizi", "stanley", "stenli", "kubrick", "kübrik",
                "david", "deyvid", "fincher", "finçır", "denis", "denis", "villeneuve", "vilnöv", "ridley", "ridli", "scott", "skat",
                "james", "ceyms", "cameron", "kemırın", "leonardo", "leonardo", "dicaprio", "dikaprio", "brad", "bred", "pitt", "pit",
                "tom", "tom", "hanks", "henks", "cruise", "kruz", "keanu", "kenyu", "reeves", "riivs", "morgan", "morgın",
                "freeman", "friimın", "robert", "rabırt", "niro", "niro", "pacino", "paçino", "joaquin", "yokiin", "phoenix", "fiiniks",
                "heath", "hiit", "ledger", "ledcır", "matthew", "metyu", "mcconaughey", "mekkonahey", "hathaway", "hetıvey",
                "scarlett", "skarlıt", "johansson", "yohansın", "natalie", "natali", "portman", "portmın", "emma", "ema", "stone", "ston",
                "ryan", "rayn", "gosling", "goslig", "margot", "margo", "robbie", "robi", "cillian", "klayn", "murphy", "mörfi",
                "wes", "ves", "anderson", "endırsın", "greta", "greta", "gerwig", "görvig", "jordan", "cordın", "peele", "piil",
                "alfred", "alfrıt", "hitchcock", "hiçkok", "akira", "akira", "kurosawa", "kurosava", "hayao", "hayao", "miyazaki", "miyazaki",
                "pedro", "pedro", "almodovar", "almodovar", "almodóvar", "almodovar", "guillermo", "giyermo", "toro", "toro",
                "alfonso", "alfonzo", "cuaron", "kuaron", "cuarón", "kuaron", "alejandro", "alehandro", "inarritu", "inyaritu", "iñárritu", "inyaritu",
                "bong", "bong", "joon", "cun", "ho", "ho", "park", "park", "chan", "çan", "wook", "vuk", "wong", "vong", "kar", "kar", "wai", "vey",
                "andrei", "andrey", "tarkovsky", "tarkovski", "ingmar", "ingmar", "bergman", "börgmın", "federico", "federiko", "fellini", "fellini",
                "sergio", "sercio", "leone", "leone", "ennio", "enyo", "morricone", "morikone", "hans", "hans", "zimmer", "zimır",
                "john", "con", "williams", "vilyıms", "howard", "havırd", "shore", "şor", "ludwig", "ludvig", "göransson", "görınsın",
                "francis", "frensis", "ford", "ford", "coppola", "kopola", "sofia", "sofya", "coen", "koen", "ethan", "iitın", "joel", "coıl",
                "paul", "pol", "thomas", "tomas", "michael", "maykıl", "mann", "men", "caan", "kan", "fassbinder", "fesbindır",
                "christian", "krisçın", "bale", "beyl", "hugh", "hyu", "jackman", "cekmın", "jake", "ceyk", "gyllenhaal", "caylınhıl",
                "willem", "vilım", "dafoe", "dafo", "ralph", "reyf", "fiennes", "fayns", "gary", "geri", "oldman", "oldmın",
                "anthony", "entoni", "hopkins", "hopkins", "daniel", "denyıl", "day", "dey", "lewis", "luis", "craig", "kreyg",
                "meryl", "merıl", "streep", "striip", "cate", "keyt", "blanchett", "blenşıt", "winslet", "vinslıt", "tilda", "tilda", "swinton", "svintın",
                "timothee", "timoti", "timothée", "timoti", "chalamet", "şalame", "zendaya", "zendaya", "florence", "florıns", "pugh", "pyu",
                "austin", "ostin", "butler", "batlır", "anya", "anya", "taylor", "teylır", "joy", "coy", "pascal", "paskal",
                "oscar", "oskır", "isaac", "ayzek", "adam", "edım", "driver", "drayvır", "mads", "meds", "mikkelsen", "mikılsın",
                "christoph", "kristof", "waltz", "vals", "javier", "haviyer", "bardem", "bardem", "penelope", "penelope", "cruz", "kruz",
                "viggo", "vigo", "mortensen", "mortınsın", "ian", "Ayn", "mckellen", "mekkellın", "elijah", "eliya", "wood", "vud",
                "sean", "şan", "connery", "kanıri", "bean", "biin", "penn", "pen", "liam", "laym", "neeson", "niisın",
                "clint", "klint", "eastwood", "iistvud", "harrison", "herisın", "samuel", "semyuıl", "jackson", "ceksın",
                "denzel", "denzıl", "washington", "vaşintın", "will", "vil", "smith", "smit", "edward", "edvırd", "norton", "nortın",
                "jodie", "codi", "foster", "fastır", "sigourney", "sigorni", "weaver", "viivır", "uma", "uma", "thurman", "törmın",
                "charlize", "şarliz", "theron", "terın", "nicole", "nikol", "kidman", "kidmın", "julianne", "culiyen", "moore", "mur",
                "viola", "vayola", "davis", "deyvis", "frances", "frensis", "mcdormand", "mekdormınd", "olivia", "olivya", "colman", "kolmın",
                "bryan", "brayn", "cranston", "krenstın", "aaron", "erın", "bob", "bob", "odenkirk", "odınkörk", "vince", "vins", "gilligan", "giligın",
                "steve", "stiiv", "buscemi", "buşemi", "walt", "volt", "disney", "dizni", "pixar", "piksar", "marvel", "marvıl", "studio", "stüdyo", "ghibli", "gibli",
                "night", "nayt", "knight", "nayt", "dark", "dark", "batman", "betmen", "joker", "joker", "star", "star", "wars", "vors",
                "love", "lav", "story", "stori", "life", "layf", "world", "vörld", "new", "nyu", "york", "york", "city", "siti",
                "woman", "vumın", "girl", "görl", "house", "haus", "home", "hom", "alone", "elon",
                "the", "dı", "of", "ov", "and", "end", "to", "tu", "with", "viz", "for", "for",
                "you", "yu", "my", "may", "we", "vi", "they", "dey", "she", "şi",
                "are", "ar", "was", "vaz", "last", "lest", "first", "först", "good", "gud", "bad", "bed", "big", "big",
                "little", "litıl", "time", "taym", "day", "dey", "back", "bek", "future", "fyüçır", "space", "speys", "odyssey", "odısi",
                "apocalypse", "apokılips", "now", "nav", "taxi", "taksi", "shining", "şayning", "psycho", "sayko",
                "jaws", "cavs", "alien", "eyliyın", "titanic", "titanik", "avatar", "avatar", "gladiator", "gladyatör", "matrix", "metriks",
                "oppenheimer", "opınhaymır", "barbie", "barbi", "dune", "dyun", "parasite", "parazit", "whiplash", "vipleş",
                "netflix", "netfliks", "youtube", "yutub", "google", "gugıl", "apple", "epıl", "airpods", "eyirpods",
                "mubi", "mubi", "exxen", "eksen", "spotify", "sıpotifay", "tizen", "tayzın", "soundbar", "saundbar",
                "trailer", "treylır", "series", "siiriz", "season", "siizın", "episode", "epizod", "show", "şov",
                "dolby", "dolbi", "atmos", "atmos", "vision", "vijın", "prime", "praym", "max", "meks", "plus", "plas",
                "gemini", "ceminay", "bluetooth", "bluutut", "android", "android",
                "shawshank", "şovşenk", "redemption", "ridempşın", "inception", "insepşın", "interstellar", "interstelar",
                "avengers", "evencırs", "guardians", "gardiyıns", "guardian", "gardiyın", "galaxy", "galaksi",
                "black", "blek", "white", "vayt", "blood", "blad", "shadow", "şedov", "shadows", "şedovs",
                "ghost", "gost", "beauty", "byuti", "beast", "biist", "dream", "driim", "dreams", "driims",
                "midnight", "midnayt", "moonlight", "munlayt", "sunshine", "sanşayn", "forever", "forevır", "beyond", "biyond",
                "empire", "empayır", "strikes", "strayks", "returns", "ritörns", "awakens", "eveykıns", "rising", "rayzing",
                "legacy", "legısi", "kingdom", "kingdım", "heaven", "hevın", "angel", "eyncıl", "angels", "eyncıls",
                "secret", "siikrıt", "secrets", "siikrıts", "island", "aylınd", "shutter", "şatır", "whisper", "vispır",
                "silence", "saylıns", "lambs", "lembs", "country", "kantri", "blade", "bleyd", "runner", "ranır",
                "stranger", "streyncır", "things", "tings", "mirror", "mirır", "wick", "vik", "furious", "fyuriyıs",
                "mission", "mişın", "impossible", "impasıbıl", "dead", "ded", "alive", "elayv", "winter", "vintır",
                "summer", "samır", "autumn", "otım", "soldier", "solcır", "thunder", "tandır", "lightning", "laytning",
                "fire", "fayır", "water", "votır", "earth", "ört", "river", "rivır", "mountain", "mauntın",
                "forest", "forıst", "heart", "hart", "mind", "maynd", "eyes", "ays", "wide", "vayd",
                "escape", "eskeyp", "prison", "prizın", "break", "breyk", "breaking", "breyking", "club", "klab",
                "fight", "fayt", "pulp", "palp", "fiction", "fikşın", "true", "tru", "lies", "lays",
                "detective", "detektiv", "mystery", "mistıri", "murder", "mördır", "chronicles", "kronikıls", "legend", "lecınd",
                "hunter", "hantır", "hunters", "hantırs", "reckoning", "rekıning", "judgment", "cacmınt", "terminator", "törmineytır",
                "predator", "predatır", "jurassic", "curasik", "spider", "spaydır", "iron", "ayırn", "captain", "keptın",
                "strange", "streync", "deadpool", "dedpul", "wolverine", "vulvırin", "harry", "heri", "potter", "patır",
                "hobbit", "habit", "fellowship", "felovşip", "towers", "tavırs", "king", "king", "queen", "kviin",
                "princess", "prinses", "prince", "prins", "warrior", "voriyır", "warriors", "voriyırs", "dragon", "dregın",
                "wolf", "vulf", "wall", "vol", "street", "striit", "green", "griin", "mile", "mayl", "blue", "blu",
                "velvet", "velvıt", "orange", "orınc", "clockwork", "klakvörk", "django", "cango", "unchained", "ançeynd",
                "inglourious", "ingloriyıs", "reservoir", "rezervuar", "scarface", "skarfeys", "godfather", "gadfadır",
                "goodfellas", "gudfelas", "departed", "dipartıd", "prestige", "prestij", "dunkirk", "dankörk",
                "arrival", "erayvıl", "prisoners", "prizınırs", "zodiac", "zodyak", "social", "soşıl", "network", "netvörk",
                "birdman", "bördmen", "revenant", "revınınt", "spotlight", "sıpotlayt", "handmaiden", "hendmeydın",
                "spirited", "spiritıd", "away", "evey", "castle", "kasıl", "grave", "greyv", "fireflies", "fayırflays",
                "your", "yor", "name", "neym", "weathering", "vedıring", "perfect", "pörfekt", "drive", "drayv",
                "lighthouse", "laythaus", "everything", "evriting", "everywhere", "evriver", "once", "vans",
                "lives", "layvs", "killers", "kilırs", "flower", "flavır", "moon", "mun",
                "wicked", "vikıd", "challengers", "çelıncırs", "substance", "sabstıns", "conclave", "konkleyv",
                "cuma", "cumaa"
        };
        for (int i = 0; i + 1 < pairs.length; i += 2) SAYS.put(pairs[i], pairs[i + 1]);
    }

    /**
     * Pure script sanitizer for Turkish neural TTS: transliterates Cyrillic and Greek titles into
     * Turkish-readable Latin letters and removes unsupported scripts (Hangul, CJK, Arabic, Hebrew,
     * Devanagari, Thai, etc.) that otherwise cause garbled speech or remote Gradio errors.
     */
    public static String transliterateAndSanitizeNonLatin(String text) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            String cyr = transliterateCyrillic(c);
            if (cyr != null) {
                sb.append(cyr);
                continue;
            }
            String grk = transliterateGreek(c);
            if (grk != null) {
                sb.append(grk);
                continue;
            }
            // Keep ASCII, Latin-1/Latin Extended (incl. Turkish ÇĞİÖŞÜ), digits, punctuation, and whitespace
            if (c <= 0x024F || (c >= 0x2000 && c <= 0x206F) || c == '★' || c == '✓') {
                sb.append(c);
            } else {
                // Drop unsupported non-Latin glyphs (CJK/Hangul/Arabic/Hebrew/etc.) as soft whitespace
                sb.append(' ');
            }
        }
        return sb.toString();
    }

    private static String transliterateCyrillic(char c) {
        boolean upper = Character.isUpperCase(c);
        char lo = Character.toLowerCase(c);
        String out;
        switch (lo) {
            case 'а': out = "a"; break;
            case 'б': out = "b"; break;
            case 'в': out = "v"; break;
            case 'г': out = "g"; break;
            case 'д': out = "d"; break;
            case 'е': out = "e"; break;
            case 'ё': out = "yo"; break;
            case 'ж': out = "j"; break;
            case 'з': out = "z"; break;
            case 'и': case 'і': out = "i"; break;
            case 'й': out = "y"; break;
            case 'к': out = "k"; break;
            case 'л': out = "l"; break;
            case 'м': out = "m"; break;
            case 'н': out = "n"; break;
            case 'о': out = "o"; break;
            case 'п': out = "p"; break;
            case 'р': out = "r"; break;
            case 'с': out = "s"; break;
            case 'т': out = "t"; break;
            case 'у': out = "u"; break;
            case 'ф': out = "f"; break;
            case 'х': out = "h"; break;
            case 'ц': out = "ts"; break;
            case 'ч': out = "ç"; break;
            case 'ш': case 'щ': out = "ş"; break;
            case 'ъ': case 'ь': out = ""; break;
            case 'ы': out = "ı"; break;
            case 'э': out = "e"; break;
            case 'ю': out = "yu"; break;
            case 'я': out = "ya"; break;
            case 'ї': out = "yi"; break;
            case 'є': out = "ye"; break;
            default: return null;
        }
        if (upper && !out.isEmpty()) {
            return out.substring(0, 1).toUpperCase(new Locale("tr")) + out.substring(1);
        }
        return out;
    }

    private static String transliterateGreek(char c) {
        boolean upper = Character.isUpperCase(c);
        char lo = Character.toLowerCase(c);
        String out;
        switch (lo) {
            case 'α': case 'ά': out = "a"; break;
            case 'β': out = "v"; break;
            case 'γ': out = "g"; break;
            case 'δ': out = "d"; break;
            case 'ε': case 'έ': out = "e"; break;
            case 'ζ': out = "z"; break;
            case 'η': case 'ή': case 'ι': case 'ί': case 'ϊ': out = "i"; break;
            case 'θ': out = "t"; break;
            case 'κ': out = "k"; break;
            case 'λ': out = "l"; break;
            case 'μ': out = "m"; break;
            case 'ν': out = "n"; break;
            case 'ξ': out = "ks"; break;
            case 'ο': case 'ό': case 'ω': case 'ώ': out = "o"; break;
            case 'π': out = "p"; break;
            case 'ρ': out = "r"; break;
            case 'σ': case 'ς': out = "s"; break;
            case 'τ': out = "t"; break;
            case 'υ': case 'ύ': case 'ϋ': out = "u"; break;
            case 'φ': out = "f"; break;
            case 'χ': out = "h"; break;
            case 'ψ': out = "ps"; break;
            default: return null;
        }
        if (upper && !out.isEmpty()) {
            return out.substring(0, 1).toUpperCase(new Locale("tr")) + out.substring(1);
        }
        return out;
    }

    /** Matches Latin words (or the stem before an apostrophe like "Nolan'ın" -> "Nolan"). */
    private static final java.util.regex.Pattern WORD = java.util.regex.Pattern.compile("(?<![\\p{L}])[A-Za-zÀ-ÖØ-öø-ÿ]+(?='[\\p{L}]+|(?![\\p{L}]))");
    /** Letters and pairs Turkish never writes: a word with one of them is English (or another foreign tongue). */
    private static final java.util.regex.Pattern FOREIGN = java.util.regex.Pattern.compile("(?i)[wxq]|th|sh|ch|ph|ck|ee|oo|ea|gh|ou|sch|tch|tion|sion|dge|ight|ture|cious|tious|^kn|^wr");

    /** Respells English/foreign words and stems in Turkish letters so the Turkish voice says them naturally. */
    static String turkishPhonetics(String text) {
        java.util.regex.Matcher m = WORD.matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String w = m.group();
            String lower = w.toLowerCase(java.util.Locale.ROOT);
            String said = SAYS.get(lower);
            if (said == null && FOREIGN.matcher(lower).find() && lower.length() > 1) said = respell(lower);
            if (said == null) said = w;
            else if (Character.isUpperCase(w.charAt(0)) && !said.isEmpty()) said = said.substring(0, 1).toUpperCase(new java.util.Locale("tr")) + said.substring(1);
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(said));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String respell(String w) {
        String s = w.replace("'", "");
        if (s.startsWith("kn") && s.length() > 2) s = s.substring(1);
        if (s.startsWith("wr") && s.length() > 2) s = s.substring(1);
        String[][] rules = {
                {"cious", "şıs"}, {"tious", "şıs"}, {"tion", "şın"}, {"sion", "jın"}, {"ture", "çır"},
                {"ight", "ayt"}, {"ough", "of"}, {"augh", "of"}, {"igh", "ay"}, {"dge", "c"}, {"tch", "ç"}, {"sch", "ş"},
                {"sh", "ş"}, {"ch", "ç"}, {"th", "t"}, {"ph", "f"}, {"ck", "k"}, {"qu", "kv"}, {"wh", "v"}, {"gh", "g"},
                {"ee", "i"}, {"ea", "i"}, {"oo", "u"}, {"ou", "au"}, {"ow", "ov"}, {"ai", "ey"}, {"ay", "ey"}, {"ey", "ey"},
                {"oa", "o"}, {"ie", "i"}, {"x", "ks"}, {"q", "k"}, {"w", "v"}, {"j", "c"}
        };
        for (String[] r : rules) s = s.replace(r[0], r[1]);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char next = i + 1 < s.length() ? s.charAt(i + 1) : ' ';
            if (c == 'c') b.append(next == 'e' || next == 'i' || next == 'y' ? 's' : 'k');
            else if (c == 'y' && i == s.length() - 1 && i > 0) b.append('i');
            else b.append(c);
        }
        String r = b.toString();
        if (r.length() > 3 && r.endsWith("e") && "aeiouı".indexOf(r.charAt(r.length() - 2)) < 0) r = r.substring(0, r.length() - 1);
        return r;
    }
}
