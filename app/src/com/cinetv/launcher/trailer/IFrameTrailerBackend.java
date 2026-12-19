package com.cinetv.launcher.trailer;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import com.cinetv.launcher.service.Creator;
import com.cinetv.launcher.service.MovieCatalog;
import com.cinetv.launcher.service.Prefs;

/**
 * Legacy WebView YouTube IFrame fallback backend.
 * Swapped in automatically when native ExoPlayer extraction fails or is blocked.
 */
public final class IFrameTrailerBackend implements TrailerBackend {
    private static final String TAG = "CineTvIFrameTrailer";
    /** Deep overscan dimensions (%) that crop past YouTube's top title bar, bottom progress/Watch-on-YouTube badge, and side pills. */
    public static final int CLEAN_CROP_WIDTH_PCT = 144;
    public static final int CLEAN_CROP_HEIGHT_PCT = 200;
    /** Wait long enough after playback actually advances so YouTube's fade-out title/spinner overlay has vanished completely. */
    public static final long CHROME_FADEOUT_HOLD_MS = 2600L;

    private final Context context;
    private final FrameLayout container;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView web;
    private int gen = 0;
    private boolean isPlaying = false;
    private Runnable pendingReveal;
    private Runnable fallbackCallback;

    /**
     * Pure helper: returns true when the IFrame trailer should proactively loop back to 0s
     * BEFORE YouTube injects its end-screen "More videos" recommendation cards (typically last ~12s).
     */
    public static boolean shouldLoopBeforeEndScreen(double currentSec, double durationSec) {
        if (Double.isNaN(currentSec) || Double.isNaN(durationSec) || durationSec <= 0.0) return false;
        if (durationSec >= 22.0) {
            return currentSec >= (durationSec - 13.0);
        }
        if (durationSec >= 8.0) {
            return currentSec >= (durationSec - 3.5);
        }
        return false;
    }

    public IFrameTrailerBackend(Context context) {
        this.context = context.getApplicationContext();
        this.container = new FrameLayout(context);
        this.container.setBackgroundColor(Color.BLACK);
        this.container.setClipToOutline(true);
        this.container.setVisibility(View.GONE);
    }

    @Override
    public void prepare(MovieCatalog.Movie movie) {
        // IFrame backend buffers on show
    }

    @Override
    public void show(MovieCatalog.Movie movie, RectF screen, float corner, Runnable onFallback) {
        stop();
        this.fallbackCallback = onFallback;
        final int my = ++gen;

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        );
        container.setLayoutParams(lp);

