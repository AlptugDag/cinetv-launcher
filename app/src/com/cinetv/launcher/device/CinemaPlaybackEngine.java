package com.cinetv.launcher.device;

import androidx.media3.common.C;
import androidx.media3.common.MimeTypes;

import java.util.List;
import java.util.Locale;

/**
 * Pure, deterministic home-cinema playback engine for AlptugPlayer.
 * Encapsulates modern reference cinema rules (exact 23.976p vs 24.000p cadence matching,
 * HDMI 2.1 QMS / 119.88 Hz 5:5 pulldown awareness, HDMI eARC bitstream passthrough preservation,
 * Dolby Vision Profile 7 FEL safety guard, HDR subtitle luminance dimming to eliminate OLED/Mini-LED
 * blooming, per-route A/V lip-sync storage, and live signal-path telemetry formatting).
 *
 * Strictly Android API 23 compatible and JVM unit-testable with zero UI allocations.
 */
public final class CinemaPlaybackEngine {

    // ---- Sound processing modes ----
    /** Pristine hardware bitstream passthrough (Dolby Atmos / TrueHD / E-AC3 / DTS-HD MA untouched). */
    public static final int SOUND_PASSTHROUGH = 0;
    /** Speech intelligibility boost (+4.5 dB center channel + 2.4 kHz RBJ presence EQ). */
    public static final int SOUND_DIALOGUE = 1;
    /** Late-night cinema dynamic range compressor (audible whispers, tamed explosions). */
    public static final int SOUND_NIGHT_DRC = 2;

    // ---- Auto Frame Rate (AFR) strategies ----
    /** Match exact cinema cadence (23.976/24/25/50/59.94 Hz), allowing seamless QMS or mode switch. */
    public static final int AFR_FULL = 0;
    /** Prefer exact multiples / seamless switches only (avoids HDMI blackout on non-QMS panels). */
    public static final int AFR_SEAMLESS_ONLY = 1;
    /** Keep the TV's current display mode untouched. */
    public static final int AFR_OFF = 2;

    // ---- HDR Subtitle Luminance Modes ----
    /** Reference auto-dimming: ~72% neutral gray (#D0D4DC) in HDR/DV/HLG, crisp #F2F4F8 in SDR. */
    public static final int SUB_HDR_AUTO = 0;
    /** Dedicated dark-room cinema gray (~65%, #B8BDC7) regardless of SDR/HDR. */
    public static final int SUB_HDR_CINEMA_GRAY = 1;
    /** Ultra-low-glare OLED night gray (~50%, #969CA8) for zero blooming. */
    public static final int SUB_HDR_LOW_GLARE = 2;
    /** Unattenuated 100% peak white (#FFFFFFFF). */
    public static final int SUB_HDR_WHITE = 3;

    // ---- Subtitle Cinema Size Scale Presets (fractional viewport height) ----
    public static final float[] SUB_TEXT_FRACTIONS = {0.044f, 0.0533f, 0.064f, 0.076f};
    public static final String[] SUB_SIZE_LABELS_TR = {"Küçük", "Sinema (Önerilen)", "Büyük", "Çok Büyük"};

    public static final int AV_SYNC_MIN_MS = 0;
    public static final int AV_SYNC_MAX_MS = 300;
    public static final int AV_SYNC_STEP_MS = 25;

    private CinemaPlaybackEngine() {}

    /** Display mode candidate extracted from Android's Display.Mode (pure value object for JVM testing). */
    public static final class ModeCandidate {
        public final int modeId;
        public final int width;
        public final int height;
        public final float refreshRate;

        public ModeCandidate(int modeId, int width, int height, float refreshRate) {
            this.modeId = modeId;
            this.width = width;
            this.height = height;
            this.refreshRate = refreshRate;
        }
    }

    /** Chosen display cadence match result. */
    public static final class ModeMatch {
        public final int modeId;
        public final float refreshRate;
        public final int pulldownMultiple;
        public final boolean exactCadence;
        public final boolean changedMode;
        public final boolean needsHdmiSettle;

