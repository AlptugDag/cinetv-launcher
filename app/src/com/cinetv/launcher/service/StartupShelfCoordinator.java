package com.cinetv.launcher.service;

/**
 * Pure, JVM-testable state machine governing TV startup / standby-wake showcase loading and
 * voice greeting arbitration.
 *
 * Guarantees three invariants:
 *  1. Single-flight fresh shelf: at most one fresh showcase fetch (AI curate or category fallback)
 *     runs at a time, and once a fresh showcase lands for the current boot/wake session, delayed
 *     timers, NetworkCallback, or duplicate onResume triggers never refresh it a second time.
 *  2. No stale-shelf flash on power-on / wake: while a fresh showcase is pending (or waiting
 *     briefly for boot Wi-Fi behind the held splash), the previous session's cached showcase is
 *     not pushed to screen prematurely.
 *  3. Uninterrupted startup TTS: the startup greeting never reads the previous session's stale
 *     shelf while a fresh shelf is pending, and a fresh shelf arrival never cuts off an active
 *     startup greeting mid-sentence with a redundant SHELF_SWITCH announcement.
 */
public final class StartupShelfCoordinator {

    public enum SpeechAction {
        NONE,
        SPEAK_GREETING,
        SPEAK_SHELF_SWITCH
    }

    public enum ResumeShelfAction {
        NONE,
        START_FRESH_WITH_SPLASH,
        START_FRESH_SILENT,
        RESTORE_PENDING_ONLY
    }

    /** Window after startup greeting begins during which background shelf landings must never interrupt speech. */
    public static final long GREETING_INTERRUPT_GUARD_MS = 18_000L;

    /** Maximum wait after cold boot / wake for Wi-Fi before allowing offline cached fallback greeting. */
    public static final long BOOT_NETWORK_GRACE_MS = 14_000L;

    private StartupShelfCoordinator() {}

    /**
     * Returns true only when starting a fresh shelf fetch is safe and will not duplicate an active
     * or already-completed fetch for this boot/wake session.
     */
    public static boolean canStartFreshFetch(
            boolean inFront,
            boolean finishing,
            boolean fetchInFlight,
            boolean currentShelfIsFresh,
            boolean needFresh,
            boolean shelfStale,
            boolean forceRefresh) {
        if (!inFront || finishing || fetchInFlight) return false;
        if (forceRefresh) return true;
        if (currentShelfIsFresh && !needFresh) return false;
        return needFresh || shelfStale;
    }

    /**
     * Single unified resume decision replacing competing onResume triggers (preventing double-refresh
     * when ACTION_SCREEN_ON sets freshOnResume while away/shelfIsStale is also true).
     */
    public static ResumeShelfAction decideResumeAction(
            boolean freshOnResume,
            boolean freshPending,
            boolean fetchInFlight,
            boolean startupShelfScheduled,
            boolean currentShelfIsFresh,
            boolean shelfStale,
            long awayMs,
            long awayThresholdMs) {
        if (freshOnResume) {
            return fetchInFlight ? ResumeShelfAction.RESTORE_PENDING_ONLY : ResumeShelfAction.START_FRESH_WITH_SPLASH;
        }
        if (freshPending) {
            return ResumeShelfAction.RESTORE_PENDING_ONLY;
        }
        if (awayMs >= awayThresholdMs) {
            return fetchInFlight ? ResumeShelfAction.NONE : ResumeShelfAction.START_FRESH_WITH_SPLASH;
        }
        if (!startupShelfScheduled && !currentShelfIsFresh && shelfStale) {
            return fetchInFlight ? ResumeShelfAction.NONE : ResumeShelfAction.START_FRESH_SILENT;
        }
        return ResumeShelfAction.NONE;
    }

    /**
     * Returns true when startup greeting must wait instead of reading whatever shelf is currently on screen.
     * Prevents TTS from speaking yesterday's cached shelf right before the fresh shelf arrives.
     */
    public static boolean shouldDeferStartupGreeting(
            boolean splashShowing,
            boolean freshPending,
            boolean fetchInFlight,
            boolean needFresh,
            boolean currentShelfIsFresh,
            boolean networkAvailable,
            boolean hasAnyLoadedCase,
            long msSinceStartupOrWake,
            int attemptCount) {
        if (splashShowing) return true;
        if (freshPending || fetchInFlight) return true;
        // If we still expect a fresh shelf and network is up (or we're still within boot network grace), wait!
        if (!currentShelfIsFresh && needFresh) {
            if (networkAvailable && attemptCount < 32) return true;
            if (!networkAvailable && msSinceStartupOrWake < BOOT_NETWORK_GRACE_MS) return true;
        }
        if (!hasAnyLoadedCase && attemptCount < 10) return true;
        return false;
    }

    /**
     * Decides what TTS action (if any) should run when {@code setShelf} commits a shelf to screen.
     * Guarantees:
     *  - Cached placeholder shelves ({@code remember == false}) NEVER trigger TTS.
     *  - The first fresh shelf of a boot/wake session triggers {@link SpeechAction#SPEAK_GREETING},
     *    never {@link SpeechAction#SPEAK_SHELF_SWITCH}.
     *  - An actively speaking startup greeting is NEVER interrupted mid-sentence by a background
     *    shelf update.
     */
    public static SpeechAction decidePostShelfSpeech(
            boolean remember,
            boolean searchResults,
            boolean duplicateContent,
            boolean inFront,
            boolean finishing,
            boolean partyActive,
            boolean screensaverShowing,
            boolean speechSuppressed,
            boolean greetedRecently,
            boolean greetedForFreshShelf,
            boolean ttsCurrentlySpeaking,
            long nowElapsedMs,
            long lastGreetingStartedElapsedMs,
            boolean wasPendingStartupFresh) {
        if (!remember || !inFront || finishing || partyActive || screensaverShowing || speechSuppressed) {
            return SpeechAction.NONE;
        }
        // First fresh showcase landing for this boot/wake session: deliver the startup greeting once
        if (!greetedRecently) {
            return SpeechAction.SPEAK_GREETING;
        }
        // If a greeting already started (e.g. after offline fallback) and is still playing or just finished,
        // NEVER cut it off mid-sentence with a SHELF_SWITCH announcement when the fresh shelf lands!
        if (ttsCurrentlySpeaking) {
            return SpeechAction.NONE;
        }
        boolean withinGreetingGuard = lastGreetingStartedElapsedMs > 0L
                && nowElapsedMs >= lastGreetingStartedElapsedMs
                && (nowElapsedMs - lastGreetingStartedElapsedMs) < GREETING_INTERRUPT_GUARD_MS;
        if (withinGreetingGuard && (wasPendingStartupFresh || !greetedForFreshShelf)) {
            return SpeechAction.NONE;
        }
        if (searchResults || duplicateContent) {
            return SpeechAction.NONE;
        }
        return SpeechAction.SPEAK_SHELF_SWITCH;
    }
}
