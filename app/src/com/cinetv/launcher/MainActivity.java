package com.cinetv.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.cinetv.launcher.ui.Glass;

import com.cinetv.launcher.ai.LlmClient;
import com.cinetv.launcher.ai.MovieAssistant;
import com.cinetv.launcher.device.DeviceTweaks;
import com.cinetv.launcher.device.HardwareKeys;
import com.cinetv.launcher.device.MemoryOptimizer;
import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.remote.LocalAdb;
import com.cinetv.launcher.remote.TvWebRemoteServer;
import com.cinetv.launcher.service.AppCatalog;
import com.cinetv.launcher.service.AppLauncher;
import com.cinetv.launcher.service.AppTileItem;
import com.cinetv.launcher.service.AppUpdater;
import com.cinetv.launcher.service.MovieCatalog;
import com.cinetv.launcher.service.MovieCatalog.Movie;
import com.cinetv.launcher.service.PosterCache;
import com.cinetv.launcher.service.Prefs;
import com.cinetv.launcher.service.SecretStore;
import com.cinetv.launcher.service.ThemeManager;
import com.cinetv.launcher.service.WeatherService;
import com.cinetv.launcher.ui.AllApps;
import com.cinetv.launcher.ui.AppArtwork;
import com.cinetv.launcher.ui.AppGrid;
import com.cinetv.launcher.ui.Controls;
import com.cinetv.launcher.ui.DvdCase;
import com.cinetv.launcher.ui.DvdCaseView;
import com.cinetv.launcher.ui.DvdOpeningView;
import com.cinetv.launcher.ui.Glow;
import com.cinetv.launcher.ui.HomeScreen;
import com.cinetv.launcher.ui.ModalHost;
import com.cinetv.launcher.ui.Panels;
import com.cinetv.launcher.ui.UiKit;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The home screen. This class only wires the layers together:
 *   ui/      what is drawn (HomeScreen, PosterShelf, AppGrid, Panels...)
 *   service/ apps, films, themes, weather, secrets
 *   ai/      search understanding and curation
 *   remote/  the phone companion
 *   device/  keys, picture calibration, memory, performance tier
 */