        public ModeMatch(int modeId, float refreshRate, int pulldownMultiple,
                         boolean exactCadence, boolean changedMode, boolean needsHdmiSettle) {
            this.modeId = modeId;
            this.refreshRate = refreshRate;
            this.pulldownMultiple = pulldownMultiple;
            this.exactCadence = exactCadence;
            this.changedMode = changedMode;
            this.needsHdmiSettle = needsHdmiSettle;
        }
    }

    /**
     * Selects the highest-fidelity display refresh rate for a film's exact source frame rate.
     * Key reference rules:
     * <ul>
     *   <li>Distinguishes 23.976024 fps (NTSC film) from true 24.000 fps — avoids the 41.7-second frame-drop stutter.</li>
     *   <li>Recognizes exact 5:5 (119.88 / 120 Hz) and 2:2 (47.952 / 48 / 50 Hz) judder-free pulldown multiples.</li>
     *   <li>In {@link #AFR_SEAMLESS_ONLY}, stays on the current refresh rate if it is already an exact multiple (e.g. 119.88 Hz for 23.976p), avoiding HDMI blackout.</li>
     *   <li>Flags {@code needsHdmiSettle = true} when jumping to a different display mode rate so playback can pause briefly during HDMI resync.</li>
     * </ul>
     */
    public static ModeMatch selectBestMode(float videoFps,
                                           List<ModeCandidate> modes,
                                           int currentModeId,
                                           int currentWidth,
                                           int currentHeight,
                                           float currentRefreshRate,
                                           int afrMode) {
        if (afrMode == AFR_OFF || videoFps < 15f || videoFps > 125f || modes == null || modes.isEmpty()) {
            return null;
        }
        // If current mode is already an exact judder-free multiple in SEAMLESS_ONLY mode, do not trigger a mode switch
        if (afrMode == AFR_SEAMLESS_ONLY && currentRefreshRate > 0f) {
            int curK = Math.max(1, Math.round(currentRefreshRate / videoFps));
            float curErr = Math.abs(currentRefreshRate - videoFps * curK) / curK;
            if (curErr <= 0.012f) {
                return new ModeMatch(currentModeId, currentRefreshRate, curK, true, false, false);
            }
        }

        ModeCandidate best = null;
        int bestK = 1;
        float bestErrPerFrame = Float.MAX_VALUE;
        double bestScore = Double.MAX_VALUE;

        for (int i = 0; i < modes.size(); i++) {
            ModeCandidate m = modes.get(i);
            if (m == null || m.width != currentWidth || m.height != currentHeight) continue;
            float r = m.refreshRate;
            if (r < 20f || r > 245f) continue;

            int k = Math.round(r / videoFps);
            if (k < 1 || k > 5) continue;

            float errPerFrame = Math.abs(r - videoFps * k) / k;
            // Reject mismatches worse than 0.045 fps/frame (e.g. 25 fps on 60 Hz or 23.976 on 50 Hz)
            if (errPerFrame > 0.045f) continue;

            // In SEAMLESS_ONLY, only accept modes within tight fractional tolerance or same-family rate
            if (afrMode == AFR_SEAMLESS_ONLY && errPerFrame > 0.015f) continue;

            // Score: lower is better.
            // Exact fractional match (<= 0.008 fps/frame, e.g. 23.976->23.976 or 119.88) dominates approximate 24.000
            boolean exact = errPerFrame <= 0.008f;
            double score = (exact ? 0.0 : 100.0) + (errPerFrame * 2500.0);

            if (afrMode == AFR_SEAMLESS_ONLY) {
                // Prefer staying on current mode or higher-refresh exact multiple (119.88/120 Hz) for smooth UI + 5:5 pulldown
                if (m.modeId == currentModeId) score -= 8.0;
                if (k == 5 || k == 4) score += 0.5;
                else if (k == 1) score += 2.0;
                else score += 1.0 * k;
            } else {
                // AFR_FULL: prefer true 1:1 cinema rate (23.976 / 24 / 25), then 2:2 (48/50), then 5:5 (119.88/120)
                if (k == 1) score += 0.0;
                else if (k == 2) score += 1.5;
                else if (k == 5) score += 2.0; // 120 Hz 5:5 pulldown is completely judder-free
                else score += 4.0 + k;
            }

            if (score < bestScore) {
                bestScore = score;
                best = m;
                bestK = k;
                bestErrPerFrame = errPerFrame;
            }
        }

        if (best == null) return null;
        boolean changed = best.modeId != currentModeId;
        boolean exact = bestErrPerFrame <= 0.008f;
        // HDMI handshake blackout occurs mainly when switching to a significantly different rate
        boolean needsSettle = changed && Math.abs(best.refreshRate - currentRefreshRate) >= 1.5f;
        return new ModeMatch(best.modeId, best.refreshRate, bestK, exact, changed, needsSettle);
    }

