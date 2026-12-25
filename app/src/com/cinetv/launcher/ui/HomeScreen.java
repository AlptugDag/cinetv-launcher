package com.cinetv.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

import com.cinetv.launcher.FontManager;
import com.cinetv.launcher.R;
import com.cinetv.launcher.device.PerformanceProfile;
import com.cinetv.launcher.service.ThemeManager;

/**
 * The home screen's view tree. Owns layout and focus routing between the header, the DVD shelf and
 * the app rows; behaviour lives in MainActivity and the service layer.
 *
 *   header   [mark | clock · date · weather]   [ AI search ]   [phone] [network] [inputs] [apps] [settings]
 *   label    CATEGORY OF THE SHELF
 *   shelf    DVD cases (cover-flow)
 *   dock     favourite apps
 *   grid     all other apps
 *
 * With Spatial HUD on, the screen becomes a curved visor: the left header group turns +24 degrees,
 * the right group -24 degrees and everything tilts 11 degrees toward the optical centre.
 */
public class HomeScreen {

    public interface Listener {
        void onSearch(String query);
        void onVoice();
        void onLogo();
        void onPhone();
        void onNetwork();
        void onInputs();
        void onAllApps();
        void onRefreshShelf();
        void onSettings();
        /** Long press on the gear: the TV's own settings. */
        void onSystemSettings();
        /** Apple TV Control Center: opens from the top-left clock capsule or Menu key. */
        void onControlCenter();
        void onFocusLight(View v, int color);
    }

    /**
     * Explicit Z-order inside the Home stage so the Cinema Hall proscenium curtains sit strictly
     * in front of the DVD showcase and cases while staying behind interactive chrome & headings.
     */
    public static final float Z_SHELF_STAGE = 10f;
    public static final float Z_CINEMA_CURTAINS = 80f;
    public static final float Z_RAIL = 180f;
    public static final float Z_DOCK = 190f;
    public static final float Z_HEADER = 200f;
    public static final float Z_CONTINUE_CARD = 210f;
    public static final float Z_SHELF_TITLE = 220f;

    public final FrameLayout root;
    /** Names the focused header icon; for the gear it also says how to reach the TV's own settings. */
    private TextView buttonHint;
    public final SpatialEnvironment environment;
    public final GlideScrollView scroll;
    public final PosterShelf shelf;
    public final FrameLayout stage;
    /** The cinematic stage: the focused film's card left of the case, the half-watched film right of it. */
    public final FilmBillboard billboard;
    public final ContinueCard continueCard;
    /** "Raflar": every shelf, as cards under the DVD row. */
    public final ShelfRail rail;
    private boolean cinematic = true;
    public final CinemaCurtainsView cinemaCurtains;
    /** Trailer moments (Settings): the trailer in the opened DVD's tray. */
    public final TrailerPlayer trailer;
    public final TourView tour;
    public final AppGrid apps;
    public final ModalHost modal;
    public final TvControlCenter controlCenter;
    public final DvdOpeningView opening;
    public final CalibrationPatternView pattern;
    public final FrameLayout screensaver;
    public final FrameLayout splash;
    public final CinemaScreensaverView screensaverView;
    public final TextView clock, date, weather, caption, moveHint;
    public final ShelfTitleView shelfLabel;
    public final TextView nuvioSearchBtn;
    private String activeNuvioSearchQuery = "";
    public final LinearLayout specialBadge;
    public final TextView specialBadgeText;
    public final ImageView specialBadgeIcon;
    private String specialDayId = "";
    public final EditText search;
    public final GlassKeyboard keyboard;
    public final VoiceOverlay voice;

    private final Context ctx;
    private final Listener listener;
    private final HomeContentLayout content;
    private final LinearLayout headerBar;
    private final LinearLayout leftGroup, rightGroup;
    private final FrameLayout shelfHeaderRow;
    private final ViewGroup.MarginLayoutParams shelfHeaderLp;
    private final FrameLayout.LayoutParams shelfLp;
    private final ViewGroup.MarginLayoutParams railLp;
    private final ViewGroup.MarginLayoutParams dockLp;
    private final FrameLayout searchBox;
    private final FrameLayout logoButton;
    private final LinearLayout timeCol;
    private final TimepieceObservatory.PlateDrawable timePlate;
    private final TimepieceObservatory.WeatherArtView weatherArt;
    private final View weatherSep;
    private final FrameLayout aiCard;
    private final FrameLayout micButton;
    private final View[] headerButtons;
    private final ImageView mark;
    private final TextView signed;
    private final TextView ramadanBadge;
    private final ImageView searchIcon;
    private final ImageView micIcon;
    private ThemeManager.Theme currentTheme;
    private ThemeManager.HomeLayout currentLayout;
    private boolean spatialOn;
    private LinearLayout updateBanner;
    private TextView updateBannerTitle;
    private TextView updateBannerMessage;
    private AnimatedArrowView updateBannerArrow;
    private Runnable updateBannerOnDismiss;
    private final Runnable dismissUpdateBannerRunnable = this::hideUpdateBanner;

    private LinearLayout nightPromptView;
    private Runnable nightPromptOnDecline;
    private final Runnable dismissNightPromptRunnable = this::hideNightModePrompt;

    public HomeScreen(Context ctx, Listener listener, AppGrid.Host appHost) {
        this.ctx = ctx;
        this.listener = listener;
        root = new FrameLayout(ctx);
        root.setBackgroundColor(Color.BLACK);

        environment = new SpatialEnvironment(ctx);
        root.addView(environment, match());

        // Full-height proscenium velvet curtains mounted inside HomeContentLayout above the DVD shelf stage
        // and below the interactive chrome (header, showcase title, continue card, quick rail, dock).
        cinemaCurtains = new CinemaCurtainsView(ctx);
        cinemaCurtains.setVisibility(View.GONE);
        cinemaCurtains.setTranslationZ(Z_CINEMA_CURTAINS);

        scroll = new GlideScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(true);
        scroll.setPageScrollingEnabled(false);
        scroll.setTranslationZ(10f);
        content = new HomeContentLayout(ctx);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        content.setPadding(UiKit.px(64), UiKit.px(22), UiKit.px(64), UiKit.px(36));
        scroll.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(scroll, match());

        // ---- header
        headerBar = new LinearLayout(ctx);
        LinearLayout header = headerBar;
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setClipChildren(false);
        header.setClipToPadding(false);
        // Room inside the header's GPU layer for the visor tilt, which would otherwise clip text.
        header.setPadding(UiKit.px(12), UiKit.px(16), UiKit.px(12), UiKit.px(16));

        leftGroup = new LinearLayout(ctx);
        leftGroup.setGravity(Gravity.CENTER_VERTICAL);
        leftGroup.setClipChildren(false);
        logoButton = new FrameLayout(ctx);
        logoButton.setFocusable(true);
        logoButton.setClickable(true);
        mark = new ImageView(ctx);
        mark.setImageBitmap(UiKit.isLight() ? Brand.tinted(ctx, Color.BLACK, UiKit.px(160)) : Brand.mark(ctx));
        mark.setElevation(UiKit.pxf(14));
        mark.setTranslationZ(UiKit.pxf(18));
        logoButton.addView(mark, match());
        logoButton.setOnFocusChangeListener((v, has) -> {
            UiKit.lift(v, has, 1.12f, 160);
            if (has) listener.onFocusLight(v, currentTheme != null ? currentTheme.accent : Color.parseColor("#8AD8FF"));
        });
        logoButton.setOnClickListener(v -> listener.onLogo());
        leftGroup.addView(logoButton, new LinearLayout.LayoutParams(UiKit.px(66), UiKit.px(66)));
        View divider = new View(ctx);
        divider.setBackgroundColor(Color.argb(42, 255, 255, 255));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Math.max(1, UiKit.px(1.2f)), UiKit.px(42));
        dlp.setMargins(UiKit.px(18), 0, UiKit.px(18), 0);
        leftGroup.addView(divider, dlp);
        timeCol = new LinearLayout(ctx);
        timeCol.setOrientation(LinearLayout.VERTICAL);
        timeCol.setFocusable(true);
        timeCol.setClickable(true);
        timeCol.setPadding(UiKit.px(16), UiKit.px(8), UiKit.px(18), UiKit.px(8));
        timePlate = new TimepieceObservatory.PlateDrawable();
        timeCol.setBackground(timePlate);
        timeCol.setElevation(UiKit.pxf(6));
        timeCol.setOnFocusChangeListener((v, has) -> {
            timePlate.setFocused(has);
            UiKit.lift(v, has, 1.04f, 150);
            if (has) {
                com.cinetv.launcher.device.SystemAudio.tick(ctx);
                listener.onFocusLight(v, currentTheme != null ? currentTheme.accent : Color.parseColor("#8AD8FF"));
                showButtonHint(v, "tr".equals(Locale.getDefault().getLanguage()) ? "Kontrol Merkezi" : "Control Center");
            } else {
                hideButtonHint();
            }
        });
        timeCol.setOnClickListener(v -> {
            hideButtonHint();
            com.cinetv.launcher.device.SystemAudio.click(ctx);
            listener.onControlCenter();
        });
        clock = UiKit.text(ctx, 48, UiKit.INK, FontManager.getBlack(ctx));
        clock.setLetterSpacing(-0.025f);
        clock.setIncludeFontPadding(false);
        timeCol.addView(clock);
        LinearLayout sub = new LinearLayout(ctx);
        sub.setOrientation(LinearLayout.HORIZONTAL);
        sub.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = UiKit.px(2);
        date = UiKit.label(ctx, 17, UiKit.INK_DIM);
        date.setShadowLayer(UiKit.pxf(6), 0, UiKit.pxf(1), Color.argb(175, 0, 0, 0));
        sub.addView(date);

        weatherSep = new View(ctx);
        weatherSep.setBackgroundColor(Color.argb(56, 255, 255, 255));
        weatherSep.setVisibility(View.GONE);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(Math.max(1, UiKit.px(1.2f)), UiKit.px(14));
        sepLp.setMargins(UiKit.px(11), 0, UiKit.px(10), 0);
        sub.addView(weatherSep, sepLp);

        weatherArt = new TimepieceObservatory.WeatherArtView(ctx);
        LinearLayout.LayoutParams waLp = new LinearLayout.LayoutParams(UiKit.px(24), UiKit.px(24));
        waLp.rightMargin = UiKit.px(6);
        sub.addView(weatherArt, waLp);

