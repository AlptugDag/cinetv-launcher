package com.cinetv.launcher.device;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Every sound synthesises without overrunning its buffer, is audible, and never clips. */
public class SoundBankTest {

    @Test
    public void everySoundIsAudibleAndClean() {
        for (SystemAudio.Sfx s : SystemAudio.Sfx.values()) {
            float[][] b = SystemAudio.synth(s);
            float peak = 0;
            for (float[] ch : b) for (float v : ch) {
                assertTrue(s + " is not finite", !Float.isNaN(v) && !Float.isInfinite(v));
                peak = Math.max(peak, Math.abs(v));
            }
            assertTrue(s + " is silent", peak > 0.5f);
            assertTrue(s + " clips", peak <= 0.9f);
            assertTrue(s + " is too long for SoundPool", b[0].length <= 44100 * 3);
        }
    }

    @Test
    public void channelGatingPreventsSystemAudioLeaks() {
        // UI/system channel MUST stay completely silent when UI audio is disabled, even if game audio is enabled
        assertFalse(SystemAudio.shouldPlayForChannel(false, false, true));
        assertFalse(SystemAudio.shouldPlayForChannel(false, false, false));
        assertTrue(SystemAudio.shouldPlayForChannel(false, true, false));
        assertTrue(SystemAudio.shouldPlayForChannel(false, true, true));

        // Game channel MUST obey gameEnabled independently of UI audio
        assertFalse(SystemAudio.shouldPlayForChannel(true, true, false));
        assertFalse(SystemAudio.shouldPlayForChannel(true, false, false));
        assertTrue(SystemAudio.shouldPlayForChannel(true, false, true));
        assertTrue(SystemAudio.shouldPlayForChannel(true, true, true));
    }
}