    /**
     * Critical Home Cinema Rule: never attach custom PCM AudioProcessors when an external soundbar/AVR
     * or TV can handle untouched hardware bitstream passthrough (Dolby Atmos E-AC3 JOC, TrueHD, DTS-HD MA),
     * unless the user explicitly enabled headphones spatialization, Dialogue Clarity, Night DRC, or A/V Sync delay.
     */
    public static boolean shouldBypassPcmDsp(boolean headphonesConnected,
                                             int headphoneSpatialMode,
                                             int cinemaSoundMode,
                                             int avSyncDelayMs) {
        if (headphonesConnected && headphoneSpatialMode > 0) return false;
        if (cinemaSoundMode == SOUND_DIALOGUE || cinemaSoundMode == SOUND_NIGHT_DRC) return false;
        if (clampAvSyncMs(avSyncDelayMs) > 0) return false;
        return true;
    }

    /** Resolves effective cinema sound mode considering user choice and Night Viewing Mode audio preference. */
    public static int resolveEffectiveSoundMode(int savedMode, boolean nightCareAudioActive, boolean userExplicitlySet) {
        if (savedMode == SOUND_DIALOGUE || savedMode == SOUND_NIGHT_DRC) return savedMode;
        if (!userExplicitlySet && nightCareAudioActive) return SOUND_NIGHT_DRC;
        return SOUND_PASSTHROUGH;
    }

    /**
     * Preferred audio MIME priority list tailored to the connected audio output.
     * HDMI eARC / ARC sound systems prioritize lossless TrueHD, Atmos (E-AC3 JOC), DTS-HD MA, and multichannel Dolby/DTS.
     */
    public static String[] preferredAudioMimes(boolean externalArcOrEarc, int playbackProfile) {
        if (playbackProfile >= 2) {
            return new String[]{MimeTypes.AUDIO_AAC};
        }
        if (externalArcOrEarc && playbackProfile == 0) {
            return new String[]{
                    MimeTypes.AUDIO_E_AC3_JOC,
                    MimeTypes.AUDIO_TRUEHD,
                    MimeTypes.AUDIO_E_AC3,
                    MimeTypes.AUDIO_DTS_HD,
                    MimeTypes.AUDIO_DTS,
                    MimeTypes.AUDIO_AC3,
                    MimeTypes.AUDIO_AAC
            };
        }
        return new String[]{
                MimeTypes.AUDIO_E_AC3_JOC,
                MimeTypes.AUDIO_E_AC3,
                MimeTypes.AUDIO_AC3,
                MimeTypes.AUDIO_AAC,
                MimeTypes.AUDIO_OPUS
        };
    }

    /**
     * Detects 4K UHD Blu-ray Dolby Vision Profile 7 FEL/MEL tracks (`dvhe.07` / `dvh1.07`).
     * Most Android TVs only certify streaming DV Profile 5/8; attempting Profile 7 often results in a
     * black screen or magenta/green chroma fault even though a backwards-compatible HDR10 HEVC base layer exists.
     */
    public static boolean isDolbyVisionProfile7(String codecs) {
        if (codecs == null) return false;
        String c = codecs.toLowerCase(Locale.ROOT).trim();
        return c.startsWith("dvhe.07") || c.startsWith("dvh1.07")
                || c.contains("dvhe.07.") || c.contains("dvh1.07.");
    }