        weather = UiKit.label(ctx, 17, Color.parseColor("#8AD8FF"));
        weather.setShadowLayer(UiKit.pxf(6), 0, UiKit.pxf(1), Color.argb(175, 0, 0, 0));
        weather.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                boolean hasWeather = s != null && s.toString().trim().length() > 0;
                weatherSep.setVisibility(hasWeather ? View.VISIBLE : View.GONE);
                weatherArt.updateFromText(s);
            }
        });
        sub.addView(weather);
        timeCol.addView(sub, subLp);

        // A small, non-focusable badge under the date on special days (drawn icon + one line); it never takes the D-pad.
        specialBadge = new LinearLayout(ctx);
        specialBadge.setOrientation(LinearLayout.HORIZONTAL);
        specialBadge.setGravity(Gravity.CENTER_VERTICAL);
        specialBadge.setFocusable(false);
        specialBadge.setClickable(false);
        specialBadge.setPadding(UiKit.px(10), UiKit.px(4), UiKit.px(14), UiKit.px(4));
        specialBadgeIcon = new ImageView(ctx);
        specialBadge.addView(specialBadgeIcon, new LinearLayout.LayoutParams(UiKit.px(30), UiKit.px(20)));
        specialBadgeText = UiKit.bold(ctx, 13, Color.WHITE);
        specialBadgeText.setSingleLine(true);
        specialBadgeText.setPadding(UiKit.px(10), 0, 0, 0);
        specialBadge.addView(specialBadgeText);
        specialBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.topMargin = UiKit.px(4);
        sblp.bottomMargin = UiKit.px(3);
        timeCol.addView(specialBadge, sblp);

        signed = UiKit.bold(ctx, 13, UiKit.INK_FAINT);
        signed.setLetterSpacing(0.05f);
        CharSequence credit = Brand.signedWordmark(UiKit.INK_FAINT);
        if (!com.cinetv.launcher.service.Integrity.isGenuine(ctx)) {
            credit = new android.text.SpannableStringBuilder(credit).append(" · ").append(ctx.getString(R.string.unofficial_short));
        }
        signed.setText(credit);
        LinearLayout.LayoutParams signLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        signLp.topMargin = UiKit.px(2);
        timeCol.addView(signed, signLp);

        ramadanBadge = UiKit.bold(ctx, 13, Color.parseColor("#FDE68A"));
        ramadanBadge.setSingleLine(true);
        ramadanBadge.setVisibility(View.GONE);
        ramadanBadge.setShadowLayer(UiKit.pxf(6), 0, UiKit.pxf(1), Color.argb(180, 0, 0, 0));
        LinearLayout.LayoutParams rblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rblp.topMargin = UiKit.px(3);
        timeCol.addView(ramadanBadge, rblp);

        leftGroup.addView(timeCol);
        header.addView(leftGroup);

        searchBox = new FrameLayout(ctx);
        final Glass searchGlass = new Glass(searchBox, UiKit.pxf(29), Glass.Style.CONTROL);
        searchBox.setBackground(searchGlass);
        LinearLayout searchRow = new LinearLayout(ctx);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(UiKit.px(22), 0, UiKit.px(8), 0);
        searchIcon = new ImageView(ctx);
        android.graphics.drawable.Drawable sd = ctx.getDrawable(R.drawable.ic_search).mutate();
        sd.setTint(Controls.REST_ICON_TINT);
        searchIcon.setImageDrawable(sd);
        searchRow.addView(searchIcon, new LinearLayout.LayoutParams(UiKit.px(22), UiKit.px(22)));
        search = new EditText(ctx);
        search.setBackground(null);
        search.setSingleLine(true);
        search.setHint(R.string.search_hint);
        search.setHintTextColor(UiKit.INK_FAINT);
        search.setTextColor(UiKit.INK);
        search.setTypeface(FontManager.getMedium(ctx));
        search.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, UiKit.pxf(19));
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        // CineTV's own glass keyboard opens instead of the system one.
        search.setShowSoftInputOnFocus(false);
        search.setPadding(UiKit.px(14), 0, 0, 0);
        searchRow.addView(search, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // Voice search: spatial frosted crystal disc with live focus glow, specular sweep & bevel.
        micButton = new FrameLayout(ctx);
        micButton.setFocusable(true);
        micButton.setClickable(true);
        micButton.setContentDescription(ctx.getString(R.string.voice_search));

        final View micGlowView = new View(ctx);
        final android.graphics.drawable.GradientDrawable micGlow = new android.graphics.drawable.GradientDrawable();
        micGlow.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        micGlow.setColor(Color.parseColor("#8AD8FF"));
        micGlowView.setBackground(micGlow);
        micGlowView.setTag("mic_glow");
        micGlowView.setAlpha(0f);
        micButton.addView(micGlowView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        final Glass micGlass = new Glass(micButton, UiKit.pxf(21), Glass.Style.CONTROL);
        micButton.setBackground(null);
        micIcon = new ImageView(ctx);
        final android.graphics.drawable.Drawable md = ctx.getDrawable(R.drawable.ic_mic).mutate();
        md.setTint(Controls.REST_ICON_TINT);
        micIcon.setImageDrawable(md);
        micButton.addView(micIcon, new FrameLayout.LayoutParams(UiKit.px(22), UiKit.px(22), Gravity.CENTER));
        final GlassBevelView micBevel = new GlassBevelView(ctx, UiKit.pxf(21), true);
        micBevel.setAlpha(0f);
        micButton.addView(micBevel, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        micButton.setOnFocusChangeListener((v, has) -> {
            micGlowView.animate().alpha(has ? 0.30f : 0f).setDuration(170).start();
            micBevel.animate().alpha(has ? 1f : 0f).setDuration(170).start();
            micBevel.setFocusedState(has);
            int accent = currentTheme != null ? currentTheme.accent : Color.parseColor("#8AD8FF");
            if (has) {
                micGlass.setStyle(Glass.Style.FOCUSED);
                micButton.setBackground(micGlass);
            } else {
                micGlass.setStyle(Glass.Style.CONTROL);
                micButton.setBackground(null);
            }
            md.setTint(has ? UiKit.INK_FOCUSED : Controls.REST_ICON_TINT);
            UiKit.lift(v, has, 1.09f, 170);
            if (has) {
                com.cinetv.launcher.device.SystemAudio.tick(ctx);
                listener.onFocusLight(v, accent);
                showButtonHint(v, ctx.getString(R.string.voice_search));
            } else if (buttonHint != null) {
                buttonHint.animate().cancel();
                buttonHint.setVisibility(View.GONE);
            }
        });
        micButton.setOnHoverListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_HOVER_ENTER) {
                v.requestFocus();
            }
            return false;
        });
        micButton.setOnClickListener(v -> {
            com.cinetv.launcher.device.SystemAudio.click(ctx);
            listener.onVoice();
        });
        LinearLayout.LayoutParams mlp0 = new LinearLayout.LayoutParams(UiKit.px(42), UiKit.px(42));
        mlp0.setMargins(UiKit.px(8), 0, 0, 0);
        searchRow.addView(micButton, mlp0);
        searchBox.addView(searchRow, match());
        final GlassBevelView searchBevel = new GlassBevelView(ctx, UiKit.pxf(29), false);
        searchBox.addView(searchBevel, match());
        search.setOnFocusChangeListener((v, has) -> {
            searchBevel.setFocusedState(has);
            searchGlass.setStyle(has ? Glass.Style.FOCUSED : Glass.Style.CONTROL);
            UiKit.lift(searchBox, has, 1.032f, 190);
            searchBox.setAlpha(has ? 1f : 0.94f);
            if (has) {
                com.cinetv.launcher.device.SystemAudio.tick(ctx);
                listener.onFocusLight(searchBox, currentTheme != null ? currentTheme.accent : Color.parseColor("#8AD8FF"));
            }
        });
        search.setOnEditorActionListener((v, id, e) -> {
            String q = v.getText().toString().trim();
            if (!q.isEmpty()) {
                listener.onSearch(q);
                InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
            }
            return true;
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, UiKit.px(58), 1f);
        slp.setMargins(UiKit.px(32), 0, UiKit.px(28), 0);
        header.addView(searchBox, slp);

        rightGroup = new LinearLayout(ctx);
        rightGroup.setGravity(Gravity.CENTER_VERTICAL);
        rightGroup.setClipChildren(false);
        int baseAccent = Color.parseColor("#8AD8FF");
        headerButtons = new View[]{
                headerButton(R.drawable.ic_refresh, R.string.refresh_shelf, 0, baseAccent, v -> listener.onRefreshShelf()),
                headerButton(R.drawable.ic_phone, R.string.connect_phone, R.string.connect_phone, baseAccent, v -> listener.onPhone()),
                headerButton(R.drawable.ic_network, R.string.network, R.string.network, baseAccent, v -> listener.onNetwork()),
                headerButton(R.drawable.ic_inputs, R.string.inputs, R.string.inputs, baseAccent, v -> listener.onInputs()),
                headerButton(R.drawable.ic_all_apps, R.string.all_apps, R.string.all_apps, baseAccent, v -> listener.onAllApps()),
                headerButton(R.drawable.ic_settings_gear, R.string.settings_title, R.string.settings_hold_hint, baseAccent, v -> listener.onSettings()),
        };
        headerButtons[headerButtons.length - 1].setOnLongClickListener(v -> {
            listener.onSystemSettings();
            return true;
        });
        for (View b : headerButtons) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(UiKit.px(58), UiKit.px(58));
            lp.setMargins(UiKit.px(10), 0, 0, 0);
            rightGroup.addView(b, lp);
        }

        // Circular wrap-around navigation for header buttons
        final View firstHdr = headerButtons[0];
        final View lastHdr = headerButtons[headerButtons.length - 1];
        firstHdr.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                lastHdr.requestFocus();
                return true;
            }
            return false;
        });
        lastHdr.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                firstHdr.requestFocus();
                return true;
            }
            return false;
        });

        header.addView(rightGroup);
        // The header only changes on focus or each minute: keep it as a GPU texture between frames.
        if (!PerformanceProfile.lowMemory(ctx)) header.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        header.setTranslationZ(Z_HEADER);

        // ---- shelf (sculpted 3D shadowed & glowing showcase title, positioned high with zero underline)
        shelfLabel = new ShelfTitleView(ctx);
        shelfLabel.setTranslationZ(Z_SHELF_TITLE);

        // Quick handoff action shown beside the shelf title during searches to jump directly into Nuvio search
        nuvioSearchBtn = UiKit.bold(ctx, 15, Color.parseColor("#F8FAFC"));
        nuvioSearchBtn.setFocusable(true);
        nuvioSearchBtn.setClickable(true);
        nuvioSearchBtn.setVisibility(View.GONE);
        nuvioSearchBtn.setTranslationZ(200f);
        nuvioSearchBtn.setPadding(UiKit.px(18), UiKit.px(7), UiKit.px(18), UiKit.px(7));
        final Glass nuvioBtnGlass = new Glass(nuvioSearchBtn, UiKit.pxf(18), Glass.Style.CONTROL);
        nuvioSearchBtn.setBackground(nuvioBtnGlass);
        nuvioSearchBtn.setOnFocusChangeListener((v, has) -> {
            nuvioBtnGlass.setStyle(has ? Glass.Style.FOCUSED : Glass.Style.CONTROL);
            nuvioSearchBtn.setTextColor(has ? UiKit.INK_FOCUSED : UiKit.INK);
            UiKit.lift(v, has, 1.055f, 140);
            if (has) {
                com.cinetv.launcher.device.SystemAudio.tick(ctx);
                listener.onFocusLight(v, currentTheme != null ? currentTheme.accent : Color.parseColor("#7DD3FC"));
            }
        });
        nuvioSearchBtn.setOnClickListener(v -> {
            if (activeNuvioSearchQuery != null && !activeNuvioSearchQuery.isEmpty()) {
                com.cinetv.launcher.device.SystemAudio.click(ctx);
                com.cinetv.launcher.service.AppLauncher.openNuvioSearch(ctx, activeNuvioSearchQuery);
            }
        });

        shelfHeaderRow = new FrameLayout(ctx);
        shelfHeaderRow.setClipChildren(false);
        shelfHeaderRow.setClipToPadding(false);
        shelfHeaderRow.setTranslationZ(Z_SHELF_TITLE);
        shelfHeaderRow.setMinimumHeight(UiKit.px(46));
        shelfHeaderRow.addView(shelfLabel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));
        FrameLayout.LayoutParams nblp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL);
        nblp.rightMargin = UiKit.px(12);
        shelfHeaderRow.addView(nuvioSearchBtn, nblp);

        shelfHeaderLp = new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shelfHeaderLp.setMargins(0, UiKit.px(2), 0, UiKit.px(20));

        // The DVD showcase stage lives strictly behind the Cinema Hall velvet curtains (Z_SHELF_STAGE < Z_CINEMA_CURTAINS),
        // while the showcase title and continue card float cleanly above the curtains.
        stage = new FrameLayout(ctx);
        stage.setClipChildren(false);
        stage.setClipToPadding(false);
        stage.setTranslationZ(Z_SHELF_STAGE);

        shelf = new PosterShelf(ctx);
        shelf.setMotionListener(cinemaCurtains::setMotion);
        // Extend shelf furniture edge-to-edge across the full screen width, counteracting content horizontal padding
        shelfLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, shelf.shelfHeight());
        shelfLp.leftMargin = -UiKit.px(82);
        shelfLp.rightMargin = -UiKit.px(82);
        stage.addView(shelf, shelfLp);

        billboard = new FilmBillboard(ctx);
        FrameLayout.LayoutParams billboardLp = new FrameLayout.LayoutParams(UiKit.px(560), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        billboardLp.setMargins(UiKit.px(62), 0, 0, 0);
        billboard.setTranslationZ(200f);
        billboard.setVisibility(View.GONE); // film details only inside an opened case
        stage.addView(billboard, billboardLp);

        continueCard = new ContinueCard(ctx);
        continueCard.setTranslationZ(Z_CONTINUE_CARD);
        // the shelf's name lives on in the film card's top line
        shelfLabel.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence a, int b, int c, int d) {}
            @Override public void onTextChanged(CharSequence a, int b, int c, int d) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                billboard.setEyebrow(e.toString());
            }
        });

        rail = new ShelfRail(ctx);
        rail.setTranslationZ(Z_RAIL);
        railLp = new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        railLp.rightMargin = -UiKit.px(82);
        railLp.topMargin = -UiKit.px(12); // comfortable breathing room below the resting shelf cases

        // ---- apps
        apps = new AppGrid(ctx, appHost);
        apps.dockView().setTranslationZ(Z_DOCK);
        dockLp = new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dockLp.setMargins(0, UiKit.px(8), 0, 0);

        content.configureLayers(header, shelfHeaderRow, stage, cinemaCurtains, continueCard, rail, apps.dockView(),
                shelfHeaderLp, railLp, dockLp);
        // The home composition is a single 16:9 viewport; the complete app library opens from the
        // themed Apps control instead of extending Home into a scrollable page.

        // ---- overlays
        caption = UiKit.label(ctx, 15, UiKit.INK_FAINT);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        clp.setMargins(0, 0, UiKit.px(40), UiKit.px(24));
        root.addView(caption, clp);

        aiCard = new FrameLayout(ctx);
        aiCard.setVisibility(View.GONE);
        aiCard.setClipChildren(false);
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(UiKit.px(440), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        alp.setMargins(0, UiKit.px(110), UiKit.px(74), 0);
        root.addView(aiCard, alp);

        buttonHint = UiKit.bold(ctx, 14, Color.WHITE);
        buttonHint.setSingleLine(true);
        buttonHint.setLetterSpacing(0.04f);
        buttonHint.setShadowLayer(UiKit.pxf(4), 0, UiKit.pxf(1), Color.argb(160, 0, 0, 0));
        buttonHint.setPadding(UiKit.px(18), UiKit.px(8), UiKit.px(18), UiKit.px(8));
        buttonHint.setBackground(new Glass(buttonHint, UiKit.pxf(18), Glass.Style.PANEL));
        buttonHint.setTranslationZ(260f);
        buttonHint.setVisibility(View.GONE);
        root.addView(buttonHint, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));

        moveHint = UiKit.label(ctx, 20, UiKit.INK);
        moveHint.setText(R.string.move_hint);
        moveHint.setPadding(UiKit.px(32), UiKit.px(16), UiKit.px(32), UiKit.px(16));
        moveHint.setBackground(new Glass(moveHint, UiKit.pxf(28), Glass.Style.PANEL));
        moveHint.setVisibility(View.GONE);
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        mlp.setMargins(0, 0, 0, UiKit.px(40));
        root.addView(moveHint, mlp);

        modal = new ModalHost(ctx);
        modal.setBackgroundStage(scroll);
        modal.setTranslationZ(800f);
        root.addView(modal, match());

        controlCenter = new TvControlCenter(ctx);
        controlCenter.setBackgroundStage(scroll);
        controlCenter.setTranslationZ(860f);
        root.addView(controlCenter, match());

        keyboard = new GlassKeyboard(ctx);
        keyboard.setTranslationZ(1200f);
        root.addView(keyboard, match());
        opening = new DvdOpeningView(ctx);
        opening.setBackgroundStage(scroll);
        opening.setBackdropLayers(environment, scroll);
        opening.setTranslationZ(900f);
        root.addView(opening, match());
        trailer = new TrailerPlayer(ctx);
        trailer.setTranslationZ(905f);
        root.addView(trailer, new FrameLayout.LayoutParams(1, 1));
        opening.setTrailerSlot(new DvdOpeningView.TrailerSlot() {
            @Override
            public void show(com.cinetv.launcher.service.MovieCatalog.Movie movie, android.graphics.RectF screen, float corner) {
                trailer.show(movie, screen, corner, () -> opening.switchToVerticalDiscMode());
            }

            @Override
            public void prepare(com.cinetv.launcher.service.MovieCatalog.Movie movie) {
                trailer.prepare(movie);
            }

            @Override
            public void hide() {
                trailer.setTranslationX(0f);
                trailer.setTranslationY(0f);
                trailer.stop();
            }

            @Override
            public void setFloatOffset(float dx, float dy) {
                if (trailer.getVisibility() == View.VISIBLE) {
                    trailer.setTranslationX(dx);
                    trailer.setTranslationY(dy);
                }
            }

            @Override
            public void fillScreen(Runnable grown, Runnable done) {
                final View v = trailer;
                if (v.getWidth() <= 0 || v.getHeight() <= 0 || root.getWidth() <= 0) {
                    done.run();
                    return;
                }
                // the frame grows from where it sits in the tray until it covers the screen, then fades to black
                v.setPivotX(0f);
                v.setPivotY(0f);
                v.animate().scaleX(root.getWidth() / (float) v.getWidth()).scaleY(root.getHeight() / (float) v.getHeight())
                        .translationX(-v.getLeft()).translationY(-v.getTop())
                        .setDuration(com.cinetv.launcher.device.PerformanceProfile.animationMs(v.getContext(), 560))
                        .setInterpolator(UiKit.EASE_IN_OUT)
                        .withEndAction(() -> {
                            grown.run();
                            v.animate().alpha(0f).setDuration(com.cinetv.launcher.device.PerformanceProfile.animationMs(v.getContext(), 420))
                                    .setInterpolator(UiKit.EASE_IN_OUT)
                                    .withEndAction(() -> {
                                        trailer.stop();
                                        v.setScaleX(1f);
                                        v.setScaleY(1f);
                                        v.setTranslationX(0f);
                                        v.setTranslationY(0f);
                                        v.setAlpha(1f);
                                        done.run();
                                    }).start();
                        }).start();
            }
        });
        pattern = new CalibrationPatternView(ctx);
        pattern.setTranslationZ(950f);
        root.addView(pattern, match());
        if (!com.cinetv.launcher.service.Integrity.isGenuine(ctx)) {
            // a changed copy always says whose work it is and where the original is, on every screen of Home
            TextView badge = UiKit.label(ctx, 18, Color.WHITE);
            badge.setText(R.string.unofficial);
            badge.setMaxWidth(UiKit.px(760));
            badge.setPadding(UiKit.px(20), UiKit.px(12), UiKit.px(20), UiKit.px(12));
            badge.setBackgroundColor(Color.argb(200, 160, 20, 20));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.END);
            blp.setMargins(0, 0, UiKit.px(24), UiKit.px(24));
            root.addView(badge, blp);
        }
        tour = new TourView(ctx);
        tour.setTranslationZ(960f);
        root.addView(tour, match());
        splash = buildSplash(ctx);
        splash.setTranslationZ(1150f);
        root.addView(splash, match());
        voice = new VoiceOverlay(ctx);
        voice.setTranslationZ(1000f);
        root.addView(voice, match());
        screensaver = new FrameLayout(ctx);
        screensaver.setTranslationZ(1100f);
        screensaver.setVisibility(View.GONE);
        screensaverView = new CinemaScreensaverView(ctx);
        screensaver.addView(screensaverView, match());
        root.addView(screensaver, match());

        wireFocus();
        attachSmoothZoneTransitions();
    }

    private static final int ZONE_NONE = -1, ZONE_HEADER = 0, ZONE_SHELF = 1, ZONE_RAIL = 2, ZONE_DOCK = 3;
    private int activeFocusZone = ZONE_NONE;

    /** Smoothly animates prominence, elevation and subtle glide when moving between header/search, DVD shelf, rail, and app dock. */
    private void attachSmoothZoneTransitions() {
        root.getViewTreeObserver().addOnGlobalFocusChangeListener((oldFocus, newFocus) -> {
            if (newFocus == null) return;
            if ((modal != null && modal.isShowing()) || (opening != null && opening.isPlaying())) return;
            int zone = classifyZone(newFocus);
            if (zone == ZONE_NONE || zone == activeFocusZone) return;
            activeFocusZone = zone;
            animateZones(zone);
        });
    }

    private int classifyZone(View v) {
        if (isDescendantOf(v, headerBar)) return ZONE_HEADER;
        if (isDescendantOf(v, stage) || isDescendantOf(v, shelfHeaderRow) || isDescendantOf(v, continueCard)) return ZONE_SHELF;
        if (isDescendantOf(v, rail)) return ZONE_RAIL;
        if (isDescendantOf(v, apps.dockView())) return ZONE_DOCK;
        return ZONE_NONE;
    }

    private static boolean isDescendantOf(View child, View ancestor) {
        if (child == null || ancestor == null) return false;
        android.view.ViewParent p = (child == ancestor) ? null : child.getParent();
        if (child == ancestor) return true;
        while (p instanceof View) {
            if (p == ancestor) return true;
            p = p.getParent();
        }
        return false;
    }

    private void animateZones(int zone) {
        // Keep every parent zone anchored at alpha=1f, scale=1f, translationY=0f:
        // 1) alpha < 1f forces Android to allocate a bounds-clipped SaveLayerAlpha that slices 3D-tilted dock tiles.
        // 2) Vertical row shifts on zone transitions caused visible jumps ("sıçrama") when moving between element types.
        if (headerBar != null) {
            headerBar.animate().cancel();
            headerBar.setAlpha(1f);
            headerBar.setTranslationY(0f);
        }
        if (stage != null) {
            stage.animate().cancel();
            stage.setAlpha(1f);
            stage.setScaleX(1f);
            stage.setScaleY(1f);
            stage.setTranslationY(0f);
        }
        if (rail != null) {
            rail.animate().cancel();
            rail.setAlpha(1f);
        }
        View dock = apps.dockView();
        if (dock != null) {
            dock.animate().cancel();
            dock.setAlpha(1f);
            dock.setScaleX(1f);
            dock.setScaleY(1f);
            dock.setTranslationY(0f);
        }
    }

    public void hideButtonHint() {
        if (buttonHint != null) {
            buttonHint.animate().cancel();
            buttonHint.setVisibility(View.GONE);
        }
    }

    private View headerButton(int icon, int desc, int hint, int glowColor, View.OnClickListener click) {
        final FrameLayout b = Controls.iconButton(ctx, ctx.getDrawable(icon), ctx.getString(desc), glowColor, v -> {
            hideButtonHint();
            if (click != null) click.onClick(v);
        });
        View.OnFocusChangeListener inner = b.getOnFocusChangeListener();
        b.setOnFocusChangeListener((v, has) -> {
            if (inner != null) inner.onFocusChange(v, has);
            if (has) {
                listener.onFocusLight(v, currentTheme != null ? currentTheme.accent : glowColor);
                if (hint != 0) showButtonHint(v, ctx.getString(hint));
            } else {
                hideButtonHint();
            }
        });
        return b;
    }

    /** Shows the icon's name just under it, kept inside the screen with exact HUD visor curvature and high Z-depth. */
    private void showButtonHint(View button, CharSequence text) {
        if (buttonHint == null) return;
        if ((modal != null && modal.isShowing())
                || (opening != null && opening.isPlaying())
                || (scroll != null && scroll.getVisibility() != View.VISIBLE)) {
            hideButtonHint();
            return;
        }
        buttonHint.animate().cancel();
        buttonHint.setText(text);
        buttonHint.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int[] at = new int[2], origin = new int[2];
        button.getLocationInWindow(at);
        root.getLocationInWindow(origin);
        if (at[0] == 0 && at[1] == 0) {
            hideButtonHint();
            return;
        }
        float centerX = at[0] - origin[0] + button.getWidth() / 2f;
        float x = centerX - buttonHint.getMeasuredWidth() / 2f;
        x = Math.max(UiKit.px(24), Math.min(x, root.getWidth() - buttonHint.getMeasuredWidth() - UiKit.px(24)));
        buttonHint.setTranslationX(x);
        buttonHint.setTranslationY(at[1] - origin[1] + button.getHeight() + UiKit.px(14));

        // Sit above header (200f) and curtains (95f), but strictly below fullscreen games (700f) and modals (800f)
        buttonHint.setTranslationZ(260f);

        // Exact HUD visor cylindrical perspective curvature matching its horizontal location on screen
        float cam = ctx.getResources().getDisplayMetrics().density * (spatialOn ? 3200f : 8500f);
        buttonHint.setCameraDistance(cam);
        float nx = Math.max(-1f, Math.min(1f, (centerX / (float) Math.max(1, root.getWidth()) - 0.5f) * 2f));
        float pNx = Float.isNaN(lastParallaxNx) ? 0f : lastParallaxNx;
        float pNy = Float.isNaN(lastParallaxNy) ? 0f : lastParallaxNy;
        float rotY = spatialOn ? (-nx * 24f - pNx * 2.4f) : 0f;
        float rotX = spatialOn ? (11f - pNy * 1.6f) : 0f;
        buttonHint.setRotationY(rotY);
        buttonHint.setRotationX(rotX);

        buttonHint.setScaleX(0.92f);
        buttonHint.setScaleY(0.92f);
        buttonHint.setAlpha(0f);
        buttonHint.setVisibility(View.VISIBLE);
        buttonHint.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(180)
                .setDuration(PerformanceProfile.animationMs(ctx, 220))
                .setInterpolator(UiKit.EASE_IN_OUT)
                .start();
    }

    /**
     * Top-right VisionOS floating banner: notifies user of silent background updates or errors.
     * Automatically disappears after 10 seconds.
     */
    public void showUpdateBanner(final String title, final String message, final boolean isError) {
        showUpdateBanner(title, message, isError, null);
    }

    /**
     * Top-right VisionOS floating banner: notifies user of silent background updates or errors.
     * Automatically disappears after 15 seconds. If unattended on a sleeping TV, allows returning to standby.
     */
    public static class AnimatedArrowView extends View {
        private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path arrowPath = new android.graphics.Path();
        private float bounceY = 0f;
        private android.animation.ValueAnimator anim;

        public AnimatedArrowView(Context ctx) {
            super(ctx);
            circlePaint.setColor(Color.argb(45, 48, 209, 88));
            arrowPaint.setColor(Color.parseColor("#30D158"));
            arrowPaint.setStyle(Paint.Style.STROKE);
            arrowPaint.setStrokeWidth(UiKit.pxf(2.8f));
            arrowPaint.setStrokeCap(Paint.Cap.ROUND);
            arrowPaint.setStrokeJoin(Paint.Join.ROUND);

            anim = android.animation.ValueAnimator.ofFloat(0f, -UiKit.pxf(3.5f), 0f);
            anim.setDuration(1100);
            anim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            anim.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
            anim.addUpdateListener(a -> {
                bounceY = (float) a.getAnimatedValue();
                invalidate();
            });
        }

        public void setAlertMode(boolean alert) {
            if (alert) {
                circlePaint.setColor(Color.argb(50, 255, 69, 58));
                arrowPaint.setColor(Color.parseColor("#FF453A"));
            } else {
                circlePaint.setColor(Color.argb(45, 48, 209, 88));
                arrowPaint.setColor(Color.parseColor("#30D158"));
            }
            invalidate();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (anim != null) anim.cancel();
        }

        /** Bounces only while it can be seen: a hidden banner must not keep the screen redrawing. */
        @Override
        public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            if (anim == null) return;
            if (visible && !anim.isStarted()) anim.start();
            else if (!visible && anim.isStarted()) anim.cancel();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            float r = Math.min(w, h) / 2f;
            canvas.drawCircle(w / 2f, h / 2f, r, circlePaint);

            arrowPath.reset();
            float cx = w / 2f;
            float cy = h / 2f + bounceY;
            float span = r * 0.44f;
            arrowPath.moveTo(cx - span, cy + span * 0.35f);
            arrowPath.lineTo(cx, cy - span * 0.5f);
            arrowPath.lineTo(cx + span, cy + span * 0.35f);

            arrowPath.moveTo(cx, cy - span * 0.5f);
            arrowPath.lineTo(cx, cy + span * 0.85f);

            canvas.drawPath(arrowPath, arrowPaint);
        }
    }

    public void showUpdateBanner(final String title, final String message, final boolean isError, final Runnable onDismiss) {
        if (root == null) return;
        this.updateBannerOnDismiss = onDismiss;
        root.post(() -> {
            if (updateBanner == null) {
                buildUpdateBanner();
            }
            root.removeCallbacks(dismissUpdateBannerRunnable);
            updateBannerTitle.setText(title);
            if (message != null && !message.isEmpty()) {
                updateBannerMessage.setText(message);
                updateBannerMessage.setVisibility(View.VISIBLE);
            } else {
                updateBannerMessage.setVisibility(View.GONE);
            }
            updateBannerArrow.setAlertMode(isError);
            updateBanner.setVisibility(View.VISIBLE);
            updateBanner.setAlpha(0f);
            updateBanner.setTranslationY(-UiKit.pxf(30));
            updateBanner.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(420)
                    .setInterpolator(UiKit.EASE_IN_OUT)
                    .withEndAction(this::startBannerPulse)
                    .start();
            root.postDelayed(dismissUpdateBannerRunnable, 15_000L); // 15 seconds popup
        });
    }

    private android.animation.ObjectAnimator bannerPulseAnim;

    private void startBannerPulse() {
        stopBannerPulse();
        if (updateBanner == null) return;
        bannerPulseAnim = android.animation.ObjectAnimator.ofFloat(updateBanner, "alpha", 1f, 0.65f, 1f);
        bannerPulseAnim.setDuration(1200);
        bannerPulseAnim.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        bannerPulseAnim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        bannerPulseAnim.start();
    }

    private void stopBannerPulse() {
        if (bannerPulseAnim != null) {
            bannerPulseAnim.cancel();
            bannerPulseAnim = null;
        }
        if (updateBanner != null) updateBanner.setAlpha(1f);
    }

    public void hideUpdateBanner() {
        stopBannerPulse();
        if (updateBanner == null || updateBanner.getVisibility() != View.VISIBLE) return;
        final Runnable cb = updateBannerOnDismiss;
        updateBannerOnDismiss = null;
        updateBanner.animate()
                .alpha(0f)
                .translationY(-UiKit.pxf(30))
                .setDuration(300)
                .withEndAction(() -> {
                    if (updateBanner != null) updateBanner.setVisibility(View.GONE);
                    if (cb != null) cb.run();
                })
                .start();
    }

    public void showNightModePrompt(final Runnable onAccept, final Runnable onDecline) {
        // Canceled per user request: night viewing prompt is disabled
    }

    public void hideNightModePrompt() {
        if (nightPromptView == null || nightPromptView.getVisibility() != View.VISIBLE) return;
        final Runnable decline = nightPromptOnDecline;
        nightPromptOnDecline = null;
        nightPromptView.animate()
                .alpha(0f)
                .translationX(UiKit.pxf(50))
                .setDuration(300)
                .withEndAction(() -> {
                    if (nightPromptView != null) nightPromptView.setVisibility(View.GONE);
                    if (decline != null) decline.run();
                })
                .start();
    }

    private void buildNightModePrompt(final Runnable onAccept, final Runnable onDecline) {
        nightPromptView = new LinearLayout(ctx);
        nightPromptView.setOrientation(LinearLayout.VERTICAL);
        nightPromptView.setGravity(Gravity.CENTER_HORIZONTAL);
        int padH = UiKit.px(24);
        int padV = UiKit.px(18);
        nightPromptView.setPadding(padH, padV, padH, padV);
        nightPromptView.setBackground(new Glass(nightPromptView, UiKit.pxf(20), Glass.Style.PANEL));
        nightPromptView.setTranslationZ(850f);
        nightPromptView.setElevation(UiKit.pxf(28));

        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView moonIcon = new ImageView(ctx);
        moonIcon.setImageResource(android.R.drawable.ic_lock_idle_alarm);
        moonIcon.setColorFilter(Color.parseColor("#F59E0B"), PorterDuff.Mode.SRC_IN);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(UiKit.px(24), UiKit.px(24));
        icLp.rightMargin = UiKit.px(10);
        topRow.addView(moonIcon, icLp);

        TextView title = UiKit.bold(ctx, 16, UiKit.INK);
        title.setText("Gece İzleme Modu");
        topRow.addView(title);
        nightPromptView.addView(topRow);

        TextView desc = UiKit.label(ctx, 13, UiKit.INK_DIM);
        desc.setText("Göz yormayan sıcak ton ve dengeli ses açılsın mı?");
        desc.setPadding(0, UiKit.px(6), 0, UiKit.px(14));
        nightPromptView.addView(desc);

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);

        // Evet button
        TextView btnYes = UiKit.bold(ctx, 14, Color.WHITE);
        btnYes.setText("  Evet  ");
        btnYes.setFocusable(true);
        btnYes.setClickable(true);
        btnYes.setPadding(UiKit.px(20), UiKit.px(8), UiKit.px(20), UiKit.px(8));
        final android.graphics.drawable.GradientDrawable yesBg = new android.graphics.drawable.GradientDrawable();
        yesBg.setCornerRadius(UiKit.pxf(14));
        yesBg.setColor(Color.parseColor("#34C759"));
        btnYes.setBackground(yesBg);
        btnYes.setOnFocusChangeListener((v, has) -> {
            yesBg.setColor(has ? Color.parseColor("#30D158") : Color.parseColor("#34C759"));
            UiKit.lift(v, has, 1.08f, 120);
        });
        btnYes.setOnClickListener(v -> {
            nightPromptOnDecline = null;
            hideNightModePrompt();
            if (onAccept != null) onAccept.run();
        });
        btnRow.addView(btnYes);

        // Spacer
        View spacer = new View(ctx);
        btnRow.addView(spacer, new LinearLayout.LayoutParams(UiKit.px(12), 1));

        // Hayır button
        TextView btnNo = UiKit.bold(ctx, 14, UiKit.INK_DIM);
        btnNo.setText("  Hayır  ");
        btnNo.setFocusable(true);
        btnNo.setClickable(true);
        btnNo.setPadding(UiKit.px(20), UiKit.px(8), UiKit.px(20), UiKit.px(8));
        final android.graphics.drawable.GradientDrawable noBg = new android.graphics.drawable.GradientDrawable();
        noBg.setCornerRadius(UiKit.pxf(14));
        noBg.setColor(Color.argb(40, 255, 255, 255));
        btnNo.setBackground(noBg);
        btnNo.setOnFocusChangeListener((v, has) -> {
            noBg.setColor(has ? Color.argb(90, 255, 255, 255) : Color.argb(40, 255, 255, 255));
            btnNo.setTextColor(has ? Color.WHITE : UiKit.INK_DIM);
            UiKit.lift(v, has, 1.08f, 120);
        });
        btnNo.setOnClickListener(v -> {
            hideNightModePrompt();
        });
        btnRow.addView(btnNo);

        nightPromptView.addView(btnRow);

        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL | Gravity.END);
        flp.setMargins(0, 0, UiKit.px(40), 0);
        root.addView(nightPromptView, flp);
    }

    public void applyNightViewingMode(boolean on) {
        if (environment != null) {
            environment.postInvalidate();
        }
    }

    private void buildUpdateBanner() {
        updateBanner = new LinearLayout(ctx);
        updateBanner.setOrientation(LinearLayout.HORIZONTAL);
        updateBanner.setGravity(Gravity.CENTER_VERTICAL);
        int padH = UiKit.px(24);
        int padV = UiKit.px(16);
        updateBanner.setPadding(padH, padV, padH, padV);
        updateBanner.setBackground(new Glass(updateBanner, UiKit.pxf(24), Glass.Style.PANEL));
        updateBanner.setTranslationZ(1200f);
        updateBanner.setElevation(UiKit.pxf(32));
        updateBanner.setFocusable(true);
        updateBanner.setClickable(true);
        updateBanner.setOnFocusChangeListener((v, has) -> {
            if (has) stopBannerPulse();
            UiKit.lift(v, has, 1.08f, 140);
        });
        updateBanner.setOnClickListener(v -> {
            stopBannerPulse();
            hideUpdateBanner();
            if (modal != null) {
                Panels.changelog(ctx, modal);
            }
        });

        updateBannerArrow = new AnimatedArrowView(ctx);
        int iconSize = UiKit.px(32);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSize, iconSize);
        iconLp.rightMargin = UiKit.px(14);
        updateBanner.addView(updateBannerArrow, iconLp);

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setGravity(Gravity.CENTER_VERTICAL);

        updateBannerTitle = UiKit.bold(ctx, 16, UiKit.INK);
        textCol.addView(updateBannerTitle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        updateBannerMessage = UiKit.label(ctx, 13, UiKit.INK_DIM);
        LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        msgLp.topMargin = UiKit.px(3);
        textCol.addView(updateBannerMessage, msgLp);

        updateBanner.addView(textCol, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        flp.setMargins(0, UiKit.px(28), UiKit.px(36), 0);
        root.addView(updateBanner, flp);
    }

    /** Header → shelf → dock, with the search field reachable from both sides. */
    private void wireFocus() {
        View.OnKeyListener toShelf = (v, keyCode, e) -> {
            if (e.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                shelf.requestFocus();
                return true;
            }
            return false;
        };
        logoButton.setOnKeyListener((v, keyCode, e) -> {
            if (e.getAction() == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                timeCol.requestFocus();
                return true;
            }
            return toShelf.onKey(v, keyCode, e);
        });
        timeCol.setOnKeyListener((v, keyCode, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                logoButton.requestFocus();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                search.requestFocus();
                return true;
            }
            return toShelf.onKey(v, keyCode, e);
        });
        for (int i = 0; i < headerButtons.length; i++) {
            final int idx = i;
            headerButtons[i].setOnKeyListener((v, keyCode, e) -> {
                if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    (idx == 0 ? micButton : headerButtons[idx - 1]).requestFocus();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (idx < headerButtons.length - 1) {
                        headerButtons[idx + 1].requestFocus();
                    } else {
                        listener.onControlCenter();
                    }
                    return true;
                }
                return toShelf.onKey(v, keyCode, e);
            });
        }
        search.setOnKeyListener((v, keyCode, e) -> {
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (e.getAction() == KeyEvent.ACTION_UP) keyboard.show(search);
                return true;
            }
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                timeCol.requestFocus();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                micButton.requestFocus();
                return true;
            }
            return toShelf.onKey(v, keyCode, e);
        });
        micButton.setOnKeyListener((v, keyCode, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                search.requestFocus();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                headerButtons[0].requestFocus();
                return true;
            }
            return toShelf.onKey(v, keyCode, e);
        });
    }

    private static final class SignatureRevealView extends View {
        private final Bitmap bmp;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF dst = new RectF();
        private float reveal = 0f;

        SignatureRevealView(Context ctx) {
            super(ctx);
            this.bmp = Brand.tinted(ctx, Color.parseColor("#E6EAF0"), UiKit.px(240));
            setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }

        void setReveal(float p) {
            float clamped = Math.max(0f, Math.min(1f, p));
            if (Math.abs(clamped - reveal) < 0.002f) return;
            reveal = clamped;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (bmp == null || bmp.isRecycled() || reveal <= 0.005f) return;
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float aspect = bmp.getWidth() / (float) Math.max(1, bmp.getHeight());
            float dh = h;
            float dw = dh * aspect;
            if (dw > w) {
                dw = w;
                dh = dw / Math.max(0.01f, aspect);
            }
            float left = (w - dw) * 0.5f;
            float top = (h - dh) * 0.5f;
            dst.set(left, top, left + dw, top + dh);
            canvas.save();
            canvas.clipRect(left, 0f, left + dw * reveal, h);
            paint.setAlpha(Math.min(230, Math.round(230f * Math.min(1f, reveal * 1.4f))));
            canvas.drawBitmap(bmp, null, dst, paint);
            canvas.restore();
        }
    }

    private static final class SplashLogoLayout extends LinearLayout {
        private float sheenProgress = -1f;
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        SplashLogoLayout(Context ctx) {
            super(ctx);
            setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }

        void setSheenProgress(float p) {
            this.sheenProgress = p;
            invalidate();
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            if (sheenProgress >= -0.25f && sheenProgress <= 1.25f) {
                int w = getWidth(), h = getHeight();
                float bandW = UiKit.pxf(110);
                float totalSpan = w + bandW * 2f + h * 0.40f;
                float startX = totalSpan * sheenProgress - bandW - h * 0.40f;
                sheenPaint.setShader(new LinearGradient(
                        startX, 0,
                        startX + bandW, h,
                        new int[]{
                                Color.TRANSPARENT,
                                Color.argb(26, 255, 255, 255),
                                Color.argb(150, 255, 255, 255),
                                Color.argb(26, 255, 255, 255),
                                Color.TRANSPARENT
                        },
                        new float[]{0f, 0.34f, 0.50f, 0.66f, 1f},
                        Shader.TileMode.CLAMP
                ));
                sheenPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
                canvas.drawRect(0, 0, w, h, sheenPaint);
                sheenPaint.setXfermode(null);
                sheenPaint.setShader(null);
            }
        }
    }

    /**
     * Photorealistic 3D extruded cinema wordmark ("Cine" in brushed platinum, "TV" in Brand.TV_RED):
     * renders multi-slice 3D metallic depth extrusion, soft studio drop shadow, subtle crimson
     * optical bloom behind "TV", and glossy studio-lit top bevel gradients.
     */
    private static final class SplashWordmarkView extends View {
        private final android.text.TextPaint tp = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final android.text.TextPaint glowTp = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        private float cineW, tvW, textBaseline, startX, textH;
        private LinearGradient platinumFace, crimsonFace;
        private int cachedH = -1;

        SplashWordmarkView(Context ctx) {
            super(ctx);
            android.graphics.Typeface tf = FontManager.getBlack(ctx);
            float sz = UiKit.pxf(92f);
            tp.setTypeface(tf);
            tp.setTextSize(sz);
            tp.setLetterSpacing(0.025f);
            glowTp.setTypeface(tf);
            glowTp.setTextSize(sz);
            glowTp.setLetterSpacing(0.025f);
            setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            Paint.FontMetrics fm = tp.getFontMetrics();
            float cw = tp.measureText("Cine");
            float tw = tp.measureText("TV");
            int padX = UiKit.px(28);
            int padY = UiKit.px(22);
            int w = Math.round(cw + tw) + padX * 2;
            int h = Math.round(fm.descent - fm.ascent) + padY * 2;
            setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
        }

        private void ensureMetrics(int w, int h) {
            if (h == cachedH && platinumFace != null) return;
            cachedH = h;
            Paint.FontMetrics fm = tp.getFontMetrics();
            cineW = tp.measureText("Cine");
            tvW = tp.measureText("TV");
            startX = (w - (cineW + tvW)) * 0.5f;
            textH = fm.descent - fm.ascent;
            textBaseline = (h - textH) * 0.5f - fm.ascent;

            float topY = textBaseline + fm.ascent;
            float botY = textBaseline + fm.descent;
            platinumFace = new LinearGradient(0f, topY, 0f, botY,
                    new int[]{0xFFFFFFFF, 0xFFF1F5F9, 0xFFCBD5E1, 0xFFE2E8F0},
                    new float[]{0f, 0.36f, 0.78f, 1f}, Shader.TileMode.CLAMP);
            crimsonFace = new LinearGradient(0f, topY, 0f, botY,
                    new int[]{0xFFFF5252, Brand.TV_RED, 0xFFCC1016, 0xFFE6191E},
                    new float[]{0f, 0.34f, 0.80f, 1f}, Shader.TileMode.CLAMP);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            ensureMetrics(w, h);

            float tvX = startX + cineW;
            // 1. Deep studio floor-cast shadow + restrained Brand.TV_RED rear bloom behind "TV"
            glowTp.setColor(Color.argb(190, 0, 0, 0));
            glowTp.setShadowLayer(UiKit.pxf(22f), UiKit.pxf(3f), UiKit.pxf(12f), Color.argb(210, 0, 0, 0));
            canvas.drawText("Cine", startX, textBaseline, glowTp);
            canvas.drawText("TV", tvX, textBaseline, glowTp);

            glowTp.setColor(Color.argb(120, 255, 30, 30));
            glowTp.setShadowLayer(UiKit.pxf(26f), 0f, 0f, Color.argb(165, 255, 30, 30));
            canvas.drawText("TV", tvX, textBaseline, glowTp);
            glowTp.clearShadowLayer();

            // 2. Real 3D beveled metallic extrusion slices receding downward-right
            int layers = 7;
            float stepX = UiKit.pxf(0.45f);
            float stepY = UiKit.pxf(0.95f);
            tp.setShader(null);
            for (int i = layers; i >= 1; i--) {
                float frac = i / (float) layers;
                float ox = stepX * i;
                float oy = stepY * i;
                int metal = Math.round(52f - 34f * frac);
                tp.setColor(Color.rgb(metal, metal + 1, metal + 5));
                canvas.drawText("Cine", startX + ox, textBaseline + oy, tp);

                int r = Math.round(146f - 86f * frac);
                int g = Math.round(14f - 10f * frac);
                int b = Math.round(18f - 12f * frac);
                tp.setColor(Color.rgb(r, g, b));
                canvas.drawText("TV", tvX + ox, textBaseline + oy, tp);
            }

            // 3. Subtle upper specular bevel catchlight (top edge highlight)
            float bevelOff = Math.max(0.8f, UiKit.pxf(1.0f));
            tp.setColor(Color.argb(125, 255, 255, 255));
            canvas.drawText("Cine", startX, textBaseline - bevelOff, tp);
            tp.setColor(Color.argb(135, 255, 165, 165));
            canvas.drawText("TV", tvX, textBaseline - bevelOff, tp);

            // 4. Primary glossy studio-lit front face
            tp.setShader(platinumFace);
            canvas.drawText("Cine", startX, textBaseline, tp);
            tp.setShader(crimsonFace);
            canvas.drawText("TV", tvX, textBaseline, tp);
            tp.setShader(null);
        }
    }

    /** Single photorealistic Hollywood 3D cinema studio loader matching CineTV's crimson & obsidian identity. */
    private static FrameLayout buildSplash(Context ctx) {
        FrameLayout f = new FrameLayout(ctx);
        f.setBackgroundColor(Color.parseColor("#040406"));
        f.setVisibility(View.GONE);
        f.setClickable(true);

        // Child 0: 60fps photorealistic 3D Hollywood studio stage (crimson backlight, volumetric beams, 3D floor & 3D gimbal rings)
        CinematicSplashView cinema = new CinematicSplashView(ctx);
        f.addView(cinema, match());

        // Child 1: Unified 3D sculpted centerpiece lockup
        LinearLayout stage = new LinearLayout(ctx);
        stage.setOrientation(LinearLayout.VERTICAL);
        stage.setGravity(Gravity.CENTER);
        stage.setCameraDistance(ctx.getResources().getDisplayMetrics().density * 9000f);

        SignatureRevealView sig = new SignatureRevealView(ctx);
        LinearLayout.LayoutParams sigLp = new LinearLayout.LayoutParams(UiKit.px(164), UiKit.px(64));
        sigLp.gravity = Gravity.CENTER_HORIZONTAL;
        sigLp.bottomMargin = UiKit.px(6);
        stage.addView(sig, sigLp);

        SplashLogoLayout wordBox = new SplashLogoLayout(ctx);
        wordBox.setOrientation(LinearLayout.VERTICAL);
        wordBox.setGravity(Gravity.CENTER);

        SplashWordmarkView word = new SplashWordmarkView(ctx);
        LinearLayout.LayoutParams wordLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wordLp.gravity = Gravity.CENTER_HORIZONTAL;
        wordBox.addView(word, wordLp);

        LinearLayout.LayoutParams wordBoxLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wordBoxLp.gravity = Gravity.CENTER_HORIZONTAL;
        stage.addView(wordBox, wordBoxLp);

        View rule = new View(ctx);
        android.graphics.drawable.GradientDrawable ruleGrad = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{
                        Color.TRANSPARENT,
                        Color.argb(95, 226, 232, 240),
                        Color.argb(235, 255, 30, 30),
                        Color.argb(95, 226, 232, 240),
                        Color.TRANSPARENT
                });
        rule.setBackground(ruleGrad);
        LinearLayout.LayoutParams ruleLp = new LinearLayout.LayoutParams(UiKit.px(148), Math.max(2, UiKit.px(2)));
        ruleLp.gravity = Gravity.CENTER_HORIZONTAL;
        ruleLp.topMargin = UiKit.px(8);
        ruleLp.bottomMargin = UiKit.px(12);
        stage.addView(rule, ruleLp);

        TextView credit = UiKit.label(ctx, 16, Color.parseColor("#CBD5E1"));
        credit.setGravity(Gravity.CENTER);
        credit.setText("by " + Brand.AUTHOR);
        credit.setLetterSpacing(0.22f);
        credit.setShadowLayer(UiKit.pxf(12f), 0f, UiKit.pxf(2f), Color.argb(180, 0, 0, 0));
        LinearLayout.LayoutParams creditLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        creditLp.gravity = Gravity.CENTER_HORIZONTAL;
        stage.addView(credit, creditLp);

        if (!com.cinetv.launcher.service.Integrity.isGenuine(ctx)) {
            TextView note = UiKit.label(ctx, 20, Brand.TV_RED);
            note.setText(R.string.unofficial);
            note.setGravity(Gravity.CENTER);
            note.setPadding(0, UiKit.px(26), 0, 0);
            note.setMaxWidth(UiKit.px(1000));
            stage.addView(note);
        }

        cinema.setSheenListener(wordBox::setSheenProgress);
        cinema.setStageMotionListener((scale, rotY, ty) -> {
            stage.setScaleX(scale);
            stage.setScaleY(scale);
            stage.setRotationY(rotY);
            stage.setTranslationY(ty);
        });
        f.addView(stage, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        return f;
    }

    /** The signature is written left to right, "CineTV" types itself in, then "by Alptuğ Dağ" rises. */
    /** The first-run tour: CineTV's best parts, each card pointing at its place on Home. */
    /** Shows the quick "Nuvio'da Ara" handoff button beside the shelf title during active searches. */
    public void showNuvioSearchAction(String query, int nuvioLinkedCount) {
        activeNuvioSearchQuery = query == null ? "" : query.trim();
        if (nuvioSearchBtn == null) return;
        if (activeNuvioSearchQuery.isEmpty()) {
            hideNuvioSearchAction();
            return;
        }
        boolean tr = "tr".equals(Locale.getDefault().getLanguage());
        String label = nuvioLinkedCount > 0
                ? (tr ? ("Nuvio (" + nuvioLinkedCount + ") · Nuvio'da Aç ↗") : ("Nuvio (" + nuvioLinkedCount + ") · Open in Nuvio ↗"))
                : (tr ? "Nuvio'da Ara ↗" : "Search in Nuvio ↗");
        nuvioSearchBtn.setText(label);
        if (nuvioSearchBtn.getVisibility() != View.VISIBLE) {
            nuvioSearchBtn.setVisibility(View.VISIBLE);
            MotionChoreographer.enterRiseScale(nuvioSearchBtn, 40, 280, 12f, 0.94f, MotionChoreographer.SPRING_SNAPPY);
        }
    }

    public void hideNuvioSearchAction() {
        activeNuvioSearchQuery = "";
        if (nuvioSearchBtn != null && nuvioSearchBtn.getVisibility() == View.VISIBLE) {
            nuvioSearchBtn.setVisibility(View.GONE);
        }
    }

    /** Any key during the intro skips it. True when it was showing. */
    public boolean skipSplash() {
        if (splash == null || splash.getVisibility() != View.VISIBLE || splash.getAlpha() < 0.05f) return false;
        splashHeld = false;
        dismissSplashAnimated(true);
        return true;
    }

    public TourView.Step[] tourSteps() {
        View phone = headerButtons[1], gear = headerButtons[headerButtons.length - 1], inputs = headerButtons[3];
        boolean tr = "tr".equals(java.util.Locale.getDefault().getLanguage());
        String remoteUrl = com.cinetv.launcher.remote.RelayHost.pairingUrl(ctx, "remote");
        String partyUrl = com.cinetv.launcher.remote.RelayHost.pairingUrl(ctx, "party");
        String tmdbQr = "https://www.themoviedb.org/settings/api";
        String geminiQr = "https://aistudio.google.com/apikey";
        String mdbQr = "https://mdblist.com/preferences/";

        String ch1 = tr ? "BÖLÜM 1 · KARŞILAMA" : "CHAPTER 1 · WELCOME";
        String ch2 = tr ? "BÖLÜM 2 · 3D DVD VİTRİNİ" : "CHAPTER 2 · 3D DVD VITRINE";
        String ch3 = tr ? "BÖLÜM 3 · ARAMA & GAMZE ASİSTAN" : "CHAPTER 3 · SEARCH & GAMZE AI";
        String ch4 = tr ? "BÖLÜM 4 · KİMLİK & API ANAHTARLARI" : "CHAPTER 4 · IDENTITY & API KEYS";
        String ch5 = tr ? "BÖLÜM 5 · CINESUB SAHNE ZEKASI" : "CHAPTER 5 · CINESUB SCENE AI";
        String ch6 = tr ? "BÖLÜM 6 · TELEFON & AKILLI EV" : "CHAPTER 6 · PHONE & SMART HOME";
        String ch7 = tr ? "BÖLÜM 7 · UYGULAMALAR & CINEPARTY" : "CHAPTER 7 · APPS & CINEPARTY";
        String ch8 = tr ? "BÖLÜM 8 · AYARLAR & PERFORMANS" : "CHAPTER 8 · SETTINGS & PERFORMANCE";

        String viewerName = com.cinetv.launcher.ai.GamzeMemory.name(ctx);
        CharSequence welcomeStatus = (viewerName != null && !viewerName.isEmpty())
                ? nameStatus(tr ? ("Kayıtlı hitap adı: " + viewerName + " ✓") : ("Registered viewer name: " + viewerName + " ✓"), true)
                : nameStatus(tr ? "Hitap adı: Ayarlar'dan eklenebilir" : "Viewer name: can be set in Settings", false);

        return new TourView.Step[]{
                new TourView.Step(null, R.string.tour_welcome_t, R.string.tour_welcome, welcomeStatus, ch1,
                        tr ? "Kumandada ▲/▼ tuşlarıyla 3 adım atlayabilir, Sarı Tuş ile Gamze'nin sesli anlatımını açıp kapatabilirsin."
                           : "Use ▲/▼ to jump 3 steps, or press the Yellow Key to toggle Gamze's voice narration.",
                        remoteUrl, tr ? "Telefon Kumandası QR" : "Phone Remote QR"),
                new TourView.Step(shelf, R.string.tour_shelf_t, R.string.tour_shelf, null, ch2,
                        tr ? "Üst bardaki Yenile simgesi veya Ayarlar › Vitrini Yenile ile 15 küratörlü kategori arasında gezebilirsin."
                           : "Use the Refresh button in the top bar to cycle through 15 curated cinema categories.",
                        null, null),
                new TourView.Step(shelf, R.string.tour_dvd_t, R.string.tour_dvd, null, ch2,
                        tr ? "Kutu açıkken ▲/▼ ile bilgi kitapçığını ve künye sayfalarını çevirebilir, ▶ ile tam ekran fragman açabilirsin."
                           : "While a DVD is open, press ▲/▼ to flip through booklet pages or ▶ for the fullscreen trailer.",
                        null, null),
                new TourView.Step(shelf, R.string.tour_similar_t, R.string.tour_similar, null, ch2,
                        tr ? "Kumandadaki SARI tuş: Odaktaki filmin benzerlerini vitrinde anında listeler!"
                           : "Remote YELLOW key: Instantly lists movies similar to the focused film on the shelf!",
                        null, null),
                new TourView.Step(gear, R.string.tour_trailers_t, R.string.tour_trailers, null, ch2,
                        tr ? "DVD içindeki fragman sesi yumuşak geçişle (crossfade) duyulur; Ayarlar › Fragman Sesi ile sessize alınabilir."
                           : "In-case trailer audio fades in smoothly and can be muted anytime in Settings › Trailer Audio.",
                        null, null),
                new TourView.Step(search, R.string.tour_search_t, R.string.tour_search, null, ch3,
                        tr ? "Doğal dilde ruh hâli, konu, yönetmen veya dönem yaz: vitrin saniyeler içinde o seçkiyle dolar."
                           : "Type any mood, plot description, director, or era: the shelf transforms into your custom selection.",
                        null, null),
                new TourView.Step(micButton, R.string.tour_voice_t, R.string.tour_voice, null, ch3,
                        tr ? "Kumandanın Mikrofon tuşuna herhangi bir uygulamadayken bas: içerik duraklatılır ve Gamze seni dinler."
                           : "Press the remote's Mic key from any app: playback pauses automatically while Gamze listens.",
                        null, null),
                new TourView.Step(micButton, R.string.tour_gamze_social_t, R.string.tour_gamze_social, null, ch3,
                        tr ? "Gamze'ye 'Çocuklarla izliyoruz' veya 'Eşimle izleyeceğiz' demen yeterli; önerileri anında uyarlar."
                           : "Tell Gamze who is watching with you and she adapts recommendations to the room.",
                        null, null),
                new TourView.Step(gear, R.string.tour_ai_t, R.string.tour_ai,
                        keyStatus(com.cinetv.launcher.ai.LlmClient.isConfigured(ctx)), ch4,
                        tr ? "Sağdaki QR kodu telefonunla okutarak ücretsiz yapay zekâ API anahtarını saniyeler içinde alabilirsin."
                           : "Scan the QR code on the right with your phone to get a free AI API key.",
                        geminiQr, tr ? "Yapay Zekâ API QR" : "AI API QR"),
                new TourView.Step(gear, R.string.tour_tmdb_t, R.string.tour_tmdb,
                        keyStatus(com.cinetv.launcher.service.MovieCatalog.hasTmdb(ctx)), ch4,
                        tr ? "Hem TMDB v3 API Anahtarı (32 karakter) hem de v4 Okuma Jetonu (eyJ...) otomatik olarak tanınır."
                           : "Both TMDB v3 API Keys and v4 Read Access Tokens (eyJ...) are automatically recognized.",
                        tmdbQr, tr ? "TMDB Anahtarı QR" : "TMDB Key QR"),
                new TourView.Step(gear, R.string.tour_mdb_t, R.string.tour_mdb,
                        keyStatus(com.cinetv.launcher.service.SecretStore.has(ctx, com.cinetv.launcher.service.SecretStore.MDBLIST_KEY)), ch4,
                        tr ? "MDBList anahtarı DVD kapaklarının içine IMDb ve Rotten Tomatoes puanlarını ekler."
                           : "An MDBList key adds IMDb and Rotten Tomatoes scores inside opened DVD cases.",
                        mdbQr, tr ? "MDBList API QR" : "MDBList API QR"),
                new TourView.Step(gear, R.string.tour_cinesub_t, R.string.tour_cinesub, null, ch5,
                        tr ? "Kısayol: Film izlerken kumandada SARI TUŞ'a bas. ◀ ▶ ile detaylar arasında gez, OK ile derinleştir."
                           : "Shortcut: Press the YELLOW KEY during playback. Use ◀ ▶ to switch items, OK for deep context.",
                        null, null),
                new TourView.Step(gear, R.string.tour_cinesub_ambient_t, R.string.tour_cinesub_ambient, null, ch5,
                        tr ? "Tetiklenmeden otomatik çalışır! Oyuncu, çekim yeri, saat/araba modeli, tablo ve altyazı göndermelerini yakalar."
                           : "Runs automatically by default! Detects actors, locations, cars/watches, paintings, and subtitle idioms.",
                        null, null),
                new TourView.Step(gear, R.string.tour_spatial_t, R.string.tour_spatial, null, ch5,
                        tr ? "AirPods bağlandığında kafa takipli uzamsal ses ve gürültü kontrolü ekran üstü panelden yönetilir."
                           : "When AirPods connect, spatial audio and noise control appear in an on-screen overlay.",
                        null, null),
                new TourView.Step(gear, R.string.tour_acoustics_t, R.string.tour_acoustics, null, ch5,
                        tr ? "Ayarlar › Oda Akustiği ile oturduğun koltuktan telefon mikrofonuyla 10 bant EQ kalibrasyonu yapabilirsin."
                           : "Calibrate the TV's 10-band EQ from your couch using your phone's microphone in Settings.",
                        null, null),
                new TourView.Step(gear, R.string.tour_night_t, R.string.tour_night, null, ch5,
                        tr ? "23:00–05:00 arası göz yormayan kehribar ışık ve fısıltı ses dengelemesi devreye girer."
                           : "Between 23:00 and 05:00, warm amber light and dynamic whisper audio leveling protect night viewing.",
                        null, null),
                new TourView.Step(null, R.string.tour_allow_t, R.string.tour_allow, null, ch6,
                        tr ? "'Her zaman izin ver' kutusunu işaretlemek, telefon kumandasının ve CineSUB ekran yakalamanın kesintisiz çalışmasını sağlar."
                           : "Ticking 'Always allow' keeps the phone remote and CineSUB screen capture working across every app.",
                        null, null),
                new TourView.Step(phone, R.string.tour_phone_t, R.string.tour_phone, null, ch6,
                        tr ? "Sağdaki QR kodu telefon kameranla okut: klavyeyle API anahtarı yapıştırabilir, touchpad ve sesli arama kullanabilirsin."
                           : "Scan the QR code to use your phone as a touchpad remote, keyboard for pasting API keys, and voice mic.",
                        remoteUrl, tr ? "Telefon Kumandası QR" : "Phone Remote QR"),
                new TourView.Step(phone, R.string.tour_smarthome_t, R.string.tour_smarthome, null, ch6,
                        tr ? "Aynı Wi-Fi ağında Siri, Google Home veya Alexa ile CineTV sahnelerini sesle tetikleyebilirsin."
                           : "Trigger CineTV scenes by voice over your home Wi-Fi using Siri Shortcuts, Google Home, or Alexa.",
                        null, null),
                new TourView.Step(phone, R.string.tour_cast_t, R.string.tour_cast, null, ch6,
                        tr ? "Telefon kumandasındaki Yayınla sekmesine herhangi bir film/video sayfası linki yapıştır: reklamları atlayıp TV'de açar."
                           : "Paste any video or film page link in the phone remote's Cast tab to play it directly on the TV.",
                        null, null),
                new TourView.Step(inputs, R.string.tour_inputs_t, R.string.tour_inputs, null, ch7,
                        tr ? "HDMI cihazların (PS5, Apple TV, Uydu) kendi adlarıyla listelenir; Canlı TV kutucuğu doğrudan kanalları açar."
                           : "HDMI devices appear by their real CEC names, and Live TV opens your tuner or set-top box directly.",
                        null, null),
                new TourView.Step(apps.dockView(), R.string.tour_apps_t, R.string.tour_apps, null, ch7,
                        tr ? "Bir uygulamanın üzerinde OK'a basılı tutarak sırasını değiştirebilir, gizleyebilir veya kaldırabilirsin."
                           : "Hold OK on any app tile to reorder, hide, or uninstall it.",
                        null, null),
                new TourView.Step(apps.dockView(), R.string.tour_party_games_t, R.string.tour_party_games, null, ch7,
                        tr ? "Misafirlerin sağdaki QR kodu telefonlarıyla okutarak uygulama indirmeden anında oyuna katılabilir."
                           : "Friends scan the QR code with their phones to join multiplayer living-room games with zero app install.",
                        partyUrl, tr ? "CineParty Lobi QR" : "CineParty Lobby QR"),
                new TourView.Step(apps.dockView(), R.string.tour_quiz_t, R.string.tour_quiz, null, ch7,
                        tr ? "Gamze soruları sesli okur; herkes telefonundan yanıtlar, kazanan bu gecenin filmini seçer!"
                           : "Gamze hosts and reads questions aloud while everyone answers from their phones.",
                        null, null),
                new TourView.Step(apps.dockView(), R.string.tour_roulette_t, R.string.tour_roulette, null, ch7,
                        tr ? "Ne izleyeceğinize karar veremediğinizde 6 film arasından heyecanlı eleme yapar."
                           : "Eliminates 5 out of 6 contender films round by round when the room can't decide what to watch.",
                        null, null),
                new TourView.Step(apps.dockView(), R.string.tour_sessiz_t, R.string.tour_sessiz, null, ch7,
                        tr ? "Yasaklı 5 kelimeyi kullanmadan filmi anlat; salon telefonlarından tahmin etsin."
                           : "Describe the film without saying Gamze's 5 forbidden words while the room guesses on their phones.",
                        null, null),
                new TourView.Step(gear, R.string.tour_sounds_t, R.string.tour_sounds, null, ch8,
                        tr ? "Arayüz ve oyun seslerini Ayarlar › Sinema Deneyimi altından dilediğin zaman özelleştirebilirsin."
                           : "Customize UI and game acoustic effects anytime under Settings › Cinema Experience.",
                        null, null),
                new TourView.Step(gear, R.string.tour_settings_t, R.string.tour_settings, null, ch8,
                        tr ? "Dişli simgesine tek basış CineTV Ayarları'nı, basılı tutmak ise TV'nin kendi sistem ayarlarını açar."
                           : "A single press on the gear opens CineTV Settings; holding it opens the TV's native Android settings.",
                        null, null),
                new TourView.Step(gear, R.string.tour_perf_t, R.string.tour_perf, null, ch8,
                        tr ? "CineTV her güncellemede donanımını (SoC, RAM, kodek, ağ) arka planda tarayıp en ideal ayarları otomatik uygular."
                           : "On every update, CineTV benchmarks your SoC, RAM, codecs, and network in the background to auto-tune.",
                        null, null),
                new TourView.Step(null, R.string.tour_saver_t, R.string.tour_saver, null, ch8,
                        tr ? "OLED/LED panel koruma için 35mm sinema kareleri ve unutulmaz replikler 5 dakika boşta kalınca başlar."
                           : "After 5 idle minutes, 35mm cinema stills and quotes protect your OLED/LED panel.",
                        null, null),
                new TourView.Step(logoButton, R.string.tour_done_t, R.string.tour_done, null, ch8,
                        tr ? "Sol üstteki Alptuğ Dağ imzasına tıklayarak yaratıcı sayfasını ve 'Sessiz' kısa filmini açabilirsin. İyi seyirler!"
                           : "Click the Alptuğ Dağ signature at the top-left anytime to watch the short film 'Sessiz'. Enjoy!",
                        null, null)};
    }

    private CharSequence nameStatus(String text, boolean set) {
        android.text.SpannableString s = new android.text.SpannableString(text);
        s.setSpan(new android.text.style.ForegroundColorSpan(Color.parseColor(set ? "#4ADE80" : "#FBBF24")), 0, s.length(), 0);
        s.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, s.length(), 0);
        return s;
    }

    /** "On this TV: entered ✓" in green, or "not entered yet" in amber. */
    private CharSequence keyStatus(boolean set) {
        android.text.SpannableString s = new android.text.SpannableString(ctx.getString(set ? R.string.tour_key_set : R.string.tour_key_missing));
        s.setSpan(new android.text.style.ForegroundColorSpan(Color.parseColor(set ? "#4ADE80" : "#FBBF24")), 0, s.length(), 0);
        s.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, s.length(), 0);
        return s;
    }

    /** Trailer moments are switched in Settings; a trailer playing now stops when they are switched off. */
    public void setTrailerMode(boolean on) {
        if (!on) trailer.stop();
    }
    /** Prepares progressive staged entrance on startup (background frame 0 -> apps -> shelf -> dvd cases). */
    public void prepareStagedStartup() {
        if (apps != null && apps.dockView() != null) {
            apps.dockView().setAlpha(0f);
            apps.dockView().setTranslationY(UiKit.pxf(24f));
        }
        if (shelfHeaderRow != null) {
            shelfHeaderRow.setAlpha(0f);
            shelfHeaderRow.setTranslationY(UiKit.pxf(20f));
        }
        if (stage != null) {
            stage.setAlpha(0f);
            stage.setTranslationY(UiKit.pxf(20f));
        }
        if (rail != null) {
            rail.setAlpha(0f);
            rail.setTranslationY(UiKit.pxf(16f));
        }
        if (shelf != null) {
            shelf.holdEntranceUntilReveal();
        }
    }

    public void animateAppsEntrance() {
        if (apps != null && apps.dockView() != null) {
            View dock = apps.dockView();
            dock.animate().cancel();
            dock.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(PerformanceProfile.animationMs(ctx, 380))
                    .setInterpolator(UiKit.EASE_IN_OUT)
                    .start();
        }
    }

    public void animateShelfEntrance(Runnable onComplete) {
        if (shelfHeaderRow != null) {
            shelfHeaderRow.animate().cancel();
            shelfHeaderRow.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(PerformanceProfile.animationMs(ctx, 420))
                    .setInterpolator(UiKit.EASE_IN_OUT)
                    .start();
        }
        if (stage != null) {
            stage.animate().cancel();
            stage.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(PerformanceProfile.animationMs(ctx, 420))
                    .setInterpolator(UiKit.EASE_IN_OUT)
                    .withEndAction(() -> {
                        if (onComplete != null) onComplete.run();
                    })
                    .start();
        }
        if (rail != null) {
            rail.animate().cancel();
            rail.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(PerformanceProfile.animationMs(ctx, 420))
                    .setInterpolator(UiKit.EASE_IN_OUT)
                    .start();
        }
        if (shelf != null) {
            shelf.playStagedEntrance();
        }
    }

    public void ensureEntranceSettled() {
        if (apps != null && apps.dockView() != null) {
            View dock = apps.dockView();
            dock.animate().cancel();
            dock.setAlpha(1f);
            dock.setTranslationY(0f);
        }
        if (shelfHeaderRow != null) {
            shelfHeaderRow.animate().cancel();
            shelfHeaderRow.setAlpha(1f);
            shelfHeaderRow.setTranslationY(0f);
        }
        if (stage != null) {
            stage.animate().cancel();
            stage.setAlpha(1f);
            stage.setTranslationY(0f);
        }
        if (shelfLabel != null) {
            shelfLabel.setVisibility(View.VISIBLE);
            shelfLabel.setAlpha(1f);
        }
        if (rail != null) {
            rail.animate().cancel();
            rail.setAlpha(1f);
            rail.setTranslationY(0f);
        }
        if (shelf != null) {
            shelf.playStagedEntrance();
        }
    }

    /** While true the opening stays up (a fresh shelf is being made); {@link #releaseSplash} lets it go. */
    private boolean splashHeld;
    private long splashStartedAt;
    private android.animation.ValueAnimator splashSigAnim;
    private android.animation.ValueAnimator splashSheenAnim;
    private final Runnable autoReleaseSplash = () -> {
        splashHeld = false;
        dismissSplashAnimated(false);
    };

    /** Launches the silky 100% native 60fps CineTV cinema opening (zero WebView jank, zero RAM spike). */
    public void showSplashHeld() {
        splashHeld = true;
        startNativeSplash(true);
    }

    public void showSplash() {
        splashHeld = false;
        startNativeSplash(false);
    }

    private void startNativeSplash(boolean held) {
        if (splash == null || MotionChoreographer.reduced(ctx)) {
            splashHeld = false;
            if (splash != null) splash.setVisibility(View.GONE);
            ensureEntranceSettled();
            return;
        }
        // If our single looping cinematic loader is already on screen, smoothly keep it running without restarting
        // so the viewer NEVER sees two loading animations back-to-back.
        boolean alreadyShowing = splash.getVisibility() == View.VISIBLE && splash.getAlpha() > 0.5f;
        splash.removeCallbacks(autoReleaseSplash);
        splash.removeCallbacks(splashSheenAgain);
        long maxHold = held ? 15500L : 2100L;
        if (alreadyShowing) {
            if (splash.getChildCount() >= 1 && splash.getChildAt(0) instanceof CinematicSplashView) {
                ((CinematicSplashView) splash.getChildAt(0)).startLoop();
            }
            splash.postDelayed(autoReleaseSplash, maxHold);
            return;
        }

        splashStartedAt = android.os.SystemClock.uptimeMillis();
        cancelSplashAnimators();
        splash.animate().cancel();
        splash.setAlpha(1f);
        splash.setScaleX(1f);
        splash.setScaleY(1f);
        splash.setTranslationY(0f);
        splash.setVisibility(View.VISIBLE);

        if (splash.getChildCount() >= 2) {
            View bg = splash.getChildAt(0);
            if (bg instanceof CinematicSplashView) {
                ((CinematicSplashView) bg).startLoop();
            }
            bg.animate().cancel();
            bg.setAlpha(0f);
            bg.animate()
                    .alpha(1f)
                    .setDuration(420)
                    .setInterpolator(MotionChoreographer.EASE_OUT_EXPO)
                    .start();

            View stageView = splash.getChildAt(1);
            if (stageView instanceof ViewGroup) {
                ViewGroup stage = (ViewGroup) stageView;
                if (stage.getChildCount() >= 4) {
                    View sigView = stage.getChildAt(0);
                    View wordBox = stage.getChildAt(1);
                    View rule = stage.getChildAt(2);
                    View credit = stage.getChildAt(3);

                    if (sigView instanceof SignatureRevealView) {
                        SignatureRevealView sig = (SignatureRevealView) sigView;
                        sig.setReveal(0f);
                        splashSigAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
                        splashSigAnim.setStartDelay(40);
                        splashSigAnim.setDuration(580);
                        splashSigAnim.setInterpolator(MotionChoreographer.EASE_OUT_EXPO);
                        splashSigAnim.addUpdateListener(a -> sig.setReveal((float) a.getAnimatedValue()));
                        splashSigAnim.start();
                    }

                    wordBox.animate().cancel();
                    wordBox.setAlpha(0f);
                    wordBox.setScaleX(0.92f);
                    wordBox.setScaleY(0.92f);
                    wordBox.setTranslationY(UiKit.pxf(14));
                    wordBox.animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .translationY(0f)
                            .setStartDelay(120)
                            .setDuration(560)
                            .setInterpolator(MotionChoreographer.EASE_OUT_EXPO)
                            .start();

                    rule.animate().cancel();
                    rule.setAlpha(0f);
                    rule.setScaleX(0f);
                    rule.animate()
                            .alpha(0.92f)
                            .scaleX(1f)
                            .setStartDelay(300)
                            .setDuration(460)
                            .setInterpolator(MotionChoreographer.EASE_OUT_EXPO)
                            .start();

                    credit.animate().cancel();
                    credit.setAlpha(0f);
                    credit.setTranslationY(UiKit.pxf(8));
                    credit.animate()
                            .alpha(0.90f)
                            .translationY(0f)
                            .setStartDelay(380)
                            .setDuration(460)
                            .setInterpolator(MotionChoreographer.EASE_OUT_EXPO)
                            .start();
                }
            }
        }
        // Hold through the fresh-shelf fetch window; releaseSplash() dismisses immediately once visible DVD cases bake.
        splash.postDelayed(autoReleaseSplash, maxHold);
    }

    private void cancelSplashAnimators() {
        if (splash != null && splash.getChildCount() >= 1 && splash.getChildAt(0) instanceof CinematicSplashView) {
            ((CinematicSplashView) splash.getChildAt(0)).stopLoop();
        }
        if (splashSigAnim != null) {
            splashSigAnim.cancel();
            splashSigAnim = null;
        }
        if (splashSheenAnim != null) {
            splashSheenAnim.cancel();
            splashSheenAnim = null;
        }
    }

    public void releaseSplash() {
        splashHeld = false;
        ensureEntranceSettled();
        if (splash == null || splash.getVisibility() != View.VISIBLE) return;
        long elapsed = android.os.SystemClock.uptimeMillis() - splashStartedAt;
        long minCinemaBeat = 1100L;
        if (elapsed < minCinemaBeat) {
            splash.removeCallbacks(autoReleaseSplash);
            splash.postDelayed(autoReleaseSplash, minCinemaBeat - elapsed);
        } else {
            dismissSplashAnimated(false);
        }
    }

    private void dismissSplashAnimated(boolean fast) {
        ensureEntranceSettled();
        if (splash == null || splash.getVisibility() != View.VISIBLE) return;
        splash.removeCallbacks(autoReleaseSplash);
        splash.removeCallbacks(splashSheenAgain);
        int dur = fast ? 160 : 380;
        MotionChoreographer.exitFadeScale(splash, dur, 1.032f, -6f, () -> {
            cancelSplashAnimators();
            splash.setVisibility(View.GONE);
        });
        if (!fast && content != null) {
            MotionChoreographer.enterRiseScale(content, 20, 360, 10f, 0.99f, MotionChoreographer.EASE_OUT_EXPO);
        }
    }

    public boolean splashHeld() {
        return splashHeld && splash != null && splash.getVisibility() == View.VISIBLE;
    }

    /** The opening is on screen (held or playing). */
    public boolean splashShowing() {
        return splash != null && splash.getVisibility() == View.VISIBLE && splash.getAlpha() > 0.05f;
    }

    /** Kept for callback cancellation symmetry; sheen is continuously driven by CinematicSplashView. */
    private final Runnable splashSheenAgain = () -> {};

    public boolean isSearchOrInputFocused() {
        return (search != null && search.hasFocus()) || (keyboard != null && keyboard.isShowing());
    }

    public void focusHeader() {
        search.requestFocus();
    }

    public void focusLogo() {
        logoButton.requestFocus();
    }

    /** Applies or removes the HUD visor curvature of the header and spreads spatial 3D across overlays (excluding the showcase and DVD boxes). */
    public void applySpatial(boolean on) {
        this.spatialOn = on;
        float cam = ctx.getResources().getDisplayMetrics().density * (on ? 3200f : 8500f);
        View[] groups = {leftGroup, searchBox, rightGroup};
        float[][] rot = {{24f, 11f}, {0f, 11f}, {-24f, 11f}};
        float[] z = {UiKit.pxf(18), UiKit.pxf(26), UiKit.pxf(18)};
        for (int i = 0; i < groups.length; i++) {
            groups[i].setCameraDistance(cam);
            groups[i].animate()
                    .rotationY(on ? rot[i][0] : 0f)
                    .rotationX(on ? rot[i][1] : 0f)
                    .translationZ(on ? z[i] : 0f)
                    .setDuration(PerformanceProfile.animationMs(ctx, 320))
                    .setInterpolator(UiKit.EASE_IN_OUT)
                    .start();
        }
        if (shelfLabel != null) {
            shelfLabel.animate().cancel();
            shelfLabel.setRotationX(0f);
            shelfLabel.setRotationY(0f);
            shelfLabel.setTranslationX(0f);
            shelfLabel.setTranslationY(0f);
            shelfLabel.setTranslationZ(220f);
        }
        aiCard.setCameraDistance(cam);
        aiCard.setRotationX(on ? 7.5f : 0f);
        aiCard.setTranslationZ(on ? UiKit.pxf(38) : 0f);
        if (buttonHint != null) {
            buttonHint.setCameraDistance(cam);
            buttonHint.setRotationX(on ? 11f : 0f);
            buttonHint.setTranslationZ(260f);
        }
        moveHint.setCameraDistance(cam);
        moveHint.setRotationX(on ? -8f : 0f);
        moveHint.setTranslationZ(on ? UiKit.pxf(34) : 0f);
        shelf.setSpatial(false);
        apps.setSpatial(on);
        keyboard.setSpatial(on);
        modal.setSpatial(on);
    }

    private float lastParallaxNx = Float.NaN, lastParallaxNy = Float.NaN;
    private final float[] parallaxTmp = new float[2];

    /**
     * Multi-plane 3D optical parallax across the entire Home stage as focus moves.
     * Active by default (subtle depth shift + gentle perspective tilt) and amplified when Spatial 3D HUD is enabled.
     */
    public void updateVisorParallax(float focusX, float focusY) {
        if (root.getWidth() <= 0 || root.getHeight() <= 0 || MotionChoreographer.reduced(ctx)) return;
        float nx = SpatialOptics.normalizeCoord(focusX, root.getWidth());
        float ny = SpatialOptics.normalizeCoord(focusY, root.getHeight());
        if (!Float.isNaN(lastParallaxNx) && Math.abs(nx - lastParallaxNx) < 0.02f && Math.abs(ny - lastParallaxNy) < 0.02f) {
            return;
        }
        lastParallaxNx = nx;
        lastParallaxNy = ny;
        int ms = PerformanceProfile.animationMs(ctx, 420);
        boolean lowProf = PerformanceProfile.lowProfile(ctx);
        float cam = ctx.getResources().getDisplayMetrics().density * (spatialOn ? 3200f : 5200f);

        float baseDepth = UiKit.pxf(spatialOn ? 18f : (lowProf ? 8.0f : 12.5f));
        SpatialOptics.parallaxOffset(nx, ny, baseDepth, parallaxTmp);
        float tX = parallaxTmp[0];
        float tY = parallaxTmp[1];

        float basePitch = spatialOn ? (11f - ny * 3.5f) : (-ny * (lowProf ? 1.4f : 2.3f));
        float leftBaseYaw = spatialOn ? 24f : 0f;
        float rightBaseYaw = spatialOn ? -24f : 0f;
        float yawAmp = spatialOn ? 4.4f : (lowProf ? 1.8f : 2.8f);

        leftGroup.setCameraDistance(cam);
        searchBox.setCameraDistance(cam);
        rightGroup.setCameraDistance(cam);

        leftGroup.animate().cancel();
        leftGroup.animate()
                .rotationY(leftBaseYaw - nx * yawAmp)
                .rotationX(basePitch)
                .translationX(tX * 0.78f)
                .translationY(tY * 0.75f)
                .setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();

        searchBox.animate().cancel();
        searchBox.animate()
                .rotationY(-nx * (yawAmp * 1.15f))
                .rotationX(basePitch)
                .translationX(tX * 1.12f)
                .translationY(tY * 0.95f)
                .setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();

        rightGroup.animate().cancel();
        rightGroup.animate()
                .rotationY(rightBaseYaw - nx * yawAmp)
                .rotationX(basePitch)
                .translationX(tX * 0.78f)
                .translationY(tY * 0.75f)
                .setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();

        if (rail != null) {
            rail.animate().cancel();
            rail.animate()
                    .translationX(tX * 0.58f)
                    .translationY(tY * 0.42f)
                    .setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();
        }
        if (apps != null && apps.dockView() != null) {
            View dock = apps.dockView();
            dock.setCameraDistance(cam);
            dock.animate().cancel();
            dock.animate()
                    .translationX(tX * 1.55f)
                    .translationY(tY * 0.82f)
                    .rotationY(-nx * (yawAmp * 1.35f))
                    .rotationX(-ny * (lowProf ? 1.25f : 2.25f))
                    .setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();
        }
        if (continueCard != null && continueCard.getVisibility() == View.VISIBLE) {
            continueCard.animate().cancel();
            continueCard.animate()
                    .translationX(tX * 0.72f)
                    .setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();
        }
        if (buttonHint != null && buttonHint.getVisibility() == View.VISIBLE) {
            float hintCenterX = buttonHint.getTranslationX() + buttonHint.getWidth() / 2f;
            float hnx = SpatialOptics.normalizeCoord(hintCenterX, Math.max(1, root.getWidth()));
            buttonHint.animate().cancel();
            buttonHint.animate()
                    .rotationY((spatialOn ? -hnx * 16f : 0f) - nx * 2.0f)
                    .rotationX((spatialOn ? 5.5f : 0f) - ny * 1.4f)
                    .setDuration(ms).setInterpolator(MotionChoreographer.EASE_SILK).start();
        }
    }

    /** Updates all UI elements AND applies the active theme's spacious Home layout architecture. */
    public void applyTheme(ThemeManager.Theme t) {
        if (t == null) return;
        this.currentTheme = t;

        boolean isCinema = "cinema".equals(t.id);
        if (cinemaCurtains != null) {
            cinemaCurtains.setVisibility(isCinema ? View.VISIBLE : View.GONE);
        }

        // Apply the active spacious Home spatial layout for this room
        applyHomeLayout(t, ThemeManager.layoutForTheme(ctx, t.id));

        // 1. Sculpted 3D showcase title (per-theme font + genre/movie chromatic harmony, zero underline)
        boolean isRedCarpet = "redcarpet".equals(t.id);
        int ruleColor = t.accent;
        if (isRedCarpet) {
            ruleColor = Color.parseColor("#FFE082");
        } else if (isCinema) {
            ruleColor = Color.parseColor("#F2BA49");
        } else if ("neon".equals(t.id)) {
            ruleColor = Color.parseColor("#F43F5E");
        } else if ("metal".equals(t.id)) {
            ruleColor = Color.parseColor("#D6B88C");
        } else if ("closet".equals(t.id)) {
            ruleColor = Color.parseColor("#ECE8DF");
        } else {
            ruleColor = Color.parseColor("#7DD3FC");
        }
        shelfLabel.setTheme(t.id, ruleColor);

        // 2. Clock, date & weather harmonized with each room's lighting temperature
        if (isRedCarpet) {
            clock.setTextColor(Color.WHITE);
            clock.setShadowLayer(UiKit.pxf(8), 0, UiKit.pxf(2), Color.argb(190, 0, 0, 0));
            date.setTextColor(Color.parseColor("#FFE57F"));
            weather.setTextColor(Color.parseColor("#F5C26B"));
        } else if (isCinema) {
            clock.setTextColor(Color.parseColor("#FFFDF5"));
            clock.setShadowLayer(UiKit.pxf(8), 0, UiKit.pxf(2), Color.argb(190, 0, 0, 0));
            date.setTextColor(Color.parseColor("#F5C26B"));
            weather.setTextColor(Color.parseColor("#E5A93C"));
        } else if ("neon".equals(t.id)) {
            clock.setTextColor(Color.parseColor("#FFF0F6"));
            clock.setShadowLayer(UiKit.pxf(10), 0, 0, Color.argb(170, 244, 63, 94));
            date.setTextColor(Color.parseColor("#F472B6"));
            weather.setTextColor(Color.parseColor("#22D3EE"));
        } else if ("metal".equals(t.id)) {
            clock.setTextColor(Color.parseColor("#F8FAFC"));
            clock.setShadowLayer(UiKit.pxf(4), 0, UiKit.pxf(1), Color.argb(170, 0, 0, 0));
            date.setTextColor(Color.parseColor("#D6B88C"));
            weather.setTextColor(Color.parseColor("#94A3B8"));
        } else if ("closet".equals(t.id)) {
            clock.setTextColor(Color.parseColor("#FFFFFF"));
            clock.setShadowLayer(UiKit.pxf(12), 0, UiKit.pxf(2), Color.argb(230, 18, 20, 24));
            date.setTextColor(Color.parseColor("#F5F2EB"));
            weather.setTextColor(Color.parseColor("#E2DDD3"));
        } else {
            clock.setTextColor(Color.WHITE);
            clock.setShadowLayer(UiKit.pxf(6), 0, UiKit.pxf(1), Color.argb(150, 0, 0, 0));
            date.setTextColor(Color.parseColor("#BAE6FD"));
            weather.setTextColor(Color.parseColor("#7DD3FC"));
        }

        if (timePlate != null) {
            timePlate.setTheme(t.id, ruleColor);
        }
        if (weatherSep != null) {
            weatherSep.setBackgroundColor(UiKit.withAlpha(ruleColor, 115));
        }

        // 3. Alptuğ Dağ signature and wordmark
        mark.setImageBitmap(Brand.signatureForTheme(ctx, t.id, UiKit.px(160)));
        signed.setText(Brand.signedWordmarkForTheme(t.id));

        // 4. Harmonize search bar, header buttons, category rail & continue card with calm 60-30-10 discipline
        if (searchIcon != null) {
            android.graphics.drawable.Drawable sd = ctx.getDrawable(R.drawable.ic_search).mutate();
            sd.setTint(Controls.REST_ICON_TINT);
            searchIcon.setImageDrawable(sd);
        }
        if (micIcon != null) {
            android.graphics.drawable.Drawable md = ctx.getDrawable(R.drawable.ic_mic).mutate();
            md.setTint(micButton != null && micButton.hasFocus() ? UiKit.INK_FOCUSED : Controls.REST_ICON_TINT);
            micIcon.setImageDrawable(md);
        }
        View micGlow = micButton != null ? micButton.findViewWithTag("mic_glow") : null;
        if (micGlow != null && micGlow.getBackground() instanceof android.graphics.drawable.GradientDrawable) {
            ((android.graphics.drawable.GradientDrawable) micGlow.getBackground()).setColor(ruleColor);
        }
        search.setHintTextColor(UiKit.INK_FAINT);

        if (headerButtons != null) {
            for (View btn : headerButtons) {
                View glow = btn.findViewWithTag("hdr_glow");
                if (glow != null && glow.getBackground() instanceof android.graphics.drawable.GradientDrawable) {
                    ((android.graphics.drawable.GradientDrawable) glow.getBackground()).setColor(ruleColor);
                }
                View icon = btn.findViewWithTag("hdr_icon");
                if (icon instanceof ImageView) {
                    android.graphics.drawable.Drawable drawable = ((ImageView) icon).getDrawable();
                    if (drawable != null) drawable.setTint(btn.hasFocus() ? UiKit.INK_FOCUSED : Controls.REST_ICON_TINT);
                }
            }
        }
        if (rail != null) rail.setThemeAccent(ruleColor);
        if (continueCard != null) continueCard.setThemeAccent(ruleColor);
        updateSpecialDay(true);
    }

    /**
     * Restored fixed premium Home composition. Architectural rooms change only scenery, materials,
     * lighting, reflections, shadows and parallax; the viewport and element hierarchy stay stable.
     */
    public void applyHomeLayout(ThemeManager.Theme t, ThemeManager.HomeLayout layout) {
        // Home uses one restored fixed composition for every room. Themes change material, lighting,
        // and parallax; they do not rearrange the 16:9 architecture or alter screen proportions.
        this.currentLayout = ThemeManager.layoutById(ThemeManager.LAYOUT_GALLERY);
        int sideDesign = 64;
        int sidePx = UiKit.px(sideDesign);
        int topPx = 16;

        content.setPadding(sidePx, UiKit.px(topPx), sidePx, UiKit.px(24));
        if (headerBar != null) {
            headerBar.setPadding(UiKit.px(10), UiKit.px(8), UiKit.px(10), UiKit.px(6));
        }

        // Keep the 3D showcase title left-aligned and proudly clear above the DVD shelf in every room.
        if (shelfHeaderLp != null && shelfHeaderRow != null) {
            shelfHeaderLp.setMargins(0, UiKit.px(2), 0, UiKit.px(16));
            shelfHeaderRow.setLayoutParams(shelfHeaderLp);
        }

        // Physical DVD shelf spans full edge-to-edge viewport while adopting this layout's spacious spacing
        if (shelfLp != null && shelf != null) {
            shelfLp.leftMargin = -sidePx;
            shelfLp.rightMargin = -sidePx;
            shelf.setLayoutParams(shelfLp);
            shelf.applyLayout(this.currentLayout);
        }

        // Category rail aligns with the stage
        if (railLp != null && rail != null) {
            railLp.leftMargin = 0;
            railLp.rightMargin = -sidePx;
            railLp.topMargin = -UiKit.px(12);
            rail.setLayoutParams(railLp);
            rail.setCentered(false);
        }

        // The visible app dock follows the room geometry; the full grid lives in the Apps drawer.
        if (dockLp != null) {
            dockLp.topMargin = UiKit.px(8);
            apps.dockView().setLayoutParams(dockLp);
        }
        apps.setLayoutGeometry(5, sideDesign, 14, 10);
    }

    /** Reflects the selected movie genre's signature color onto both the showcase room and the 3D title. */
    public void setActiveGenre(int genreColor, boolean active) {
        if (shelfLabel != null) shelfLabel.setGenreColor(genreColor, active);
        if (environment != null) environment.setGenreColor(genreColor, active);
    }

    /** Harmonizes the 3D showcase title's chromatic gradient and glow with the currently focused movie. */
    public void setFocusedMovieColor(int movieAccent) {
        if (shelfLabel != null) shelfLabel.setMovieColor(movieAccent);
    }

    // ---- AI answer card ---------------------------------------------------------------------------

    private final Runnable hideAi = this::hideAiCard;

    /**
     * The assistant's bubble, right under the search bar like Siri's: the answer (or "thinking"
     * while it works) on frosted glass with a soft violet-to-cyan rim. It leaves by itself.
     */
    public void showAiCard(CharSequence title, CharSequence query, CharSequence answer) {
        showBubble(answer, false, 9000);
        updateSpecialDay(true);
    }

    /** Shows today's special day (if any) beside the clock. {@code force} re-applies colours after a theme change. */
    public void updateSpecialDay(boolean force) {
        final com.cinetv.launcher.service.SpecialDay day = com.cinetv.launcher.service.SpecialDay.today(ctx);
        String id = day == null ? "" : day.id + "|" + day.subtitle;
        if (!force && id.equals(specialDayId)) return;
        specialDayId = id;
        if (day == null) {
            if (timePlate != null) timePlate.setMourning(false);
            specialBadge.setVisibility(View.GONE);
            return;
        }
        if (timePlate != null) timePlate.setMourning(day.mourning);
        specialBadgeIcon.setImageDrawable(SpecialDayArt.drawable(day.icon, day.accent));
        specialBadgeText.setText(day.mourning && day.subtitle != null && !day.subtitle.isEmpty()
                ? (day.title + "  ·  " + day.subtitle)
                : day.title);
        specialBadgeText.setShadowLayer(UiKit.pxf(6), 0, UiKit.pxf(1), Color.argb(190, 0, 0, 0));
        if (day.mourning) {
            specialBadgeText.setTextColor(Color.parseColor("#E5E7EB"));
            // a solemn tone for the whole header on 10 Kasım
            clock.setTextColor(Color.parseColor("#E5E7EB"));
            clock.setShadowLayer(UiKit.pxf(6), 0, UiKit.pxf(2), Color.argb(180, 0, 0, 0));
            date.setTextColor(Color.parseColor("#9CA3AF"));
            weather.setTextColor(Color.parseColor("#9CA3AF"));
            shelfLabel.setTextColor(Color.parseColor("#D1D5DB"));
        } else {
            specialBadgeText.setTextColor(Color.parseColor("#FFFDF7"));
        }
        specialBadge.setBackground(new TimepieceObservatory.SpecialBadgeDrawable(day.mourning));
        specialBadge.setElevation(UiKit.pxf(4));
        specialBadge.setClickable(true);
        specialBadge.setOnClickListener(v -> {
            if (ctx instanceof com.cinetv.launcher.MainActivity) {
                ((com.cinetv.launcher.MainActivity) ctx).showCinematicCelebration(day);
            }
        });
        specialBadge.setVisibility(View.VISIBLE);
    }

    public void updateSpecialDay() {
        updateSpecialDay(false);
    }

    public void updateRamadanBadge() {
        com.cinetv.launcher.service.RamadanTimes.getStatusAsync(ctx, status -> {
            if (ramadanBadge == null) return;
            if (status != null && !status.isEmpty()) {
                ramadanBadge.setText(status);
                ramadanBadge.setVisibility(View.VISIBLE);
            } else {
                ramadanBadge.setVisibility(View.GONE);
            }
        });
    }

    public void showThinking() {
        showBubble(ctx.getString(R.string.assistant_thinking), true, 30000);
    }

    /** Docks aiCard cleanly as a cinema-subtitle capsule centered at the bottom edge (never overlapping shelf or title). */
    public void updateAiCardPosition() {
        if (aiCard == null || root == null) return;
        ViewGroup.LayoutParams vlp = aiCard.getLayoutParams();
        if (vlp instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) vlp;
            flp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            flp.leftMargin = UiKit.px(48);
            flp.rightMargin = UiKit.px(48);
            flp.topMargin = 0;
            flp.bottomMargin = UiKit.px(26);
            flp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            aiCard.setLayoutParams(flp);
        }
    }

    /** Shows an interactive AI/search subtitle pill harmonized with the active room theme. */
    public void showBubble(CharSequence text, boolean thinking, long staysMs) {
        updateAiCardPosition();
        aiCard.removeAllViews();
        String tid = currentTheme != null && currentTheme.id != null ? currentTheme.id : "glass";
        boolean isCloset = "closet".equalsIgnoreCase(tid);
        int bgCol, borderCol, inkCol, orbA, orbB;
        if (isCloset) {
            bgCol = Color.argb(238, 248, 245, 238);
            borderCol = Color.argb(140, 140, 90, 60);
            inkCol = thinking ? Color.parseColor("#57534E") : Color.parseColor("#1C1917");
            orbA = Color.parseColor("#B45309");
            orbB = Color.parseColor("#8C5A3C");
        } else if ("cinema".equalsIgnoreCase(tid)) {
            bgCol = Color.argb(232, 34, 10, 16);
            borderCol = Color.argb(150, 234, 179, 8);
            inkCol = thinking ? Color.parseColor("#E5D5B5") : Color.parseColor("#FFF8E7");
            orbA = Color.parseColor("#F59E0B");
            orbB = Color.parseColor("#DC2626");
        } else if ("redcarpet".equalsIgnoreCase(tid)) {
            bgCol = Color.argb(234, 42, 8, 16);
            borderCol = Color.argb(165, 245, 158, 11);
            inkCol = thinking ? Color.parseColor("#FDE68A") : Color.parseColor("#FFFBEB");
            orbA = Color.parseColor("#FBBF24");
            orbB = Color.parseColor("#E11D48");
        } else if ("neon".equalsIgnoreCase(tid)) {
            bgCol = Color.argb(228, 10, 12, 28);
            borderCol = Color.argb(175, 34, 211, 238);
            inkCol = thinking ? Color.parseColor("#A5F3FC") : Color.parseColor("#F0FDFA");
            orbA = Color.parseColor("#22D3EE");
            orbB = Color.parseColor("#EC4899");
        } else if ("metal".equalsIgnoreCase(tid)) {
            bgCol = Color.argb(232, 22, 26, 34);
            borderCol = Color.argb(145, 203, 213, 225);
            inkCol = thinking ? Color.parseColor("#CBD5E1") : Color.parseColor("#F8FAFC");
            orbA = Color.parseColor("#E2E8F0");
            orbB = Color.parseColor("#64748B");
        } else {
            bgCol = Color.argb(226, 12, 20, 36);
            borderCol = Color.argb(140, 125, 211, 252);
            inkCol = thinking ? Color.parseColor("#BAE6FD") : Color.parseColor("#F8FAFC");
            orbA = Color.parseColor("#38BDF8");
            orbB = Color.parseColor("#818CF8");
        }

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(UiKit.px(22), UiKit.px(12), UiKit.px(26), UiKit.px(12));
        android.graphics.drawable.GradientDrawable pillBg = new android.graphics.drawable.GradientDrawable();
        pillBg.setCornerRadius(UiKit.pxf(28));
        pillBg.setColor(bgCol);
        pillBg.setStroke(Math.max(1, UiKit.px(1.5f)), borderCol);
        card.setBackground(pillBg);
        card.setElevation(UiKit.pxf(18));

        View orb = new View(ctx);
        android.graphics.drawable.GradientDrawable od = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                new int[]{orbA, orbB});
        od.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        orb.setBackground(od);
        int orbSize = UiKit.px(16);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(orbSize, orbSize);
        olp.setMargins(0, 0, UiKit.px(14), 0);
        card.addView(orb, olp);
        if (thinking) {
            orb.animate().scaleX(0.68f).scaleY(0.68f).setDuration(600).withEndAction(new Runnable() {
                boolean in = true;
                @Override public void run() {
                    if (aiCard.getVisibility() != View.VISIBLE || orb.getParent() == null) return;
                    in = !in;
                    orb.animate().scaleX(in ? 0.68f : 1f).scaleY(in ? 0.68f : 1f).setDuration(600).withEndAction(this).start();
                }
            }).start();
        }
        TextView a = UiKit.label(ctx, 16, inkCol);
        a.setText(text);
        a.setMaxWidth(UiKit.px(740));
        a.setLineSpacing(UiKit.pxf(3), 1f);
        card.addView(a, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        aiCard.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        aiCard.setTranslationZ(900f);
        if (aiCard.getVisibility() != View.VISIBLE) {
            aiCard.setVisibility(View.VISIBLE);
            aiCard.setAlpha(0f);
            aiCard.setTranslationY(UiKit.pxf(14));
            aiCard.animate().alpha(1f).translationY(0).setDuration(220).start();
        }
        aiCard.removeCallbacks(hideAi);
        aiCard.postDelayed(hideAi, staysMs);
    }

    public void hideAiCardSoon(long ms) {
        aiCard.removeCallbacks(hideAi);
        aiCard.postDelayed(hideAi, ms);
    }

    public boolean isAiCardShowing() {
        return aiCard.getVisibility() == View.VISIBLE;
    }

    public void hideAiCard() {
        if (aiCard.getVisibility() != View.VISIBLE) return;
        aiCard.animate().alpha(0f).translationY(-UiKit.pxf(30)).setDuration(200).withEndAction(() -> aiCard.setVisibility(View.GONE)).start();
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    /** The cinematic stage on or off (Settings): off brings the classic shelf capsule back. */
    public void setCinematic(boolean on) {
        cinematic = on;
        // the film's details stay inside the opened case; Home keeps only the shelf's name
        billboard.setVisibility(View.GONE);
        shelfLabel.setVisibility(View.VISIBLE);
        if (!on) continueCard.setVisibility(View.GONE);
    }

    public boolean isCinematic() {
        return cinematic;
    }

    /**
     * Closes any open transient UI (modals, keyboard, screensaver, etc.) and
     * smoothly returns focus back to the center item in the showcase (vitrin).
     */
    public void focusShelfCenter() {
        if (modal != null && modal.isShowing()) {
            modal.close();
        }
        if (keyboard != null && keyboard.isShowing()) {
            keyboard.hide();
        }
        if (voice != null && voice.isShowing()) {
            voice.dismiss();
        }
        if (tour != null && tour.isShowing()) {
            tour.finish();
        }
        if (screensaver != null && screensaver.getVisibility() == View.VISIBLE) {
            screensaver.setVisibility(View.GONE);
        }
        hideAiCard();
        if (shelf != null) {
            shelf.focusCenter();
        }
    }

    /**
     * Vertical Home stage layout that hosts the full-bleed Cinema Hall curtains and the Continue
     * Watching overlay as direct siblings of the showcase, header, title, rail, and dock.
     *
     * Because all layers share one ViewGroup parent and are added in strict back-to-front Z-order,
     * both hardware RenderNodes and software backdrop captures guarantee:
     *   DVD shelf & cases (Z_SHELF_STAGE) < Cinema curtains (Z_CINEMA_CURTAINS)
     *   < Category rail / App dock / Header / Continue card / Showcase title.
     */
    private static final class HomeContentLayout extends ViewGroup {
        private View[] flowChildren = new View[0];
        private View curtainOverlay;
        private View continueOverlay;
        private View continueAnchor;

        HomeContentLayout(Context ctx) {
            super(ctx);
            setClipChildren(false);
            setClipToPadding(false);
        }

        void configureLayers(View header, View shelfHeader, View stageView, View curtains,
                             View continueView, View railView, View dockView,
                             MarginLayoutParams shelfHeaderLp, MarginLayoutParams railLp,
                             MarginLayoutParams dockLp) {
            removeAllViews();
            this.flowChildren = new View[]{header, shelfHeader, stageView, railView, dockView};
            this.curtainOverlay = curtains;
            this.continueOverlay = continueView;
            this.continueAnchor = shelfHeader;

            // Add in strict back-to-front Z-order so hardware Z-sorting and software Canvas draws match 100%
            addView(stageView, new MarginLayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            addView(curtains, new MarginLayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            addView(railView, railLp);
            addView(dockView, dockLp);
            addView(header, new MarginLayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            MarginLayoutParams ccp = new MarginLayoutParams(UiKit.px(500), LayoutParams.WRAP_CONTENT);
            ccp.topMargin = UiKit.px(22);
            ccp.rightMargin = UiKit.px(30);
            addView(continueView, ccp);
            addView(shelfHeader, shelfHeaderLp);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int padL = getPaddingLeft();
            int padR = getPaddingRight();
            int padT = getPaddingTop();
            int padB = getPaddingBottom();

            int measuredW = MeasureSpec.getSize(widthMeasureSpec);
            int innerW = Math.max(0, measuredW - padL - padR);
            int totalH = padT + padB;

            for (View child : flowChildren) {
                if (child == null || child.getVisibility() == GONE) continue;
                MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
                int cw = Math.max(0, innerW - lp.leftMargin - lp.rightMargin);
                int cwSpec = (lp.width == LayoutParams.MATCH_PARENT)
                        ? MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY)
                        : (lp.width >= 0
                            ? MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY)
                            : MeasureSpec.makeMeasureSpec(cw, MeasureSpec.AT_MOST));
                int chSpec = (lp.height >= 0)
                        ? MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY)
                        : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
                child.measure(cwSpec, chSpec);
                totalH += lp.topMargin + child.getMeasuredHeight() + lp.bottomMargin;
            }

            int hMode = MeasureSpec.getMode(heightMeasureSpec);
            int hSize = MeasureSpec.getSize(heightMeasureSpec);
            int measuredH = (hMode == MeasureSpec.EXACTLY) ? Math.max(totalH, hSize) : totalH;

            if (curtainOverlay != null && curtainOverlay.getVisibility() != GONE) {
                curtainOverlay.measure(
                        MeasureSpec.makeMeasureSpec(measuredW, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(measuredH, MeasureSpec.EXACTLY));
            }
            if (continueOverlay != null && continueOverlay.getVisibility() != GONE) {
                MarginLayoutParams clp = (MarginLayoutParams) continueOverlay.getLayoutParams();
                int cw = clp.width > 0 ? clp.width : innerW;
                continueOverlay.measure(
                        MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(Math.max(0, measuredH), MeasureSpec.AT_MOST));
            }

            setMeasuredDimension(resolveSize(measuredW, widthMeasureSpec), measuredH);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l;
            int h = b - t;
            int padL = getPaddingLeft();
            int padR = getPaddingRight();
            int y = getPaddingTop();
            int stageAnchorTop = y;

            for (View child : flowChildren) {
                if (child == null || child.getVisibility() == GONE) continue;
                MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
                if (child == continueAnchor) {
                    stageAnchorTop = y;
                }
                int cl = padL + lp.leftMargin;
                int ct = y + lp.topMargin;
                child.layout(cl, ct, cl + child.getMeasuredWidth(), ct + child.getMeasuredHeight());
                y = ct + child.getMeasuredHeight() + lp.bottomMargin;
            }

            if (curtainOverlay != null && curtainOverlay.getVisibility() != GONE) {
                curtainOverlay.layout(0, 0, w, h);
            }
            if (continueOverlay != null && continueOverlay.getVisibility() != GONE) {
                MarginLayoutParams clp = (MarginLayoutParams) continueOverlay.getLayoutParams();
                int cw = continueOverlay.getMeasuredWidth();
                int ch = continueOverlay.getMeasuredHeight();
                int cr = w - padR - clp.rightMargin;
                int ct = stageAnchorTop + clp.topMargin;
                continueOverlay.layout(cr - cw, ct, cr, ct + ch);
            }
        }

        @Override
        protected LayoutParams generateDefaultLayoutParams() {
            return new MarginLayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        }

        @Override
        protected LayoutParams generateLayoutParams(LayoutParams p) {
            return p instanceof MarginLayoutParams ? p : new MarginLayoutParams(p);
        }

        @Override
        protected boolean checkLayoutParams(LayoutParams p) {
            return p instanceof MarginLayoutParams;
        }
    }
}
