package com.cinetv.launcher.device;

import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Real-time, zero-allocation Home Cinema PCM DSP Processor for AlptugPlayer.
 * Attached to Media3's {@code DefaultAudioSink} ONLY when active PCM processing is requested
 * (so HDMI eARC / ARC Dolby Atmos, TrueHD, and DTS-HD MA bitstreams stay untouched in Passthrough mode).
 *
 * Provides three reference cinema DSP stages controllable live mid-scene:
 * <ol>
 *   <li><b>Dialogue Clarity ({@link CinemaPlaybackEngine#SOUND_DIALOGUE}):</b> +4.5 dB center-channel
 *       lift on 5.1/7.1 sources + 2nd-order RBJ biquad presence peaking EQ at 2.4 kHz (Q=1.05) to make
 *       whispered movie dialogue cut effortlessly through orchestral scores and effects.</li>
 *   <li><b>Night Cinema DRC ({@link CinemaPlaybackEngine#SOUND_NIGHT_DRC}):</b> broadcast-grade
 *       soft-knee dynamic range compressor (6 ms attack, 220 ms release, -20 dBFS threshold, 4.5:1 ratio,
 *       +7.5 dB makeup gain, soft-tanh limiter) so late-night films stay crystal-clear without booming bass.</li>
 *   <li><b>Precision A/V Lip-Sync Delay Line ({@code 0..300 ms}):</b> preallocated circular ring buffer
 *       that aligns early audio with TV HDR video processing latency.</li>
 * </ol>
 */
public final class CinemaAudioProcessor extends BaseAudioProcessor {

    /** Live cinema sound mode (read per audio buffer without restarting playback). */
    public static volatile int soundMode = CinemaPlaybackEngine.SOUND_PASSTHROUGH;
    /** Live positive audio delay in milliseconds (0..300 ms) for lip-sync alignment. */
    public static volatile int delayMs = 0;

    private static final int MAX_DELAY_MS = 320;

    private int channels;
    private int sampleRate;
    private int encoding;

    // 2nd-order RBJ peaking biquad coefficients (2.4 kHz, Q=1.05, +4.2 dB) & per-channel state
    private float b0 = 1f, b1 = 0f, b2 = 0f, a1 = 0f, a2 = 0f;
    private float[] z1 = new float[8];
    private float[] z2 = new float[8];

    // Night DRC stereo/multichannel linked envelope follower state
    private float env = 0f;
    private float attackCoeff = 0.01f;
    private float releaseCoeff = 0.0005f;

    // Circular lip-sync delay ring buffer (allocated on configure if needed; zero per-frame allocations)
    private float[] delayRing;
    private int delayRingFrames;
    private int delayWriteFrame;

    // Scratch per-frame sample buffer (max 8 channels) to keep queueInput allocation-free
    private final float[] frameBuf = new float[8];

    /** Computes normalized RBJ peaking EQ biquad coefficients [b0, b1, b2, a1, a2] (pure, unit-testable). */
    public static float[] computePeakingBiquad(int sampleRateHz, float centerFreqHz, float q, float gainDb) {
        double fs = Math.max(8000, sampleRateHz);
        double fc = Math.max(80.0, Math.min(fs * 0.42, centerFreqHz));
        double A = Math.pow(10.0, gainDb / 40.0);
        double w0 = 2.0 * Math.PI * fc / fs;
        double cosW0 = Math.cos(w0);
        double sinW0 = Math.sin(w0);
        double alpha = sinW0 / (2.0 * Math.max(0.25, q));

        double rawB0 = 1.0 + alpha * A;
        double rawB1 = -2.0 * cosW0;
        double rawB2 = 1.0 - alpha * A;
        double rawA0 = 1.0 + alpha / A;
        double rawA1 = -2.0 * cosW0;
        double rawA2 = 1.0 - alpha / A;

        return new float[]{
                (float) (rawB0 / rawA0),
                (float) (rawB1 / rawA0),
                (float) (rawB2 / rawA0),
                (float) (rawA1 / rawA0),
                (float) (rawA2 / rawA0)
        };
    }

    /**
     * Computes Night Cinema soft-knee compressor gain multiplier for a linked peak envelope (0..1+).
     * Threshold = -20 dBFS (~0.10), Ratio = 4.5:1, Knee = 6 dB, Makeup = +7.5 dB (~2.37x).
     */
    public static float computeNightCompressionGain(float envelopeLevel) {
        double level = Math.max(1e-5, envelopeLevel);
        double db = 20.0 * Math.log10(level);
        final double thresholdDb = -20.0;
        final double ratio = 4.5;
        final double kneeDb = 6.0;
        final double halfKnee = kneeDb * 0.5;

        double outDb;
        if (db < thresholdDb - halfKnee) {
            outDb = db;
        } else if (db > thresholdDb + halfKnee) {
            outDb = thresholdDb + (db - thresholdDb) / ratio;
        } else {
            double delta = db - thresholdDb + halfKnee;
            outDb = db + ((1.0 / ratio - 1.0) * delta * delta) / (2.0 * kneeDb);
        }
        double reductionDb = outDb - db;
        // +7.2 dB gentle makeup gain brings whispered dialogue up while peaks stay controlled
        double totalDb = reductionDb + 7.2;
        return (float) Math.pow(10.0, totalDb / 20.0);
    }

    /** Transparent soft-tanh limiter above 0.85 to guarantee zero harsh digital clipping. */
    public static float softLimit(float v) {
        float a = Math.abs(v);
        if (a <= 0.85f) return v;
        return Math.signum(v) * (0.85f + 0.15f * (float) Math.tanh((a - 0.85f) / 0.15f));
    }

    @Override
    protected AudioFormat onConfigure(AudioFormat in) throws UnhandledAudioFormatException {
        boolean validEnc = in.encoding == C.ENCODING_PCM_16BIT || in.encoding == C.ENCODING_PCM_FLOAT;
        if (!validEnc || in.channelCount < 1 || in.channelCount > 8) {
            return AudioFormat.NOT_SET;
        }
        channels = in.channelCount;
        sampleRate = Math.max(8000, in.sampleRate);
        encoding = in.encoding;

        float[] coef = computePeakingBiquad(sampleRate, 2400f, 1.05f, 4.2f);
        b0 = coef[0];
        b1 = coef[1];
        b2 = coef[2];
        a1 = coef[3];
        a2 = coef[4];
        for (int i = 0; i < 8; i++) {
            z1[i] = 0f;
            z2[i] = 0f;
        }

        // Envelope time constants: 6 ms attack, 220 ms release
        attackCoeff = 1f - (float) Math.exp(-1.0 / (sampleRate * 0.006));
        releaseCoeff = 1f - (float) Math.exp(-1.0 / (sampleRate * 0.220));
        env = 0f;

        // Preallocate circular delay ring only up to MAX_DELAY_MS
        delayRingFrames = Math.max(1, (int) Math.ceil(sampleRate * (MAX_DELAY_MS / 1000.0))) + 4;
        int needed = delayRingFrames * channels;
        if (delayRing == null || delayRing.length < needed) {
            delayRing = new float[needed];
        } else {
            java.util.Arrays.fill(delayRing, 0, needed, 0f);
        }
        delayWriteFrame = 0;

        // Keep original channel layout and 16-bit PCM so downstream SpatialProcessor or AudioTrack works seamlessly
        return new AudioFormat(sampleRate, channels, C.ENCODING_PCM_16BIT);
    }

    private float readSample(ByteBuffer input) {
        if (encoding == C.ENCODING_PCM_FLOAT) {
            float v = input.getFloat();
            return Float.isNaN(v) ? 0f : Math.max(-1f, Math.min(1f, v));
        }
        return input.getShort() / 32768f;
    }

    @Override
    public void queueInput(ByteBuffer input) {
        int bytesPerSample = encoding == C.ENCODING_PCM_FLOAT ? 4 : 2;
        int frameBytesIn = channels * bytesPerSample;
        int frames = (input.limit() - input.position()) / frameBytesIn;
        if (frames <= 0) return;

        ByteBuffer out = replaceOutputBuffer(frames * channels * 2);
        input.order(ByteOrder.nativeOrder());

        final int mode = soundMode;
        final int dMs = CinemaPlaybackEngine.clampAvSyncMs(delayMs);
        final int delayFrames = dMs > 0
                ? Math.min(delayRingFrames - 2, Math.round(sampleRate * (dMs / 1000f)))
                : 0;
        final boolean hasCenter = channels >= 6; // Standard 5.1 / 7.1 layout: FL, FR, C, LFE, SL, SR...

        for (int f = 0; f < frames; f++) {
            float framePeak = 0f;
            for (int c = 0; c < channels; c++) {
                float s = readSample(input);
                if (mode == CinemaPlaybackEngine.SOUND_DIALOGUE) {
                    // +4.5 dB center-channel speech lift on multichannel mixes
                    if (hasCenter && c == 2) s *= 1.68f;
                    // 2.4 kHz RBJ presence peaking biquad (Direct Form II Transposed)
                    float y = b0 * s + z1[c];
                    z1[c] = b1 * s - a1 * y + z2[c];
                    z2[c] = b2 * s - a2 * y;
                    s = y;
                } else if (mode == CinemaPlaybackEngine.SOUND_NIGHT_DRC) {
                    // Gentle +2.5 dB center boost & slight LFE bass attenuation for late-night clarity
                    if (hasCenter && c == 2) s *= 1.33f;
                    else if (hasCenter && c == 3) s *= 0.68f;
                }
                frameBuf[c] = s;
                float absS = Math.abs(s);
                if (absS > framePeak) framePeak = absS;
            }

            if (mode == CinemaPlaybackEngine.SOUND_NIGHT_DRC) {
                float coeff = framePeak > env ? attackCoeff : releaseCoeff;
                env += coeff * (framePeak - env);
                float gain = computeNightCompressionGain(env);
                for (int c = 0; c < channels; c++) {
                    frameBuf[c] *= gain;
                }
            }

            // Apply precision lip-sync circular delay if configured (> 0 ms)
            if (delayFrames > 0 && delayRing != null) {
                int readFrame = delayWriteFrame - delayFrames;
                if (readFrame < 0) readFrame += delayRingFrames;
                int wOff = delayWriteFrame * channels;
                int rOff = readFrame * channels;
                for (int c = 0; c < channels; c++) {
                    delayRing[wOff + c] = frameBuf[c];
                    frameBuf[c] = delayRing[rOff + c];
                }
                delayWriteFrame++;
                if (delayWriteFrame >= delayRingFrames) delayWriteFrame = 0;
            }

            for (int c = 0; c < channels; c++) {
                float limited = softLimit(frameBuf[c]);
                out.putShort((short) Math.max(-32768, Math.min(32767, Math.round(limited * 32767f))));
            }
        }

        input.position(input.limit());
        out.flip();
    }

    @Override
    protected void onFlush() {
        clearState();
    }

    @Override
    protected void onReset() {
        clearState();
        delayRing = null;
        delayRingFrames = 0;
    }

    private void clearState() {
        env = 0f;
        delayWriteFrame = 0;
        for (int i = 0; i < 8; i++) {
            z1[i] = 0f;
            z2[i] = 0f;
        }
        if (delayRing != null) {
            java.util.Arrays.fill(delayRing, 0f);
        }
    }
}