    /** True when the active video track uses HDR PQ (HDR10/HDR10+), HLG, or Dolby Vision transfer. */
    public static boolean isHdrContent(String sampleMimeType, int colorTransfer) {
        if (MimeTypes.VIDEO_DOLBY_VISION.equals(sampleMimeType)) return true;
        return colorTransfer == C.COLOR_TRANSFER_ST2084 || colorTransfer == C.COLOR_TRANSFER_HLG;
    }

    /**
     * Computes cinema-calibrated subtitle foreground ARGB color.
     * In HDR10/Dolby Vision (600–1500+ nits), pure #FFFFFF blinds viewers and triggers Mini-LED blooming;
     * AUTO mode dims HDR subtitles to reference neutral cinema gray (#D0D4DC, ~72% luminance).
     */
    public static int resolveSubtitleForegroundArgb(boolean isHdr, int subHdrMode) {
        switch (subHdrMode) {
            case SUB_HDR_CINEMA_GRAY:
                return 0xFFB8BDC7;
            case SUB_HDR_LOW_GLARE:
                return 0xFF969CA8;
            case SUB_HDR_WHITE:
                return 0xFFFFFFFF;
            case SUB_HDR_AUTO:
            default:
                return isHdr ? 0xFFD0D4DC : 0xFFF2F4F8;
        }
    }

    /** Soft cinematic edge drop-shadow color (slightly denser in HDR for effortless legibility without black boxes). */
    public static int resolveSubtitleEdgeArgb(boolean isHdr) {
        return isHdr ? 0xD8000000 : 0xB8000000;
    }

    /** Clamps subtitle size index to valid cinema presets. */
    public static int clampSubSizeIndex(int idx) {
        return Math.max(0, Math.min(SUB_TEXT_FRACTIONS.length - 1, idx));
    }

    /** Clamps A/V lip-sync audio delay into 0..300 ms snapped to 25 ms steps. */
    public static int clampAvSyncMs(int ms) {
        int clamped = Math.max(AV_SYNC_MIN_MS, Math.min(AV_SYNC_MAX_MS, ms));
        return Math.round(clamped / (float) AV_SYNC_STEP_MS) * AV_SYNC_STEP_MS;
    }

    /** Per-output-route preference key so Bluetooth, HDMI eARC, and TV speakers each remember their own lip-sync offset. */
    public static String avSyncPrefKey(String audioOutputType) {
        if (audioOutputType == null || audioOutputType.trim().isEmpty()) return "cineplayer_avsync_internal";
        String norm = audioOutputType.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
        return "cineplayer_avsync_" + norm;
    }