public class MainActivity extends Activity implements HomeScreen.Listener, AppGrid.Host, Panels.Actions,
        TvWebRemoteServer.Controller {

    public static volatile MainActivity instance;
    private boolean isInitialStartup = true;

    public static MainActivity getInstance() {
        return instance;
    }

    private static final long SLEEP_AFTER_SAVER_MS = 5 * 60 * 1000L;
    private static final long AI_SHELF_EVERY_MS = 3 * 60 * 60 * 1000L;
    /** Away from Home this long, and the shelf is new on return. */
    private static final long AWAY_FOR_NEW_SHELF_MS = 60 * 60 * 1000L;
    /** When Home was last left (elapsed ms), 0 while it is in front. */
    private long homeLeftAt;
    private static final String SHELF_CACHE = "shelf_cache";
    private static final String SHELF_TITLE = "shelf_title";

    private static final String[][] BUNDLED = {
            {"https://image.tmdb.org/t/p/w500/1pdfLvkbY9ohJlCjQH2CZjjYVvJ.jpg", "tt15239678", "Dune: Part Two", "2024"},
            {"https://image.tmdb.org/t/p/w500/8Gxv8gSFCU0XGDykEGv7zR1n2ua.jpg", "tt15398776", "Oppenheimer", "2023"},
            {"https://image.tmdb.org/t/p/w500/gEU2QniE6E77NI6lCU6MxlNBvIx.jpg", "tt0816692", "Interstellar", "2014"},
            {"https://image.tmdb.org/t/p/w500/74xTEgt7R36Fpooo50r9T25onhq.jpg", "tt1877830", "The Batman", "2022"},
            {"https://image.tmdb.org/t/p/w500/gajva2L0rPYkEWjzgFlBXCAVBE5.jpg", "tt1856101", "Blade Runner 2049", "2017"},
            {"https://image.tmdb.org/t/p/w500/oYuLEt3zVCKq57qu2F8dT7NIa6f.jpg", "tt1375666", "Inception", "2010"},
            {"https://image.tmdb.org/t/p/w500/2cxhvwyEwRlysAmRH4iodkvo0z5.jpg", "tt9218128", "Gladiator II", "2024"},
            {"https://image.tmdb.org/t/p/w500/hA2ple9q4qnwxp3hKVNhroipsir.jpg", "tt1392190", "Mad Max: Fury Road", "2015"},
            {"https://image.tmdb.org/t/p/w500/arw2vcBveWOVZr6pxd9XTd1TdQa.jpg", "tt0468569", "The Dark Knight", "2008"},
            {"https://image.tmdb.org/t/p/w500/3bhkrj58Vtu7enYsRolD1fZdja1.jpg", "tt0068646", "The Godfather", "1972"},
            {"https://image.tmdb.org/t/p/w500/qJ2tW6WMUDux911r6m7haRef0WH.jpg", "tt0110912", "Pulp Fiction", "1994"},
            {"https://image.tmdb.org/t/p/w500/bptfVGEQuv6vDTIMVCHjJ9Dz8PX.jpg", "tt0137523", "Fight Club", "1999"},
            {"https://image.tmdb.org/t/p/w500/6oom5QYQ2yQTMJIbnvbkBL9cDK6.jpg", "tt0111161", "The Shawshank Redemption", "1994"},
            {"https://image.tmdb.org/t/p/w500/7WsyChQLEftFiDOVTGkv3hFpyyt.jpg", "tt0109830", "Forrest Gump", "1994"},
            {"https://image.tmdb.org/t/p/w500/fIE3lAGcZDV1G6XM5KmuWnNsPp1.jpg", "tt0133093", "The Matrix", "1999"},
            {"https://image.tmdb.org/t/p/w500/6FfCtAuVAW8XJjZ7eWeLibRLWTw.jpg", "tt0076759", "Star Wars", "1977"},
            {"https://image.tmdb.org/t/p/w500/velWPhVMQeQKcxggNEU8YmIo52R.jpg", "tt0120737", "The Fellowship of the Ring", "2001"},
            {"https://image.tmdb.org/t/p/w500/rCzpDGLbOoPwLjy3OAm5NUPOTrC.jpg", "tt0167260", "The Return of the King", "2003"},
            {"https://image.tmdb.org/t/p/w500/kOVEVeg59E0wsnXmF9nBYW2669O.jpg", "tt0102926", "The Silence of the Lambs", "1991"},
            {"https://image.tmdb.org/t/p/w500/saHP97rTPS5eLmrLQEcANmKrsFl.jpg", "tt0114814", "The Usual Suspects", "1995"}
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private HomeScreen home;

    public HomeScreen getHome() {
        return home;
    }
    private Set<String> knownPackages;
    private BroadcastReceiver packageReceiver;
    private DateFormat timeFmt;
    private DateFormat dateFmt;
    private int lastShelfHour = -1;
    private int lastShelfDay = -1;

    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            updateClock();
            checkNightViewingPrompt();
            MemoryOptimizer.ensureAirPlayReceiver(MainActivity.this);
            handler.postDelayed(this, 30_000L);
        }
    };
    private final Runnable idle = this::showScreensaver;
    private final Runnable sleepPanel = new Runnable() {
        @Override
        public void run() {
            if (DeviceTweaks.isMediaPlaying(MainActivity.this)) {
                handler.postDelayed(this, 2 * 60 * 1000L);
            } else {
                DeviceTweaks.sleepPanel(MainActivity.this);
            }
        }
    };

    // ---- lifecycle --------------------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // Only one Home: the TV's Home key and CineTV's own launches can land in two different tasks, and each copy
        // kept a whole shelf of images (13 were found alive on a 1.3 GB TV). The older one closes.
        MainActivity older = instance;
        if (older != null && older != this && !older.isFinishing()) older.finish();
        instance = this;
        super.onCreate(savedInstanceState);
        // (the TV's tuner apps are no longer force-stopped at every start: the TV restarts them at once, the heaviest
        // start there is on a MediaTek TV; they are stopped only when one has actually taken the screen, below)
        getWindow().setFormat(android.graphics.PixelFormat.RGBA_8888);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
        overridePendingTransition(0, 0);
        UiKit.init(this);

        com.cinetv.launcher.ui.GlassBevelView.setAberrationEnabled(Prefs.glassBevel(this));
        timeFmt = android.text.format.DateFormat.getTimeFormat(this);
        dateFmt = new SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), Locale.getDefault());

        final Context app = getApplicationContext();
        new Thread(() -> SecretStore.migrateLegacy(app), "cinetv-secret-migrate").start();

        home = new HomeScreen(this, this, this);
        setContentView(home.root);
        // Staged startup on cold boot / fresh start; instant 0ms restoration when returning from YouTube/Nuvio
        startupOrWakeElapsedMs = android.os.SystemClock.elapsedRealtime();
        final boolean freshStart = shelfIsStale();
        final boolean warmReturn = !freshStart && !Prefs.get(this).getString(SHELF_CACHE, "").isEmpty();
        currentShelfIsFresh = !freshStart;
        if (freshStart) {
            needFresh = true;
            freshPending = true;
        }
        if (!warmReturn) {
            home.prepareStagedStartup();
            if (freshStart) home.showSplashHeld();
            else if (!splashShown) home.showSplash();
        } else if (!splashShown) {
            home.showSplash();
        }
        splashShown = true;
        splashOnResume = false;
        // Waking from standby does not start a new process (the key service keeps it), so the opening is played
        // again whenever the screen comes on, not only at the very first start.
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            try {
                android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
                if (cm != null) cm.registerDefaultNetworkCallback(new android.net.ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(android.net.Network n) {
                        handler.post(() -> {
                            if (instance != MainActivity.this || home == null || startupShelfScheduled) return;
                            if (com.cinetv.launcher.service.StartupShelfCoordinator.canStartFreshFetch(
                                    inFront, isFinishing(), isShelfFetchActive(), currentShelfIsFresh, needFresh, shelfIsStale(), false)) {
                                handler.removeCallbacks(staleRetry);
                                handler.removeCallbacks(bootNetCheckRunnable);
                                refreshShelf();
                            }
                        });
                    }
                });
            } catch (Throwable ignored) {
            }
        }
        try {
            android.content.IntentFilter screenFilter = new android.content.IntentFilter(Intent.ACTION_SCREEN_ON);
            screenFilter.addAction(Intent.ACTION_SCREEN_OFF);
            registerReceiver(screenOn, screenFilter);
        } catch (Throwable ignored) {
        }
        applyTheme(ThemeManager.current(this).id, false);
        home.applySpatial(Prefs.spatial3d(this));
        home.controlCenter.setActions(new com.cinetv.launcher.ui.TvControlCenter.Actions() {
            @Override public void onStartScreensaver() { showScreensaver(); }
            @Override public void onToggleNightMode() {
                boolean next = !com.cinetv.launcher.device.NightCare.isVisualPrefEnabled(MainActivity.this);
                com.cinetv.launcher.device.NightCare.setVisualActive(MainActivity.this, next);
                applyAppearance();
            }
            @Override public void onSelectTheme(String themeId) { applyTheme(themeId); }
            @Override public void onQuickOptimize() { Panels.setup(MainActivity.this, home.modal, true); }
            @Override public void onOpenSettings() { onSettings(); }
        });
        background(() -> {
            try {
                com.cinetv.launcher.device.OptimizationRuleEngine.evaluate(
                        com.cinetv.launcher.device.OptimizationRuleEngine.capture(app, null, null));
            } catch (Throwable ignored) {}
        });
        home.modal.setOnClosed(() -> {
            if (!home.shelf.hasFocus() && !home.opening.isPlaying()) home.shelf.requestFocus();
        });
        home.keyboard.setListener(new com.cinetv.launcher.ui.GlassKeyboard.Listener() {
            @Override
            public void onSubmit(String text) {
                onSearch(text);
            }

            @Override
            public void onVoice() {
                MainActivity.this.onVoice();
            }

            @Override
            public void onFocusLight(View v, int color) {
                home.environment.focusOn(v, color);
            }

            @Override
            public void onClosed() {
                if (!home.shelf.hasFocus()) home.search.requestFocus();
            }
        });
        home.shelf.setListener(new com.cinetv.launcher.ui.PosterShelf.Listener() {
            @Override
            public void onOpen(Movie movie, DvdCaseView view) {
                openTitle(movie, view);
            }

            @Override
            public void onFocusCase(DvdCaseView view, int accent) {
                home.environment.focusOn(view, accent);
                home.setFocusedMovieColor(accent);
                com.cinetv.launcher.device.AmbilightSync.updateColor(MainActivity.this, accent);
                final Movie m = home.shelf.focusedMovie();
                if (m != null) prefetchMovie(m);
                // the trailer starts buffering while the viewer is still looking at the case (skipped on low-RAM TVs)
                handler.removeCallbacks(preloadTrailer);
                preloadFor = m;
                if (m != null && PerformanceProfile.canPreloadTrailer(MainActivity.this)) {
                    handler.postDelayed(preloadTrailer, 1200);
                }
                scheduleProactiveDwell();
            }

            @Override
            public void onNearEnd() {
                if (searchShelfQuery != null) loadMoreResults();
                else loadMoreGenreResults();
            }

            @Override
            public boolean onEdge(int keyCode) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    // up from the shelf: the half-watched film first, then the header
                    if (home.continueCard.getVisibility() == View.VISIBLE) home.continueCard.requestFocus();
                    else home.focusHeader();
                } else home.rail.focusFirst();
                return true;
            }
        });

        // "Raflar": a card puts its shelf on the DVD row at once (debounced to prevent double-OK race/OOM)
        home.rail.setListener(new com.cinetv.launcher.ui.ShelfRail.Listener() {
            @Override
            public void onShelf(String name, MovieCatalog.Category category) {
                long nowMs = android.os.SystemClock.elapsedRealtime();
                if (!com.cinetv.launcher.ui.ShelfRail.shouldAcceptCategoryClick(
                        lastCategoryClickName, lastCategoryClickMs, name, nowMs, categoryRequestInFlight)) {
                    return;
                }
                lastCategoryClickName = name;
                lastCategoryClickMs = nowMs;
                categoryRequestInFlight = true;
                selectedCategory = category;
                selectedCategoryName = name;
                selectedCategorySpin = ++shelfSpin;
                categoryPageOffset = 0;
                categoryExhausted = false;
                loadingMore = false;
                int gColor = com.cinetv.launcher.ui.ShelfRail.genreColor(category, name);
                home.setActiveGenre(gColor, true);
                home.shelfLabel.setText(getString(R.string.shelf_building, name).toUpperCase(Locale.getDefault()));
                requestGenreShelf(name, category, selectedCategorySpin);
            }

            @Override
            public void onHoverGenre(String name, MovieCatalog.Category category, int genreColor) {
                home.shelfLabel.setGenreColor(genreColor, true);
            }

            @Override
            public void onUp() {
                int activeColor = com.cinetv.launcher.ui.ShelfRail.genreColor(selectedCategory,
                        selectedCategoryName != null ? selectedCategoryName : home.shelfLabel.getText().toString());
                home.shelfLabel.setGenreColor(activeColor, selectedCategory != null || activeColor != 0xFF7DD3FC);
                home.shelf.requestFocus();
            }

            @Override
            public void onDown() {
                int activeColor = com.cinetv.launcher.ui.ShelfRail.genreColor(selectedCategory,
                        selectedCategoryName != null ? selectedCategoryName : home.shelfLabel.getText().toString());
                home.shelfLabel.setGenreColor(activeColor, selectedCategory != null || activeColor != 0xFF7DD3FC);
                home.apps.focusDock(0);
            }
        });

        // "Kaldığın yerden": OK opens the title directly; hold OK removes it from CineTV's local list.
        // Nuvio gets time to load its own resume action; AlptugPlayer uses CineTV's saved minute.
        home.continueCard.setOnClickListener(v -> {
            com.cinetv.launcher.service.WatchHistory.Entry e = home.continueCard.entry();
            if (e != null) launchFilm(e.movie, true);
        });
        home.continueCard.setOnLongClickListener(v -> {
            com.cinetv.launcher.service.WatchHistory.Entry e = home.continueCard.entry();
            if (e != null) com.cinetv.launcher.service.WatchHistory.forget(this, e.movie);
            home.continueCard.bind(null);
            home.shelf.requestFocus();
            return true;
        });
        home.continueCard.setOnKeyListener((v, code, ev) -> {
            if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DEL || code == KeyEvent.KEYCODE_FORWARD_DEL
                    || code == KeyEvent.KEYCODE_CLEAR || code == KeyEvent.KEYCODE_MENU) {
                com.cinetv.launcher.service.WatchHistory.Entry e = home.continueCard.entry();
                if (e != null) com.cinetv.launcher.service.WatchHistory.forget(this, e.movie);
                home.continueCard.bind(null);
                home.shelf.requestFocus();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_UP) {
                home.focusHeader();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                home.shelf.requestFocus();
                return true;
            }
            return code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
        });

        home.shelfLabel.setText(MovieAssistant.buildMomentShelfTitle(this, "").toUpperCase(Locale.getDefault()));
        Calendar cal = Calendar.getInstance();
        lastShelfHour = cal.get(Calendar.HOUR_OF_DAY);
        lastShelfDay = cal.get(Calendar.DAY_OF_YEAR);
        if (!freshStart) {
            lastShelfAt = android.os.SystemClock.elapsedRealtime();
        }

        // Live frame timing: background work yields to drawing while frames run slow (nothing is switched off).
        if (android.os.Build.VERSION.SDK_INT >= 24) getWindow().addOnFrameMetricsAvailableListener((window, metrics, dropped) ->
                PerformanceProfile.noteLiveFrame(metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION)), frameMetricsHandler());
        TvWebRemoteServer.setController(this);
        // during the TV's own boot the phone link waits (CineTvApp starts it 20 s later); otherwise at once
        if (android.os.SystemClock.elapsedRealtime() > 120_000L) TvWebRemoteServer.start(this);
        com.cinetv.launcher.party.CinePartyManager.get(this).addListener(partyLauncher);
        final boolean coldBooting = android.os.SystemClock.elapsedRealtime() < DeviceTweaks.BOOT_GUARD_MS;
        handler.postDelayed(() -> {
            if (!isFinishing() && inFront && !PerformanceProfile.ultraLowRam(this)) {
                com.cinetv.launcher.ai.EmaLightningTts.prewarmFillers(this);
            }
        }, coldBooting ? 60_000L : 25_000L);

        scheduleDynamicStartup(freshStart);

        packageReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                loadApps(true);
            }
        };
        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
        pf.addDataScheme("package");
        registerReceiver(packageReceiver, pf);

        home.shelf.post(() -> {
            home.shelf.requestFocus();
        });
        handleIntent(getIntent());

        // TV box orientation safeguard: ensure landscape orientation without forcing hardware matrix flip
        try {
            android.view.Display d = getWindowManager().getDefaultDisplay();
            android.graphics.Point pt = new android.graphics.Point();
            d.getRealSize(pt);
            if (pt.x < pt.y) {
                // TV box display got stuck in portrait: unstick it back to 0° landscape
                try {
                    android.provider.Settings.System.putInt(getContentResolver(), android.provider.Settings.System.USER_ROTATION, android.view.Surface.ROTATION_0);
                    android.provider.Settings.System.putInt(getContentResolver(), android.provider.Settings.System.ACCELEROMETER_ROTATION, 0);
                } catch (Throwable ignored) {}
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                LocalAdb.shell(this, "settings put system user_rotation 0; settings put system accelerometer_rotation 0; wm set-fix-to-user-rotation disabled", 2000);
            }
        } catch (Throwable ignored) {}

        boolean alreadyConfigured = (HomeGuard.isDefault(this) && AppLauncher.isLaunchable(getPackageManager(), AppLauncher.NUVIO))
                || com.cinetv.launcher.ui.Brand.isPersonal(this);
        if (alreadyConfigured && !Prefs.get(this).contains("wizard_done")) {
            Prefs.get(this).edit().putBoolean("wizard_done", true).putBoolean(Prefs.FIRST_SETUP_DONE, true).apply();
        }

        if (!Prefs.get(this).getBoolean("wizard_done", false)) {
            // Standalone fresh install: present the interactive Kurulum Sihirbazı
            handler.postDelayed(() -> {
                if (!isFinishing() && home != null && !home.modal.isShowing()) {
                    home.modal.setOnClosed(this::onWizardFinished);
                    Panels.wizard(this, home.modal);
                }
            }, 1800);
        } else if (!Prefs.get(this).getBoolean(Prefs.TOUR_DONE, false)) {
            handler.postDelayed(tourCheck, 4000);
        }

        if (!HomeGuard.isDefault(this)) {
            long up = android.os.SystemClock.elapsedRealtime();
            if (up >= DeviceTweaks.BOOT_GUARD_MS) {
                HomeGuard.ensureDefaultHome(this);
            } else {
                handler.postDelayed(() -> {
                    if (!isFinishing() && !HomeGuard.isDefault(this)) {
                        HomeGuard.ensureDefaultHome(this);
                    }
                }, DeviceTweaks.BOOT_GUARD_MS - up);
            }
        }
    }

    public void focusShelfCenter() {
        if (home != null) {
            home.focusShelfCenter();
        }
    }

    private boolean isHomeIntent(Intent intent) {
        if (intent == null) return true;
        String action = intent.getAction();
        if (action == null && intent.getExtras() == null) return true;
        if (Intent.ACTION_MAIN.equals(action) && intent.hasCategory(Intent.CATEGORY_HOME)) return true;
        return false;
    }

    private void scheduleDynamicStartup(boolean freshStart) {
        final Context app = getApplicationContext();
        final boolean lowPower = PerformanceProfile.lowMemory(this) || PerformanceProfile.lowProfile(this);
        final long upMs = android.os.SystemClock.elapsedRealtime();
        final boolean coldBooting = upMs < DeviceTweaks.BOOT_GUARD_MS;
        final boolean warmReturn = !freshStart && !Prefs.get(this).getString(SHELF_CACHE, "").isEmpty();
        if (warmReturn) {
            // Instant restoration when MainActivity is recreated after YouTube/Nuvio on a 1.3 GB RAM TV:
            // never blank the screen or replay the multi-stage startup animation from scratch.
            home.opening.dismiss();
            loadApps(true);
            home.animateAppsEntrance();
            home.animateShelfEntrance(null);
            showCachedShelf(false);
        }
        // Stage 1 (Background): SpatialEnvironment is rendered immediately on frame 0.
        // Stage 2: Apps dock loads & animates in smoothly (~70ms)
        // Stage 3: DVD shelf furniture & label animate in smoothly (~280ms)
        // Stage 4: DVD cases load & dissolve progressively onto the shelf slots (~520ms)
        long pApps = lowPower ? 70L : 80L;
        long pShelf = lowPower ? 280L : 260L;
        long pCases = lowPower ? 520L : 480L;
        long pContinue = warmReturn ? 120L : (lowPower ? 780L : 720L);
        long pWeather = warmReturn ? 240L : (lowPower ? 980L : 920L);
        // During cold boot after a full shutdown, defer heavy background sweeps, ADB shells, and AOT checks
        // until after the 90s cold-boot window so the TV CPU/IO finishes booting and responds immediately.
        long pSweep = coldBooting ? Math.max(45_000L, DeviceTweaks.BOOT_GUARD_MS - upMs + 2_000L)
                : (lowPower ? 20_000L : 8_000L);

        if (!warmReturn) {
            startupShelfScheduled = true;
            // Stage 2: Apps dock
            handler.postDelayed(() -> {
                if (!isFinishing() && home != null) {
                    loadApps(true);
                    home.animateAppsEntrance();
                }
            }, pApps);

            // Stage 3: DVD shelf furniture & structure
            handler.postDelayed(() -> {
                if (!isFinishing() && home != null) {
                    home.animateShelfEntrance(null);
                }
            }, pShelf);

            // Stage 4: Kick off the startup showcase fetch immediately on freshStart so network latency overlaps
            // with the apps dock & shelf furniture animations (never waiting 500ms before even starting the fetch).
            if (freshStart) {
                startupShelfScheduled = false;
                if (inFront) {
                    startFreshShelf(true);
                } else {
                    freshOnResume = true;
                }
            } else {
                handler.postDelayed(() -> {
                    startupShelfScheduled = false;
                    if (!isFinishing() && home != null) {
                        if (!inFront) {
                            if (home.shelf.count() == 0) {
                                currentShelfIsFresh = true;
                                showCachedShelf(false);
                            }
                            return;
                        }
                        currentShelfIsFresh = true;
                        showCachedShelf(false);
                        home.shelf.playStagedEntrance();
                    }
                }, pCases);
            }
        }

        // Phase: Continue card & local watch history
        handler.postDelayed(() -> {
            if (!isFinishing() && inFront && home != null) {
                refreshContinueCard();
            }
        }, pContinue);

        // Phase: Weather & Night Care
        handler.postDelayed(() -> {
            if (!isFinishing() && inFront && home != null) {
                refreshWeather();
                DeviceTweaks.syncNightMode(this);
            }
        }, pWeather);

        // Phase 5: Non-critical background daemons, disk trim & warm-ups once startup is completely settled
        handler.postDelayed(() -> {
            if (isFinishing() || !inFront) return;
            background(() -> {
                com.cinetv.launcher.device.NetworkOptimizer.revertAutoInterferenceIfNeeded(app);
                DeviceTweaks.applyLauncherDefaults(app);
                PosterCache.trimDisk(app);
                com.cinetv.launcher.remote.KeyBridge.warmUp(app);
                com.cinetv.launcher.device.DeviceVerifier.autoVerify(app);
            });
            AppUpdater.checkAndAutoUpdateOnBoot(app);
            MemoryOptimizer.ensureAirPlayReceiver(app);
            com.cinetv.launcher.device.AirPodsLink.ensureStarted(app);
            HomeGuard.runUpdateOptimizationsAsync(app);
            if (com.cinetv.launcher.ai.EmaLightningTts.isSpeaking()) {
                handler.postDelayed(() -> MemoryOptimizer.sweepAsync(app), 8000L);
            } else {
                MemoryOptimizer.sweepAsync(app);
            }
        }, pSweep);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (home == null) return;
        if (isHomeIntent(intent)) {
            focusShelfCenter();
            return;
        }
        handleIntent(intent);
    }

    /** True only while Home itself is on screen (CineTV's overlays over other apps don't count). */
    public static volatile boolean foreground;
    private static volatile boolean memoryReleasedForPlayback = false;

    @Override
    protected void onResume() {
        foreground = true;
        memoryReleasedForPlayback = false;
        if (!isInitialStartup) {
            String leavingPkg = TvKeyInterceptorService.currentForegroundPackageHint(this);
            DeviceTweaks.stopBackgroundVideoAudio(this, leavingPkg);
        }
        TvKeyInterceptorService.clearPersistedMediaAppState(this);
        com.cinetv.launcher.device.NetworkOptimizer.releaseStreamingWifiLock();
        super.onResume();
        overridePendingTransition(0, 0);
        TvWebRemoteServer.setController(this);
        if (android.os.SystemClock.elapsedRealtime() >= DeviceTweaks.BOOT_GUARD_MS
                && !HomeGuard.isDefault(this)) {
            HomeGuard.reclaimDefaultHome(this);
        }
        if (home == null) return;
        inFront = true;
        home.opening.dismiss();
        home.environment.resume();
        home.shelf.resume();
        // the cinematic stage: on unless switched off in Settings; the half-watched film comes back here
        home.setCinematic(Prefs.cinematicStage(this));
        if (isInitialStartup) {
            isInitialStartup = false;
        } else {
            refreshContinueCard();
            // and once more a moment later: the player may still be saving where it stopped
            handler.postDelayed(() -> {
                refreshContinueCard();
            }, 900);
            DeviceTweaks.syncNightMode(this);
            refreshWeather();
            loadApps(false);
            MemoryOptimizer.ensureAirPlayReceiver(this);
            com.cinetv.launcher.device.AirPodsLink.ensureStarted(this);
            MemoryOptimizer.sweepAsync(this);
            AppUpdater.checkAndAutoUpdateOnBoot(this);
        }
        handler.removeCallbacks(clockTick);
        handler.post(clockTick);
        if (!HomeGuard.isDefault(this) && android.os.SystemClock.elapsedRealtime() >= DeviceTweaks.BOOT_GUARD_MS) {
            new Thread(() -> HomeGuard.ensureDefault(this), "cinetv-resume-guard").start();
        }
        PerformanceProfile.noteMemory(this);
        resetIdle();
        // A new shelf has exactly three triggers: the TV powering on (a new process), coming back to Home after
        // three hours or more away, and the refresh key. It used to rebuild at every hour change and every 45
        // minutes too, so "Vitrin hazırlanıyor" kept appearing for no reason.
        // Back on Home after an hour or more away (a film, an app, the TV on standby): a brand-new shelf.
        long away = homeLeftAt > 0 ? android.os.SystemClock.elapsedRealtime() - homeLeftAt : 0;
        homeLeftAt = 0;
        boolean consumeFreshOnResume = freshOnResume;
        freshOnResume = false;
        com.cinetv.launcher.service.StartupShelfCoordinator.ResumeShelfAction resumeAction =
                com.cinetv.launcher.service.StartupShelfCoordinator.decideResumeAction(
                        consumeFreshOnResume,
                        freshPending,
                        isShelfFetchActive(),
                        startupShelfScheduled,
                        currentShelfIsFresh,
                        shelfIsStale(),
                        away,
                        AWAY_FOR_NEW_SHELF_MS);
        switch (resumeAction) {
            case START_FRESH_WITH_SPLASH:
                splashOnResume = false;
                currentShelfIsFresh = false;
                startFreshShelf(true);
                break;
            case START_FRESH_SILENT:
                startFreshShelf(false);
                break;
            case RESTORE_PENDING_ONLY:
                // Restore deadline callbacks if onPause() cleared them during a brief boot activity transition
                long dl = PerformanceProfile.lowProfile(this) ? 9_000L : 11_000L;
                handler.removeCallbacks(freshDeadline);
                handler.removeCallbacks(freshHardLimit);
                handler.postDelayed(freshDeadline, dl);
                handler.postDelayed(freshHardLimit, dl + 4_000L);
                if (!isShelfFetchActive() && !startupShelfScheduled) {
                    if (isNetworkAvailable()) refreshShelf();
                    else scheduleBootNetCheck();
                }
                break;
            case NONE:
            default:
                if (splashOnResume && home != null) {
                    splashOnResume = false;
                    home.showSplash();
                }
                break;
        }
        handler.postDelayed(() -> {
            if (!inFront || !foreground || isFinishing()) return;
            TvKeyInterceptorService svc = TvKeyInterceptorService.getInstance();
            String currentPkg = svc != null ? svc.getLastPackage() : null;
            boolean isOemTuner = "com.mediatek.wwtv.tvcenter".equals(currentPkg)
                    || "com.mediatek.tv.oneworld.tvcenter".equals(currentPkg)
                    || "com.arcelik.tv.livetv".equals(currentPkg);
            if (isOemTuner && DeviceTweaks.isUnwantedBootTuner()) {
                if (!hasWindowFocus()) {
                    try {
                        startActivity(new Intent(this, MainActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION));
                    } catch (Throwable ignored) {
                    }
                }
                final String tunerPkg = currentPkg;
                handler.postDelayed(() -> {
                    if (inFront && hasWindowFocus() && DeviceTweaks.isUnwantedBootTuner()) {
                        background(() -> {
                            try {
                                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                                if (am != null) am.killBackgroundProcesses(tunerPkg);
                            } catch (Throwable ignored) {}
                        });
                    }
                }, 900);
            }
        }, 150);
        checkNuvioUpdatePrompt();
        // Back on Home with the uninstall still pending means the viewer said no in Android's dialog.
        if (com.cinetv.launcher.device.Uninstaller.isRemoving(this)) com.cinetv.launcher.device.Uninstaller.cancelled(this);
        checkPendingUpdateBanner();
        pendingBanner = null;
        checkNightViewingPrompt();
        handler.postDelayed(this::ensureMandatorySetup, 1400);
        maybeSpeakStartupGreeting();
    }

    /**
     * Ensures that TMDB API key, Google Gemini API key, and Viewer Name (for TTS addressing)
     * are present on the device. If any is missing (on initial install or after an app update),
     * displays the mandatory setup screen with QR codes and explains why they are required.
     */
    public void ensureMandatorySetup() {
        if (isFinishing() || !inFront || home == null || home.modal == null) return;
        if (home.tour != null && home.tour.isShowing()) return;
        SecretStore.migrateLegacy(getApplicationContext());
        if (Panels.hasRequiredSetup(this)) return;
        // User request: Do NOT force API key setup if user has already passed the wizard / dismissed it!
        if (Prefs.get(this).getBoolean("wizard_done", false)) return;
        if (home.modal.isShowing()) return;
        if (!Prefs.get(this).getBoolean("wizard_done", false)) {
            home.modal.setOnClosed(this::onWizardFinished);
            Panels.wizard(this, home.modal);
        } else {
            Panels.requiredSetup(this, home.modal, () -> {
                startFreshShelf(true);
                if (!Prefs.get(this).getBoolean(Prefs.TOUR_DONE, false)) {
                    handler.postDelayed(tourCheck, 1500);
                }
            });
        }
    }

    /**
     * Called when credentials (viewer name, TMDB key, or AI key) are updated via the phone remote.
     */
    public void onCredentialsUpdated() {
        if (isFinishing() || home == null || home.modal == null) return;
        boolean complete = Panels.hasRequiredSetup(this);
        if (complete) {
            home.modal.setCancelable(true, null);
            boolean tr = "tr".equals(Locale.getDefault().getLanguage());
            UiKit.toast(this,
                    tr ? "Tüm zorunlu kimlik ve API anahtarları kaydedildi ✓" : "All required identity & API keys saved ✓");
            if (home.modal.isShowing()) {
                if (Prefs.get(this).getBoolean("wizard_done", false)) {
                    home.modal.forceClose();
                    startFreshShelf(true);
                    if (!Prefs.get(this).getBoolean(Prefs.TOUR_DONE, false)) {
                        handler.postDelayed(tourCheck, 1500);
                    }
                } else {
                    home.modal.replace(() -> Panels.buildWizard(this, home.modal));
                }
            } else {
                startFreshShelf(true);
            }
        } else if (home.modal.isShowing()) {
            if (!Prefs.get(this).getBoolean("wizard_done", false)) {
                home.modal.replace(() -> Panels.buildWizard(this, home.modal));
            } else {
                home.modal.replace(() -> Panels.buildRequiredSetupModal(this, home.modal, () -> {
                    startFreshShelf(true);
                    if (!Prefs.get(this).getBoolean(Prefs.TOUR_DONE, false)) {
                        handler.postDelayed(tourCheck, 1500);
                    }
                }));
            }
        }
    }

    private static long lastGreetingMs = 0L;
    private static final long GREETING_INTERVAL_MS = 15 * 60 * 1000L;
    private int greetingAttempts = 0;

    private boolean wasGreetedRecently() {
        long now = System.currentTimeMillis();
        if (lastGreetingMs > 0 && now - lastGreetingMs < GREETING_INTERVAL_MS) return true;
        try {
            android.content.SharedPreferences p = Prefs.get(this);
            long savedElapsed = p.getLong("last_greeting_elapsed_ms", -1L);
            long nowElapsed = android.os.SystemClock.elapsedRealtime();
            // If we already greeted the user during this boot session within GREETING_INTERVAL_MS (15m),
            // avoid re-greeting when Android's low-memory killer recreates MainActivity right after an app switch.
            if (savedElapsed > 0 && nowElapsed >= savedElapsed && (nowElapsed - savedElapsed) < GREETING_INTERVAL_MS) {
                lastGreetingMs = now;
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private final Runnable proactiveDwellRunnable = new Runnable() {
        @Override
        public void run() {
            if (!inFront || isFinishing() || home == null || home.shelf == null) return;
            if (freshPending
                    || home.splashShowing()
                    || (home.modal != null && home.modal.isShowing())
                    || (home.opening != null && home.opening.isPlaying())
                    || (home.voice != null && home.voice.isShowing())
                    || (home.keyboard != null && home.keyboard.isShowing())
                    || (home.screensaver != null && home.screensaver.getVisibility() == View.VISIBLE)
                    || partyStage != null
                    || liveSnakePhileView != null
                    || com.cinetv.launcher.ai.EmaLightningTts.isSpeaking()) {
                return;
            }
            if (!com.cinetv.launcher.ai.EmaLightningTts.allowsMoment(MainActivity.this,
                    com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.PROACTIVE_RECOMMENDATION)) {
                return;
            }
            Movie m = home.shelf.focusedMovie();
            if (m == null || !home.shelf.hasFocus()) return;
            if (!com.cinetv.launcher.ai.VoiceCompanion.canSpeak("proactive_rec",
                    android.os.SystemClock.elapsedRealtime(), 90_000L)) {
                return;
            }
            boolean tr = "tr".equals(Locale.getDefault().getLanguage());
            double score = m.imdbScore > 0 ? m.imdbScore : m.rating;
            String shelfTitle = home.shelfLabel != null ? home.shelfLabel.getText().toString() : "";
            String remark = com.cinetv.launcher.ai.VoiceCompanion.proactiveShelfRemark(
                    m.spokenTitle(), shelfTitle, score, tr);
            if (remark == null || remark.isEmpty()) return;
            com.cinetv.launcher.ai.EmaLightningTts.speakMoment(MainActivity.this,
                    com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.PROACTIVE_RECOMMENDATION, remark);
        }
    };

    private void scheduleProactiveDwell() {
        handler.removeCallbacks(proactiveDwellRunnable);
        if (!inFront || isFinishing()) return;
        handler.postDelayed(proactiveDwellRunnable, 5_800L);
    }

    private boolean isNetworkAvailable() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Throwable t) {
            return false;
        }
    }

    private void maybeSpeakStartupGreeting() {
        if (wasGreetedRecently()) return;
        greetingAttempts = 0;
        handler.removeCallbacks(greetingRetryRunnable);
        // Wait until splash clears and the fresh showcase (never the previous session's stale shelf) is ready
        long delay = (freshPending || needFresh || isShelfFetchActive()) ? 1_200L : 2_000L;
        handler.postDelayed(greetingRetryRunnable, delay);
    }

    private final Runnable greetingRetryRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || !inFront || wasGreetedRecently()) return;
            boolean splashUp = home != null && home.splashShowing();
            boolean hasCase = home != null && home.shelf != null && home.shelf.hasAnyLoadedCase();
            long elapsedSinceWake = Math.max(0L, android.os.SystemClock.elapsedRealtime() - startupOrWakeElapsedMs);
            if (com.cinetv.launcher.service.StartupShelfCoordinator.shouldDeferStartupGreeting(
                    splashUp,
                    freshPending,
                    isShelfFetchActive(),
                    needFresh,
                    currentShelfIsFresh,
                    isNetworkAvailable(),
                    hasCase,
                    elapsedSinceWake,
                    greetingAttempts)) {
                greetingAttempts++;
                handler.postDelayed(this, 500L);
                return;
            }
            performStartupGreeting();
        }
    };

    private void performStartupGreeting() {
        if (!inFront || isFinishing() || partyStage != null || wasGreetedRecently()
                || (home != null && home.screensaver != null && home.screensaver.getVisibility() == View.VISIBLE)
                || com.cinetv.launcher.ai.EmaLightningTts.isSpeechSuppressedByScreenState(this)) {
            return;
        }
        long nowElapsed = android.os.SystemClock.elapsedRealtime();
        lastGreetingMs = System.currentTimeMillis();
        lastGreetingStartedElapsedMs = nowElapsed;
        greetedForFreshShelf = currentShelfIsFresh;
        try {
            Prefs.get(this).edit()
                    .putLong("last_greeting_wall_ms", lastGreetingMs)
                    .putLong("last_greeting_elapsed_ms", nowElapsed)
                    .apply();
        } catch (Throwable ignored) {
        }
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        String name = com.cinetv.launcher.ai.GamzeMemory.name(this);

        String activeShelfTitle = (home != null && home.shelfLabel != null)
                ? home.shelfLabel.getText().toString()
                : Prefs.get(this).getString(SHELF_TITLE, "");
        String greeting = com.cinetv.launcher.ai.VoiceCompanion.greetingWithShelf(hour, name, activeShelfTitle, tr);

        com.cinetv.launcher.ai.EmaLightningTts.speakMoment(this,
                com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.GREETING, greeting);
    }

    private boolean wokenForBanner = false;
    private String[] pendingBanner;
    private boolean userInteractedDuringBanner = false;

    public void presentUpdateBannerGuaranteed(final String title, final String message, final boolean isError) {
        // Silent background updates: never show update popups/banners or wake the TV screen for update notices.
    }

    private void checkPendingUpdateBanner() {
        android.content.SharedPreferences p = com.cinetv.launcher.service.Prefs.get(this);
        // Clean up any legacy update banner keys silently without showing banners or TTS announcements
        if (p.contains("pending_update_version") || p.contains("auto_update_notice_version") || p.contains("update_error_message")) {
            p.edit()
                    .remove("pending_update_version")
                    .remove("pending_update_at")
                    .remove("auto_update_notice_version")
                    .remove("update_error_message")
                    .remove("update_error_detail")
                    .apply();
        }
        AppUpdater.onHomeResumed(this);
        com.cinetv.launcher.remote.RelayHost.resumeIfStopped(this);
        com.cinetv.launcher.remote.PeerDiscovery.start(this);
    }

    public void showUpdateBanner(String title, String message, boolean isError) {
        presentUpdateBannerGuaranteed(title, message, isError);
    }

    private void checkNightViewingPrompt() {
        // Canceled per user request: night mode side prompt completely disabled.
        boolean active = com.cinetv.launcher.device.NightCare.isNightViewingModeActive(this);
        if (!active && home != null) {
            home.applyNightViewingMode(false);
        }
    }

    private static boolean inFront;
    /** The opening plays once per start of CineTV, not on every return to Home. */
    private static boolean splashShown;
    private static volatile boolean splashOnResume;
    private final android.content.BroadcastReceiver screenOn = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (instance != MainActivity.this) return; // an older copy on its way out
            if (i != null && Intent.ACTION_SCREEN_OFF.equals(i.getAction())) {
                handler.removeCallbacks(proactiveDwellRunnable);
                handler.removeCallbacks(greetingRetryRunnable);
                com.cinetv.launcher.ai.EmaLightningTts.stop();
                return;
            }
            // The TV came out of standby: the same process, so this is its "power-on". Hold the opening and build
            // ONE fresh shelf behind it so yesterday's shelf is never shown or spoken aloud.
            android.util.Log.i("CineTvHome", "screen on: fresh shelf (in front " + inFront + ")");
            handler.removeCallbacks(proactiveDwellRunnable);
            handler.removeCallbacks(greetingRetryRunnable);
            handler.removeCallbacks(staleRetry);
            com.cinetv.launcher.ai.EmaLightningTts.stop();
            startupOrWakeElapsedMs = android.os.SystemClock.elapsedRealtime();
            currentShelfIsFresh = false;
            needFresh = true;
            greetedForFreshShelf = false;
            if (inFront && home != null) {
                freshOnResume = false;
                splashOnResume = false;
                startFreshShelf(true);
            } else {
                freshOnResume = true;
                splashOnResume = false;
            }
        }
    };

    public static boolean isInFront() {
        return inFront;
    }

    @Override
    protected void onPause() {
        foreground = false;
        inFront = false;
        homeLeftAt = android.os.SystemClock.elapsedRealtime();
        if (home == null) {
            super.onPause();
            return;
        }
        home.opening.dismiss();
        home.shelf.pause();
        home.environment.pause();
        home.trailer.stop();
        com.cinetv.launcher.ai.EmaLightningTts.stop();
        if (home.voice != null) home.voice.dismiss();
        handler.removeCallbacks(clockTick);
        handler.removeCallbacks(idle);
        handler.removeCallbacks(sleepPanel);
        handler.removeCallbacks(freshDeadline);
        handler.removeCallbacks(freshHardLimit);
        handler.removeCallbacks(staleRetry);
        handler.removeCallbacks(bootNetCheckRunnable);
        handler.removeCallbacks(preloadTrailer);
        if (trailerPrefetchRunnable != null) handler.removeCallbacks(trailerPrefetchRunnable);
        handler.removeCallbacks(greetingRetryRunnable);
        handler.removeCallbacks(proactiveDwellRunnable);
        handler.removeCallbacks(tourCheck);
        hideScreensaver(false);
        MemoryOptimizer.releaseAirPlayLocks();
        // Free unused off-screen poster cache when leaving Home without disrupting active Relay remote sessions
        PosterCache.trimMemory();
        Glow.clear();
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!inFront && (PerformanceProfile.ultraLowRam(this) || PerformanceProfile.lowMemory(this) || PerformanceProfile.lowProfile(this))) {
            releaseHeavyMemoryForPlayback();
        }
    }

    /**
     * Releases all heavy background bitmaps (~25 MB environment + ~6 MB DVD cases + ~16 MB caches),
     * stops the external KeyBridge JVM (~35 MB), and flushes UI-hidden GPU texture caches ONCE
     * when CineTV moves behind Nuvio or YouTube on low-RAM TVs.
     * Guarded by memoryReleasedForPlayback so repeated onTrimMemory callbacks during Nuvio stream
     * scanning never re-run GPU trims or GC.
     */
    public void releaseHeavyMemoryForPlayback() {
        releaseHeavyMemoryForPlayback(false);
    }

    public void releaseHeavyMemoryForPlayback(boolean criticalTrim) {
        if (inFront) return;
        if (memoryReleasedForPlayback) {
            if (criticalTrim) {
                com.cinetv.launcher.remote.RelayHost.stopForMemory(true);
            }
            return;
        }
        memoryReleasedForPlayback = true;
        try {
            if (home != null) {
                home.trailer.stop();
                home.shelf.releaseForBackgroundPlayback();
                home.environment.trimMemory(true);
                home.opening.trimMemory();
                home.cinemaCurtains.releaseResources();
            }
        } catch (Throwable ignored) {
        }
        PosterCache.evictAllForPlayback();
        DvdCase.trimCaches();
        AppArtwork.trimCache();
        Glow.clear();
        com.cinetv.launcher.ui.CinemaCurtainsView.trimCache();
        com.cinetv.launcher.remote.CastBrowser.trimMemory();
        MovieCatalog.trimMemoryCaches(64);
        com.cinetv.launcher.remote.KeyBridge.stopForPlayback();
        if (criticalTrim) {
            com.cinetv.launcher.remote.RelayHost.stopForMemory(true);
        }
        MemoryOptimizer.releaseAirPlayLocks();
        trimWindowHardwareMemory();
    }

    public static void releaseBackgroundMemoryStatic(Context ctx) {
        releaseBackgroundMemoryStatic(ctx, false);
    }

    public static void releaseBackgroundMemoryStatic(Context ctx, boolean criticalTrim) {
        if (inFront) return;
        if (memoryReleasedForPlayback) {
            if (criticalTrim) {
                com.cinetv.launcher.remote.RelayHost.stopForMemory(true);
            }
            return;
        }
        PosterCache.evictAllForPlayback();
        DvdCase.trimCaches();
        AppArtwork.trimCache();
        Glow.clear();
        com.cinetv.launcher.ui.CinemaCurtainsView.trimCache();
        com.cinetv.launcher.remote.CastBrowser.trimMemory();
        MovieCatalog.trimMemoryCaches(64);
        com.cinetv.launcher.remote.KeyBridge.stopForPlayback();
        if (criticalTrim) {
            com.cinetv.launcher.remote.RelayHost.stopForMemory(true);
        }
        MemoryOptimizer.releaseAirPlayLocks();
        final MainActivity act = instance;
        if (act != null && !inFront) {
            act.runOnUiThread(() -> {
                if (!inFront) {
                    act.releaseHeavyMemoryForPlayback(criticalTrim);
                }
            });
        } else {
            memoryReleasedForPlayback = true;
            trimWindowHardwareMemory();
        }
    }

    private static void trimWindowHardwareMemory() {
        try {
            Class<?> wmgClass = Class.forName("android.view.WindowManagerGlobal");
            Object wmg = wmgClass.getMethod("getInstance").invoke(null);
            java.lang.reflect.Method trim = wmgClass.getMethod("trimMemory", int.class);
            // Only pass TRIM_MEMORY_UI_HIDDEN (20): never TRIM_MEMORY_COMPLETE (80), which tears down
            // the Mali GPU EGL context and stalls kernel gralloc locks while Nuvio renders its Compose UI.
            trim.invoke(wmg, android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        if (instance == this) {
            instance = null;
            TvWebRemoteServer.setController(null);
        }
        try {
            unregisterReceiver(screenOn);
        } catch (Throwable ignored) {
        }
        handler.removeCallbacksAndMessages(null);
        com.cinetv.launcher.ai.EmaLightningTts.setScreensaverActive("home", false);
        try {
            if (packageReceiver != null) unregisterReceiver(packageReceiver);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (!inFront && (level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_RUNNING_LOW)) {
            if (PerformanceProfile.ultraLowRam(this) || PerformanceProfile.lowMemory(this) || PerformanceProfile.lowProfile(this)
                    || level >= TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_BACKGROUND) {
                boolean critical = level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE;
                releaseHeavyMemoryForPlayback(critical);
                return;
            }
        }
        if (level >= TRIM_MEMORY_RUNNING_MODERATE) {
            Glow.clear();
            AppArtwork.trimCache();
        }
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            PosterCache.trimMemory();
            com.cinetv.launcher.ui.CinemaCurtainsView.trimCache();
            MovieCatalog.trimMemoryCaches(128);
        }
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL) {
            PosterCache.trimPacked();
            DvdCase.trimCaches();
            com.cinetv.launcher.remote.CastBrowser.trimMemory();
            MovieCatalog.trimMemoryCaches(64);
        }
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String toastMsg = intent.getStringExtra("toast");
        if (toastMsg != null && !toastMsg.trim().isEmpty()) {
            UiKit.toast(this, toastMsg);
        }
        String bannerTitle = intent.getStringExtra("banner_title");
        if (bannerTitle == null && "com.cinetv.launcher.ACTION_UPDATE_BANNER".equals(intent.getAction())) {
            bannerTitle = intent.getStringExtra("title");
        }
        if (bannerTitle != null && !bannerTitle.isEmpty()) {
            String bannerMsg = intent.getStringExtra("banner_msg");
            if (bannerMsg == null) bannerMsg = intent.getStringExtra("message");
            presentUpdateBannerGuaranteed(bannerTitle, bannerMsg, false);
        }
        String theme = intent.getStringExtra("theme");
        if (theme != null && !theme.isEmpty()) applyTheme(theme);
        String action = intent.getStringExtra("action");
        if (action == null) action = intent.getAction();
        if (action == null) return;
        else if ("celebration".equals(action) || intent.getBooleanExtra("force_celebration", false)) {
            handler.postDelayed(() -> {
                com.cinetv.launcher.service.SpecialDay day = com.cinetv.launcher.service.SpecialDay.today(this);
                if (day == null && intent.getBooleanExtra("force_celebration", false)) {
                    day = com.cinetv.launcher.service.SpecialDay.forDate(2026, 10, 29, 12, 0);
                }
                if (day != null) showCinematicCelebration(day);
            }, 300);
        }
        else if ("setup".equals(action)) handler.postDelayed(() -> Panels.setup(this, home.modal, true), 1500);
        else if ("settings".equals(action)) handler.postDelayed(this::onSettings, 300);
        else if ("similar".equals(action)) handler.postDelayed(this::openSimilarForFocused, 300);
        else if ("changelog".equals(action)) handler.postDelayed(() -> Panels.changelog(this, home.modal), 300);
        else if ("voice".equals(action) || android.content.Intent.ACTION_ASSIST.equals(action)
                || android.content.Intent.ACTION_VOICE_COMMAND.equals(action) || android.content.Intent.ACTION_SEARCH_LONG_PRESS.equals(action)
                || "android.intent.action.VOICE_ASSIST".equals(action) || "android.speech.action.WEB_SEARCH".equals(action)
                || "android.speech.action.VOICE_SEARCH_HANDS_FREE".equals(action)) {
            // The system's own assistant and search entry points come to Gamze too (when CineTV is chosen for them).
            voiceFrom = intent.getStringExtra("from");
            wasLaunchedForVoice = true;
            handler.postDelayed(this::onVoice, 250);
        }
        else if ("tour".equals(action)) handler.postDelayed(this::startTour, 300);
        else if ("trailers_on".equals(action) || "trailers_off".equals(action)) {
            final boolean on = "trailers_on".equals(action);
            Prefs.setFlag(this, Prefs.TRAILER_MOMENTS, on);
            handler.postDelayed(() -> home.setTrailerMode(on), 300);
        }
        else if ("phone_cast".equals(action)) handler.postDelayed(() -> Panels.pairing(this, home.modal, "cast"), 300);
        else if (action.endsWith("SHOW_SCREENSAVER") || "show_screensaver".equals(action)) handler.postDelayed(this::showScreensaver, 300);
        else if (action.endsWith("SHOW_ALL_APPS") || "show_all_apps".equals(action)) handler.postDelayed(this::onAllApps, 300);
        else if (action.endsWith("SEARCH") || "search".equals(action)) {
            final String q = intent.getStringExtra("query");
            if (q != null && !q.trim().isEmpty()) handler.postDelayed(() -> onSearch(q), 300);
        }
        else if ("cinesub".equals(action) || "com.cinetv.launcher.ACTION_CINESUB".equals(action)) {
            final String cTitle = intent.getStringExtra("title");
            final String cInsight = intent.getStringExtra("insight");
            handler.postDelayed(() -> {
                if (cInsight != null && !cInsight.isEmpty()) {
                    com.cinetv.launcher.ui.CineSubOverlay.showInsight(this, cTitle, cInsight);
                } else {
                    com.cinetv.launcher.ui.CineSubOverlay.trigger(this);
                }
            }, 300);
        }
        else if ("show_cineroulette_live".equals(action)) {
            handler.postDelayed(() -> showParty(com.cinetv.launcher.party.CinePartyManager.Mode.ROULETTE), 300);
        }
        else if ("show_cinequiz_live".equals(action)) {
            handler.postDelayed(() -> showParty(com.cinetv.launcher.party.CinePartyManager.Mode.QUIZ), 300);
        }
        else if ("show_snakephile_live".equals(action)) {
            handler.postDelayed(this::showLiveSnakePhileScene, 300);
        }
        else if ("show_cinesessiz_live".equals(action)) {
            handler.postDelayed(() -> showParty(com.cinetv.launcher.party.CinePartyManager.Mode.SESSIZ), 300);
        }
    }

    // ---- keys -------------------------------------------------------------------------------------

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        userInteractedDuringBanner = true;
    }

    private int lastNavCode;
    private long lastNavAt;

    /** The phone's air mouse let go: the D-pad needs a focused view again (taps put the window in touch mode). */
    public void restoreKeyFocus() {
        if (home == null) return;
        View f = getCurrentFocus();
        if (f != null && f.isShown()) {
            f.requestFocusFromTouch();
            return;
        }
        if (home.modal.isShowing()) return;
        if (home.shelf != null && home.shelf.isShown()) home.shelf.requestFocusFromTouch();
    }

    private static boolean isDpad(int code) {
        return code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (home == null) return super.dispatchKeyEvent(e);
        int keyCode = e.getKeyCode();
        // Never consume Power / Sleep / Wakeup keys in MainActivity (splash, screensaver, modals, etc.):
        // let them go directly to the system window manager so single-press sleep and long-press shutdown always work.
        if (DeviceTweaks.isPowerOrSleepKey(keyCode)) {
            handler.removeCallbacks(proactiveDwellRunnable);
            handler.removeCallbacks(greetingRetryRunnable);
            com.cinetv.launcher.ai.EmaLightningTts.stop();
            return super.dispatchKeyEvent(e);
        }
        if (keyCode == KeyEvent.KEYCODE_HOME) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                focusShelfCenter();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return super.dispatchKeyEvent(e);
        }
        if ((keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN) && e.getAction() == KeyEvent.ACTION_DOWN) {
            if (home.shelf != null && !home.modal.isShowing() && !home.keyboard.isShowing()) {
                home.shelf.step(keyCode == KeyEvent.KEYCODE_CHANNEL_UP ? 1 : -1);
                return true;
            }
        }
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (down && isDpad(e.getKeyCode())) {
            // Some remotes deliver one press twice (IR + CEC, or a bouncing key): the focus jumped two items.
            // A second press of the same arrow within 90 ms is dropped, and a held arrow moves at most every 110 ms.
            long t = e.getEventTime() > 0 ? e.getEventTime() : android.os.SystemClock.uptimeMillis();
            // While the TV is busy (start-up, a shelf loading) a held arrow's auto-repeats queue up and then all
            // arrive at once: the focus ran several items for one press. A repeat that is already stale is dropped;
            // a real new press always counts.
            if (e.getRepeatCount() > 0 && android.os.SystemClock.uptimeMillis() - t > 150) return true;
            // a repeat within the first 400 ms of a press is the remote's, not the viewer's: one press, one step (icons too)
            if (e.getRepeatCount() > 0 && e.getDownTime() > 0 && t - e.getDownTime() < 400) return true;
            boolean same = e.getKeyCode() == lastNavCode;
            // MStar IR receivers (Arçelik, Beko, Grundig) report the remote's repeat frame, ~108 ms after the press, as a
            // second new press: a short press moved the focus twice everywhere. The same arrow within 170 ms is that echo.
            if (same && (e.getRepeatCount() == 0 ? t - lastNavAt < 170 : t - lastNavAt < 110)) return true;
            lastNavCode = e.getKeyCode();
            lastNavAt = t;
        }
        if (down) lastKeyAt = android.os.SystemClock.uptimeMillis();
        if (down) {
            home.ensureEntranceSettled();
            userInteractedDuringBanner = true;
            conversationTurns = 0;
            resetIdle();
        }
        if (down && home.skipSplash()) return true;
        if (partyStage != null && !home.modal.isShowing()) {
            return partyStage.dispatchKeyEvent(e);
        }
        if (liveSnakePhileView != null) {
            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                if (down) {
                    hideLiveSnakePhileScene();
                    backToGames();
                }
                return true;
            }
            return liveSnakePhileView.dispatchKeyEvent(e);
        }
        // Throttle D-pad key repeats to prevent rapid accidental skips on Bluetooth/IR TV remotes
        if (down && e.getRepeatCount() > 0 && !home.modal.isShowing() && !home.keyboard.isShowing()) {
            int code = e.getKeyCode();
            if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP) {
                return true;
            }
            // Left/right repeats are paced by whoever owns the focus (the shelf counts its own steps).
        }
        if (home.screensaver.getVisibility() == View.VISIBLE) {
            if (down) hideScreensaver();
            return true;
        }
        if (home.tour.isShowing()) return home.tour.handleKey(e);
        if (home.pattern.isShowing()) {
            if (down && (e.getKeyCode() == KeyEvent.KEYCODE_BACK || e.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER)) home.pattern.show("off");
            return true;
        }
        if (home.opening.isPlaying()) return home.opening.dispatchKeyEvent(e);
        if (home.keyboard.isShowing()) {
            if (home.keyboard.handleKey(e, getCurrentFocus())) return true;
            return super.dispatchKeyEvent(e);
        }
        if (home.voice.isShowing()) return home.voice.dispatchKeyEvent(e);
        if (down && e.getRepeatCount() == 0 && !home.modal.isShowing() && !home.voice.isShowing()
                && (e.getKeyCode() == KeyEvent.KEYCODE_SEARCH || e.getKeyCode() == KeyEvent.KEYCODE_VOICE_ASSIST || e.getKeyCode() == KeyEvent.KEYCODE_ASSIST)) {
            onVoice();
            return true;
        }
        if (home.controlCenter.isShowing()) {
            if (home.controlCenter.handleKey(e, getCurrentFocus())) return true;
            return super.dispatchKeyEvent(e);
        }
        if (home.modal.isShowing()) {
            if (home.modal.handleKey(e, getCurrentFocus())) return true;
            return super.dispatchKeyEvent(e);
        }
        if (home.apps.isMoving()) {
            if (down && home.apps.handleMoveKey(e.getKeyCode())) {
                if (!home.apps.isMoving()) home.moveHint.setVisibility(View.GONE);
                return true;
            }
            return true;
        }
        if (down && e.getRepeatCount() == 0) {
            int code = e.getKeyCode();
            if (code == KeyEvent.KEYCODE_MENU) {
                View curFocus = getCurrentFocus();
                boolean onAppTile = curFocus != null && home.apps.dockView() != null && isDescendant(curFocus, home.apps.dockView());
                if (!onAppTile) {
                    onControlCenter();
                    return true;
                }
            }
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_HEADSETHOOK) {
                if (home.shelf != null) {
                    home.shelf.onKeyDown(KeyEvent.KEYCODE_DPAD_CENTER, e);
                    return true;
                }
            } else if (code == KeyEvent.KEYCODE_MEDIA_NEXT) {
                if (home.shelf != null) {
                    home.shelf.step(1);
                    return true;
                }
            } else if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                if (home.shelf != null) {
                    home.shelf.step(-1);
                    return true;
                }
            }
            String action = HardwareKeys.actionFor(this, e.getKeyCode(), e.getScanCode());
            if (action != null) {
                if (HardwareKeys.SIMILAR_MOVIES.equals(action)) {
                    openSimilarForFocused();
                    return true;
                }
                if (!HardwareKeys.perform(this, action)) onAllApps();
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void onBackPressed() {
        if (home == null) return;
        com.cinetv.launcher.device.SystemAudio.back(this);
        com.cinetv.launcher.ai.EmaLightningTts.stop();
        if (home.controlCenter.isShowing()) {
            home.controlCenter.close();
            return;
        }
        if (home.modal.isShowing()) {
            home.modal.back();
            return;
        }
        if (home.isAiCardShowing()) {
            home.hideAiCard();
        }
    }

    private static boolean isDescendant(View child, View ancestor) {
        if (child == null || ancestor == null) return false;
        for (android.view.ViewParent p = child.getParent(); p != null; p = p.getParent()) {
            if (p == ancestor) return true;
        }
        return false;
    }

    // ---- screensaver ------------------------------------------------------------------------------

    private void resetIdle() {
        com.cinetv.launcher.ui.CinemaScreensaverView.warmUp(this);
        handler.removeCallbacks(idle);
        handler.removeCallbacks(sleepPanel);
        int minutes = com.cinetv.launcher.ui.Panels.screensaverMinutes(this);
        if (minutes > 0) handler.postDelayed(idle, minutes * 60_000L);
    }

    private void hideScreensaver() {
        hideScreensaver(true);
    }

    private void hideScreensaver(boolean allowWakeSpeech) {
        com.cinetv.launcher.ai.EmaLightningTts.setScreensaverActive("home", false);
        if (home.screensaver.getVisibility() != View.VISIBLE) return;
        home.screensaverView.stop();
        home.screensaver.setVisibility(View.GONE);
        home.environment.resume();
        handler.removeCallbacks(sleepPanel);
        if (allowWakeSpeech && inFront && !isFinishing()
                && com.cinetv.launcher.ai.EmaLightningTts.isScreenInteractive(this)
                && com.cinetv.launcher.ai.VoiceCompanion.canSpeak("wake", android.os.SystemClock.elapsedRealtime(), 45_000L)) {
            boolean tr = "tr".equals(Locale.getDefault().getLanguage());
            String line = com.cinetv.launcher.ai.VoiceCompanion.screensaverWoke(tr);
            com.cinetv.launcher.ai.EmaLightningTts.speakMoment(this,
                    com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.SCREENSAVER_WAKE, line);
        }
    }

    // ---- header -----------------------------------------------------------------------------------

    private void updateClock() {
        Date now = new Date();
        home.clock.setText(timeFmt.format(now));
        home.date.setText(dateFmt.format(now));
        home.updateSpecialDay();
        home.updateRamadanBadge();
        if (ThemeManager.MODE_AUTO.equals(ThemeManager.appearance(this))) applyAppearance();
        checkSpecialDayCelebration();

    }

    @Override
    public void refreshWeather() {
        WeatherService.fetch(this, false, text -> {
            String clean = text != null ? text.trim() : "";
            home.weather.setText(clean);
            home.controlCenter.setWeatherSummary(clean);
        });
    }

    @Override
    public void onControlCenter() {
        if (home == null) return;
        home.hideButtonHint();
        if (home.controlCenter.isShowing()) {
            home.controlCenter.close();
        } else {
            home.controlCenter.open();
        }
    }

    @Override
    public void onLogo() {
        // The signature opens its author's page; the gear opens Settings.
        Panels.about(this, home.modal, this);
    }

    @Override
    public void onSystemSettings() {
        AppLauncher.openSystemSettings(this);
    }

    @Override
    public void onPhone() {
        if (home != null) home.hideButtonHint();
        Panels.pairing(this, home.modal, "search");
    }

    @Override
    public void onNetwork() {
        if (home != null) home.hideButtonHint();
        AppLauncher.openWifiSettings(this);
    }

    @Override
    public void onInputs() {
        if (home != null) home.hideButtonHint();
        Panels.inputs(this, home.modal);
    }

    @Override
    public void onAllApps() {
        if (home != null) home.hideButtonHint();
        final Context app = getApplicationContext();
        background(() -> {
            List<AppCatalog.Entry> apps = AppCatalog.drawerApps(app);
            ui(() -> AllApps.show(this, home.modal, getString(R.string.all_apps_count, apps.size()), apps, "",
                    new AllApps.Listener() {
                        @Override
                        public void open(String pkg) {
                            if (handlePartyAppLaunch(pkg)) return;
                            if (!AppLauncher.launch(MainActivity.this, pkg)) toast(R.string.app_not_found);
                        }

                        @Override
                        public void actions(String pkg, String label) {
                            AppTileItem item = new AppTileItem();
                            item.packageName = pkg;
                            item.label = label;
                            showActions(item, false, -1, null);
                        }
                    }));
        });
    }

    private MovieCatalog.Category selectedCategory;
    private String selectedCategoryName;
    private int selectedCategorySpin;
    private int categoryPageOffset;
    private int categoryLoadGeneration;
    private boolean categoryExhausted;
    private boolean categoryRequestInFlight;
    private long lastCategoryClickMs;
    private String lastCategoryClickName;
    private long shelfOkGuardUntilMs;

    private void requestGenreShelf(String name, MovieCatalog.Category category, int spin) {
        final int request = ++categoryLoadGeneration;
        categoryRequestInFlight = true;
        final Context app = getApplicationContext();
        background(() -> {
            List<Movie> got = null;
            try {
                got = MovieCatalog.category(app, category, PerformanceProfile.shelfSize(app), spin);
                if (got != null && !got.isEmpty()) {
                    got = MovieAssistant.arrangeForCurvedStage(got);
                }
            } catch (Throwable t) {
                android.util.Log.w("CineTV", "Genre fetch failed: " + name + " -> " + t.getMessage());
            }
            final List<Movie> result = got;
            ui(() -> {
                if (request != categoryLoadGeneration || selectedCategory != category) return;
                categoryRequestInFlight = false;
                if (result != null && !result.isEmpty()) {
                    setShelf(name, result, true);
                    // Ignore any trailing second OK keypress from a rapid double-tap on the category rail
                    shelfOkGuardUntilMs = android.os.SystemClock.elapsedRealtime() + 520L;
                    home.shelf.requestFocus();
                } else {
                    android.util.Log.w("CineTV", "No films returned for genre: " + name);
                    restoreShelfLabel();
                    toast(R.string.shelf_load_failed);
                }
            });
        });
    }

    private void loadMoreGenreResults() {
        final MovieCatalog.Category category = selectedCategory;
        if (category == null || categoryExhausted || loadingMore || home == null) return;
        loadingMore = true;
        final String name = selectedCategoryName;
        final int baseSpin = selectedCategorySpin;
        final int spin = baseSpin + ++categoryPageOffset;
        final int request = ++categoryLoadGeneration;
        final Context app = getApplicationContext();
        background(() -> {
            List<Movie> more = MovieCatalog.category(app, category, PerformanceProfile.shelfSize(app), spin);
            ui(() -> {
                if (request != categoryLoadGeneration || selectedCategory != category) return;
                loadingMore = false;
                if (more == null || more.isEmpty()) {
                    categoryExhausted = true;
                    return;
                }
                int before = home.shelf.count();
                home.shelf.appendMovies(more);
                if (home.shelf.count() == before) {
                    android.util.Log.i("CineTV", "Genre page contained no new films: " + name);
                }
            });
        });
    }

    @Override
    public void onRefreshShelf() {
        // The refresh key always brings a different shelf: a new theme, new films, never the same list again.
        shelfSpin++;
        if (isCurating || isCategoryLoading) return;
        lastShelfAt = android.os.SystemClock.elapsedRealtime();
        if (selectedCategory != null && selectedCategoryName != null) {
            final MovieCatalog.Category cat = selectedCategory;
            final String name = selectedCategoryName;
            selectedCategorySpin = shelfSpin;
            categoryPageOffset = 0;
            categoryExhausted = false;
            loadingMore = false;
            home.shelfLabel.setText(getString(R.string.shelf_building, name).toUpperCase(Locale.getDefault()));
            requestGenreShelf(name, cat, selectedCategorySpin);
            return;
        }
        if (LlmClient.isConfigured(this) && !LlmClient.quotaOut()) {
            String now = home.shelfLabel.getText().toString();
            curate("Şu anki raftan (\"" + now + "\") tamamen farklı bir tema seç ve bu raftaki filmlerin hiçbirini tekrar etme; "
                    + "farklı tür, dönem ve ülkelerden sürpriz seçimler yap. Çeşitlilik #" + shelfSpin, true);
        } else {
            categoryShelf();
        }
    }

    @Override
    public void onSettings() {
        Panels.settings(this, home.modal, this);
    }

    @Override
    public void onFocusLight(View v, int color) {
        home.environment.focusOn(v, color);
    }

    // ---- search & AI ------------------------------------------------------------------------------

    private static final int REQ_VOICE = 41;
    private int searchGen;
    private boolean lastSearchFromVoice = false;

    /** Spoken turns in a row without the viewer touching the remote; Gamze stops asking back after three. */
    private int conversationTurns;

    @Override
    public void onSearch(final String query) {
        search(query, false);
    }

    /** The app the viewer was in when the mic was pressed (a film playing, for "bu sahnede ne var?"). */
    private String voiceFrom;

    private static final java.util.regex.Pattern SCENE_QUESTION = java.util.regex.Pattern.compile(
            "(?iu)sahnede|ekranda|karede|bu ne\\b|bu kim\\b|bu yemek|bu tablo|bu bina|bu şarkı|bu müzik|cinesub|ne çalıyor|neresi burası");

    private void search(final String query, final boolean fromVoice) {
        if (query == null || query.trim().isEmpty()) return;
        // "Bu sahnede ne var?", "bu yemek ne?" over a film: back to the film and CineSUB looks at it.
        if (fromVoice && voiceFrom != null && !getPackageName().equals(voiceFrom) && SCENE_QUESTION.matcher(query).find()) {
            final Context app = getApplicationContext();
            voiceFrom = null;
            home.voice.dismiss();
            moveTaskToBack(true);
            handler.postDelayed(() -> com.cinetv.launcher.ui.CineSubOverlay.trigger(app), 1400);
            return;
        }
        lastSearchFromVoice = fromVoice;
        if (!fromVoice) conversationTurns = 0;
        com.cinetv.launcher.ai.EmaLightningTts.stop();
        home.keyboard.hide();
        home.search.setText(query);
        final int gen = ++searchGen;

        // Spoken requests get an instant, cached "hmm" while Gamze thinks: silence feels like a machine.
        if (fromVoice && LlmClient.isConfigured(this)) {
            com.cinetv.launcher.ai.EmaLightningTts.speakMoment(this,
                    com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.SEARCH, com.cinetv.launcher.ai.EmaLightningTts.filler(query));
        }

        // Questions get the answer bubble; film, people and theme searches only change the shelf.
        final boolean question = MovieAssistant.isQuestion(query);
        if (question) home.showThinking();
        else {
            home.hideAiCard();
            home.shelfLabel.setText(getString(R.string.shelf_building, MovieAssistant.cleanShelfName(query)).toUpperCase(Locale.getDefault()));
        }
        final Context app = getApplicationContext();
        final List<MovieCatalog.Movie> currentShelf = home.shelf.movies();
        MovieAssistant.focused = home.shelf.focusedMovie();
        background(() -> {
            final int want = PerformanceProfile.shelfSize(app);
            // Run Nuvio Stremio-addon catalog search in parallel with Home/Gemini search for unified results
            final java.util.concurrent.Future<List<MovieCatalog.Movie>> nuvioFuture =
                    question ? null : com.cinetv.launcher.ai.LlmClient.backgroundSubmit(() ->
                            com.cinetv.launcher.service.NuvioSearchBridge.searchNuvio(app, query, want));

            MovieAssistant.Reply r = MovieAssistant.ask(app, query, currentShelf, want);
            List<MovieCatalog.Movie> nuvioHits = java.util.Collections.emptyList();
            if (nuvioFuture != null) {
                long waitMs = (r != null && !r.movies.isEmpty()) ? 1100L : 2400L;
                try {
                    nuvioHits = nuvioFuture.get(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (Throwable ignored) {
                    nuvioFuture.cancel(true);
                }
            }
            if (r != null && nuvioHits != null && !nuvioHits.isEmpty() && r.kind != MovieAssistant.Kind.ANSWER) {
                r.movies = com.cinetv.launcher.service.NuvioSearchBridge.merge(r.movies, nuvioHits, want);
            }
            final int nuvioLinked = r != null ? com.cinetv.launcher.service.NuvioSearchBridge.countNuvioLinked(r.movies) : 0;
            // the cases in view come up already filled (posters fetched in parallel, at most 1.5 s)
            if (r != null && r.kind != MovieAssistant.Kind.PLAY && !r.movies.isEmpty() && gen == searchGen) {
                home.shelf.warm(r.movies, 11, 1500, r.movies.size() >= 9);
            }
            ui(() -> {
                if (gen != searchGen || r == null) return;
                if (r.kind == MovieAssistant.Kind.PLAY && !r.movies.isEmpty()) {
                    home.hideAiCard();
                    openTitle(r.movies.get(0), null);
                    return;
                }
                if (!r.movies.isEmpty()) {
                    String baseTitle = r.title.isEmpty() ? MovieAssistant.cleanShelfName(query) : r.title;
                    String unifiedTitle = nuvioLinked > 0 ? (baseTitle + " · Nuvio") : baseTitle;
                    selectedCategory = null;
                    selectedCategoryName = null;
                    setShelf(unifiedTitle, r.movies, true, true);
                    home.showNuvioSearchAction(query, nuvioLinked);
                    searchShelfQuery = query;
                    home.shelf.requestFocus();
                    // a short first answer (a few AI picks) is filled up at once, before the viewer moves
                    if (r.movies.size() < PerformanceProfile.shelfSize(app)) loadMoreResults();
                }
                if (!r.answer.isEmpty()) {
                    // Stays long enough to read, then leaves by itself.
                    home.showBubble(r.answer, false, Math.max(6000, 2500 + 60L * r.answer.length()));
                    String spoken = r.voice.isEmpty() ? r.answer : r.voice;
                    com.cinetv.launcher.ai.GamzeConversation.record(query, spoken);
                    reply(spoken, r.followUp, gen);
                } else if (r.movies.isEmpty()) {
                    home.showNuvioSearchAction(query, 0);
                    if (question) {
                        String msg = getString(LlmClient.isConfigured(this) || MovieCatalog.hasTmdb(this)
                                ? R.string.nothing_found : R.string.ai_err_no_key);
                        home.showBubble(msg, false, 6000);
                        com.cinetv.launcher.ai.EmaLightningTts.speakMoment(MainActivity.this,
                                com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.SEARCH, msg);
                    } else {
                        home.shelfLabel.setText(getString(R.string.shelf_nothing, MovieAssistant.cleanShelfName(query)).toUpperCase(Locale.getDefault()));
                        handler.postDelayed(() -> { if (gen == searchGen) restoreShelfLabel(); }, 4000);
                        com.cinetv.launcher.ai.EmaLightningTts.speakMoment(MainActivity.this,
                                com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.SEARCH,
                                MovieAssistant.cleanShelfName(query) + " için film bulunamadı.");
                    }
                } else {
                    String voiceSpeech = (r.voice != null && !r.voice.isEmpty()) ? r.voice
                            : ((r.title.isEmpty() ? MovieAssistant.cleanShelfName(query) : r.title) + " seçkisi vitrine getirildi.");
                    home.showBubble(voiceSpeech, false, Math.max(6500, 2500 + 65L * voiceSpeech.length()));
                    com.cinetv.launcher.ai.GamzeConversation.record(query, voiceSpeech);
                    reply(voiceSpeech, r.followUp, gen);
                }
            });
        });
    }

    /**
     * Gamze answers out loud. When she asked something back and the viewer was talking (not typing),
     * the microphone reopens by itself after her last word, like a conversation; any key press ends it.
     */
    private void reply(String text, boolean askedBack, final int gen) {
        final boolean listenAgain = askedBack && lastSearchFromVoice && conversationTurns < 3;
        com.cinetv.launcher.ai.EmaLightningTts.speakMoment(this, com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.SEARCH, text,
                listenAgain ? () -> {
                    if (gen != searchGen || !isInFront() || home.modal.isShowing() || partyStage != null) return;
                    conversationTurns++;
                    onVoice();
                } : null);
    }

    /** Set when the screen comes on while Home is not in front: the next return makes a fresh shelf. */
    private boolean freshOnResume;
    /** A power-on or wake asked for a new shelf and none has landed yet (retried until one does). */
    private boolean needFresh;
    /** A fresh shelf is being made behind the held opening. */
    private boolean freshPending;
    /** True once a fresh shelf for the current boot/wake session has landed (blocks duplicate startup refreshes). */
    private volatile boolean currentShelfIsFresh;
    /** Monotonic timestamp of activity start or standby wake for boot network grace calculation. */
    private volatile long startupOrWakeElapsedMs;
    /** Monotonic timestamp when startup greeting began speaking (guards against mid-sentence SHELF_SWITCH cutoff). */
    private volatile long lastGreetingStartedElapsedMs;
    /** Whether the current boot/wake greeting already spoke for a fresh shelf. */
    private volatile boolean greetedForFreshShelf;
    /** When the fresh start gave up waiting for the AI (uptime ms): a later AI answer is dropped, nothing swaps. */
    private long freshTimedOutAt;
    private long curateStartedAt;

    private boolean isShelfFetchActive() {
        return isCurating || isCategoryLoading;
    }

    private final Runnable bootNetCheckRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || home == null || !inFront || !freshPending || currentShelfIsFresh) return;
            if (isShelfFetchActive()) return;
            if (isNetworkAvailable()) {
                refreshShelf();
            } else {
                handler.postDelayed(this, 1_200L);
            }
        }
    };

    private void scheduleBootNetCheck() {
        handler.removeCallbacks(bootNetCheckRunnable);
        handler.postDelayed(bootNetCheckRunnable, 1_200L);
    }

    /**
     * Power-on / wake: holds the opening and builds ONE fresh shelf behind it (the AI's pick for this moment, or a
     * fresh category). The previous session's shelf never flashes in front of the user unless the TV is genuinely
     * offline past {@code freshHardLimit}.
     */
    private void startFreshShelf(boolean showOpening) {
        if (home == null) return;
        if (showOpening && !home.splashHeld()) {
            home.showSplashHeld();
        }
        freshPending = true;
        needFresh = true;
        currentShelfIsFresh = false;
        handler.removeCallbacks(greetingRetryRunnable);
        handler.removeCallbacks(staleRetry);
        handler.removeCallbacks(bootNetCheckRunnable);
        boolean lowProf = PerformanceProfile.lowProfile(this);
        long deadlineMs = lowProf ? 5_000L : 6_000L;
        long hardLimitMs = lowProf ? 8_000L : 9_200L;
        handler.removeCallbacks(freshDeadline);
        handler.removeCallbacks(freshHardLimit);
        handler.postDelayed(freshDeadline, deadlineMs);
        handler.postDelayed(freshHardLimit, hardLimitMs);
        if (!isShelfFetchActive()) {
            if (isNetworkAvailable()) {
                refreshShelf();
            } else {
                scheduleBootNetCheck();
            }
        }
    }

    private final Runnable freshDeadline = () -> {
        if (!freshPending || !inFront || currentShelfIsFresh) return;
        if (!isNetworkAvailable()) return; // still waiting for boot Wi-Fi; freshHardLimit handles true offline
        if (isCategoryLoading) return; // category fallback already in flight
        freshTimedOutAt = android.os.SystemClock.uptimeMillis();
        isCurating = false;
        categoryShelf();
    };

    private final Runnable freshHardLimit = () -> {
        if (home == null || !inFront || !freshPending || currentShelfIsFresh) return;
        freshPending = false;
        handler.removeCallbacks(bootNetCheckRunnable);
        if (home.shelf.movies().isEmpty()) {
            showCachedShelf(true);
        }
        home.releaseSplash();
        handler.removeCallbacks(MainActivity.this.staleRetry);
        handler.postDelayed(MainActivity.this.staleRetry, 15_000);
    };

    /** While the shelf on screen is still an offline fallback, retry once when connectivity returns (never twice). */
    private final Runnable staleRetry = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || home == null || !inFront) return;
            if (!com.cinetv.launcher.service.StartupShelfCoordinator.canStartFreshFetch(
                    inFront, isFinishing(), isShelfFetchActive(), currentShelfIsFresh, needFresh, shelfIsStale(), false)) {
                return;
            }
            if (isNetworkAvailable()) {
                refreshShelf();
            }
            if (needFresh && !currentShelfIsFresh) {
                handler.postDelayed(this, 15_000);
            }
        }
    };

    /** The viewer's last key press (uptime ms): background work waits for a quiet moment. */
    private long lastKeyAt;


    /** When CineTV itself last opened Google's own voice window (the key service leaves that one open). */
    public static volatile long ourVoiceAt;

    @Override
    public void onVoice() {
        com.cinetv.launcher.ai.EmaLightningTts.stop();
        home.keyboard.hide();

        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_VOICE);
            startSystemVoiceFallback();
            return;
        }

        home.voice.start(new com.cinetv.launcher.ui.VoiceOverlay.Listener() {
            @Override
            public void onResult(String text) {
                onSpoken(text);
            }

            @Override
            public void onFallback() {
                startSystemVoiceFallback();
            }
        });
    }

    private void startSystemVoiceFallback() {
        ourVoiceAt = android.os.SystemClock.elapsedRealtime();
        try {
            Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_prompt));
            startActivityForResult(i, REQ_VOICE);
        } catch (Throwable t) {
            home.showBubble(getString(R.string.voice_unavailable), false, 5000);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_VOICE || resultCode != RESULT_OK || data == null) return;
        ArrayList<String> said = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
        if (said != null && !said.isEmpty()) handler.postDelayed(() -> onSpoken(said.get(0)), 200);
    }

    private boolean wasLaunchedForVoice = false;

    /**
     * Something said to the TV (its remote's microphone, or the phone's): a TV command ("sesi kıs", "HDMI 2",
     * "Nuvio'yu aç", "30 dakika sonra kapan") runs; anything else is a voice search ("Inception'ı aç",
     * "Nolan'ın filmlerini listele", a question).
     */
    public void onSpoken(String said) {
        com.cinetv.launcher.ai.VoiceCommands.Command c = com.cinetv.launcher.ai.VoiceCommands.parse(said);
        if (c != null && com.cinetv.launcher.ai.VoiceCommands.run(this, c, voiceHost)) {
            home.showBubble("“" + said + "”", false, 2500);
            if (wasLaunchedForVoice && (c.kind == com.cinetv.launcher.ai.VoiceCommands.Kind.KEY
                    || c.kind == com.cinetv.launcher.ai.VoiceCommands.Kind.CH_UP
                    || c.kind == com.cinetv.launcher.ai.VoiceCommands.Kind.CH_DOWN
                    || c.kind == com.cinetv.launcher.ai.VoiceCommands.Kind.CHANNEL
                    || c.kind == com.cinetv.launcher.ai.VoiceCommands.Kind.VOL_UP
                    || c.kind == com.cinetv.launcher.ai.VoiceCommands.Kind.VOL_DOWN
                    || c.kind == com.cinetv.launcher.ai.VoiceCommands.Kind.MUTE)) {
                wasLaunchedForVoice = false;
                handler.postDelayed(() -> moveTaskToBack(true), 1200);
            }
            return;
        }
        search(said, true);
    }

    private final com.cinetv.launcher.ai.VoiceCommands.Host voiceHost = new com.cinetv.launcher.ai.VoiceCommands.Host() {
        @Override
        public void showScreensaver() {
            MainActivity.this.showScreensaver();
        }

        @Override
        public void openSettings() {
            onSettings();
        }

        @Override
        public void openInputs() {
            onInputs();
        }

        @Override
        public void say(String text) {
            home.showBubble(text, false, 4000);
            com.cinetv.launcher.ai.EmaLightningTts.speak(MainActivity.this, text);
        }

        @Override
        public void applyTheme(String themeId) {
            MainActivity.this.applyTheme(themeId);
        }

        @Override
        public void setTrailerMoments(boolean on) {
            Prefs.get(MainActivity.this).edit().putBoolean(Prefs.TRAILER_MOMENTS, on).apply();
        }

        @Override
        public void setSpatial(boolean on) {
            MainActivity.this.setSpatial(on);
        }

        @Override
        public void setGlass(boolean on) {
            Prefs.get(MainActivity.this).edit().putBoolean(Prefs.GLASS_BEVEL, on).apply();
            com.cinetv.launcher.ui.GlassBevelView.setAberrationEnabled(on);
            getWindow().getDecorView().invalidate();
        }

        @Override
        public void setDvdCases(boolean on) {
            MainActivity.this.setDvdCases(on);
        }

        @Override
        public void setAmbilight(boolean on) {
            com.cinetv.launcher.device.AmbilightSync.setEnabled(MainActivity.this, on);
        }

        @Override
        public void setPerformanceMode(String mode) {
            com.cinetv.launcher.device.PerformanceProfile.setMode(MainActivity.this, mode);
        }

        @Override
        public void setDns(String dns) {
            String choice = "adguard".equals(dns) ? com.cinetv.launcher.device.NetworkOptimizer.DNS_ADGUARD
                    : ("cloudflare".equals(dns) ? com.cinetv.launcher.device.NetworkOptimizer.DNS_CLOUDFLARE : com.cinetv.launcher.device.NetworkOptimizer.DNS_OFF);
            com.cinetv.launcher.device.NetworkOptimizer.apply(MainActivity.this, choice);
        }

        @Override
        public void resetBackground() {
            MainActivity.this.resetBackground();
        }

        @Override
        public void queryRamadan(String city) {
            if (city != null) Prefs.putGlobal(MainActivity.this, Prefs.GLOBAL_CITY, city);
            com.cinetv.launcher.service.RamadanTimes.getStatusAsync(MainActivity.this, status -> {
                String msg = (status != null && !status.isEmpty())
                        ? status
                        : (city != null ? city : "Bulunduğunuz il") + " için iftar vakti: 18:15 · İmsak: 05:45";
                home.showBubble(msg, false, 6000);
                com.cinetv.launcher.ai.EmaLightningTts.speak(MainActivity.this, msg);
            });
        }
    };

    private static volatile boolean isCurating;
    private static volatile boolean isCategoryLoading;
    private volatile boolean startupShelfScheduled;
    private volatile long shelfLoadGen;
    private volatile long activeCurateGen;
    private volatile long activeCategoryGen;

    @Override
    public void curate(final String mood) {
        curate(mood, false);
    }

    /** Each press of the refresh key moves the shelf on to another category and page. */
    private static int shelfSpin;

    private void curate(final String mood, final boolean refresh) {
        if (isShelfFetchActive()) return;
        isCurating = true;
        curateStartedAt = android.os.SystemClock.uptimeMillis();
        final long startedAt = curateStartedAt;
        final long reqGen = ++shelfLoadGen;
        activeCurateGen = reqGen;
        String provider = LlmClient.providerName(this);
        // the current shelf and its title stay until the new one is ready (no "hazırlanıyor" over it)
        if (mood != null) home.shelfLabel.setText(getString(R.string.shelf_curating, "Gamze").toUpperCase(Locale.getDefault()));
        final String moment = MovieAssistant.momentContext(this, com.cinetv.launcher.service.WeatherService.getLastFull());
        background(() -> {
            try {
                final Context appCtx = getApplicationContext();
                final int want = PerformanceProfile.shelfSize(appCtx);
                MovieAssistant.Shelf s = MovieAssistant.curate(this, mood, moment, want);
                // On low-RAM TVs (or when AI already returned >= 10 films), skip sequential similar() top-ups
                // so the fresh shelf lands on screen immediately without extra HTTP round-trips.
                int minDirect = PerformanceProfile.lowProfile(appCtx) ? 8 : 12;
                List<Movie> filled = s == null ? null
                        : (s.movies != null && s.movies.size() >= minDirect ? s.movies : fillShelf(appCtx, s.movies, want));
                final List<Movie> films = (filled != null && !filled.isEmpty())
                        ? MovieAssistant.arrangeForCurvedStage(filled) : filled;
                ui(() -> {
                    try {
                        // Drop any superseded or timed-out AI response so the shelf never double/triple refreshes
                        if (reqGen != shelfLoadGen || freshTimedOutAt > startedAt) return;
                        if (films != null && !films.isEmpty()) {
                            String resolvedTitle = (s.title == null || s.title.isEmpty() || s.title.toUpperCase(new Locale("tr")).contains("GAMZE"))
                                    ? MovieAssistant.buildMomentShelfTitle(MainActivity.this, "")
                                    : s.title;
                            setShelf(resolvedTitle, films, true);
                        } else if (mood == null || refresh) {
                            if (activeCurateGen == reqGen) isCurating = false;
                            categoryShelf();
                        } else restoreShelfLabel();
                    } finally {
                        if (activeCurateGen == reqGen) isCurating = false;
                    }
                });
            } catch (Throwable t) {
                ui(() -> {
                    if (activeCurateGen == reqGen) isCurating = false;
                    if (reqGen != shelfLoadGen || freshTimedOutAt > startedAt) return;
                    if (mood == null || refresh) categoryShelf();
                    else restoreShelfLabel();
                });
            }
        });
    }

    // ---- shelf ------------------------------------------------------------------------------------

    private void showCachedShelf(boolean stale) {
        List<Movie> cached = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(Prefs.get(this).getString(SHELF_CACHE, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Movie m = new Movie();
                m.title = o.optString("title");
                m.originalTitle = o.optString("original");
                m.year = o.optInt("year");
                m.imdbId = o.optString("imdb");
                m.type = o.optString("type", "movie");
                m.posterUrl = o.optString("poster");
                m.tmdbId = o.optInt("tmdb");
                cached.add(m);
            }
        } catch (Throwable ignored) {
        }
        if (cached.isEmpty()) {
            for (String[] b : BUNDLED) {
                Movie m = new Movie();
                m.posterUrl = b[0];
                m.imdbId = b[1];
                m.title = b[2];
                m.year = Integer.parseInt(b[3]);
                cached.add(m);
            }
        }
        String savedTitle = Prefs.get(this).getString(SHELF_TITLE, "");
        // Never show a stale title from yesterday or a previous time-of-day slot on startup
        if (stale || savedTitle == null || savedTitle.trim().isEmpty()
                || savedTitle.toUpperCase(new Locale("tr")).contains("GAMZE")
                || !MovieAssistant.fitsMoment(this, savedTitle)) {
            savedTitle = MovieAssistant.buildMomentShelfTitle(this, "");
        }
        if (stale && cached.size() > 1) {
            // Rotate cached items by current day & hour so yesterday's exact center lineup is never repeated,
            // and on low-RAM TVs when network is up, keep the initial placeholder small while startFreshShelf runs at 160ms
            Calendar c = Calendar.getInstance();
            int shift = Math.abs((c.get(Calendar.DAY_OF_YEAR) * 7 + c.get(Calendar.HOUR_OF_DAY)) % cached.size());
            if (shift > 0) {
                java.util.Collections.rotate(cached, -shift);
            }
            if (PerformanceProfile.lowProfile(this) && isNetworkAvailable() && cached.size() > 7) {
                cached = new ArrayList<>(cached.subList(0, 7));
            }
        }
        setShelf(savedTitle, cached, false);
    }

    /** Dynamic moment-based shelf title combining city, weather, season, month, weekday, and time of day. */
    private String momentTitle(String what) {
        return MovieAssistant.buildMomentShelfTitle(this, what);
    }

    /**
     * Tops a short row up to the shelf's size with films like the ones on it (TMDB recommendations of its first
     * films), never repeating one. Blocking; a full row comes back untouched.
     */
    static List<Movie> fillShelf(Context app, List<Movie> base, int want) {
        if (base == null || base.isEmpty() || base.size() >= want) return base;
        List<Movie> out = new ArrayList<>(base);
        java.util.Set<String> seen = new java.util.HashSet<>();
        java.util.Set<String> usedFranchises = new java.util.HashSet<>();
        java.util.Set<Integer> themeGenres = new java.util.HashSet<>();
        for (Movie m : out) {
            seen.add(shelfKey(m));
            String stem = com.cinetv.launcher.service.ShowcaseHistory.franchiseStem(m.coverTitle());
            if (!stem.isEmpty()) usedFranchises.add(stem);
            if (m.genreIds != null) {
                for (int g : m.genreIds) themeGenres.add(g);
            }
        }
        com.cinetv.launcher.service.ShowcaseTasteProfile.TasteSnapshot taste =
                com.cinetv.launcher.service.ShowcaseTasteProfile.snapshot(app);
        try {
            List<Movie> candidates = new ArrayList<>();
            for (int i = 0; i < base.size() && i < 4 && candidates.size() < (want - out.size()) * 3; i++) {
                Movie src = base.get(i);
                for (Movie m : MovieCatalog.similar(app, src.tmdbId, src.type, src.title, want + 8)) {
                    if (!MovieAssistant.passesShowcaseQualityGate(m, true, 6.0)) continue;
                    if (com.cinetv.launcher.service.ShowcaseHistory.wasRecentlyShown(app, m)) continue;
                    if (taste.isWatched(m) || taste.isDismissed(m)) continue;
                    String stem = com.cinetv.launcher.service.ShowcaseHistory.franchiseStem(m.coverTitle());
                    if (!stem.isEmpty() && usedFranchises.contains(stem)) continue;
                    if (!themeGenres.isEmpty() && m.genreIds != null && m.genreIds.length > 0) {
                        boolean sharesGenre = false;
                        for (int g : m.genreIds) {
                            if (themeGenres.contains(g)) { sharesGenre = true; break; }
                        }
                        if (!sharesGenre) continue;
                    }
                    if (seen.add(shelfKey(m))) {
                        candidates.add(m);
                        if (!stem.isEmpty()) usedFranchises.add(stem);
                    }
                }
            }
            if (!candidates.isEmpty()) {
                List<Movie> rankedExtra = MovieAssistant.rerankAndDiversify(candidates, want - out.size(), taste);
                for (Movie m : rankedExtra) {
                    if (out.size() >= want) break;
                    out.add(m);
                }
            }
        } catch (Throwable t) {
            android.util.Log.w("CineTV", "Shelf top-up failed: " + t.getMessage());
        }
        return out;
    }

    private static String shelfKey(Movie m) {
        return m.tmdbId > 0 ? "t" + m.tmdbId : "n" + (m.title == null ? "" : m.title.toLowerCase(Locale.ROOT)) + m.year;
    }

    private void restoreShelfLabel() {
        home.shelfLabel.setText(Prefs.get(this).getString(SHELF_TITLE, getString(R.string.cat_trending)).toUpperCase(Locale.getDefault()));
    }

    /** The request behind the row on screen when it came from a search (more results load as it is scrolled). */
    private String searchShelfQuery;
    private boolean loadingMore;

    private void loadMoreResults() {
        final String q = searchShelfQuery;
        if (q == null || loadingMore || home == null) return;
        loadingMore = true;
        final Context app = getApplicationContext();
        final List<Movie> shown = home.shelf.movies();
        background(() -> {
            List<Movie> more = MovieAssistant.more(app, q, shown, 14);
            ui(() -> {
                loadingMore = false;
                if (!q.equals(searchShelfQuery) || more.isEmpty()) return;
                home.shelf.appendMovies(more);
            });
        });
    }

    private void setShelf(String title, List<Movie> movies, boolean remember) {
        setShelf(title, movies, remember, false);
    }

    private String lastAppliedShelfSig = "";

    private void setShelf(String title, List<Movie> movies, boolean remember, boolean searchResults) {
        final boolean wasPendingStartupFresh = freshPending || needFresh || !currentShelfIsFresh;
        startupShelfScheduled = false;
        categoryLoadGeneration++;
        loadingMore = false;
        searchShelfQuery = null;
        String cleanTitle = (title != null) ? title.replaceAll("\\b\\d{1,2}[:.]\\d{2}\\b\\s*", "").trim() : "";
        if (cleanTitle.isEmpty() || cleanTitle.toUpperCase(new Locale("tr")).contains("GAMZE")) {
            cleanTitle = MovieAssistant.buildMomentShelfTitle(this, "");
        }
        if (selectedCategory != null && (selectedCategoryName == null || !selectedCategoryName.equalsIgnoreCase(cleanTitle))) {
            selectedCategory = null;
            selectedCategoryName = null;
        }
        StringBuilder sigSb = new StringBuilder(cleanTitle).append('|');
        if (movies != null) {
            for (int i = 0; i < Math.min(8, movies.size()); i++) {
                Movie m = movies.get(i);
                if (m != null) sigSb.append(m.title).append(':').append(m.year).append(',');
            }
        }
        String sig = sigSb.toString();
        boolean duplicateContent = !searchResults && sig.equals(lastAppliedShelfSig) && !home.shelf.movies().isEmpty();
        lastAppliedShelfSig = sig;

        home.shelfLabel.setText(cleanTitle.toUpperCase(Locale.getDefault()));
        home.shelfLabel.setVisibility(View.VISIBLE);
        home.shelfLabel.setAlpha(1f);
        if (!searchResults) home.hideNuvioSearchAction();
        boolean hasSelectedGenre = remember && selectedCategory != null;
        home.rail.setActive(hasSelectedGenre ? cleanTitle : "");
        int shelfGenreColor = com.cinetv.launcher.ui.ShelfRail.genreColor(selectedCategory, cleanTitle);
        home.setActiveGenre(shelfGenreColor, hasSelectedGenre || shelfGenreColor != 0xFF7DD3FC);
        if (!duplicateContent) {
            // Release any staged startup hold before setting movies so baked DVD cases appear immediately
            // without waiting for a directional key press.
            home.shelf.playStagedEntrance();
            boolean useCircular = !(searchResults || selectedCategory != null)
                    || (movies != null && movies.size() >= 9);
            home.shelf.setMovies(movies, useCircular, searchResults || selectedCategory != null);
        } else {
            home.shelf.playStagedEntrance();
        }
        if (freshPending || home.splashHeld()) {
            freshPending = false;
            handler.removeCallbacks(freshDeadline);
            handler.removeCallbacks(freshHardLimit);
            handler.removeCallbacks(bootNetCheckRunnable);
            // Keep the unified CineTV loading screen up until visible DVD cases have finished baking (with safe timeout)
            final Runnable releaseOnce = new Runnable() {
                private boolean done;
                @Override public void run() {
                    if (done) return;
                    done = true;
                    home.releaseSplash();
                }
            };
            int minVisible = Math.min(3, movies != null ? movies.size() : 1);
            home.shelf.notifyWhenReady(minVisible, () -> ui(releaseOnce));
            handler.postDelayed(releaseOnce, 1200L);
        }
        if (!remember) return;
        final Context app = getApplicationContext();
        if (!PerformanceProfile.lowProfile(app) && android.os.SystemClock.elapsedRealtime() >= DeviceTweaks.BOOT_GUARD_MS) {
            for (int i = 0; i < Math.min(4, movies.size()); i++) {
                MovieCatalog.prefetchTrailer(app, movies.get(i));
            }
        }
        long nowMs = System.currentTimeMillis();
        long nowElapsed = android.os.SystemClock.elapsedRealtime();
        Prefs.get(this).edit()
                .putLong("shelf_built_at", nowMs)
                .putLong("shelf_built_elapsed", nowElapsed)
                .putLong("shelf_boot_min", (nowMs - nowElapsed) / 60_000L)
                .apply();
        handler.removeCallbacks(staleRetry);
        handler.removeCallbacks(bootNetCheckRunnable);
        needFresh = false;
        freshPending = false;
        freshOnResume = false;
        currentShelfIsFresh = true;
        JSONArray arr = new JSONArray();
        for (Movie m : movies) {
            if (m != null) arr.put(m.toJson());
        }
        Prefs.get(this).edit().putString(SHELF_CACHE, arr.toString()).putString(SHELF_TITLE, cleanTitle).apply();
        if (!searchResults && movies != null && !movies.isEmpty()) {
            com.cinetv.launcher.service.ShowcaseHistory.record(app, movies);
        }

        // Fresh showcase shelf has landed: coordinate greeting vs shelf-switch so startup TTS never speaks
        // a stale shelf and is never cut off mid-sentence by a background refresh.
        boolean screensaverShowing = home == null || (home.screensaver != null && home.screensaver.getVisibility() == View.VISIBLE);
        com.cinetv.launcher.service.StartupShelfCoordinator.SpeechAction speechAction =
                com.cinetv.launcher.service.StartupShelfCoordinator.decidePostShelfSpeech(
                        true,
                        searchResults,
                        duplicateContent,
                        inFront,
                        isFinishing(),
                        partyStage != null,
                        screensaverShowing,
                        com.cinetv.launcher.ai.EmaLightningTts.isSpeechSuppressedByScreenState(this),
                        wasGreetedRecently(),
                        greetedForFreshShelf,
                        com.cinetv.launcher.ai.EmaLightningTts.isSpeaking(),
                        nowElapsed,
                        lastGreetingStartedElapsedMs,
                        wasPendingStartupFresh);
        if (speechAction == com.cinetv.launcher.service.StartupShelfCoordinator.SpeechAction.SPEAK_GREETING) {
            handler.removeCallbacks(greetingRetryRunnable);
            handler.postDelayed(this::performStartupGreeting, 550L);
        } else if (speechAction == com.cinetv.launcher.service.StartupShelfCoordinator.SpeechAction.SPEAK_SHELF_SWITCH) {
            boolean tr = "tr".equals(Locale.getDefault().getLanguage());
            String announcement = com.cinetv.launcher.ai.VoiceCompanion.shelfAnnouncement(cleanTitle, tr);
            if (!announcement.isEmpty()
                    && com.cinetv.launcher.ai.VoiceCompanion.canSpeak("shelf_switch", nowElapsed, 3_500L)) {
                com.cinetv.launcher.ai.EmaLightningTts.speakMoment(this,
                        com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.SHELF_SWITCH, announcement);
            }
        }
    }



    /** A new shelf at every power-on and whenever Home is reopened after this long. */
    private static final long SHELF_EVERY_MS = 45 * 60 * 1000L;
    /** Process-wide, so a power-on (new process) always refreshes and a quick return does not. */
    private static long lastShelfAt = -SHELF_EVERY_MS;

    /**
     * The moment's shelf: with an AI key, one picked for this hour, weekday, city and weather
     * ("Pazar gecesi için suç filmleri"); without one, or if the AI fails, a different category.
     * Detects power-on/reboot or 3h age without false-positive rebuilds when NTP syncs the clock
     * or when Android recreates MainActivity after returning from YouTube / Nuvio.
     */
    private boolean shelfIsStale() {
        long now = System.currentTimeMillis();
        long nowElapsed = android.os.SystemClock.elapsedRealtime();
        android.content.SharedPreferences p = Prefs.get(this);
        long builtAt = p.getLong("shelf_built_at", 0);
        if (builtAt <= 0) return true;
        long builtElapsed = p.getLong("shelf_built_elapsed", -1L);
        // Reliable same-boot detection using monotonic elapsedRealtime (immune to post-boot NTP clock shifts):
        if (builtElapsed > 0) {
            if (nowElapsed < builtElapsed) {
                // TV rebooted since the shelf was built
                return true;
            }
            if (nowElapsed - builtElapsed <= AI_SHELF_EVERY_MS) {
                // Built during this boot session within the last 3 hours: keep the active shelf intact!
                return false;
            }
            return true;
        }
        long boot = (now - nowElapsed) / 60_000L;
        if (Math.abs(p.getLong("shelf_boot_min", -1) - boot) > 2) return true;
        if (now - builtAt > AI_SHELF_EVERY_MS) return true;
        Calendar calNow = Calendar.getInstance();
        Calendar calBuilt = Calendar.getInstance();
        calBuilt.setTimeInMillis(builtAt);
        if (calNow.get(Calendar.YEAR) != calBuilt.get(Calendar.YEAR)
                || calNow.get(Calendar.DAY_OF_YEAR) != calBuilt.get(Calendar.DAY_OF_YEAR)) {
            return true;
        }
        String savedTitle = p.getString(SHELF_TITLE, "");
        if (savedTitle != null && !savedTitle.isEmpty() && !MovieAssistant.fitsMoment(this, savedTitle)) {
            return true;
        }
        return false;
    }

    private void refreshShelf() {
        // ("built" is recorded only when a new shelf really lands, in setShelf: right after a power-on the network is
        // often not up yet, and a failed attempt used to count as done, leaving last night's shelf for hours)
        if (!inFront) {
            freshOnResume = true;
            return;
        }
        if (isShelfFetchActive()) return;
        lastShelfAt = android.os.SystemClock.elapsedRealtime();
        // With the AI key's daily quota spent, the category shelf comes at once instead of after four refusals.
        if (LlmClient.isConfigured(this) && !LlmClient.quotaOut()) curate(null);
        else categoryShelf();
    }

    private void categoryShelf() {
        if (isCategoryLoading) return;
        isCategoryLoading = true;
        final long reqGen = ++shelfLoadGen;
        activeCategoryGen = reqGen;
        final Context app = getApplicationContext();
        String current = Prefs.get(this).getString(SHELF_TITLE, "");
        Calendar cal = Calendar.getInstance();
        int slot = (cal.get(Calendar.DAY_OF_YEAR) * 24 + cal.get(Calendar.HOUR_OF_DAY)) + shelfSpin;
        String currentUp = current.toUpperCase(Locale.getDefault());
        MovieCatalog.Category pick = null;
        for (int i = 0; i < MovieCatalog.CATEGORIES.length; i++) {
            MovieCatalog.Category c = MovieCatalog.CATEGORIES[(slot + i) % MovieCatalog.CATEGORIES.length];
            // the saved title is the long "Pazar Gece · ... KATEGORİ" form: compare by its ending
            if (!currentUp.endsWith(getString(c.nameRes).toUpperCase(Locale.getDefault()))) {
                pick = c;
                break;
            }
        }
        final MovieCatalog.Category cat = pick != null ? pick : MovieCatalog.CATEGORIES[0];
        final String richTitle = MovieAssistant.buildMomentShelfTitle(this, getString(cat.nameRes));

        background(() -> {
            try {
                List<Movie> raw = fillShelf(app, MovieCatalog.category(app, cat, PerformanceProfile.shelfSize(app), shelfSpin), PerformanceProfile.shelfSize(app));
                final List<Movie> list = (raw != null && !raw.isEmpty()) ? MovieAssistant.arrangeForCurvedStage(raw) : raw;
                ui(() -> {
                    if (activeCategoryGen == reqGen) isCategoryLoading = false;
                    if (reqGen != shelfLoadGen) return;
                    if (!list.isEmpty()) setShelf(richTitle, list, true);
                });
            } catch (Throwable t) {
                ui(() -> {
                    if (activeCategoryGen == reqGen) isCategoryLoading = false;
                });
            }
        });
    }

    // ---- opening a film ---------------------------------------------------------------------------

    public boolean handlePartyAppLaunch(String pkg) {
        if (pkg == null) return false;
        if (AppCatalog.PKG_PARTY_FOLDER.equals(pkg)) {
            showPartyGamesFolderModal();
            return true;
        }
        if (AppCatalog.PKG_SNAKE.equals(pkg)) {
            showLiveSnakePhileScene();
            return true;
        }
        if (AppCatalog.PKG_QUIZ.equals(pkg)) {
            showParty(com.cinetv.launcher.party.CinePartyManager.Mode.QUIZ);
            return true;
        }
        if (AppCatalog.PKG_ROULETTE.equals(pkg)) {
            showParty(com.cinetv.launcher.party.CinePartyManager.Mode.ROULETTE);
            return true;
        }
        if (AppCatalog.PKG_SESSIZ.equals(pkg)) {
            showParty(com.cinetv.launcher.party.CinePartyManager.Mode.SESSIZ);
            return true;
        }
        return false;
    }

    /** Leaving a game lands on the games menu, so the next game is one press away. */
    private void backToGames() {
        // after the Back key's release, which would otherwise close the menu it opens
        handler.postDelayed(() -> {
            if (isFinishing() || home == null || home.modal == null || home.modal.isShowing()) return;
            if (partyStage != null || liveSnakePhileView != null) return;
            showPartyGamesFolderModal();
        }, 350);
    }

    public void showPartyGamesFolderModal() {
        if (home == null || home.modal == null) return;
        home.hideButtonHint();
        home.modal.push(() -> Panels.buildPartyGamesFolderModal(this, home.modal, new Panels.PartyLauncher() {
            @Override
            public void launchSnake() {
                home.modal.closeImmediate(false);
                showLiveSnakePhileScene();
            }

            @Override
            public void launchQuiz() {
                home.modal.closeImmediate(false);
                showParty(com.cinetv.launcher.party.CinePartyManager.Mode.QUIZ);
            }

            @Override
            public void launchRoulette() {
                home.modal.closeImmediate(false);
                showParty(com.cinetv.launcher.party.CinePartyManager.Mode.ROULETTE);
            }

            @Override
            public void launchSessiz() {
                home.modal.closeImmediate(false);
                showParty(com.cinetv.launcher.party.CinePartyManager.Mode.SESSIZ);
            }
        }));
    }

    public void showPartyHowToPlay(String pkg) {
        if (home == null || home.modal == null) return;
        if (AppCatalog.PKG_SNAKE.equals(pkg)) {
            home.modal.push(() -> Panels.buildSnakePhileHowToPlayModal(this, home.modal));
        } else if (AppCatalog.PKG_QUIZ.equals(pkg)) {
            home.modal.push(() -> Panels.buildCineQuizHowToPlayModal(this, home.modal));
        } else if (AppCatalog.PKG_ROULETTE.equals(pkg)) {
            home.modal.push(() -> Panels.buildCineRouletteHowToPlayModal(this, home.modal));
        } else if (AppCatalog.PKG_SESSIZ.equals(pkg)) {
            home.modal.push(() -> Panels.buildCineSessizHowToPlayModal(this, home.modal));
        } else {
            showPartyGamesFolderModal();
        }
    }

    private static android.os.Handler frameHandler;

    private static synchronized android.os.Handler frameMetricsHandler() {
        if (frameHandler == null) {
            android.os.HandlerThread t = new android.os.HandlerThread("cinetv-frames", android.os.Process.THREAD_PRIORITY_BACKGROUND);
            t.start();
            frameHandler = new android.os.Handler(t.getLooper());
        }
        return frameHandler;
    }

    // ---- CineParty -------------------------------------------------------------------------------

    private com.cinetv.launcher.party.PartyStageView partyStage;

    /** The room asks for a film (quiz champion, roulette bullet): close the stage and play it. */
    private final com.cinetv.launcher.party.CinePartyManager.Listener partyLauncher = new com.cinetv.launcher.party.CinePartyManager.Listener() {
        @Override
        public void onMovieLaunchRequested(String movieTitle) {
            handler.post(() -> {
                if (home != null && home.modal != null && home.modal.isShowing()) home.modal.closeImmediate();
                hidePartyStage();
                hideLiveSnakePhileScene();
                launchFilmByTitle(movieTitle);
            });
        }
    };

    /** Opens a CineParty game full screen on the TV; the phones join it from the party tab. */
    public void showParty(com.cinetv.launcher.party.CinePartyManager.Mode mode) {
        if (home == null) return;
        home.hideButtonHint();
        if (home.shelf != null) home.shelf.clearHover();
        if (home.modal != null && home.modal.isShowing()) home.modal.closeImmediate(false);
        hideLiveSnakePhileScene();
        com.cinetv.launcher.party.CinePartyManager party = com.cinetv.launcher.party.CinePartyManager.get(this);
        if (party.mode() != mode) party.open(mode);
        if (partyStage == null) {
            partyStage = new com.cinetv.launcher.party.PartyStageView(this);
            partyStage.setTranslationZ(700f);
            partyStage.setHost(new com.cinetv.launcher.party.PartyStageView.Host() {
                @Override
                public void exit() {
                    hidePartyStage();
                    backToGames();
                }

                @Override
                public void play(String title) {
                    hidePartyStage();
                    launchFilmByTitle(title);
                }
            });
            // Under the modal layer (800f), above all Home HUD elements (<= 260f).
            home.root.addView(partyStage, home.root.indexOfChild(home.modal),
                    new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (home.scroll != null) home.scroll.setVisibility(View.INVISIBLE);
            home.environment.pause();
        }
        partyStage.requestFocus();
    }

    public void hidePartyStage() {
        if (partyStage == null) return;
        home.root.removeView(partyStage);
        partyStage = null;
        if (home.scroll != null) home.scroll.setVisibility(View.VISIBLE);
        home. hideButtonHint();
        home.environment.resume();
        if (home.shelf != null) home.shelf.requestFocus();
    }

    public void launchFilm(final Movie m) {
        launchFilm(m, false);
    }

    private void launchFilm(final Movie m, final boolean preferResume) {
        com.cinetv.launcher.service.WatchHistory.noteLaunch(this, m);
        com.cinetv.launcher.service.ShowcaseTasteProfile.recordWatch(this, m);
        doLaunchFilm(m, preferResume);
    }

    private Movie preloadFor;
    private final Runnable preloadTrailer = new Runnable() {
        @Override
        public void run() {
            if (home == null || preloadFor == null || home.opening.isPlaying() || preloadFor != home.shelf.focusedMovie()) return;
            if (!PerformanceProfile.canPreloadTrailer(MainActivity.this)) return;
            // only a case the viewer has stopped on: while the arrows are moving, nothing is fetched
            long since = android.os.SystemClock.uptimeMillis() - lastKeyAt;
            if (since < 900 || !PerformanceProfile.calm()) {
                handler.postDelayed(this, Math.max(300, 900 - since));
                return;
            }
            home.trailer.prepare(preloadFor);
        }
    };

    public void doLaunchFilm(final Movie m) {
        doLaunchFilm(m, false);
    }

    private void doLaunchFilm(final Movie m, final boolean preferResume) {
        if (m == null) return;
        // Ensure a valid "tt..." IMDb id before opening Nuvio so stream addons never fail with "Oynatma Kullanılamıyor".
        if ((m.imdbId == null || !m.imdbId.startsWith("tt")) && !m.imdbLookupTried) {
            m.imdbLookupTried = true;
            final Context app = getApplicationContext();
            background(() -> {
                MovieCatalog.ensureImdb(app, m);
                if ((m.imdbId == null || !m.imdbId.startsWith("tt")) && m.title != null && !m.title.isEmpty()) {
                    Movie resolved = MovieCatalog.resolve(app, m.title, m.originalTitle, m.year, m.type);
                    if (resolved != null && resolved.imdbId != null && resolved.imdbId.startsWith("tt")) {
                        m.imdbId = resolved.imdbId;
                    }
                }
                ui(() -> doLaunchFilm(m, preferResume));
            });
            return;
        }
        boolean ok = AppLauncher.openInNuvio(this, m.title, m.originalTitle, m.year, m.imdbId, m.tmdbId, m.type, m.posterUrl, preferResume);
        if (!ok) {
            showNuvioNotFoundDialog(m);
        } else {
            com.cinetv.launcher.device.SystemAudio.launch(this);
            com.cinetv.launcher.service.NowPlaying.set(this, m);
        }
    }

    public void showUpdateAvailableModal(final com.cinetv.launcher.service.AppUpdater.ReleaseInfo info) {
        if (home == null || home.modal == null || info == null) return;
        home.modal.push(() -> Panels.buildUpdateModal(this, home.modal, info));
    }

    /**
     * A game picked a film by name: find exactly that film and start it in Nuvio. Never through the
     * search or the opening case (which could land on a trailer or another title).
     */
    public void launchFilmByTitle(String title) {
        if (title == null || title.trim().isEmpty()) return;
        final String clean = title.trim();
        final Context app = getApplicationContext();
        background(() -> {
            Movie match = null;
            try {
                List<Movie> found = MovieCatalog.titled(app, clean, "movie", 1);
                if (found.isEmpty()) found = MovieCatalog.search(app, clean, 1);
                if (!found.isEmpty()) match = found.get(0);
                if (match != null) MovieCatalog.ensureImdb(app, match);
            } catch (Throwable ignored) {
            }
            final Movie m = match;
            ui(() -> {
                if (home != null && home.modal != null && home.modal.isShowing()) home.modal.closeImmediate();
                hideLiveSnakePhileScene();
                if (m != null) {
                    launchFilm(m);
                } else {
                    // Not found anywhere: Nuvio's own search for the name.
                    Movie byName = new Movie();
                    byName.title = clean;
                    launchFilm(byName);
                }
            });
        });
    }

    public void showNuvioNotFoundDialog(final Movie m) {
        if (home == null || home.modal == null) return;
        final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        home.modal.push(() -> {
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(UiKit.px(36), UiKit.px(28), UiKit.px(36), UiKit.px(28));
            root.setBackground(Glass.panel(root, 24));
            root.setFocusable(true);

            TextView title = UiKit.bold(this, 26, UiKit.INK);
            title.setText(tr ? "Nuvio veya Uyumlu Oynatıcı Bulunamadı" : "Nuvio Player Not Found");
            root.addView(title);

            TextView desc = UiKit.label(this, 16, UiKit.INK_DIM);
            desc.setPadding(0, UiKit.px(12), 0, UiKit.px(24));
            desc.setLineSpacing(UiKit.pxf(6), 1.15f);
            desc.setMaxWidth(UiKit.px(740));
            desc.setText(tr
                    ? "CineTV'nin filmleri ve dizileri 4K/1080p kalitesinde açabilmesi için televizyonunuzda Nuvio veya Stremio oynatıcısının kurulu olması gerekir.\n\n"
                    + "Aşağıdaki seçeneklerden biriyle Nuvio'yu hemen kurabilir veya cihazınızdaki başka bir oynatıcıyı deneyebilirsiniz."
                    : "To play movies and series in 4K/1080p, CineTV requires Nuvio or Stremio installed on your TV.\n\n"
                    + "You can install Nuvio now or attempt opening with another installed media player.");
            root.addView(desc);

            LinearLayout btns = new LinearLayout(this);
            btns.setOrientation(LinearLayout.HORIZONTAL);

            TextView installBtn = Controls.button(this, tr ? "Nuvio Kurulum Rehberi (QR Kod)" : "Install Nuvio (QR Guide)", v -> {
                home.modal.replace(() -> Panels.buildNuvioInstallGuideModal(this, home.modal));
            });
            btns.addView(installBtn);

            View sp1 = new View(this);
            btns.addView(sp1, new LinearLayout.LayoutParams(UiKit.px(16), 1));

            TextView genericBtn = Controls.button(this, tr ? "Harici Oynatıcı ile Dene" : "Try External Player", v -> {
                home.modal.back();
                try {
                    Intent generic = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.imdb.com/title/" + m.imdbId));
                    generic.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(generic);
                } catch (Throwable ignored) {
                    Toast.makeText(this, tr ? "Uygun harici oynatıcı bulunamadı." : "No external player found.", Toast.LENGTH_SHORT).show();
                }
            });
            btns.addView(genericBtn);

            View sp2 = new View(this);
            btns.addView(sp2, new LinearLayout.LayoutParams(UiKit.px(16), 1));

            TextView closeBtn = Controls.button(this, tr ? "Kapat" : "Close", v -> home.modal.back());
            btns.addView(closeBtn);

            root.addView(btns);
            root.post(installBtn::requestFocus);
            return root;
        });
    }

    /** Plays the DVD opening (when enabled and the TV can afford it), then opens the title in Nuvio. */
    public void openTitle(final Movie m, DvdCaseView from) {
        if (m == null || home == null) return;
        if (home.opening != null && home.opening.isShown()) return;
        if (android.os.SystemClock.elapsedRealtime() < shelfOkGuardUntilMs) return;
        handler.removeCallbacks(proactiveDwellRunnable);
        com.cinetv.launcher.ai.EmaLightningTts.stop();
        com.cinetv.launcher.service.ShowcaseTasteProfile.recordInspect(this, m);
        final Context appCtx = getApplicationContext();
        final Runnable launch = () -> {
            if (com.cinetv.launcher.service.Creator.isSessiz(m)) {
                AppLauncher.openYouTubeVideo(this, com.cinetv.launcher.service.Creator.SESSIZ_YOUTUBE_URL);
                return;
            }
            if (m.imdbId.isEmpty() && m.nuvioId != null && !m.nuvioId.isEmpty()) {
                m.imdbId = m.nuvioId;
            }
            if (!m.imdbId.isEmpty()) {
                launchFilm(m);
                return;
            }
            // Search results carry only TMDB ids: look the IMDb id up now.
            background(() -> {
                MovieCatalog.ensureImdb(appCtx, m);
                if (m.imdbId.isEmpty() && m.title != null && !m.title.isEmpty()) {
                    Movie resolved = MovieCatalog.resolve(appCtx, m.title, m.originalTitle, m.year, m.type);
                    if (resolved != null && !resolved.imdbId.isEmpty()) m.imdbId = resolved.imdbId;
                }
                ui(() -> launchFilm(m));
            });
        };
        // trailer moments play inside the opened case, so they open it even with the animation off
        boolean animate = Prefs.dvdAnimation(this) || Prefs.trailerMoments(this);
        if (!animate) {
            launch.run();
            return;
        }
        final DvdOpeningView.Callback cb = new DvdOpeningView.Callback() {
            @Override
            public void onLaunch() {
                launch.run();
            }

            @Override
            public void onCancelled() {
                home.shelf.requestFocus();
            }

            @Override
            public boolean onNeighbor(int delta) {
                if (from == null || home.shelf == null || home.shelf.focusedCase() != from) return false;
                home.shelf.requestFocus();
                home.shelf.step(delta);
                // the shelf glides a moment, then the neighbour's case opens from where it now stands
                handler.postDelayed(() -> {
                    Movie next = home.shelf.focusedMovie();
                    DvdCaseView v = home.shelf.focusedCase();
                    if (next != null && v != null && !home.opening.isShown()) openTitle(next, v);
                }, 320);
                return true;
            }
        };
        if (from != null && from.dvdCase() != null
                && PosterShelf.movieKey(m).equals(from.boundMovieKey())) {
            home.hideButtonHint();
            int[] loc = new int[2];
            from.getLocationOnScreen(loc);
            float cx = loc[0] + from.getWidth() / 2f, cy = loc[1] + from.getHeight() / 2f;
            float w = from.caseWidth() * 1.52f, h = from.caseHeight() * 1.52f;
            com.cinetv.launcher.device.AmbilightSync.updateColor(this, from.dvdCase().accent);
            home.opening.setSourceView(from);
            home.opening.play(from.dvdCase(), m, new RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), 0, cb);
            writeInnerNote(m, from.dvdCase());
            if (com.cinetv.launcher.ai.VoiceCompanion.canSpeak("dvd_open", android.os.SystemClock.elapsedRealtime(), 15_000L)) {
                boolean tr = "tr".equals(Locale.getDefault().getLanguage());
                double score = m.imdbScore > 0 ? m.imdbScore : m.rating;
                String line = com.cinetv.launcher.ai.VoiceCompanion.dvdOpened(m.spokenTitle(), m.year > 0 ? String.valueOf(m.year) : "", score, tr);
                com.cinetv.launcher.ai.EmaLightningTts.speakMoment(this,
                        com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.DVD_OPEN, line);
            }
            return;
        }
        // Opened from the phone or search: bake a case from the poster first.
        final Context app = getApplicationContext();
        background(() -> {
            int cw = UiKit.px(236), ch = Math.round(cw / DvdCase.ASPECT);
            Bitmap poster = PosterCache.load(app, m.posterUrl, cw, ch);
            if (poster == null) {
                ui(launch);
                return;
            }
            DvdCase dvd = DvdCase.bake(app, poster, m.coverTitle(), m.year, AppArtwork.sampleDistinctPosterColor(poster, 0, 0), cw, ch, 0);
            ui(() -> {
                home.hideButtonHint();
                float cx = home.root.getWidth() / 2f, cy = home.root.getHeight() / 2f;
                home.opening.setSourceView(null);
                home.opening.play(dvd, m, new RectF(cx - cw / 2f, cy + ch * 0.4f, cx + cw / 2f, cy + ch * 1.4f), 3200, cb);
                writeInnerNote(m, dvd);
                if (com.cinetv.launcher.ai.VoiceCompanion.canSpeak("dvd_open", android.os.SystemClock.elapsedRealtime(), 15_000L)) {
                    boolean tr = "tr".equals(Locale.getDefault().getLanguage());
                    double score = m.imdbScore > 0 ? m.imdbScore : m.rating;
                    String line = com.cinetv.launcher.ai.VoiceCompanion.dvdOpened(m.spokenTitle(), m.year > 0 ? String.valueOf(m.year) : "", score, tr);
                    com.cinetv.launcher.ai.EmaLightningTts.speakMoment(MainActivity.this,
                            com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.DVD_OPEN, line);
                }
            });
        });
    }

    private Runnable trailerPrefetchRunnable;

    private void prefetchMovie(final Movie m) {
        if (m == null) return;
        final Context app = getApplicationContext();
        final int w = home.opening.innerWidth(), h = home.opening.innerHeight();
        MovieCatalog.prefetchTrailer(app, m);
        if (home != null && home.trailer != null && Prefs.trailerMoments(app)) {
            if (trailerPrefetchRunnable != null) handler.removeCallbacks(trailerPrefetchRunnable);
            trailerPrefetchRunnable = () -> {
                if (home != null && home.trailer != null) {
                    home.trailer.prepare(m);
                }
            };
            handler.postDelayed(trailerPrefetchRunnable, 320L);
        }
        background(() -> {
            try {
                if (!inFront) return;
                if (m.cast == null || m.cast.isEmpty()) {
                    MovieCatalog.details(app, m);
                }
                if (!inFront) return;
                // Portraits too, even when the details came earlier and a photo didn't make it in time.
                MovieCatalog.ensureCastPhotos(app, m, 4000);
                if (!inFront) return;
                if (m.backdropUrl != null && !m.backdropUrl.isEmpty()) {
                    PosterCache.load(app, m.backdropUrl, w * 2, h);
                }
                if (!inFront) return;
                // Also prefetch adjacent shelf neighbors so booklet & photos open instantaneously
                int idx = home.shelf.focusedIndex();
                List<Movie> list = home.shelf.movies();
                if (list != null && !list.isEmpty()) {
                    if (idx + 1 < list.size() && inFront) {
                        Movie next = list.get(idx + 1);
                        if (next != null && (next.cast == null || next.cast.isEmpty())) {
                            MovieCatalog.details(app, next);
                        }
                        if (inFront) MovieCatalog.ensureCastPhotos(app, next, 3000);
                    }
                    if (idx - 1 >= 0 && inFront) {
                        Movie prev = list.get(idx - 1);
                        if (prev != null && (prev.cast == null || prev.cast.isEmpty())) {
                            MovieCatalog.details(app, prev);
                        }
                        if (inFront) MovieCatalog.ensureCastPhotos(app, prev, 3000);
                    }
                }
            } catch (Throwable ignored) {
            }
        });
    }

    /** Fetches the synopsis and a still, then writes the note inside the open case. */
    private void writeInnerNote(final Movie m, final DvdCase dvd) {
        final Context app = getApplicationContext();
        final int w = home.opening.innerWidth(), h = home.opening.innerHeight();
        background(() -> {
            try {
                if (!inFront || !home.opening.isShowing(m)) return;
                boolean needsDetails = (m.cast == null || m.cast.isEmpty() || m.overview == null || m.overview.isEmpty());
                if (needsDetails) {
                    MovieCatalog.details(app, m);
                }
                if (!inFront || !home.opening.isShowing(m)) return;
                MovieCatalog.ensureHook(app, m);
                Bitmap still = null;
                if (m.backdropUrl != null && !m.backdropUrl.isEmpty()) {
                    still = PosterCache.getFast(m.backdropUrl);
                    if (still == null && inFront && home.opening.isShowing(m)) still = PosterCache.load(app, m.backdropUrl, w * 2, h);
                }
                if (!inFront || !home.opening.isShowing(m)) return;
                boolean allPhotos = MovieCatalog.ensureCastPhotos(app, m, 2500);
                if (!inFront || !home.opening.isShowing(m)) return;
                final Bitmap inner = DvdOpeningView.bakeInner(app, w, h, dvd.cover, still, m, dvd.accent);
                ui(() -> {
                    if (inFront && home.opening.isShowing(m)) home.opening.setInner(inner);
                });
                // A slow portrait still lands in the booklet: write the note again once it's here.
                if (!allPhotos && inFront && home.opening.isShowing(m) && MovieCatalog.ensureCastPhotos(app, m, 5_000)) {
                    if (!inFront || !home.opening.isShowing(m)) return;
                    final Bitmap again = DvdOpeningView.bakeInner(app, w, h, dvd.cover, still, m, dvd.accent);
                    ui(() -> {
                        if (inFront && home.opening.isShowing(m)) home.opening.setInner(again);
                    });
                }
            } catch (Throwable t) {
                android.util.Log.w("CineTv", "writeInnerNote failed: " + t.getMessage());
            }
        });
    }

    // ---- apps -------------------------------------------------------------------------------------

    private void loadApps(boolean force) {
        final Context app = getApplicationContext();
        background(() -> {
            Set<String> now = AppCatalog.launchablePackages(app);
            if (!force && now.equals(knownPackages)) return;
            AppCatalog.Snapshot snap = AppCatalog.load(app);
            ui(() -> {
                knownPackages = now;
                ThemeManager.Theme activeTheme = ThemeManager.current(MainActivity.this);
                ThemeManager.HomeLayout layout = ThemeManager.layoutForTheme(MainActivity.this, activeTheme.id);
                home.apps.setColumns(layout.columns);
                home.apps.setApps(snap.dock, snap.grid);
            });
        });
    }

    @Override
    public void onTileFocused(View tile, int color) {
        home.environment.focusOn(tile, color);
    }

    @Override
    public void onLaunch(AppTileItem item) {
        if (item != null && handlePartyAppLaunch(item.packageName)) return;
        MemoryOptimizer.kill(this, "com.android.vending");
        if (!AppLauncher.launch(this, item.packageName)) toast(R.string.app_not_found);
    }

    @Override
    public void onEdgeUp() {
        home.shelf.requestFocus();
    }

    @Override
    public void onShowAllApps() {
        onAllApps();
    }

    /** Long-press: Move / Hide / Uninstall / Info as a glass bar attached to the tile itself. */
    @Override
    public void showActions(final AppTileItem item, final boolean inDock, final int index, View tile) {
        if (item != null && item.packageName != null && item.packageName.startsWith("com.cinetv.party.")) {
            final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
            ModalHost.Builder bar = () -> {
                android.widget.LinearLayout row = new android.widget.LinearLayout(this);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                if (tile == null) {
                    android.widget.TextView name = UiKit.bold(this, 26, UiKit.INK);
                    name.setText(AppArtwork.getCleanLabel(item.packageName, item.label));
                    name.setPadding(UiKit.px(8), 0, UiKit.px(20), 0);
                    row.addView(name);
                }
                row.addView(spaced(Controls.button(this, tr ? "▶ Oyunu Başlat" : "▶ Launch Game", v -> {
                    home.modal.close();
                    handlePartyAppLaunch(item.packageName);
                })));
                if (index >= 0) {
                    row.addView(spaced(Controls.button(this, getString(R.string.move), v -> {
                        home.modal.close();
                        home.moveHint.setVisibility(View.VISIBLE);
                        home.apps.startMove(item, inDock, index);
                    })));
                }
                row.addView(spaced(Controls.button(this, tr ? "ℹ Nasıl Oynanır?" : "ℹ Rules", v -> {
                    home.modal.close();
                    showPartyHowToPlay(item.packageName);
                })));
                row.addView(spaced(Controls.button(this, getString(R.string.hide), v -> {
                    home.modal.close();
                    AppCatalog.hide(this, item.packageName);
                    loadApps(true);
                })));
                return row;
            };
            if (tile != null) home.modal.pushAnchored(bar, tile);
            else home.modal.push(bar);
            return;
        }
        ModalHost.Builder bar = () -> {
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            if (tile == null) {
                android.widget.TextView name = UiKit.bold(this, 26, UiKit.INK);
                name.setText(AppArtwork.getCleanLabel(item.packageName, item.label));
                name.setPadding(UiKit.px(8), 0, UiKit.px(20), 0);
                row.addView(name);
            }
            if (index >= 0) {
                row.addView(spaced(Controls.button(this, getString(R.string.move), v -> {
                    home.modal.close();
                    home.moveHint.setVisibility(View.VISIBLE);
                    home.apps.startMove(item, inDock, index);
                })));
            } else {
                final boolean tr = "tr".equals(Locale.getDefault().getLanguage());
                row.addView(spaced(Controls.button(this, tr ? "Ana Ekrana Ekle" : "Add to Home", v -> {
                    home.modal.close();
                    AppCatalog.addToHome(this, item.packageName);
                    loadApps(true);
                    UiKit.toast(MainActivity.this, tr ? "Ana ekrana eklendi" : "Added to home screen");
                })));
            }
            row.addView(spaced(Controls.button(this, getString(R.string.hide), v -> {
                home.modal.close();
                AppCatalog.hide(this, item.packageName);
                loadApps(true);
            })));
            row.addView(spaced(Controls.button(this, getString(R.string.uninstall), v -> {
                home.modal.close();
                AppLauncher.uninstall(this, item.packageName);
            })));
            row.addView(spaced(Controls.button(this, getString(R.string.app_info), v -> {
                home.modal.close();
                AppLauncher.openAppInfo(this, item.packageName);
            })));
            return row;
        };
        if (tile != null) home.modal.pushAnchored(bar, tile);
        else home.modal.push(bar);
    }

    private View spaced(View v) {
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(UiKit.px(8), 0, UiKit.px(8), 0);
        v.setLayoutParams(lp);
        return v;
    }

    /** "Add" sits after the last app: it offers every installed app that is not on Home yet. */
    @Override
    public void onAddToDock() {
        final Context app = getApplicationContext();
        final Set<String> onHome = new java.util.HashSet<>();
        for (AppTileItem i : home.apps.dockItems()) onHome.add(i.packageName);
        for (AppTileItem i : home.apps.gridItems()) onHome.add(i.packageName);
        background(() -> {
            List<AppCatalog.Entry> apps = AppCatalog.addable(app, onHome);
            ui(() -> AllApps.show(this, home.modal, getString(R.string.add_to_home), apps, getString(R.string.add_nothing),
                    new AllApps.Listener() {
                        @Override
                        public void open(String pkg) {
                            AppCatalog.addToHome(app, pkg);
                            loadApps(true);
                        }

                        @Override
                        public void actions(String pkg, String label) {
                        }
                    }));
        });
    }

    @Override
    public void onOrderChanged() {
        home.moveHint.setVisibility(View.GONE);
        toast(R.string.order_saved);
    }

    // ---- settings actions -------------------------------------------------------------------------

    @Override
    public void applyTheme(String id) {
        applyTheme(id, true);
    }

    private void applyTheme(String id, boolean persist) {
        if (persist) {
            ThemeManager.setTheme(this, id);
            DvdCase.trimCaches();
            AppArtwork.clearCache();
        }
        ThemeManager.Theme t = ThemeManager.byId(id);
        home.environment.apply(t, ThemeManager.isLight(this));
        home.shelf.setTheme(t.id, ThemeManager.usesCustomWallpaper(this) ? null : t.furniture);
        if (persist) home.shelf.rebakeForTheme();
        home.applyTheme(t);
        com.cinetv.launcher.ui.GlassBevelView.refreshAllBorders();
        // every glass panel and button takes the new room's material at once
        redraw(getWindow().getDecorView());
        String wp = ThemeManager.wallpaperNow(t);
        String caption = ThemeManager.caption(this, wp);
        home.caption.setText(caption == null ? "" : caption);
        if (persist) {
            loadApps(true);
            if (com.cinetv.launcher.ai.VoiceCompanion.canSpeak("theme_change", android.os.SystemClock.elapsedRealtime(), 8_000L)) {
                boolean tr = "tr".equals(Locale.getDefault().getLanguage());
                String line = com.cinetv.launcher.ai.VoiceCompanion.themeChanged(t.id, tr);
                com.cinetv.launcher.ai.EmaLightningTts.speakMoment(this,
                        com.cinetv.launcher.ai.EmaLightningTts.ProactiveMoment.THEME_CHANGE, line);
            }
        }
    }

    private static void redraw(View v) {
        v.invalidate();
        if (v.getBackground() != null) v.getBackground().invalidateSelf();
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) redraw(g.getChildAt(i));
        }
    }

    @Override
    public void applyAppearance() {
        DeviceTweaks.syncNightMode(this);
        UiKit.init(this);
        // Light and dark use different ink everywhere: rebuild the screen when it flips.
        if (ThemeManager.isLight(this) != UiKit.isLight()) {
            recreate();
            return;
        }
        home.environment.apply(ThemeManager.current(this), ThemeManager.isLight(this));
    }

    @Override
    public void setSpatial(boolean on) {
        home.applySpatial(on);
        loadApps(true);
    }

    @Override
    public void setDvdCases(boolean on) {
        home.shelf.setCaseMode(on);
    }

    /** Once the first tuning is done and its dialog closed, the tour starts (once). */
    private final Runnable tourCheck = new Runnable() {
        @Override
        public void run() {
            if (home == null || Prefs.get(MainActivity.this).getBoolean(Prefs.TOUR_DONE, false)) return;
            boolean ready = Prefs.get(MainActivity.this).getBoolean("wizard_done", false)
                    && !home.modal.isShowing() && !home.opening.isPlaying() && inFront
                    && home.screensaver.getVisibility() != View.VISIBLE && home.shelf.count() > 0;
            if (ready) startTour();
            else handler.postDelayed(this, 2500);
        }
    };

    private boolean wizardTransitionTriggered;

    public void onWizardFinished() {
        if (wizardTransitionTriggered) return;
        if (home != null && home.modal != null) home.modal.setOnClosed(null);
        if (Prefs.get(this).getBoolean(Prefs.TOUR_DONE, false)) return;
        wizardTransitionTriggered = true;
        Prefs.get(this).edit().putBoolean("wizard_done", true).putBoolean(Prefs.FIRST_SETUP_DONE, true).apply();
        handler.postDelayed(() -> {
            if (isFinishing() || home == null) return;
            boolean turkish = "tr".equals(java.util.Locale.getDefault().getLanguage());
            final String welcomeMsg = turkish
                    ? "Kusursuz sinema deneyimine adım atacağın CineTV by Alptuğ Dağ'a hoş geldin!"
                    : "Welcome to CineTV by Alptuğ Dağ, your ultimate cinema experience!";
            showCinematicWelcome(welcomeMsg, this::startTour);
        }, 350);
    }

    public void showCinematicWelcome(final String message, final Runnable onFinished) {
        if (home == null || home.root == null) {
            if (onFinished != null) onFinished.run();
            return;
        }
        final android.widget.FrameLayout container = new android.widget.FrameLayout(this);
        container.setBackgroundColor(android.graphics.Color.argb(230, 8, 9, 13));
        container.setAlpha(0f);
        container.setFocusable(true);
        container.setClickable(true);

        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER);
        box.setPadding(UiKit.px(48), UiKit.px(36), UiKit.px(48), UiKit.px(36));

        android.widget.ImageView mark = new android.widget.ImageView(this);
        mark.setImageBitmap(com.cinetv.launcher.ui.Brand.mark(this));
        int logoSize = UiKit.px(84);
        android.widget.LinearLayout.LayoutParams mlp = new android.widget.LinearLayout.LayoutParams(logoSize, logoSize);
        mlp.bottomMargin = UiKit.px(24);
        mlp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        box.addView(mark, mlp);

        android.widget.TextView tv = new android.widget.TextView(this);
        tv.setText(message);
        tv.setTextColor(android.graphics.Color.WHITE);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 28);
        tv.setGravity(android.view.Gravity.CENTER);
        tv.setLineSpacing(UiKit.pxf(6), 1.15f);
        tv.setTypeface(FontManager.getMedium(this));
        tv.setShadowLayer(UiKit.pxf(14), 0, UiKit.pxf(4), android.graphics.Color.argb(180, 0, 0, 0));
        box.addView(tv, new android.widget.LinearLayout.LayoutParams(UiKit.px(840), android.view.ViewGroup.LayoutParams.WRAP_CONTENT));

        android.widget.FrameLayout.LayoutParams flp = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER);
        container.addView(box, flp);
        home.root.addView(container, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));

        final Runnable finishAction = () -> {
            home.root.removeView(container);
            if (onFinished != null) onFinished.run();
        };

        container.animate().alpha(1f).setDuration(500).withEndAction(() -> {
            container.postDelayed(() -> {
                container.animate().alpha(0f).setDuration(600).withEndAction(finishAction).start();
            }, 2600);
        }).start();

        container.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                container.animate().cancel();
                finishAction.run();
                return true;
            }
            return false;
        });
        container.requestFocus();
    }

    private void checkNuvioUpdatePrompt() {
        if (isFinishing() || home == null || home.modal == null || home.modal.isShowing()) return;
        boolean nuvioInstalled = AppLauncher.isLaunchable(getPackageManager(), AppLauncher.NUVIO);
        if (nuvioInstalled) {
            // Existing Nuvio found: mark configured and preserve user addons without interruption
            Prefs.get(this).edit()
                    .putBoolean("nuvio_addons_configured", true)
                    .putBoolean("nuvio_addons_dismissed", true)
                    .putBoolean("nuvio_update_prompt_v1_0_0_9b", true)
                    .putBoolean("nuvio_setup_done", true)
                    .apply();
            return;
        }
    }

    private void checkSpecialDayCelebration() {
        final com.cinetv.launcher.service.SpecialDay day = com.cinetv.launcher.service.SpecialDay.today(this);
        if (day == null || isFinishing() || home == null) return;
        if (home.splash != null && home.splash.getVisibility() == View.VISIBLE && home.splash.getAlpha() > 0.05f) {
            handler.postDelayed(this::checkSpecialDayCelebration, 1200);
            return;
        }
        Calendar c = Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul"));
        int year = c.get(Calendar.YEAR);
        String prefKey = "celebration_shown_v2_" + day.id + "_" + year;
        boolean alreadyShown = Prefs.get(this).getBoolean(prefKey, false);
        if (!alreadyShown && !home.modal.isShowing() && home.screensaver.getVisibility() != View.VISIBLE) {
            Prefs.get(this).edit().putBoolean(prefKey, true).apply();
            showCinematicCelebration(day);
        }
    }

    public void showCinematicCelebration(final com.cinetv.launcher.service.SpecialDay day) {
        if (day == null) return;
        if (home == null || home.root == null) {
            if (com.cinetv.launcher.TvKeyInterceptorService.getInstance() != null) {
                com.cinetv.launcher.ui.CelebrationOverlay.show(this, day);
            }
            return;
        }
        final android.widget.FrameLayout container = new android.widget.FrameLayout(this);
        container.setBackgroundColor(Color.argb(188, 4, 5, 9));
        container.setAlpha(0f);
        container.setFocusable(true);
        container.setClickable(true);

        // Floating 3D teardrop celebratory balloons (or solemn memorial embers on 10 Kasım)
        container.addView(new com.cinetv.launcher.ui.FloatingBalloonsView(this, day.mourning),
                new android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        View card = com.cinetv.launcher.ui.CelebrationOverlay.buildCard(this, day);
        card.setScaleX(0.94f);
        card.setScaleY(0.94f);
        android.widget.FrameLayout.LayoutParams flp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        container.addView(card, flp);
        home.root.addView(container, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        final Runnable finishAction = () -> {
            try {
                home.root.removeView(container);
            } catch (Throwable ignored) {}
        };

        container.animate().alpha(1f).setDuration(420).start();
        card.animate().scaleX(1f).scaleY(1f).setDuration(460)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();

        container.postDelayed(() -> {
            if (container.getParent() != null) {
                container.animate().cancel();
                container.animate().alpha(0f).setDuration(240).withEndAction(finishAction).start();
            }
        }, 9000);

        container.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                container.animate().cancel();
                container.animate().alpha(0f).setDuration(240).withEndAction(finishAction).start();
                return true;
            }
            return false;
        });
        container.setOnClickListener(v -> {
            container.animate().cancel();
            container.animate().alpha(0f).setDuration(240).withEndAction(finishAction).start();
        });
        container.requestFocus();
    }

    @Override
    public void startTour() {
        if (home == null) return;
        if (home.modal != null && home.modal.isShowing()) {
            home.modal.closeImmediate();
        }
        hidePartyStage();
        hideLiveSnakePhileScene();
        home.root.post(() -> {
            home.shelf.requestFocus();
            home.tour.setListener((index, step) -> {
                if (index == 2) {
                    // Step 3 (0-indexed 2: "Bir DVD aç"): Automatically open focused DVD case!
                    final DvdCaseView v = home.shelf.focusedCase();
                    final Movie m = home.shelf.focusedMovie();
                    if (v != null && m != null && !home.opening.isPlaying()) {
                        openTitle(m, v);
                    }
                } else {
                    // Step 4 ("Fragman anları") and other steps: close opened DVD case
                    if (home.opening.isPlaying()) {
                        home.opening.dismiss();
                    }
                }
            });
            home.tour.start(home.tourSteps(),
                    () -> {
                        home.tour.setListener(null);
                        if (home.opening.isPlaying()) home.opening.dismiss();
                        Prefs.setFlag(this, Prefs.TOUR_DONE, true);
                    });
        });
    }

    @Override
    public void setTrailerMoments(boolean on) {
        home.setTrailerMode(on);
    }

    @Override
    public void onPerformanceChanged() {
        // in place: rebuilding the activity is what let the TV's old launcher step in on some TVs
        PosterCache.configure(this);
        AppArtwork.configure(this);
        PosterCache.trimMemory();
        DvdCase.trimCaches();
        Glow.clear();
        handler.postDelayed(() -> {
            if (isFinishing()) return;
            home.environment.apply(ThemeManager.current(this), ThemeManager.isLight(this));
            home.shelf.refreshPerformanceProfile();
            loadApps(true);
        }, 300);
    }

    @Override
    public void previewScreensaver() {
        showScreensaver();
    }

    @Override
    public void onKeysChanged() {
    }

    @Override
    public void search(String query) {
        onSearch(query);
    }

    @Override
    public void onAppsChanged() {
        loadApps(true);
    }

    @Override
    public void reboot() {
        toast(R.string.rebooting);
        handler.postDelayed(() -> DeviceTweaks.reboot(this), 800);
    }

    // ---- phone remote -----------------------------------------------------------------------------

    @Override
    public void searchOnTv(String query) {
        boolean mediaPlaying = CinePlayerActivity.active || DeviceTweaks.isMediaPlaying(this);
        TvKeyInterceptorService svc = TvKeyInterceptorService.getInstance();
        boolean inOther = (svc != null && svc.isInMediaOrThirdPartyApp()) || TvKeyInterceptorService.isLiveTvOrTunerActive(this);
        if (!TvWebRemoteServer.shouldBringHomeForRemoteSearch(inFront, mediaPlaying, inOther, false)) {
            return;
        }
        onSearch(query);
    }

    public void openSimilarForFocused() {
        if (home == null || home.shelf == null) return;
        final MovieCatalog.Movie m = home.shelf.focusedMovie();
        if (m == null) {
            UiKit.toast(this, "Önce bir film seçin");
            return;
        }
        home.showBubble(m.title + " benzeri filmler aranıyor...", false, 3000);
        new Thread(() -> {
            final Context appCtx = getApplicationContext();
            int want = PerformanceProfile.shelfSize(appCtx);
            List<MovieCatalog.Movie> rawSim = MovieCatalog.similar(MainActivity.this, m.tmdbId, m.type, m.title, Math.max(24, want + 8));
            List<MovieCatalog.Movie> rankedSim = MovieAssistant.rerankAndDiversify(
                    rawSim, want, com.cinetv.launcher.service.ShowcaseTasteProfile.snapshot(appCtx));
            final List<MovieCatalog.Movie> sim = MovieAssistant.arrangeForCurvedStage(rankedSim);
            runOnUiThread(() -> {
                if (sim != null && !sim.isEmpty()) {
                    showSimilarOnTv((m.title + " BENZERİ FİLMLER").toUpperCase(Locale.getDefault()), sim);
                } else {
                    home.showBubble("Benzer film bulunamadı", false, 3000);
                }
            });
        }, "cinetv-similar-btn").start();
    }

    @Override
    public void showSimilarOnTv(String title, List<MovieCatalog.Movie> movies) {
        boolean mediaPlaying = CinePlayerActivity.active || DeviceTweaks.isMediaPlaying(this);
        TvKeyInterceptorService svc = TvKeyInterceptorService.getInstance();
        boolean inOther = (svc != null && svc.isInMediaOrThirdPartyApp()) || TvKeyInterceptorService.isLiveTvOrTunerActive(this);
        if (!TvWebRemoteServer.shouldBringHomeForRemoteSearch(inFront, mediaPlaying, inOther, false)) {
            return;
        }
        if (movies != null && !movies.isEmpty()) {
            setShelf(title == null || title.isEmpty() ? "BENZER FİLMLER" : title, movies, true);
            home.shelf.requestFocus();
        }
    }

    @Override
    public void onWatchlistSuggested(String movieTitle, String userLabel) {
        String msg = (userLabel != null && !userLabel.isEmpty())
                ? userLabel + ", '" + movieTitle + "' filmini ortak listeye önerdi!"
                : "Ortak listeye yeni film önerildi: " + movieTitle;
        if (home != null) home.showBubble(msg, false, 5000);
        com.cinetv.launcher.ai.EmaLightningTts.speak(this, msg);
    }

    @Override
    public void voiceOnTv(String said) {
        if (!inFront) AppLauncher.start(this, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        onSpoken(said);
    }

    @Override
    public void showScreensaver() {
        if (home.screensaver.getVisibility() != View.VISIBLE) showScreensaverInternal();
    }

    private com.cinetv.launcher.party.SnakePhileView liveSnakePhileView;

    public void showLiveSnakePhileScene() {
        if (home != null) {
            home.hideButtonHint();
            if (home.shelf != null) home.shelf.clearHover();
            if (home.modal != null && home.modal.isShowing()) home.modal.closeImmediate(false);
        }
        hidePartyStage();
        hideLiveSnakePhileScene();
        com.cinetv.launcher.party.SnakePhileView snake = new com.cinetv.launcher.party.SnakePhileView(this);
        snake.setTranslationZ(700f);
        snake.setOnSnakePhileListener(new com.cinetv.launcher.party.SnakePhileView.OnSnakePhileListener() {
            @Override
            public void onMovieLaunch(String title) {
                hideLiveSnakePhileScene();
                launchFilmByTitle(title);
            }

            @Override
            public void onExit() {
                hideLiveSnakePhileScene();
                backToGames();
            }
        });
        liveSnakePhileView = snake;
        home.root.addView(snake, home.root.indexOfChild(home.modal),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (home.scroll != null) home.scroll.setVisibility(View.INVISIBLE);
        snake.setFocusable(true);
        snake.requestFocus();
        snake.resetGame();
    }

    public void hideLiveSnakePhileScene() {
        if (liveSnakePhileView == null) return;
        home.root.removeView(liveSnakePhileView);
        liveSnakePhileView = null;
        if (home != null) {
            if (home.scroll != null) home.scroll.setVisibility(View.VISIBLE);
            home.hideButtonHint();
        }
    }

    private void showScreensaverInternal() {
        // Seed frame #1 instantly from the currently focused shelf movie so the very first picture appears in 0ms
        try {
            MovieCatalog.Movie cur = home.shelf != null ? home.shelf.focusedMovie() : null;
            if (cur != null) {
                Bitmap instant = (cur.backdropUrl != null && !cur.backdropUrl.isEmpty())
                        ? PosterCache.getFast(cur.backdropUrl) : null;
                if (instant == null && cur.posterUrl != null && !cur.posterUrl.isEmpty()) {
                    instant = PosterCache.getFast(cur.posterUrl);
                }
                if (instant != null && !instant.isRecycled()) {
                    home.screensaverView.seedInstantFrame(this, cur, instant);
                }
            }
        } catch (Throwable ignored) {}
        home.screensaver.setAlpha(0f);
        home.screensaver.setVisibility(View.VISIBLE);
        home.screensaver.animate().alpha(1f).setDuration(600).start();
        home.screensaverView.start();
        home.environment.pause();
        handler.removeCallbacks(proactiveDwellRunnable);
        handler.removeCallbacks(greetingRetryRunnable);
        com.cinetv.launcher.ai.EmaLightningTts.setScreensaverActive("home", true);
        handler.postDelayed(sleepPanel, SLEEP_AFTER_SAVER_MS);
    }

    @Override
    public void showCalibrationPattern(String pattern) {
        hideScreensaver();
        home.pattern.show(pattern);
    }

    @Override
    public void onPhoneConnected() {
        if (home.modal.isShowing()) home.modal.close();
        toast(R.string.phone_connected);
    }

    @Override
    public void mirrorSearch(String text) {
        if (home.keyboard.isShowing()) return;
        home.search.setText(text);
        home.search.setSelection(text.length());
    }

    @Override
    public void onPhoneActivity() {
        resetIdle();
        hideScreensaver();
    }

    @Override
    public void onWallpaperChanged() {
        home.environment.apply(ThemeManager.current(this), ThemeManager.isLight(this));
        home.shelf.setScene(null); // the phone's picture has no curtains or shelf of its own
        if (home.modal.isShowing()) home.modal.close();
    }

    @Override
    public void triggerVoiceOverlay() {
        if (!inFront) {
            AppLauncher.start(this, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        }
        onVoice();
    }

    @Override
    public void resetBackground() {
        applyTheme(ThemeManager.current(this).id, true);
    }

    public static boolean isTvInputActive() {
        MainActivity a = instance;
        if (a == null || !inFront || a.home == null) return false;
        return a.home.isSearchOrInputFocused();
    }

    /** Trims off-screen caches without destroying active shelf views so the main screen never blanks out. */
    public void releaseShelfMemory() {
        PosterCache.trimMemory();
        Glow.clear();
    }

    public void refreshContinueCard() {
        if (home == null) return;
        home.setCinematic(Prefs.cinematicStage(this));
        home.continueCard.bind(home.isCinematic() ? com.cinetv.launcher.service.WatchHistory.latest(this) : null);
    }

    /** Settings switched the cinematic stage: Home follows at once. */
    public void applyCinematic() {
        if (home == null) return;
        home.setCinematic(Prefs.cinematicStage(this));
        home.continueCard.bind(home.isCinematic() ? com.cinetv.launcher.service.WatchHistory.latest(this) : null);
    }

    /** The pairing question can show in CineTV's own modal layer (nothing covers it: no game on top, no case opening). */
    public boolean canAskInPlace() {
        return home != null && liveSnakePhileView == null && partyStage == null
                && home.opening.getVisibility() != View.VISIBLE && !home.voice.isShowing();
    }

    @Override
    public void askPairing(String device, Runnable allow, Runnable deny) {
        hideScreensaver();
        final boolean[] answered = {false};
        home.modal.push(() -> {
            android.widget.LinearLayout box = new android.widget.LinearLayout(this);
            box.setOrientation(android.widget.LinearLayout.VERTICAL);
            android.widget.TextView title = UiKit.bold(this, 30, UiKit.INK);
            title.setText(getString(R.string.pair_ask_title, device));
            box.addView(title);
            android.widget.TextView body = UiKit.label(this, 20, UiKit.INK_DIM);
            body.setText(R.string.pair_ask_body);
            body.setPadding(0, UiKit.px(10), 0, UiKit.px(26));
            box.addView(body, new android.widget.LinearLayout.LayoutParams(UiKit.px(640), android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.addView(spaced(Controls.button(this, getString(R.string.pair_allow), v -> {
                answered[0] = true;
                allow.run();
                home.modal.close();
                toast(R.string.phone_connected);
            })));
            row.addView(spaced(Controls.button(this, getString(R.string.pair_deny), v -> {
                answered[0] = true;
                deny.run();
                home.modal.close();
            })));
            box.addView(row);
            return box;
        });
        // Unanswered requests lapse quietly.
        handler.postDelayed(() -> {
            if (!answered[0]) {
                deny.run();
                if (home.modal.isShowing()) home.modal.close();
            }
        }, 60_000L);
    }

    @Override
    public void openTitle(Movie movie) {
        if (!inFront && movie != null) {
            AppLauncher.openInNuvio(this, movie.title, movie.imdbId, movie.tmdbId, movie.type, movie.posterUrl);
            return;
        }
        hideScreensaver();
        if (home.modal.isShowing()) home.modal.close();
        openTitle(movie, null);
    }

    // ---- helpers ----------------------------------------------------------------------------------

    private void toast(int res) {
        UiKit.toast(this, res);
    }

    private void ui(Runnable r) {
        handler.post(() -> {
            if (!isDestroyed()) r.run();
        });
    }

    private static void background(Runnable r) {
        new Thread(r, "cinetv-work").start();
    }
}