        final float finalCorner = Math.max(0f, corner);
        container.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), finalCorner);
            }
        });

        container.setAlpha(0f);
        container.setVisibility(View.VISIBLE);

        new Thread(() -> {
            final String key = MovieCatalog.trailerKey(context, movie);
            main.post(() -> {
                if (my != gen) return;
                if (key != null && key.matches("[A-Za-z0-9_-]{6,20}")) {
                    playKey(key, my, movie);
                } else {
                    failAndFallback();
                }
            });
        }, "iframe-tr-resolve").start();
    }

    private void cancelPendingReveal() {
        if (pendingReveal != null) {
            main.removeCallbacks(pendingReveal);
            pendingReveal = null;
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void playKey(String key, int my, MovieCatalog.Movie m) {
        try {
            final WebView w = new WebView(context);
            web = w;
            w.setFocusable(false);
            w.setClickable(false);
            w.setLongClickable(false);
            WebSettings s = w.getSettings();
            s.setJavaScriptEnabled(true);
            s.setMediaPlaybackRequiresUserGesture(false);
            s.setDomStorageEnabled(true);
            s.setDatabaseEnabled(true);
            s.setCacheMode(WebSettings.LOAD_DEFAULT);
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
            w.setBackgroundColor(Color.BLACK);

            w.setWebChromeClient(new WebChromeClient() {
                @Override
                public boolean onConsoleMessage(android.webkit.ConsoleMessage cm) {
                    return true;
                }
            });
            w.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String url) {
                    view.evaluateJavascript("if (typeof purgeChrome === 'function') purgeChrome();", null);
                }
            });

            w.addJavascriptInterface(new Object() {
                @android.webkit.JavascriptInterface
                public void onPlaying() {
                    main.post(() -> {
                        if (my != gen || web != w) return;
                        cancelPendingReveal();
                        // Keep isPlaying=false and container hidden until YouTube's title/spinner/watermark fade-out completes
                        pendingReveal = () -> {
                            pendingReveal = null;
                            if (my == gen && web == w) {
                                isPlaying = true;
                                container.animate().cancel();
                                container.animate().alpha(1f).setDuration(380).start();
                            }
                        };
                        main.postDelayed(pendingReveal, CHROME_FADEOUT_HOLD_MS);
                    });
                }

                @android.webkit.JavascriptInterface
                public void onHold() {
                    main.post(() -> {
                        if (my == gen && web == w) {
                            cancelPendingReveal();
                            isPlaying = false;
                            container.animate().cancel();
                            container.setAlpha(0f);
                        }
                    });
                }

                @android.webkit.JavascriptInterface
                public void onUnavailable() {
                    main.post(() -> {
                        if (my == gen) failAndFallback();
                    });
                }
            }, "CineTvBridge");

            container.addView(w, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            final boolean withSound = Creator.isSessiz(m)
                    || Creator.SESSIZ_TRAILER_ID.equals(key)
                    || Prefs.trailerAudio(context);
            final int muteFlag = withSound ? 0 : 1;

            int leftPct = -(CLEAN_CROP_WIDTH_PCT - 100) / 2;
            int topPct = -(CLEAN_CROP_HEIGHT_PCT - 100) / 2;

            String html = "<!DOCTYPE html><html><head>"
                    + "<meta name='viewport' content='width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no'>"
                    + "<link rel='preconnect' href='https://www.youtube-nocookie.com'>"
                    + "<link rel='preconnect' href='https://i.ytimg.com'>"
                    + "<style>"
                    + "* { margin:0; padding:0; box-sizing:border-box; }"
                    + "html, body { width:100%; height:100%; overflow:hidden; background:#000; position:fixed; pointer-events:none; user-select:none; }"
                    + "#stage { width:100%; height:100%; overflow:hidden; position:relative; background:#000; }"
                    // Deep overscan crop past YouTube's top title/share bar, bottom scrubber/Watch-on-YouTube badge & More Videos drawer
                    + "#box { position:absolute; width:" + CLEAN_CROP_WIDTH_PCT + "%; height:" + CLEAN_CROP_HEIGHT_PCT + "%; left:" + leftPct + "%; top:" + topPct + "%; pointer-events:none; }"
                    + "#box iframe, #player { width:100%; height:100%; border:none; pointer-events:none; object-fit:cover; }"
                    + ".ytp-chrome-top, .ytp-chrome-bottom, .ytp-watermark, .ytp-cued-thumbnail-overlay, .ytp-show-cards-title, .ytp-title-link, .ytp-title, .ytp-share-button, .ytp-share-panel, .ytp-pause-overlay, .ytp-gradient-top, .ytp-gradient-bottom, .ytp-youtube-button, .ytp-large-play-button, .ytp-ce-element, .ytp-endscreen-content, .ytp-cards-teaser, .ytp-spinner { display:none !important; opacity:0 !important; visibility:hidden !important; pointer-events:none !important; }"
                    + "</style>"
                    + "<script src='https://www.youtube.com/iframe_api'></script>"
                    + "</head><body>"
                    + "<div id='stage'><div id='box'><div id='player'></div></div></div>"
                    + "<script>"
                    + "var everPlayed = false, revealed = false, yt, playTimer = null, guardTimer = null;"
                    + "function purgeChrome() {"
                    + "  try {"
                    + "    var ifr = document.querySelector('iframe');"
                    + "    if (ifr && ifr.contentWindow) {"
                    + "      var d = ifr.contentDocument || ifr.contentWindow.document;"
                    + "      if (d && d.head && !d.getElementById('ctv-clean')) {"
                    + "        var s = d.createElement('style'); s.id = 'ctv-clean';"
                    + "        s.textContent = '.ytp-chrome-top, .ytp-chrome-bottom, .ytp-watermark, .ytp-pause-overlay, .ytp-title, .ytp-share-button, .ytp-gradient-top, .ytp-gradient-bottom, .ytp-youtube-button, .ytp-large-play-button, .ytp-ce-element, .ytp-endscreen-content, .ytp-cards-teaser, .ytp-spinner { display:none !important; opacity:0 !important; visibility:hidden !important; }';"
                    + "        d.head.appendChild(s);"
                    + "      }"
                    + "    }"
                    + "  } catch(e) {}"
                    + "}"
                    + "function holdMask() { revealed = false; if (playTimer) { clearInterval(playTimer); playTimer = null; } if (window.CineTvBridge) window.CineTvBridge.onHold(); }"
                    + "function notifyReady() { if (revealed) return; revealed = true; everPlayed = true; if (playTimer) { clearInterval(playTimer); playTimer = null; } purgeChrome(); if (window.CineTvBridge) window.CineTvBridge.onPlaying(); }"
                    + "function armReveal(target) {"
                    + "  if (playTimer || revealed) return;"
                    + "  var startedAt = Date.now();"
                    + "  playTimer = setInterval(function(){"
                    + "    try {"
                    + "      var st = target.getPlayerState ? target.getPlayerState() : 1;"
                    + "      if (st !== 1) { holdMask(); return; }"
                    + "      var ct = target.getCurrentTime ? target.getCurrentTime() : 0;"
                    + "      if (ct > 0.35 || Date.now() - startedAt > 1400) notifyReady();"
                    + "    } catch(err){ notifyReady(); }"
                    + "  }, 140);"
                    + "}"
                    + "function onYouTubeIframeAPIReady() {"
                    + "  yt = new YT.Player('player', { videoId:'" + key + "', host:'https://www.youtube-nocookie.com',"
                    + "    playerVars:{ autoplay:1, mute:" + muteFlag + ", controls:0, disablekb:1, fs:0, iv_load_policy:3, loop:1, playlist:'" + key + "', playsinline:1, rel:0, modestbranding:1, showinfo:0, cc_load_policy:0, origin:'https://www.youtube-nocookie.com' },"
                    + "    events:{"
                    + "      onReady:function(e){"
                    + "        try { if(" + muteFlag + "==1) e.target.mute(); else { e.target.unMute(); e.target.setVolume(100); } e.target.playVideo(); }catch(x){}"
                    + "        if (guardTimer) clearInterval(guardTimer);"
                    + "        guardTimer = setInterval(function(){"
                    + "          try {"
                    + "            if (!yt || !yt.getPlayerState) return;"
                    + "            var st = yt.getPlayerState();"
                    + "            if (st !== 1) { if (revealed) holdMask(); return; }"
                    + "            var cur = yt.getCurrentTime ? yt.getCurrentTime() : 0;"
                    + "            var dur = yt.getDuration ? yt.getDuration() : 0;"
                    + "            if ((dur >= 22 && cur >= dur - 13) || (dur >= 8 && dur < 22 && cur >= dur - 3.5)) {"
                    + "              holdMask();"
                    + "              yt.seekTo(0, true); yt.playVideo();"
                    + "            }"
                    + "          } catch(err) {}"
                    + "        }, 350);"
                    + "      },"
                    + "      onStateChange:function(e){"
                    + "        if (e.data === 1) {"
                    + "          try { if(" + muteFlag + "==0) { e.target.unMute(); e.target.setVolume(100); } }catch(x){}"
                    + "          armReveal(e.target);"
                    + "        } else if (e.data === 0) {"
                    + "          holdMask();"
                    + "          try{ e.target.seekTo(0, true); e.target.playVideo(); }catch(x){}"
                    + "        } else {"
                    + "          holdMask();"
                    + "        }"
                    + "      },"
                    + "      onError:function(e){ holdMask(); if (window.CineTvBridge) window.CineTvBridge.onUnavailable(); }"
                    + "    } });"
                    + "}"
                    + "setTimeout(function(){ if(!everPlayed){ if (window.CineTvBridge) window.CineTvBridge.onUnavailable(); } }, 12000);"
                    + "</script></body></html>";

            w.loadDataWithBaseURL("https://www.youtube-nocookie.com", html, "text/html", "utf-8", null);

        } catch (Throwable t) {
            failAndFallback();
        }
    }

    private void failAndFallback() {
        stop();
        if (fallbackCallback != null) {
            Runnable cb = fallbackCallback;
            fallbackCallback = null;
            cb.run();
        }
    }

    @Override
    public void stop() {
        gen++;
        cancelPendingReveal();
        isPlaying = false;
        container.animate().cancel();
        container.setAlpha(0f);
        container.setVisibility(View.GONE);
        if (web != null) {
            WebView w = web;
            web = null;
            try {
                container.removeView(w);
                w.loadUrl("about:blank");
                w.destroy();
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public void release() {
        stop();
    }

    @Override
    public boolean isPlaying() {
        return isPlaying;
    }

    @Override
    public View getView() {
        return container;
    }
}