    /** Formats a crisp, unobtrusive Signal Path summary line for the Cinema HUD. */
    public static String formatSignalPath(int videoWidth,
                                          int videoHeight,
                                          String videoMime,
                                          int colorTransfer,
                                          float videoFps,
                                          float displayHz,
                                          String audioMime,
                                          int audioChannels,
                                          String audioOutputType,
                                          boolean directPassthrough,
                                          int cinemaSoundMode,
                                          int avSyncMs) {
        StringBuilder sb = new StringBuilder(96);
        // Resolution tier
        if (videoHeight >= 2000 || videoWidth >= 3600) sb.append("4K UHD");
        else if (videoHeight >= 1000) sb.append("1080p");
        else if (videoHeight >= 680) sb.append("720p");
        else if (videoHeight > 0) sb.append(videoHeight).append("p");
        else sb.append("Video");

        // Dynamic range
        if (MimeTypes.VIDEO_DOLBY_VISION.equals(videoMime)) sb.append(" · Dolby Vision");
        else if (colorTransfer == C.COLOR_TRANSFER_ST2084) sb.append(" · HDR10 PQ");
        else if (colorTransfer == C.COLOR_TRANSFER_HLG) sb.append(" · HLG");
        else sb.append(" · SDR");

        // Frame rate lock indicator
        if (videoFps > 1f) {
            sb.append(" · ").append(formatRate(videoFps));
            if (displayHz > 1f) {
                int k = Math.max(1, Math.round(displayHz / videoFps));
                boolean locked = Math.abs(displayHz - videoFps * k) / k <= 0.015f;
                sb.append("→").append(formatRate(displayHz)).append(" Hz");
                if (locked) sb.append(k > 1 ? " (" + k + ":" + k + " ✓)" : " ✓");
            } else {
                sb.append(" fps");
            }
        }

        // Audio codec & path
        String codecLabel = friendlyAudioCodec(audioMime);
        String chLabel = audioChannels == 8 ? "7.1" : audioChannels == 6 ? "5.1" : audioChannels == 2 ? "2.0" : "";
        if (!codecLabel.isEmpty() || !chLabel.isEmpty()) {
            sb.append(" · ");
            if (!codecLabel.isEmpty()) sb.append(codecLabel);
            if (!chLabel.isEmpty()) {
                if (!codecLabel.isEmpty()) sb.append(' ');
                sb.append(chLabel);
            }
        }

        if (directPassthrough) {
            sb.append(" · ").append(audioOutputType != null && !audioOutputType.isEmpty() ? audioOutputType : "TV")
                    .append(" Passthrough");
        } else if (cinemaSoundMode == SOUND_DIALOGUE) {
            sb.append(" · Diyalog+");
        } else if (cinemaSoundMode == SOUND_NIGHT_DRC) {
            sb.append(" · Gece DRC");
        }

        int sync = clampAvSyncMs(avSyncMs);
        if (sync > 0) sb.append(" · +").append(sync).append(" ms");

        return sb.toString();
    }

    public static String friendlyAudioCodec(String mime) {
        if (mime == null) return "";
        String m = mime.toLowerCase(Locale.ROOT);
        if (m.contains("eac3-joc") || m.contains("ec+3")) return "Atmos";
        if (m.contains("true-hd")) return "TrueHD";
        if (m.contains("eac3")) return "DD+";
        if (m.contains("ac3")) return "DD";
        if (m.contains("dts-hd") || m.contains("vnd.dts.hd")) return "DTS-HD";
        if (m.contains("dts")) return "DTS";
        if (m.contains("opus")) return "Opus";
        if (m.contains("mp4a") || m.contains("aac")) return "AAC";
        return "";
    }

    public static String formatRate(float rate) {
        if (Math.abs(rate - Math.round(rate)) < 0.005f) {
            return String.valueOf(Math.round(rate));
        }
        return String.format(Locale.ROOT, "%.3f", rate);
    }

    public static String soundModeLabelTr(int mode) {
        switch (mode) {
            case SOUND_DIALOGUE: return "Diyalog Netleştirme (+4.5 dB)";
            case SOUND_NIGHT_DRC: return "Gece Sineması (Dinamik Aralık)";
            default: return "Doğrudan Passthrough (Atmos/eARC)";
        }
    }

    public static String afrModeLabelTr(int mode) {
        switch (mode) {
            case AFR_SEAMLESS_ONLY: return "Kesintisiz (QMS / 120Hz)";
            case AFR_OFF: return "Kapalı";
            default: return "Tam Sinema (23.976 / 24p)";
        }
    }

    public static String subHdrModeLabelTr(int mode) {
        switch (mode) {
            case SUB_HDR_CINEMA_GRAY: return "Sinema Gri (%65)";
            case SUB_HDR_LOW_GLARE: return "Gece / OLED (%50)";
            case SUB_HDR_WHITE: return "Standart Beyaz (%100)";
            default: return "Otomatik HDR Kısma (Referans)";
        }
    }
}
