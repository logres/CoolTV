package com.gathin.tvhome;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.ChangedPackages;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.SoundEffectConstants;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.view.animation.LayoutAnimationController;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.FloatPropertyCompat;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Poster desktop, wallpaper controls and application order editor. */
public class MainActivity extends Activity implements AppAdapter.TileListener {

    private static final int LAUNCHER_SETTINGS_REQUEST = 42;
    /** Sent by QuickSettingsActivity: open Launcher settings from here so Home rebuilds when they close. */
    static final String ACTION_WALLPAPER_CONTROLS = "com.gathin.tvhome.action.WALLPAPER_CONTROLS";
    static final String ACTION_LAUNCHER_SETTINGS = "com.gathin.tvhome.action.LAUNCHER_SETTINGS";
    /** Internal request to open the launcher's input picker. */
    static final String ACTION_VIEW_INPUTS = "com.android.tv.action.VIEW_INPUTS";
    static final int COLUMNS = Config.HOME_SLOTS;
    private boolean rtlAppGrid;
    private static final long MINUTE_MS = 60_000L;
    /** Idle time on Home before ClockActivity; 0 is off (config.xml, home_idle_clock_minutes). */
    private long idleClockMs;
    private boolean wallpaperOnly;
    private boolean returningFromApp;
    private final RemotePress wallpaperPress = new RemotePress();

    // Back can arrive here as an orphaned release from the input picker or a different app.
    private boolean wallpaperRelease(KeyEvent event) {
        if (!hasWindowFocus()) { wallpaperPress.cancel(); return false; }
        wallpaperPress.begin(event,wallpaperOnly);
        return wallpaperPress.finish(event,wallpaperOnly);
    }
    private int wallpaperFocus;
    private final java.util.ArrayList<View> wallpaperHidden = new java.util.ArrayList<>();
    private View wallpaperHandle;
    private PosterHome posterHome;
    private WallpaperTone currentTone;
    private View wallpaperTint;
    private int paintedTone;

    WallpaperTone currentTone() { return currentTone; }

    WallpaperTone previewTone(String key, WallpaperDesign design) {
        return WallpaperTone.load(getSharedPreferences("home_light",MODE_PRIVATE),key,design);
    }

    void showWallpaperTone(String key, WallpaperDesign design) {
        if(key==null) return; // The outgoing frame stays visible until the next poster or video is ready.
        currentTone=previewTone(key,design);
        paintWallpaperTone(currentTone.value());
    }

    void toneChanged(WallpaperTone edited) {
        if(!edited.matches(currentTone)) return;
        currentTone=edited;
        paintWallpaperTone(edited.value());
    }

    void paintWallpaperTone(int level) {
        if(paintedTone==level) return;
        paintedTone=level;
        wallpaperTint.setBackgroundColor(WallpaperTone.overlay(level));
        wallpaperTint.setVisibility(level==WallpaperTone.ORIGINAL ? View.GONE : View.VISIBLE);
    }
    private Dialog homeQuickPanel;
    final EdgeMotion panelMotion = new EdgeMotion();
    private final SideKeys localMenuKeys = new SideKeys(android.view.ViewConfiguration.getLongPressTimeout());
    private Runnable localSingleTap;

    private QuickSidebar shownSidebar;
    void showQuickPanel(QuickSidebar panel,boolean visible) {
        // A previous drawer may still be detaching when a new one opens.
        if(!visible && shownSidebar!=panel) return;
        shownSidebar=visible ? panel : null;
        if(posterHome!=null) posterHome.showQuickPanel(visible);
    }

    boolean allowsQuickPanel() { return !reordering && posterPicker == null && posterChannels == null && !dockEditing; }
    private PosterLayoutView posterPicker;
    private int posterCommand, fullCommand;
    private boolean agentPlaybackResumed;
    private long agentPlaybackApplied;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener subscriptionListener = (prefs, key) -> {
        if (WallpaperAgent.PLAYBACK_CHANGE.equals(key) && agentPlaybackResumed) applyAgentPlayback();
        if (posterHome == null) return;
        if ("index".equals(key)) {
            posterHome.refreshDesign();
            this.wallpaperPlayer.invalidateSources();
            if (this.posterChannels != null) this.posterChannels.reload();
        }
        if (CloudIconSubscription.CHANGE.equals(key)) posterHome.refreshIcons();
    };

    private void enterWallpaperOnly() {
        if (wallpaperOnly) return;
        wallpaperFocus = posterHome == null ? Math.max(0, focusedTilePosition()) : posterHome.tile();
        if (posterHome != null) fullCommand = posterHome.focusedCommand();
        wallpaperOnly = true;
        wallpaperPlayer.setFullscreen(true);
        root.removeCallbacks(showIdleClock);
        wallpaperPlayer.freezeStaticRotation(); // Hold pictures; a selected video keeps looping.
        root.setKeepScreenOn(true);
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (!wallpaperPlayer.isWallpaperView(child) && child != wallpaperTint && child.getVisibility() == View.VISIBLE) {
                wallpaperHidden.add(child);
                child.setVisibility(View.INVISIBLE);
            }
        }
        wallpaperHandle = new View(this);
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(0x70FFFFFF);
        shape.setCornerRadius(8 * density);
        wallpaperHandle.setBackground(shape);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(Math.round(64 * density),
                Math.round(3 * density), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        params.bottomMargin = Math.round(24 * density);
        root.addView(wallpaperHandle, params);
        wallpaperHandle.animate().alpha(0f).setStartDelay(350).setDuration(500).start();
    }

    private void exitWallpaperOnly() {
        if (!wallpaperOnly) return;
        wallpaperOnly = false;
        wallpaperPlayer.setFullscreen(false);
        root.setKeepScreenOn(false);
        if (wallpaperHandle != null) {
            wallpaperHandle.animate().cancel();
            root.removeView(wallpaperHandle);
            wallpaperHandle = null;
        }
        for (View child : wallpaperHidden) child.setVisibility(View.VISIBLE);
        wallpaperHidden.clear();
        if (posterHome != null) posterHome.restore(fullCommand);
        else focusTile(wallpaperFocus);
        wallpaperPlayer.start();
        restartIdleClock();
    }
    private final Runnable showIdleClock = () -> startActivity(new Intent(this, ClockActivity.class));
    /** The app library is on (config.xml, app_library): only then can the tile menu take an app off Home. */
    private boolean appLibraryEnabled;
    private AppAdapter adapter;
    private RecyclerView grid;
    private FrameLayout root;
    private WallpaperPlayer wallpaperPlayer;
    private final Runnable checkSubscription = new Runnable() {
        @Override public void run() {
            WallpaperSubscription.requestAll(MainActivity.this, false, null);
            root.postDelayed(this, WallpaperSubscription.INTERVAL);
        }
    };
    private GlassView glass;
    private View ambient;
    /** config.xml ambient_glow, overridable by a theme. Off: the glow view is gone and no fade or colour animator
     *  is started for it, so a focus move costs nothing extra on a launcher that runs all day. */
    private boolean ambientGlow;
    /** config.xml app_glow: the highlight takes the focused app's colour on every tile. */
    private boolean appGlow;
    /** config.xml glow_style: the shape setAmbient paints the glow mask in. */
    private String glowStyle;
    /** Accent and glow for the application order panel. */
    private int glassAccent;
    private int ambientColor = -1;
    private ValueAnimator ambientAnimator;
    private String glowingDockLabel;
    private boolean animations;
    private boolean advancedEffects;
    private SpringAnimation springX, springY;
    private float glassTargetX, glassTargetY;
    // How far the grid has scrolled the glass. springY works without it, in grid content space, so a
    // scroll moves the glass in lockstep with its tile instead of becoming a moving spring target.
    private float glassScrollShift;
    private int glassCardW;   // width of the tile the glass was last fitted to
    private boolean glassShown;
    private final Rect tileRect = new Rect();
    private final Rect revealRect = new Rect();
    // Static so they survive the activity being destroyed while another app is open (low-memory TVs,
    // or Developer options → "Don't keep activities"); they only reset when the process dies.
    private static int lastFocused = 0;
    /** App of the last focused tile, so focus follows it when the app list changes. */
    private static String lastFocusedKey;
    private float density;
    /** Additional remote key codes for settings and inputs while Home has focus. */
    private int[] settingsKeycodes = new int[0];
    private int[] inputKeycodes = new int[0];
    private boolean menuShortPressArmed; private boolean menuCanceledAtDown;
    private long menuShortPressDownTime;
    private boolean settingsKeyPanel;
    /** Calmer motion for weak GPUs (config.xml, reduced_motion): stiff spring, short fades, no replay. */
    private boolean reducedMotion;
    /** config.xml dock_row: the first row is a separate dock (band, parked low, top shelf) rather than plain grid. */
    private boolean dockRow;
    /** The highlight springs past its target (config.xml, focus_overshoot); false goes straight there. */
    private boolean focusOvershoot;
    /** The tiles have loaded, so a reorder request from settings can start. */
    private boolean tilesReady;
    private boolean settingsRecreationPending;
    /** Between onStop and onStart: Home was fully covered by an app, not just by the translucent quick panel. */
    private boolean stopped;
    /** Between onStart and onStop: Home is (at least partly) on screen. */
    private boolean started;
    /** Rebuild the tiles on the way back to Home only when apps changed meanwhile (TileRefresh). */
    private final TileRefresh tileRefresh = new TileRefresh();
    /** PackageManager's change counter at the last rebuild, to catch a package broadcast that never arrived. */
    private int packageSequence;
    /** Favorite/recent-app state used for the last dock build. */
    private long dockRevision = -1;
    /** A popup owned by Home, so onPause can close it. */
    private PopupWindow openPopup;
    /** Reorder mode is on (top-bar button). */
    private boolean reordering;
    /** Key of the tile being carried in reorder mode, or null. */
    private String movingKey;
    /** Tile order when reorder mode started, to save only when something moved. */
    private List<String> orderAtStart;
    /**
     * fill_dock false: tiles in the dock when reorder mode started, plus those carried or swapped into it since
     * (#499). A grid app that only slid into a free slot, which reorder mode does not show, is not one of them.
     */
    private Set<String> dockInSession;
    /** Dock membership when the editor opened. */
    private Set<String> dockAtStart;
    /** dock_apps as loaded (config.xml or a theme): a saved Order only applies while these are unchanged. */
    private List<String> dockApps;
    /** fill_dock false: the dock can have empty slots, which reorder mode leaves out and restores afterwards. */
    private boolean fillDockLeavesSlots;
    /** Edit-dock mode (Settings menu): a reorder session that swaps one chosen app into one dock place. */
    private boolean dockEditing;
    /** Dock place being changed in edit-dock mode, or -1 while the place is still being chosen. */
    private int dockEditSlot = -1;
    /** Tile menu's "Add to dock": the app waiting for a dock place in edit-dock mode, or null. */
    private String dockEditAppKey;
    private AppLibraryDialog appLibrary;
    private boolean libraryFocusPending;
    private RecyclerView.OnScrollListener pendingFocusScroll;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final IntentFilter packageFilter = new IntentFilter();
    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // Updates send REMOVED followed by ADDED; keep the tile until the new APK is ready.
            if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())
                    && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
            // In the background this only marks the tiles stale; onResume rebuilds them once.
            if (!tileRefresh.onPackagesChanged()) return;
            reloadApps(false);
            if (appLibrary != null) appLibrary.refresh();
        }
    };
    // Right after boot the clock is often wrong until network time arrives; don't wait a minute to catch up.
    private final IntentFilter timeFilter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
    private final BroadcastReceiver timeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            posterHome.updateTime();
        }
    };
    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            wallpaperPlayer.update();
            handler.postDelayed(this, MINUTE_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        density = getResources().getDisplayMetrics().density;
        Config cfg = Config.load(this);
        settingsKeycodes = cfg.settingsKeycodes;
        inputKeycodes = cfg.inputKeycodes;
        settingsKeyPanel = cfg.settingsKeyPanel;
        animations = cfg.animations;
        EdgeMotion.configure(cfg);
        advancedEffects = cfg.animations && cfg.advancedEffects;
        reducedMotion = cfg.reducedMotion;
        dockRow = cfg.dockRow;
        focusOvershoot = cfg.focusOvershoot;
        idleClockMs = cfg.homeIdleClockMinutes * MINUTE_MS;
        appLibraryEnabled = cfg.appLibrary;
        root = findViewById(R.id.root);
        root.setBackgroundColor(cfg.backgroundColor);
        // root fills the window with an opaque colour (Config keeps background_color opaque), so the window's own
        // black under it is a second full-screen fill on every frame for nothing. The starting window still uses
        // the theme's background, so launch looks the same.
        getWindow().setBackgroundDrawable(null);
        wallpaperPlayer = new WallpaperPlayer(this, root, cfg);
        agentPlaybackApplied=WallpaperSubscription.prefs(this).getLong(WallpaperAgent.PLAYBACK_CHANGE,0);
        // The player inserts each image, video and transition below the first UI layer.
        wallpaperTint=new View(this);
        wallpaperTint.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(wallpaperTint,root.indexOfChild(findViewById(R.id.appOrderPanel)),
                new FrameLayout.LayoutParams(-1,-1));
        paintWallpaperTone(WallpaperTone.ORIGINAL);
        glass = findViewById(R.id.glass);
        ambient = findViewById(R.id.ambient);
        // The glow is one bitmap, so its alpha can be applied while drawing it. Otherwise every frame of
        // a fade renders it into a full-screen offscreen buffer first.
        ambient.forceHasOverlappingRendering(false);
        ambientGlow = cfg.ambientGlow;
        appGlow = cfg.appGlow;
        if (!ambientGlow) ambient.setVisibility(View.GONE);
        glowStyle = cfg.glowStyle;
        View shade = findViewById(R.id.heroScrim);
        shade.setBackground(homeEdges());
        shade.setVisibility(View.VISIBLE);
        grid = findViewById(R.id.grid);
        rtlAppGrid = getResources().getBoolean(R.bool.rtl_app_grid);
        // Mirror only the app grid; the header and other locales keep their own layouts.
        grid.setLayoutManager(new GridLayoutManager(this, COLUMNS) {
            @Override
            protected boolean isLayoutRTL() {
                return rtlAppGrid;
            }

            /**
             * Every "bring this tile on screen" scroll lands here, both RecyclerView's own on focus and
             * onTileFocused's. The stock version treats the grid's top padding as the visible top, but that
             * padding only pushes the dock down the screen: grid rows scroll up into it. With the stock rule,
             * Up into a row above the padding dragged that row down to the padding line, cut it off at the
             * bottom of the screen and could scroll the focused tile out entirely, dropping focus into the
             * top bar. Grid tiles now scroll just enough to show the rect between the grid's top edge and its
             * bottom; dock tiles are left to onTileFocused, which parks the dock row on the padding line.
             */
            @Override
            public boolean requestChildRectangleOnScreen(@NonNull RecyclerView parent, @NonNull View child,
                                                         @NonNull Rect rect, boolean immediate,
                                                         boolean focusedChildVisible) {
                if (dockRow && getPosition(child) < COLUMNS) return false;
                int top = child.getTop() + rect.top;
                int bottom = top + rect.height();
                // A row already fully on screen stays put, even inside the bottom padding (the last row
                // rows_below_dock leaves visible ends there; nudging it up was the bug). A row that has to scroll
                // in still stops at the padding line, clear of the screen edge, as before.
                int limitBottom = getHeight() - getPaddingBottom();
                int dy;
                if (top < 0) dy = top;
                else if (bottom <= getHeight()) dy = 0;
                else dy = Math.min(top, bottom - limitBottom);
                if (dy == 0) return false;
                if (immediate || reducedMotion || !animations) parent.scrollBy(0, dy);
                else parent.smoothScrollBy(0, dy);
                return true;
            }
        });
        ((GridLayoutManager) grid.getLayoutManager()).setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override public int getSpanSize(int position) { return adapter != null && adapter.isLibraryAt(position) ? COLUMNS : 1; }
        });
        grid.setHasFixedSize(true);
        grid.setItemAnimator(null);
        // Tiles that scroll out while one is carried come back from the view cache without a rebind; set their
        // dimming again whenever one attaches, so none stays dim after the drop.
        grid.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View v) {
                v.setAlpha(tileAlpha(grid.getChildAdapterPosition(v)));
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View v) {
            }
        });
        if (dockRow) grid.addItemDecoration(new DockDecoration(COLUMNS, density, false, cfg.alwaysShowNames, cfg.dockOpacity, cfg.dockGlass));
        // Reduced motion: the tiles are simply there, with no entrance (reloadApps skips it there too).
        if (animations && !reducedMotion) {
            grid.setLayoutAnimation(new LayoutAnimationController(
                    AnimationUtils.loadAnimation(this, R.anim.tile_enter), 0.06f));
        }
        adapter = new AppAdapter(this, this, COLUMNS, cfg);
        dockApps = cfg.dockApps;
        fillDockLeavesSlots = !cfg.fillDock;
        Order savedOrder = Order.load(Order.file(this));
        adapter.setSavedOrder(Order.ranks(savedOrder, dockApps), Order.docked(savedOrder, dockApps));
        grid.setAdapter(adapter);

        // This grid is an editor only. Use the space below its heading from the first row onward.
        grid.setPadding(grid.getPaddingLeft(), Math.round(AppAdapter.TOP_ROOM_DP * density),
                grid.getPaddingRight(), grid.getPaddingBottom());
        grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            // Cold start or column count > 4: the first focus can run before the grid has its final width or
            // padding, leaving the glass at the XML design size until a key is pressed.
            grid.post(this::refitGlass);
        });

        // Keep the glass glued to its tile while the grid scrolls.
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (!glassShown) return;
                glassTargetY -= dy;
                glassScrollShift -= dy;
                glass.setTranslationY(glass.getTranslationY() - dy);
            }
        });

        // Liquid feel: soft springs on the highlight's position.
        springX = new SpringAnimation(glass, DynamicAnimation.TRANSLATION_X);
        springY = new SpringAnimation(glass, new FloatPropertyCompat<View>("glassContentY") {
            @Override
            public float getValue(View v) {
                return v.getTranslationY() - glassScrollShift;
            }

            @Override
            public void setValue(View v, float value) {
                v.setTranslationY(value + glassScrollShift);
            }
        });
        for (SpringAnimation s : new SpringAnimation[]{springX, springY}) {
            if (reducedMotion) {
                Motion.reduce(s);
            } else if (!focusOvershoot) {
                // Critically damped: glides straight onto the tile without swinging past it.
                s.setSpring(new SpringForce().setStiffness(advancedEffects ? 520f : 440f).setDampingRatio(1f));
            } else {
                s.setSpring(new SpringForce().setStiffness(advancedEffects ? 320f : 260f)
                        .setDampingRatio(advancedEffects ? 0.76f : 0.58f));
            }
        }

        // Hide the glass when focus leaves the tiles.
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((oldF, newF) -> {
            boolean onTile = newF != null && newF.getId() == R.id.card;
            if (!onTile) hideGlass();
        });

        packageFilter.addAction(Intent.ACTION_PACKAGE_ADDED);
        packageFilter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packageFilter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packageFilter.addDataScheme("package");
        timeFilter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        // Registered for the activity's whole life, not only while it is started: an app installed or updated while
        // another app is in front must still mark the tiles stale, or Home would have to rebuild on every return.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(packageReceiver, packageFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(packageReceiver, packageFilter);
        }

        // A previous release persisted false when the alternate desktop was chosen.
        // Drop only that retired preference. The wallpaper, per-art layout and app order are independent.
        android.content.SharedPreferences options=getSharedPreferences(Config.SETTINGS_NAME,MODE_PRIVATE);
        if(options.contains("illustrated_home")) options.edit().remove("illustrated_home").apply();
        posterHome = new PosterHome(this, adapter);
        root.addView(posterHome, new FrameLayout.LayoutParams(-1, -1));
        posterHome.bind(wallpaperPlayer);
        WallpaperSubscription.prefs(this).registerOnSharedPreferenceChangeListener(subscriptionListener);
        if (savedInstanceState == null && !openWallpaperControlsIfAsked(getIntent())
                && !openLauncherSettingsIfAsked(getIntent())) openInputsIfAsked(getIntent());
    }

    /**
     * Explicit input requests open the list owned by Home.
     */
    private boolean openInputsIfAsked(Intent intent) {
        if (intent == null || !ACTION_VIEW_INPUTS.equals(intent.getAction())) return false;
        setIntent(new Intent(Intent.ACTION_MAIN));
        root.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (wallpaperOnly) exitWallpaperOnly();
            showAvailableInputs();
        });
        return true;
    }

    private final Runnable primeWallpapers = () -> WallpaperFrames.prime(this);
    private WallpaperSheet settingsControls;

    private boolean openWallpaperControlsIfAsked(Intent intent) {
        if (intent == null || !ACTION_WALLPAPER_CONTROLS.equals(intent.getAction())) return false;
        setIntent(new Intent(Intent.ACTION_MAIN));
        root.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (wallpaperOnly) exitWallpaperOnly();
            openPosterChannels();
        });
        return true;
    }

    void openWallpaperGallery(int number,String path) {
        galleryNumber=number==-1?NO_GALLERY_RETURN:number;
        galleryPath=path;
        backToWallpaperSidebar=number!=-1;
        File visible=wallpaperPlayer.visibleFile();
        Intent gallery=new Intent(this,WallpaperLibraryActivity.class);
        if (visible!=null) gallery.putExtra(LocalWallpapers.CURRENT,visible.getAbsolutePath());
        if (path!=null) gallery.putExtra(UnifiedWallpaperLibrary.ANCHOR,path);
        startActivityForResult(gallery,908);
        PageMotion.gallery(this,true);
    }

    void showPosterFullscreen() { enterWallpaperOnly(); }

    void showPosterMenu() {
        if (settingsControls!=null || isFinishing() || isDestroyed()) return;
        root.removeCallbacks(showIdleClock);
        WallpaperSheet sheet=new WallpaperSheet(this,posterHome==null ? null : posterHome.menuStyle());
        settingsControls=sheet;
        float alpha=panelMotion.homeAlpha(posterHome);
        sheet.setOnDismissListener(d -> {
            if(settingsControls!=sheet) return;
            settingsControls=null;
            if(posterHome!=null) panelMotion.reveal(posterHome, alpha);
            restartIdleClock();
        });
        sheet.page(WallpaperMenus.gear(),null,index -> {
            if (index==2) {
                startActivityForResult(new Intent(this,LauncherSettingsActivity.class),LAUNCHER_SETTINGS_REQUEST);
                return;
            }
            sheet.dismiss();
            root.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (index == 0) showInputs();
                if (index == 1) openWallpaperManager();
                if (index == 3) open(systemIntent(Settings.ACTION_WIFI_SETTINGS));
                if (index == 4) open(systemIntent(Settings.ACTION_SETTINGS));
            });
        });
        sheet.show();
        if(posterHome!=null) posterHome.setAlpha(0f);
    }

    private PosterChannelDialog posterChannels;
    private boolean backToWallpaperSidebar;
    private static final int NO_GALLERY_RETURN=-2;
    private int galleryNumber=NO_GALLERY_RETURN;
    private String galleryPath;

    void openPosterChannels() { openPosterChannels(-1,false); }
    private void openWallpaperManager() { openPosterChannels(0,true); }

    private void openPosterChannels(int studioSlot,boolean direct) {
        if (isFinishing() || isDestroyed() || reordering || wallpaperOnly || posterPicker!=null
                || posterChannels!=null || settingsControls!=null) return;
        root.removeCallbacks(showIdleClock);
        WallpaperPlayer previous=wallpaperPlayer;
        if (previous.visibleFile()==null && WallpaperSubscription.empty(this)) {
            openWallpaperGallery(-1,null);
            return;
        }
        PosterStyle style=posterHome==null ? null : posterHome.menuStyle();
        int command=posterHome==null ? -1 : posterHome.focusedCommand();
        float alpha=panelMotion.homeAlpha(posterHome);
        PosterChannelDialog channel=new PosterChannelDialog(this,style,previous.visibleFile());
        posterChannels=channel;
        channel.setOnDismissListener(d -> {
            if (posterChannels!=channel) return;
            posterChannels=null;
            if (isFinishing() || isDestroyed()) return;
            if (wallpaperPlayer==previous) previous.setEditing(false,false);
            if (posterHome!=null) {
                panelMotion.reveal(posterHome, alpha);
                posterHome.restore(command);
            }
            restartIdleClock();
        });
        previous.setEditing(true,true);
        if (studioSlot>=0) channel.enterStudio(studioSlot,direct);
        else if(galleryNumber!=NO_GALLERY_RETURN) channel.returnToGallery(galleryNumber,galleryPath);
        galleryNumber=NO_GALLERY_RETURN;
        galleryPath=null;
        channel.show();
        if (posterHome!=null) posterHome.setAlpha(0f);
    }

    boolean wallpaperVideoVisible() { return wallpaperPlayer!=null && wallpaperPlayer.showingVideo(); }
    File currentWallpaperFile() { return wallpaperPlayer==null ? null:wallpaperPlayer.visibleFile(); }

    void onWallpaperPresetsSaved(WallpaperPresets library) {
        if (wallpaperPlayer!=null) {
            wallpaperPlayer.invalidateSources();
            wallpaperPlayer.updatePreset(library);
        }
    }

    boolean changePosterOptions(String id,int seconds,boolean shuffle) {
        if (posterChannels==null || isFinishing() || isDestroyed()) return false;
        WallpaperPlaylistStore.Playlist updated=new WallpaperPlaylistStore(this).setOptions(id,seconds,shuffle,currentWallpaperFile());
        if(updated==null) {
            Toast.makeText(this,"预设已变更，请重新选择",Toast.LENGTH_SHORT).show();
            return false;
        }
        wallpaperPlayer.updatePreset(updated);
        return true;
    }

    boolean applyPosterChannel(String id, WallpaperPlaylistStore.Entry entry, Bitmap frame,boolean startTimer) {
        if (posterChannels==null || isFinishing() || isDestroyed()) return false;
        WallpaperPlaylistStore store=new WallpaperPlaylistStore(this);
        File file=new File(entry.path);
        try {
            if (!file.isFile() || file.length()==0) throw new IOException();
            boolean pinned=FixedWallpaper.active(this);
            if (FixedWallpaper.ID.equals(id)) {
                if (pinned && wallpaperPlayer.settledOn(file)) return true;
                FixedWallpaper.activate(this,entry.path,currentWallpaperFile());
                wallpaperPlayer.invalidateSources();
                wallpaperPlayer.select(null,entry,frame);
                return true;
            }
            String active=store.resumeId();
            if (startTimer) {
                if (!pinned && id.equals(active) && wallpaperPlayer.settledOn(file)) return true;
                WallpaperPlaylistStore.Playlist activated = store.activate(id, entry.path);
                if (activated == null) throw new IOException();
                wallpaperPlayer.select(activated,entry,frame);
            } else {
                if (!store.eligible(id,entry.path)) throw new IOException();
                if (!pinned && active.isEmpty() && id.equals(PosterSlots.prefs(this).getString(PosterSlots.LAST_FIXED,""))
                        && wallpaperPlayer.settledOn(file)) return true;
                WallpaperFeed.Item live=WallpaperSubscription.localItem(this,file);
                PosterSlots.pin(this,file,entry.video,entry.title,live!=null && live.subscribed?live:null,id);
                wallpaperPlayer.select(null,entry,frame);
            }
            return true;
        } catch (IOException error) {
            Toast.makeText(this,"壁纸已更新，请重新选择",Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    void openPosters() { openPosterChannels(); }

    private void stepPoster(int step) {
        try {
            wallpaperPlayer.step(step);
        } catch (IOException error) {
            wallpaperPlayer.invalidateSources();
            Toast.makeText(this, "壁纸已变更", Toast.LENGTH_SHORT).show();
        }
    }

    void choosePosterLayout() {
        if (posterHome == null || posterPicker != null || wallpaperOnly || reordering) return;
        if (!posterHome.canChoose()) { AppIconMenu.open(this,()->{}); return; }
        root.removeCallbacks(showIdleClock);
        wallpaperPlayer.setEditing(true, false);
        posterCommand = posterHome.focusedCommand();
        posterPicker = new PosterLayoutView(this, posterHome, wallpaperPlayer.previewFrame());
        PageMotion.layoutPreview(root,true,true);
        ((FrameLayout) findViewById(R.id.homeHost)).addView(posterPicker, new FrameLayout.LayoutParams(-1, -1));
        panelMotion.enter(posterPicker,EdgeMotion.menu(true));
        posterPicker.requestFocus();
    }

    private void closePosterPicker() { closePosterPicker(false); }

    void closePosterPicker(boolean animate) {
        if (posterPicker == null) return;
        PosterLayoutView closing = posterPicker;
        posterPicker = null;
        closing.dispose();
        FrameLayout parent=findViewById(R.id.homeHost);
        if(animate && hasWindowFocus() && !isFinishing()) panelMotion.leave(parent,closing,EdgeMotion.menu(true));
        if(closing.getParent()==parent) parent.removeView(closing);
        PageMotion.layoutPreview(root,false,animate);
        wallpaperPlayer.setEditing(false,false);
        posterHome.restore(posterCommand);
        restartIdleClock();
    }

    void posterLibrary() {
        closePosterPicker();
        openPosterChannels();
    }

    private void refreshWallpaper() {
        WallpaperPlayer previous = wallpaperPlayer;
        Config refreshed = Config.load(this);
        root.setBackgroundColor(refreshed.backgroundColor);
        WallpaperPlayer replacement = new WallpaperPlayer(this, root, refreshed);
        if (wallpaperOnly) replacement.setFullscreen(true);
        replacement.transitionFrom(previous);
        if (wallpaperOnly) replacement.freezeStaticRotation();
        previous.close();
        wallpaperPlayer = replacement;
        if (posterHome != null) posterHome.bind(replacement);
    }

    private void applyAgentPlayback() {
        long revision=WallpaperSubscription.prefs(this).getLong(WallpaperAgent.PLAYBACK_CHANGE,0);
        if (revision!=agentPlaybackApplied && wallpaperPlayer!=null) {
            agentPlaybackApplied=revision;
            refreshWallpaper();
        }
    }

    private boolean openLauncherSettingsIfAsked(Intent intent) {
        if (intent == null || !ACTION_LAUNCHER_SETTINGS.equals(intent.getAction())) return false;
        setIntent(new Intent(Intent.ACTION_MAIN));
        startActivityForResult(new Intent(this, LauncherSettingsActivity.class), LAUNCHER_SETTINGS_REQUEST);
        return true;
    }

    /**
     * Home pressed while Home is already in front: singleTask delivers it here, then onResume runs.
     * Back to the top with the first dock tile focused, like the stock launcher. Back from an app
     * never comes this way, so returning to the app you left from is unchanged (#118).
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        wallpaperPress.cancel();
        if (openWallpaperControlsIfAsked(intent)) return;
        if (openLauncherSettingsIfAsked(intent)) return;
        if (openInputsIfAsked(intent)) return;
        if (intent == null || !intent.hasCategory(Intent.CATEGORY_HOME)) return;
        backToWallpaperSidebar=false;
        galleryNumber=NO_GALLERY_RETURN;
        galleryPath=null;
        if (reordering) endReorder();
        if (posterChannels!=null) posterChannels.dismiss();
        closePosterPicker();
        if (wallpaperOnly) exitWallpaperOnly();
        // A HOME intent that brought us back from HDMI or an app must not erase its launch target.
        if (stopped || returningFromApp || !hasWindowFocus()) {
            tileRefresh.onHomeAgain();
            return;
        }
        if (posterHome != null) posterHome.first();
        grid.scrollToPosition(0);
        lastFocused = 0;
        lastFocusedKey = adapter.getItemCount() > 0 ? adapter.keyAt(0) : null;
        // Home pressed while already here still returns to the first tile.
        grid.post(() -> focusTile(0));
    }

    @Override
    protected void onStart() {
        super.onStart();
        stopped = false;
        started = true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(timeReceiver, timeFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(timeReceiver, timeFilter);
        }
        tileRefresh.onStart();
    }

    @Override
    protected void onResume() {
        super.onResume();
        agentPlaybackResumed=true;
        applyAgentPlayback();
        wallpaperPress.cancel();
        returningFromApp = false;
        restartIdleClock();
        if (grid.getAdapter() == null) grid.setAdapter(adapter);   // dropped by onTrimMemory
        TileRefresh.Action refresh = tileRefresh.onResume(packagesChangedSinceRebuild());
        if (dockRevision != DockHistory.revision(this)) {
            // A launch or a star change can reorder the four dock apps while Home is covered.
            tilesReady = false;
            reloadApps(true);
        } else switch (refresh) {
            case REBUILD:
                tilesReady = false;
                reloadApps(true);
                break;
            case REFOCUS:
                // The same tiles: only the focus goes back, as after a rebuild, without replaying the entrance.
                tilesReady = false;
                reloadApps(true, false, false);
                break;
            default:
                break;
        }
        wallpaperPlayer.start();
        SidebarService.homeResumed(this);
        if (posterHome != null) {
            posterHome.updateTime();
            posterHome.refreshDesign();
            posterHome.refreshIcons();
            if (posterPicker == null && !reordering && !wallpaperOnly && settingsControls == null
                    && posterChannels == null && homeQuickPanel == null && !SidebarService.openForMenu()) {
                panelMotion.clear();
                posterHome.resumeControls();
            }
        }
        root.removeCallbacks(checkSubscription);
        root.removeCallbacks(primeWallpapers);
        root.postDelayed(primeWallpapers,850);
        root.postDelayed(checkSubscription, 2500);
        handler.postDelayed(minuteTick, MINUTE_MS);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode==AppIconMenu.PICK) {
            AppIconMenu.returnFromPicker(this,resultCode,data,()->{
                if (isFinishing() || isDestroyed() || !hasWindowFocus()) return;
                choosePosterLayout();
                if (posterPicker!=null) posterPicker.openIcons();
            });
            return;
        }
        if (requestCode==908 && resultCode==RESULT_OK && data!=null && data.getBooleanExtra(FixedWallpaper.RESULT,false)) {
            backToWallpaperSidebar=false;
            galleryNumber=NO_GALLERY_RETURN;
            galleryPath=null;
            refreshWallpaper();
            return;
        }
        if (requestCode==908 && data!=null && data.getBooleanExtra(LocalWallpapers.CHANGED,false)) {
            wallpaperPlayer.invalidateSources();
            wallpaperPlayer.refreshMembers();
        }
        if (requestCode==908 && backToWallpaperSidebar) {
            backToWallpaperSidebar=false;
            root.post(this::openPosterChannels);
        }
        if (requestCode == 908 && resultCode == RESULT_OK) {
            refreshWallpaper();
            return;
        }
        if (requestCode == LAUNCHER_SETTINGS_REQUEST && resultCode == RESULT_OK) {
            if (data != null && data.getBooleanExtra(LauncherSettingsActivity.EXTRA_REORDER, false)) {
                getIntent().putExtra(LauncherSettingsActivity.EXTRA_REORDER, true);
            }
            // The old activity must not consume the pending action while recreation is queued.
            settingsRecreationPending = true;
            // Reload saved layout choices before entering the existing Home reorder mode.
            recreate();
        }
    }

    private void startPendingSettingsReorder() {
        if (settingsRecreationPending || !tilesReady || !hasWindowFocus() || isFinishing()
                || !getIntent().getBooleanExtra(LauncherSettingsActivity.EXTRA_REORDER, false)) return;
        getIntent().removeExtra(LauncherSettingsActivity.EXTRA_REORDER);
        toggleReorder();
    }

    /** Rebuilds the tiles, then puts focus back where it was. */
    private void reloadApps(boolean animate) {
        reloadApps(animate, true);
    }

    /** @param rebuild false keeps the tiles as they are and only puts focus back (TileRefresh.Action.REFOCUS). */
    private void reloadApps(boolean animate, boolean rebuild) {
        reloadApps(animate, rebuild, true);
    }

    /**
     * @param entrance false puts focus back as an animated reload would, without replaying the tiles' entrance:
     *                 on a return to the same tiles it would only mark a change that didn't happen.
     */
    private void reloadApps(boolean animate, boolean rebuild, boolean entrance) {
        cancelPendingFocusScroll();
        RecyclerView.ViewHolder footer = grid.findViewHolderForAdapterPosition(adapter.appCount());
        final boolean restoreLibrary = adapter.isLibraryAt(adapter.appCount()) && footer != null
                && footer.itemView.findViewById(R.id.btnLibrary) != null
                && footer.itemView.findViewById(R.id.btnLibrary).hasFocus();
        // Capture the app before rebinding can move focus and overwrite its key.
        final String returnKey = lastFocusedKey;
        final int returnSlot = lastFocused;
        final boolean restoreFocus = appLibrary == null && (animate || grid.hasFocus());
        if (restoreFocus) {
            glassShown = false;
            glass.setAlpha(0f);
            glowingDockLabel = null;
            ambient.setAlpha(0f);
        }
        if (rebuild) reloadTiles();
        if (animate && entrance && animations && !reducedMotion) {
            grid.scheduleLayoutAnimation();
            // A rebuild redraws the grid anyway; without one the entrance needs a draw to start.
            if (!rebuild) grid.invalidate();
        }

        if (restoreFocus) {
            // Keep a focused footer at the end even when the app count changes.
            if (restoreLibrary) grid.post(this::focusLibrary);
            else restoreFocus();
        } else {
            // A package change must not steal focus from a top button or the Inputs popup.
            int pos = adapter.positionOf(returnKey);
            lastFocused = Math.max(0, Math.min(pos >= 0 ? pos : returnSlot, adapter.appCount() - 1));
            lastFocusedKey = adapter.keyAt(lastFocused);
            if (pos < 0) hideDockGlow();
            tilesReady = true;
            startPendingSettingsReorder();
        }
    }

    /** True when PackageManager reports apps changed since the last rebuild (one binder call). */
    private boolean packagesChangedSinceRebuild() {
        ChangedPackages changed = getPackageManager().getChangedPackages(packageSequence);
        return changed != null && !changed.getPackageNames().isEmpty();
    }

    private int currentPackageSequence(int since) {
        ChangedPackages changed = getPackageManager().getChangedPackages(since);
        return changed != null ? changed.getSequenceNumber() : since;
    }

    private void reloadTiles() {
        if (reordering) endReorder();   // an app installed or removed while reordering: keep the order so far
        // Read these before reload(): rebinding can move focus to the first tile and overwrite them.
        final String returnKey = lastFocusedKey;
        final int returnSlot = lastFocused;
        adapter.reload();
        dockRevision = DockHistory.revision(this);
        if (posterHome != null) posterHome.reload();
        lastFocusedKey = returnKey;
        lastFocused = returnSlot;
        packageSequence = currentPackageSequence(packageSequence);
    }

    /**
     * Return to the app we left from, or the same slot if that app is gone. Always refocus: after
     * reload() the view that holds focus may no longer show the app it had.
     */
    private void restoreFocus() {
        final boolean returnToLibrary = libraryFocusPending;
        final String returnKey = lastFocusedKey;
        final int returnSlot = lastFocused;
        grid.post(() -> {
            int pos = adapter.positionOf(returnKey);
            if (returnToLibrary || libraryFocusPending) focusLibrary();
            else focusTile(pos >= 0 ? pos : returnSlot);
            tilesReady = true;
            startPendingSettingsReorder();
        });
    }

    /** Any key on Home restarts the countdown to the idle clock. */
    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        restartIdleClock();
    }

    private void restartIdleClock() {
        root.removeCallbacks(showIdleClock);
        if (!wallpaperOnly && posterPicker == null && posterChannels == null && settingsControls == null
                && homeQuickPanel == null && (openPopup == null || !openPopup.isShowing())
                && idleClockMs > 0) root.postDelayed(showIdleClock, idleClockMs);
    }

    @Override
    protected void onPause() {
        agentPlaybackResumed=false;
        super.onPause();
        wallpaperPress.cancel();
        if (posterHome != null && !reordering) posterHome.rememberControls();
        panelMotion.clear();
        cancelLocalMenu();
        if (homeQuickPanel != null) homeQuickPanel.dismiss();
        SidebarService.homeLeaving(this);
        root.removeCallbacks(checkSubscription);
        root.removeCallbacks(primeWallpapers);
        menuShortPressArmed = false;
        menuShortPressDownTime = 0;
        if (posterChannels!=null) posterChannels.dismiss();
        closePosterPicker();
        exitWallpaperOnly();
        root.removeCallbacks(showIdleClock);
        endReorder();   // Home or another app while reordering keeps the order so far
        wallpaperPlayer.stop();
        stopAmbientAnimation();
        ambient.animate().cancel();
        handler.removeCallbacks(minuteTick);
        cancelPendingFocusScroll();
        if (appLibrary != null) appLibrary.close();
        if (openPopup != null) openPopup.dismiss();
        root.removeCallbacks(showIdleClock);
    }

    @Override
    protected void onStop() {
        super.onStop();
        started = false;
        unregisterReceiver(timeReceiver);
        stopped = true;
        returningFromApp = true;
        tileRefresh.onStop();
    }

    /**
     * Another app needs the memory while Home is in the background: let go of every tile's artwork, and
     * rebuild it when Home comes back. Not at UI_HIDDEN, the ordinary trip to an app, where keeping the
     * tiles is what makes the return instant.
     */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // RUNNING_LOW and CRITICAL also arrive while Home is visible when an accessibility service keeps the
        // process in the foreground; never blank the screen the owner is looking at.
        boolean due = level >= TRIM_MEMORY_BACKGROUND
                || level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL;
        if (due) {
            WallpaperFrames.trim();
            if (wallpaperPlayer!=null) wallpaperPlayer.trimAhead();
        }
        if (!due || started) return;
        adapter.clear();
        // Detach the adapter too: with Home stopped no layout pass runs, so the tile views (and the bitmaps
        // they hold) would stay attached until Home comes back. setAdapter(null) recycles them now.
        grid.setAdapter(null);
        grid.getRecycledViewPool().clear();
        tileRefresh.invalidate();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            wallpaperPress.cancel();
            cancelLocalMenu();
        }
        if (hasFocus) {
            startPendingSettingsReorder();
            if (libraryFocusPending && appLibrary == null) focusLibrary();
        }
    }

    @Override
    protected void onDestroy() {
        panelMotion.clear();
        super.onDestroy();
        if (posterChannels!=null) {
            posterChannels.setOnDismissListener(null);
            posterChannels.dismiss();
            posterChannels=null;
        }
        if (settingsControls != null) {
            settingsControls.setOnDismissListener(null);
            settingsControls.dismiss();
            settingsControls = null;
        }
        unregisterReceiver(packageReceiver);
        if (posterHome != null) WallpaperSubscription.prefs(this)
                .unregisterOnSharedPreferenceChangeListener(subscriptionListener);
        wallpaperPlayer.close();
    }

    /** Some remotes deliver a settings key code directly to the focused activity. */
    private boolean handleSettingsKey(KeyEvent event) {
        if (!isSettingsKey(event.getKeyCode())) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
            open(settingsKeyPanel ? new Intent(this, QuickSettingsActivity.class)
                    : systemIntent(Settings.ACTION_SETTINGS));
        }
        return true;
    }

    private boolean isSettingsKey(int code) {
        if (code == KeyEvent.KEYCODE_SETTINGS) return true;
        for (int configured : settingsKeycodes) if (code == configured) return true;
        return false;
    }

    private void showHomeQuickPanel() {
        if (isFinishing() || isDestroyed() || homeQuickPanel != null || SidebarService.openForMenu()) return;
        root.removeCallbacks(showIdleClock);
        homeQuickPanel = QuickSidebar.showOnHome(this,() -> {
            homeQuickPanel = null;
            if (started && hasWindowFocus() && !isFinishing() && !isDestroyed()) restartIdleClock();
        });
        if (homeQuickPanel == null) restartIdleClock();
    }

    private void cancelLocalMenu() {
        localMenuKeys.cancel();
        if (localSingleTap != null) handler.removeCallbacks(localSingleTap);
        localSingleTap = null;
    }

    private void onHomeMenuTap(Runnable action) {
        if (SidebarService.running()) { SidebarService.onHomeTap(action); return; }
        if (localSingleTap != null) handler.removeCallbacks(localSingleTap);
        localSingleTap = action;
        handler.postDelayed(action,SideKeys.DOUBLE_TAP_MS + 25);
    }

    // When Android unbinds the cross-app shortcut, Home still receives its own remote keys.
    // A local dialog uses no accessibility permission and cannot appear over another app.
    private boolean localMenu(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_MENU) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && localSingleTap != null) cancelLocalMenu();
            return false;
        }
        if (SidebarService.openForMenu() || !hasWindowFocus() || !allowsQuickPanel()
                || !wallpaperOnly && !canCustomizeMenuShortPress()
                || event.getAction() == KeyEvent.ACTION_MULTIPLE) return false;
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        SideKeys.Reply reply = localMenuKeys.event(KeyEvent.KEYCODE_MENU,down,event.getEventTime(),
                event.getRepeatCount(),event.isCanceled(),false);
        if (reply.consume) {
            SidebarService.cancelHomeMenuTap();
            if (localSingleTap != null) handler.removeCallbacks(localSingleTap);
            localSingleTap = null;
            if (reply.op == SideKeys.Op.OPEN) showHomeQuickPanel();
            return true;
        }
        return wallpaperOnly && event.getRepeatCount() == 0 && !event.isLongPress();
    }

    private boolean canCustomizeMenuShortPress() {
        return hasWindowFocus() && !isFinishing() && !reordering && !dockEditing
                && settingsControls == null && posterChannels == null && homeQuickPanel == null
                && !wallpaperOnly && appLibrary == null
                && (openPopup == null || !openPopup.isShowing());
    }

    private int menuShortPressAction() {
        int action = getSharedPreferences(Config.SETTINGS_NAME, MODE_PRIVATE).getInt(
                LauncherSettingsActivity.MENU_SHORT_PRESS_KEY, LauncherSettingsActivity.MENU_DEFAULT);
        return action >= LauncherSettingsActivity.MENU_DEFAULT
                && action <= LauncherSettingsActivity.MENU_LAUNCHER_SETTINGS
                ? action : LauncherSettingsActivity.MENU_DEFAULT;
    }

    private void runMenuShortPressAction(int action) {
        switch (action) {
            case LauncherSettingsActivity.MENU_WALLPAPER_LIBRARY:
                openWallpaperManager();
                break;
            case LauncherSettingsActivity.MENU_WALLPAPER_ONLY:
                enterWallpaperOnly();
                break;
            case LauncherSettingsActivity.MENU_LAUNCHER_SETTINGS:
                startActivityForResult(new Intent(this, LauncherSettingsActivity.class), LAUNCHER_SETTINGS_REQUEST);
                break;
            default:
                break;
        }
    }

    // ---- reorder ---------------------------------------------------------------------------------

    /** Blue the glass turns while reorder mode is on. */
    private static final int REORDER_ACCENT = 0xFF6EC1FF;

    /**
     * Reorder mode (top-bar button). While it is on, every key comes here first:
     * - nothing carried: arrows move focus as usual; OK on a tile picks it up instead of opening the app;
     *   Back ends the mode and saves the order.
     * - a tile carried: arrows move it; Back (or OK) puts it down and the mode stays on for the next one.
     * Other keys (volume, Home) pass through; leaving the launcher ends the mode and saves.
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int wallpaperKey = event.getKeyCode();
        if (localMenu(event)) return true;
        if (wallpaperKey == KeyEvent.KEYCODE_MENU && event.getAction() == KeyEvent.ACTION_UP
                && SidebarService.openForMenu()) {
            menuShortPressArmed = false;
            menuShortPressDownTime = 0;
            return true;
        }
        if (posterPicker != null && posterPicker.handle(event)) return true;
        if (wallpaperOnly) {
            if (wallpaperKey == KeyEvent.KEYCODE_DPAD_LEFT || wallpaperKey == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && !event.isCanceled()) {
                    wallpaperPress.cancel();
                    if(!FixedWallpaper.active(this)) stepPoster(wallpaperKey == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                }
                return true;
            }
            boolean restore = wallpaperKey == KeyEvent.KEYCODE_DPAD_UP || wallpaperKey == KeyEvent.KEYCODE_DPAD_DOWN
                    || wallpaperKey == KeyEvent.KEYCODE_DPAD_CENTER || wallpaperKey == KeyEvent.KEYCODE_ENTER
                    || wallpaperKey == KeyEvent.KEYCODE_NUMPAD_ENTER
                    || wallpaperKey == KeyEvent.KEYCODE_BACK || wallpaperKey == KeyEvent.KEYCODE_ESCAPE;
            if (restore) {
                if (wallpaperRelease(event)) exitWallpaperOnly();
                return true; // Never launch the focused app with the same OK key.
            }
        } else if (canCustomizeMenuShortPress() && wallpaperKey == KeyEvent.KEYCODE_BACK) {
            if (wallpaperRelease(event)) enterWallpaperOnly();
            return true;
        }
        if (isInputKey(event.getKeyCode())) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) showInputs();
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            int action = menuShortPressAction();
            if (action != LauncherSettingsActivity.MENU_DEFAULT) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                        && !event.isLongPress() && canCustomizeMenuShortPress()) {
                    menuShortPressArmed = true; menuCanceledAtDown = event.isCanceled(); // Some TV firmware stamps the same vendor flags on both events.
                    menuShortPressDownTime = event.getDownTime();
                    return true;
                }
                if (menuShortPressDownTime != 0 && menuShortPressDownTime == event.getDownTime()
                        && event.getAction() == KeyEvent.ACTION_DOWN) {
                    // The system may deliver held keys as repeats. Do not convert them into a short press.
                    menuShortPressArmed = false;
                    return super.dispatchKeyEvent(event);
                }
                if (event.getAction() == KeyEvent.ACTION_UP && menuShortPressDownTime != 0
                        && menuShortPressDownTime == event.getDownTime()) {
                    boolean shortPress = menuShortPressArmed && (!event.isCanceled() || menuCanceledAtDown)
                            && !event.isLongPress() && canCustomizeMenuShortPress()
                            && event.getEventTime() - event.getDownTime()
                            < android.view.ViewConfiguration.getLongPressTimeout();
                    menuShortPressArmed = false;
                    menuShortPressDownTime = 0;
                    if (shortPress) {
                        onHomeMenuTap(() -> {
                            if (canCustomizeMenuShortPress()) runMenuShortPressAction(action);
                        });
                        return true;
                    }
                    return super.dispatchKeyEvent(event);
                }
            }
        }
        if (handleSettingsKey(event)) return true;
        if (posterHome != null && !reordering && !wallpaperOnly && posterPicker == null) {
            if (wallpaperKey == KeyEvent.KEYCODE_MENU && canCustomizeMenuShortPress()
                    && menuShortPressAction() == LauncherSettingsActivity.MENU_DEFAULT) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()
                        && event.getEventTime() - event.getDownTime() < android.view.ViewConfiguration.getLongPressTimeout())
                    onHomeMenuTap(() -> { if (canCustomizeMenuShortPress()) showPosterMenu(); });
                return true;
            }
            if (!posterHome.hasFocus()) posterHome.restore();
        }
        if (!reordering) return super.dispatchKeyEvent(event);
        if (dockEditing) return dispatchDockEdit(event);
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int code = event.getKeyCode();
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean back = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE;
        if (movingKey != null) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    if (down) moveBy(code);
                    return true;
                default:
                    if (ok || back) {
                        if (!down) drop();
                        return true;
                    }
                    return super.dispatchKeyEvent(event);
            }
        }
        if (back) {
            if (!down) endReorder();
            return true;
        }
        int pos = focusedTilePosition();
        if (ok && grid.hasFocus()) {
            // RecyclerView can briefly report NO_POSITION during a move or rebind. Still consume
            // OK on the grid: falling through would let the focused card open its app in reorder mode.
            if (!down && pos >= 0) pickUp(pos);
            return true;
        }
        return super.dispatchKeyEvent(event);   // Arrows navigate the order grid.
    }

    private boolean isInputKey(int code) {
        if (code == KeyEvent.KEYCODE_TV_INPUT || code == KeyEvent.KEYCODE_TV) return true;
        for (int configured : inputKeycodes) if (code == configured) return true;
        return false;
    }

    /** Adapter position of the focused tile, or -1 when focus is not on a tile. */
    private int focusedTilePosition() {
        View f = getCurrentFocus();
        if (f == null || f.getId() != R.id.card || !(f.getParent() instanceof View)) return -1;
        return grid.getChildAdapterPosition((View) f.getParent());
    }

    /** The reorder button: turns the mode on (focus goes back to the last tile), or off again. */
    private void toggleReorder() {
        if (reordering) {
            endReorder();
            return;
        }
        if (!beginReorder()) return;
        focusTile(Math.max(0, Math.min(lastFocused, adapter.movableCount() - 1)));
        Toast.makeText(this, R.string.reorder_hint, Toast.LENGTH_LONG).show();
    }

    /** The start shared by reorder and edit-dock mode. False when there is nothing to move. */
    private boolean beginReorder() {
        adapter.setReordering(true);
        adapter.reload();
        if (adapter.movableCount() == 0 && !adapter.isLibraryAt(0)) {
            adapter.setReordering(false);
            adapter.reload();
            return false;
        }
        dockInSession = new HashSet<>();
        for (int i = 0; i < adapter.dockFilled(); i++) dockInSession.add(adapter.keyAt(i));
        dockAtStart = new HashSet<>(dockInSession);
        reordering = true;
        posterHome.setVisibility(View.INVISIBLE);
        findViewById(R.id.appOrderPanel).setVisibility(View.VISIBLE);
        orderAtStart = adapter.movableKeys();
        glass.setAccent(REORDER_ACCENT);
        return true;
    }

    /**
     * Keys in edit-dock mode. First OK on a dock tile chooses that place (the other dock tiles dim) and focus moves
     * to the grid; then OK on any tile swaps that app into the place, saves the order and ends the mode. Back goes
     * one step back: from choosing the app to choosing the place, and from there out of the mode.
     */
    private boolean dispatchDockEdit(KeyEvent event) {
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int code = event.getKeyCode();
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean back = code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE;
        if (back) {
            if (!down) {
                if (dockEditAppKey != null) {
                    endReorder();   // "Add to dock" cancelled before a place was chosen
                } else if (dockEditSlot >= 0) {
                    int slot = dockEditSlot;
                    dockEditSlot = -1;
                    dimOthers();
                    focusTile(slot);
                } else {
                    endReorder();
                }
            }
            return true;
        }
        int pos = focusedTilePosition();
        if (ok && pos >= 0) {
            if (!down) {
                int n = adapter.movableCount();
                if (dockEditAppKey != null) {
                    if (pos < Math.min(adapter.dockSlotCount(), n)) {
                        int from = adapter.positionOf(dockEditAppKey);
                        if (from >= 0) swapIntoDock(pos, from);
                        else endReorder();
                    }
                } else if (dockEditSlot < 0) {
                    if (pos < Math.min(adapter.dockSlotCount(), n)) {
                        dockEditSlot = pos;
                        dimOthers();
                        focusTile(Math.min(adapter.dockSlotCount(), n - 1));
                        Toast.makeText(this, R.string.dock_edit_pick_app, Toast.LENGTH_LONG).show();
                    }
                } else if (pos < n) {
                    swapIntoDock(dockEditSlot, pos);
                }
            }
            return true;   // never opens the app while editing
        }
        return super.dispatchKeyEvent(event);   // arrows navigate as usual
    }

    /**
     * Edit-dock mode started from the tile menu. A dock app: its place is already chosen, so focus goes to the grid
     * for the app to put there. A grid app: it is already chosen, so focus goes to the dock for the place.
     */
    private void startDockEditFor(String key, boolean inDock) {
        if (reordering) endReorder();
        if (!beginReorder()) return;
        dockEditing = true;
        int pos = adapter.positionOf(key);   // beginReorder can rebuild the tiles
        int n = adapter.movableCount();
        if (pos < 0) {
            endReorder();
        } else if (inDock) {
            dockEditSlot = pos;
            dimOthers();
            focusTile(Math.min(adapter.dockSlotCount(), n - 1));
            Toast.makeText(this, R.string.dock_edit_pick_app, Toast.LENGTH_LONG).show();
        } else {
            dockEditAppKey = key;
            focusTile(0);
            Toast.makeText(this, R.string.dock_edit_pick_place, Toast.LENGTH_LONG).show();
        }
    }

    /** Puts the app at pos into dock place slot, and the app that was there where the chosen one was; then saves. */
    private void swapIntoDock(int slot, int pos) {
        String slotKey = adapter.keyAt(slot);
        if (pos != slot) {
            keepScroll(() -> {
                adapter.move(pos, slot);
                adapter.move(adapter.positionOf(slotKey), pos);
            });
            dockInSession.add(adapter.keyAt(slot));
            if (pos >= adapter.dockSlotCount()) dockInSession.remove(slotKey);
        }
        endReorder();
        refocusAfterLayout(slot);
    }

    private void pickUp(int pos) {
        if (pos >= adapter.movableCount()) return;   // the "Default home" tile stays put
        movingKey = adapter.keyAt(pos);
        dimOthers();
    }

    /** Puts the carried tile down where it is; the mode stays on. */
    private void drop() {
        movingKey = null;
        dimOthers();
    }

    /** While a tile is carried, every other tile is dimmed so the carried one stands out; otherwise all are full. */
    private void dimOthers() {
        for (int i = 0; i < grid.getChildCount(); i++) {
            View item = grid.getChildAt(i);
            item.setAlpha(tileAlpha(grid.getChildAdapterPosition(item)));
        }
    }

    /** A tile's alpha: dim unless it is the carried one, or, in edit-dock mode, a dock tile other than the chosen place. */
    private float tileAlpha(int pos) {
        if (movingKey != null) {
            return pos != RecyclerView.NO_POSITION && movingKey.equals(adapter.keyAt(pos)) ? 1f : 0.45f;
        }
        if (dockEditSlot >= 0 && pos >= 0 && pos < adapter.dockSlotCount() && pos != dockEditSlot) return 0.45f;
        return 1f;
    }

    /** Ends the mode and saves the order if it changed since the mode started. */
    private void endReorder() {
        if (!reordering) return;
        dockEditing = false;
        dockEditSlot = -1;
        dockEditAppKey = null;
        drop();
        reordering = false;
        adapter.setReordering(false);
        glass.setAccent(0);
        List<String> keys = adapter.movableKeys();
        List<String> before = orderAtStart;
        orderAtStart = null;
        // fill_dock false: the dock is what the owner put there, saved with its size, so the empty slots that
        // come back after the mode go after it (#499). With fill_dock true every dock slot holds an app anyway.
        int limit = adapter.dockSlotCount();
        int docked = Math.min(limit, keys.size());
        if (fillDockLeavesSlots) {
            docked = DockSlots.dockCount(keys, limit, dockInSession);
            keys = DockSlots.dockFirst(keys, limit, dockInSession);
        }
        boolean changedDock = !dockAtStart.equals(new HashSet<>(keys.subList(0, docked)));
        int savedDockSize = changedDock ? docked : Math.min(adapter.savedDockSize(), keys.size());
        dockInSession = null;
        dockAtStart = null;
        if (!keys.equals(before) || changedDock) {
            Order order = new Order(Order.dockKey(dockApps), keys, savedDockSize);
            if (Order.save(Order.file(this), order)) {
                adapter.setSavedOrder(Order.ranks(order, dockApps), Order.docked(order, dockApps));
            } else {
                Toast.makeText(this, R.string.reorder_not_saved, Toast.LENGTH_SHORT).show();
            }
        }
        reloadTiles();
        if (posterHome != null) {
            findViewById(R.id.appOrderPanel).setVisibility(View.INVISIBLE);
            posterHome.setVisibility(View.VISIBLE);
            posterHome.restore();
        }
    }

    /**
     * Moves the carried tile one step. Left and Right wrap across rows, like a list; Up and Down move a whole row,
     * and Down into a short last row lands on its last tile. Nothing moves past either end or up into the top bar.
     */
    private void moveBy(int keyCode) {
        int from = adapter.positionOf(movingKey);
        int n = adapter.movableCount();
        if (from < 0 || from >= n) {
            drop();
            return;
        }
        int to;
        // rtl_app_grid (Hebrew) mirrors the grid: position 0 is on the right, so Left moves towards the end.
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) to = rtlAppGrid ? from + 1 : from - 1;
        else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) to = rtlAppGrid ? from - 1 : from + 1;
        else if (keyCode == KeyEvent.KEYCODE_DPAD_UP) to = from - COLUMNS;
        else if (from + COLUMNS < n) to = from + COLUMNS;
        else to = from / COLUMNS < (n - 1) / COLUMNS ? n - 1 : from;
        if (to < 0 || to >= n || to == from) return;
        keepScroll(() -> adapter.move(from, to));
        // The owner carries this tile: where it lands decides whether it is in the dock, not dock_apps (#499).
        if (to < adapter.dockSlotCount()) dockInSession.add(movingKey);
        else dockInSession.remove(movingKey);
        refocusAfterLayout(to);
    }

    /**
     * Applies an adapter change without the grid jumping. After a move the layout manager anchors on the focused
     * tile, keeping it at its old place on screen and shifting every other row; pinning the first visible row at its
     * current offset as the next layout's anchor keeps the scroll where it was. onTileFocused still scrolls
     * afterwards if the moved tile itself ends up off screen.
     */
    private void keepScroll(Runnable change) {
        GridLayoutManager lm = (GridLayoutManager) grid.getLayoutManager();
        int first = lm.findFirstVisibleItemPosition();
        View firstView = first != RecyclerView.NO_POSITION ? lm.findViewByPosition(first) : null;
        int offset = firstView != null ? lm.getDecoratedTop(firstView) - grid.getPaddingTop() : 0;
        change.run();
        if (firstView != null) lm.scrollToPositionWithOffset(first, offset);
    }

    /**
     * Once the grid has applied the change, put the glass (and focus, if the move dropped it) on the tile at pos.
     * The grid has a fixed size, so it applies adapter changes on the next animation frame rather than in a layout
     * pass; until then it cannot find the tile by position. Wait frame by frame (at most 10) for that. No focus
     * change fires for a moved tile, so focusTile's already-focused path calls onTileFocused itself.
     */
    private void refocusAfterLayout(int pos) {
        grid.postOnAnimation(new Runnable() {
            int frames;

            @Override
            public void run() {
                if ((grid.hasPendingAdapterUpdates() || grid.isLayoutRequested()) && ++frames < 10) {
                    grid.postOnAnimation(this);
                    return;
                }
                focusTile(pos);
                dimOthers();   // views that came into view or were rebound during the move
            }
        });
    }

    @Override
    public void onBackPressed() {
        if (posterPicker != null) closePosterPicker();
        else if (canCustomizeMenuShortPress()) enterWallpaperOnly();
    }

    // ---- glass highlight -------------------------------------------------------------------------

    @Override
    public void onLibraryRequested() {
        if (appLibrary != null) appLibrary.close();
        if (openPopup != null) openPopup.dismiss();
        libraryFocusPending = false;
        appLibrary = new AppLibraryDialog(this, animations, reducedMotion, adapter::containsPackage, () -> reloadApps(false), () -> {
            appLibrary = null;
            openPopup = null;
            libraryFocusPending = true;
            grid.post(() -> {
                if (libraryFocusPending && appLibrary == null && hasWindowFocus() && !isFinishing()) focusLibrary();
            });
        });
        openPopup = appLibrary.popup;
        appLibrary.show();
    }

    @Override
    public void onTileFocused(int position, View card) {
        if (!reordering) return;
        lastFocused = position;
        lastFocusedKey = adapter.keyAt(position);
        // Focus restored before the first layout (cold start): the tile has no size yet, and the glass
        // would be sized to 2*pad. Run again once the tile is laid out.
        if (card.getWidth() == 0) {
            card.post(() -> {
                if (card.isFocused() && card.getWidth() > 0) onTileFocused(position, card);
            });
            return;
        }
        // Tile rect in root coordinates, using layout positions (ignores the scale animation).
        Rect r = tileRect;
        r.set(0, 0, card.getWidth(), card.getHeight());
        root.offsetDescendantRectToMyCoords(card, r);
        float pad = 6f * density;        // matches GlassView's glow inset
        float scale = adapter.focusScale();
        float w = card.getWidth() * scale + 2 * pad;
        float h = card.getHeight() * scale + 2 * pad;
        float x = r.exactCenterX() - w / 2f;
        float y = r.exactCenterY() - h / 2f - (advancedEffects ? 4f * density : 0f);

        ViewGroup.LayoutParams lp = glass.getLayoutParams();
        if (lp.width != (int) w || lp.height != (int) h || card.getWidth() != glassCardW) {
            lp.width = (int) w;
            lp.height = (int) h;
            glass.setLayoutParams(lp);
            // GlassView draws its slab inset by pad, i.e. exactly over the zoomed tile: same corners as the tile.
            glass.setRadius(AppAdapter.cornerRadius(card.getWidth(), density) * scale);
        }
        glassCardW = card.getWidth();
        glassTargetX = x;
        glassTargetY = y;
        boolean coloured = appGlow;
        int accent = coloured ? adapter.ambientColorAt(position) : 0;
        if (coloured && accent != glassAccent) {
            glassAccent = accent;
            glass.setAccent(accent);
        }
        if (!glassShown) {
            springX.cancel();
            springY.cancel();
            glass.setTranslationX(x);
            glass.setTranslationY(y);
            if (animations && !reducedMotion) glass.animate().alpha(1f).setDuration(180).start();
            else glass.setAlpha(1f);
            glassShown = true;
        } else if (!animations) {
            springX.cancel();
            springY.cancel();
            glass.setTranslationX(x);
            glass.setTranslationY(y);
        } else {
            springX.animateToFinalPosition(x);
            springY.animateToFinalPosition(y - glassScrollShift);
        }
        View item = (View) card.getParent();
        if (dockRow && position < COLUMNS) {
            // Dock: park it at the bottom of the screen.
            int decoratedTop = item.getTop() - (int) (6 * density);
            int dy = decoratedTop - grid.getPaddingTop();
            // A 1px mismatch used to start a scroll on every dock move. Only scroll when the row is
            // actually off; reduced motion does it in one jump so it does not fight the highlight.
            boolean scroll = Math.abs(dy) > (int) (8 * density);
            if (scroll) {
                if (!animations || reducedMotion) grid.scrollBy(0, dy);
                else grid.smoothScrollBy(0, dy);
            }
            showDockGlow(position);
        } else {
            // Below the dock (or in a plain grid) the glow follows the tile without the big name; letting it
            // fade out left the grid on plain black.
            showGlowOnly(position);
            // Scroll just enough so the whole glass (not only the tile) is visible.
            revealRect.set(0, -(int) pad * 2, item.getWidth(), item.getHeight() + (int) pad);
            grid.requestChildRectangleOnScreen(item, revealRect, reducedMotion);
        }
    }

    /** Refits the glass to the focused holder once the grid layout and tile dimensions settle. */
    private void refitGlass() {
        if (!reordering || isDestroyed() || adapter.appCount() == 0 || libraryFocusPending) return;
        int pos = Math.max(0, Math.min(lastFocused, adapter.appCount() - 1));
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(pos);
        View card = vh == null ? null : vh.itemView.findViewById(R.id.card);
        if (card == null || card.getWidth() <= 0 || !card.isFocused()) return;
        float pad = 6f * density;
        float scale = adapter.focusScale();
        int w = (int) (card.getWidth() * scale + 2 * pad);
        int h = (int) (card.getHeight() * scale + 2 * pad);
        Rect box = tileRect;
        box.set(0, 0, card.getWidth(), card.getHeight());
        root.offsetDescendantRectToMyCoords(card, box);
        boolean moved = Math.abs(box.exactCenterX() - w / 2f - glassTargetX) > 2 * density
                || Math.abs(box.exactCenterY() - h / 2f - (advancedEffects ? 4 * density : 0) - glassTargetY) > 2 * density;
        if (!glassShown || moved || card.getWidth() != glassCardW || glass.getWidth() != w || glass.getHeight() != h) {
            if (moved) glassShown = false;
            onTileFocused(pos, card);
        }
    }

    // The order panel still uses the focus glow. Its retired title and artwork never appear.
    private void showDockGlow(int position) {
        if (!ambientGlow) return;
        String label = adapter.labelAt(position);
        int color = adapter.ambientColorAt(position);
        if (!animations || reducedMotion) {
            ambient.animate().cancel();
            setAmbient(color);
            ambient.setAlpha(1f);
        } else if (glowingDockLabel == null) {
            stopAmbientAnimation();
            ambient.animate().cancel();
            setAmbient(color);
            ambient.animate().alpha(1f).setDuration(600).start();
        } else if (!label.equals(glowingDockLabel)) {
            if (advancedEffects) transitionAmbient(color);
            else if (color != ambientColor) {
                ambient.animate().alpha(0.35f).setDuration(200).withEndAction(() -> {
                    setAmbient(color);
                    ambient.animate().alpha(1f).setDuration(500).start();
                }).start();
            }
        }
        glowingDockLabel = label;
    }

    private Drawable homeEdges() {
        Bitmap edge = Bitmap.createBitmap(8, 256, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint();
        paint.setShader(new LinearGradient(0, 0, 0, 256,
                new int[]{0xa0101927, 0x00101927, 0x00101927, 0x89101927, 0xcb101927},
                new float[]{0f, .22f, .50f, .775f, 1f}, Shader.TileMode.CLAMP));
        new Canvas(edge).drawRect(0, 0, 8, 256, paint);
        BitmapDrawable drawable = new BitmapDrawable(getResources(), edge);
        drawable.setGravity(Gravity.FILL);
        return drawable;
    }

    /**
     * The glow used to be a full-screen radial GradientDrawable. On Android 10 that drawable is
     * drawn on the CPU, so fading it for half a second redrew 1920×1080 every frame and the
     * highlight looked like it was running at a few frames per second. A small bitmap stretched
     * over the screen is one texture. It is painted once in white and tinted with the app's colour,
     * so changing apps neither repaints it on the CPU (about 11 ms) nor uploads it again.
     */
    private void setAmbient(int color) {
        if (color == ambientColor && ambient.getBackground() != null) return;
        ambientColor = color;
        BitmapDrawable glow = (BitmapDrawable) ambient.getBackground();
        if (glow == null) {
            int w = 480;
            int h = 270;
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            if (Config.GLOW_HORIZON.equals(glowStyle)) {
                // The colour washes down from the top edge and fades out three quarters of the way down,
                // with a brighter band along the top like light over a horizon.
                paint.setShader(new LinearGradient(0, 0, 0, h * 0.75f,
                        new int[]{0x66FFFFFF, 0x24FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.4f, 1f},
                        Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(new RadialGradient(
                        w * 0.5f, -h * 0.25f, w * 0.55f,
                        new int[]{0x40FFFFFF, 0x00FFFFFF},
                        null,
                        Shader.TileMode.CLAMP));
            } else {
                paint.setShader(new RadialGradient(
                        w * 0.32f, h * 0.42f, w * 0.62f,
                        new int[]{0x5CFFFFFF, 0x26FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.45f, 1f},
                        Shader.TileMode.CLAMP));
            }
            canvas.drawRect(0, 0, w, h, paint);
            glow = new BitmapDrawable(getResources(), bmp);
            glow.setGravity(Gravity.FILL);
            ambient.setBackground(glow);
        }
        // The default tint mode, SRC_IN, keeps the mask's alpha and takes the colour from the tint.
        glow.setTint(0xFF000000 | color);
    }

    private void transitionAmbient(int color) {
        // A rapid focus change continues from the colour actually displayed on screen.
        stopAmbientAnimation();
        ambient.animate().cancel();
        if (color == ambientColor) {
            ambient.animate().alpha(1f).setDuration(180).start();
            return;
        }
        ambient.animate().alpha(1f).setDuration(180).start();
        ambientAnimator = ValueAnimator.ofObject(new ArgbEvaluator(), ambientColor, color);
        ambientAnimator.setDuration(360);
        ambientAnimator.addUpdateListener(animation -> setAmbient((int) animation.getAnimatedValue()));
        ambientAnimator.start();
    }

    private void stopAmbientAnimation() {
        if (ambientAnimator != null) {
            ambientAnimator.cancel();
            ambientAnimator = null;
        }
    }

    /**
     * Grid tiles (every tile with dock_row false): the glow behind the grid takes the focused tile's colour; the big
     * name above the dock does not show (every grid tile has its name underneath).
     */
    private void showGlowOnly(int position) {
        if (!ambientGlow) return;
        int color = adapter.ambientColorAt(position);
        stopAmbientAnimation();
        ambient.animate().cancel();
        glowingDockLabel = null;
        if (!animations || reducedMotion) {
            setAmbient(color);
            ambient.setAlpha(1f);
            return;
        }
        if (color == ambientColor && ambient.getBackground() != null) {
            ambient.animate().alpha(1f).setDuration(300).start();
            return;
        }
        // Match the dock's transition.
        ambient.animate().alpha(0.35f).setDuration(ambient.getAlpha() > 0.35f ? 200 : 0).withEndAction(() -> {
            setAmbient(color);
            ambient.animate().alpha(1f).setDuration(500).start();
        }).start();
    }

    private void hideDockGlow() {
        if (glowingDockLabel == null) return;
        stopAmbientAnimation();
        ambient.animate().cancel();
        glowingDockLabel = null;
        if (animations && !reducedMotion) ambient.animate().alpha(0f).setDuration(300).start();
        else ambient.setAlpha(0f);
    }

    private void hideGlass() {
        if (!glassShown) return;
        glassShown = false;
        glass.animate().cancel();
        if (animations && !reducedMotion) glass.animate().alpha(0f).setDuration(160).start();
        else glass.setAlpha(0f);
    }

    // ---- navigation ------------------------------------------------------------------------------

    @Override
    public boolean onTileVerticalKey(int position, int keyCode) {
        int count = adapter.appCount();
        int target;
        // Horizontal: swallow the key at a row's ends so focus never wraps to the next row or
        // escapes up into the top bar. Mid-row moves fall through to the default focus search.
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            boolean forward = rtlAppGrid ? keyCode == KeyEvent.KEYCODE_DPAD_LEFT : keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (forward && position == adapter.focusablePosition(count - 1) && adapter.isLibraryAt(count)) {
                focusLibrary();
                return true;
            }
            return GridNavigation.atHorizontalEdge(position, count, COLUMNS,
                    rtlAppGrid, keyCode == KeyEvent.KEYCODE_DPAD_LEFT);
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (position < COLUMNS) return true;
            target = position - COLUMNS;
        } else {
            int lastRowStart = ((count - 1) / COLUMNS) * COLUMNS;
            if (position >= lastRowStart) {
                if (adapter.isLibraryAt(count)) focusLibrary();
                return true;
            }
            target = Math.min(position + COLUMNS, count - 1);
        }
        focusTile(target);
        // The default focus search clicks for Left/Right; Up/Down are handled here, so click for them too.
        grid.playSoundEffect(keyCode == KeyEvent.KEYCODE_DPAD_UP
                ? SoundEffectConstants.NAVIGATION_UP : SoundEffectConstants.NAVIGATION_DOWN);
        return true;
    }

    @Override public void onLibraryFocused() {
        libraryFocusPending = false;
        hideGlass();
        hideDockGlow();
    }

    @Override public void onLibraryUp() {
        if (adapter.appCount() == 0) return;
        int lastRow = ((adapter.appCount() - 1) / COLUMNS) * COLUMNS;
        focusTile(Math.min(lastRow + lastFocused % COLUMNS, adapter.appCount() - 1));
    }

    private void focusLibrary() {
        cancelPendingFocusScroll();
        if (!reordering) {
            libraryFocusPending = false;
            return;
        }
        int position = adapter.appCount();
        if (!adapter.isLibraryAt(position)) return;
        RecyclerView.ViewHolder holder = grid.findViewHolderForAdapterPosition(position);
        if (holder != null) {
            View button = holder.itemView.findViewById(R.id.btnLibrary);
            Rect visible = new Rect();
            if (button.getGlobalVisibleRect(visible) && visible.height() >= button.getHeight()) {
                if (button.requestFocus()) libraryFocusPending = false;
                return;
            }
        }
        if (!animations) {
            grid.scrollToPosition(position);
            grid.post(() -> {
                if (appLibrary != null || !hasWindowFocus()) return;
                RecyclerView.ViewHolder footer = grid.findViewHolderForAdapterPosition(adapter.appCount());
                if (footer != null && adapter.isLibraryAt(adapter.appCount())
                        && footer.itemView.findViewById(R.id.btnLibrary).requestFocus()) libraryFocusPending = false;
            });
            return;
        }
        pendingFocusScroll = new RecyclerView.OnScrollListener() {
            @Override public void onScrollStateChanged(@NonNull RecyclerView rv, int state) {
                if (state != RecyclerView.SCROLL_STATE_IDLE) return;
                rv.removeOnScrollListener(this);
                if (pendingFocusScroll != this) return;
                pendingFocusScroll = null;
                RecyclerView.ViewHolder footer = rv.findViewHolderForAdapterPosition(position);
                if (footer != null && footer.itemView.findViewById(R.id.btnLibrary).requestFocus())
                    libraryFocusPending = false;
            }
        };
        grid.addOnScrollListener(pendingFocusScroll);
        grid.smoothScrollToPosition(position);
    }

    private void cancelPendingFocusScroll() {
        if (pendingFocusScroll != null) {
            grid.removeOnScrollListener(pendingFocusScroll);
            pendingFocusScroll = null;
            grid.stopScroll();
        }
    }

    private void focusTile(int position) {
        if (posterHome != null && !reordering) {
            if (posterPicker == null && !wallpaperOnly) posterHome.restore();
            return;
        }
        libraryFocusPending = false;
        cancelPendingFocusScroll();
        if (adapter.appCount() == 0) {
            if (adapter.isLibraryAt(0)) focusLibrary();
            return;
        }
        final int pos = adapter.focusablePosition(Math.max(0, Math.min(position, adapter.appCount() - 1)));
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(pos);
        if (vh != null) {
            View card = vh.itemView.findViewById(R.id.card);
            // Already focused (e.g. back from an app): no focus change fires, so restore the glass by hand.
            if (card.isFocused()) onTileFocused(pos, card);
            else card.requestFocus();
            return;
        }
        // Not laid out yet: scroll there, then focus once the scroll settles.
        if (!animations) {
            grid.scrollToPosition(pos);
            grid.post(() -> {
                RecyclerView.ViewHolder h = grid.findViewHolderForAdapterPosition(pos);
                if (h != null) h.itemView.findViewById(R.id.card).requestFocus();
            });
            return;
        }
        pendingFocusScroll = new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) return;
                rv.removeOnScrollListener(this);
                if (pendingFocusScroll != this) return;
                pendingFocusScroll = null;
                RecyclerView.ViewHolder h = rv.findViewHolderForAdapterPosition(pos);
                View target = h != null ? h.itemView.findViewById(R.id.card) : rv.getChildAt(0);
                if (target != null) target.requestFocus();
            }
        };
        grid.addOnScrollListener(pendingFocusScroll);
        grid.smoothScrollToPosition(pos);
    }

    // ---- top bar ---------------------------------------------------------------------------------

    /** Every settings entry shares the standard intent and the vendor fallback (SystemSettings). */
    private Intent systemIntent(String standardAction) {
        return SystemSettings.intent(this, standardAction);
    }

    private void open(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    private void openInput(String inputId) {
        open(new Intent(Intent.ACTION_VIEW).setDataAndType(
                TvContract.buildChannelUriForPassthroughInput(inputId),
                TvContract.Channels.CONTENT_ITEM_TYPE));
    }

    /** Use the system chooser when one is available. */
    private void showInputs() {
        if (!SidebarDestinations.openSystemInputs(this)) showAvailableInputs();
    }

    static boolean hasQuickPanelInputs(Context context) {
        TvInputManager manager = context.getSystemService(TvInputManager.class);
        if (manager == null) return false;
        for (TvInputInfo input : manager.getTvInputList()) {
            if (!input.isHidden(context) && (input.isPassthroughInput() || systemTuner(context, input) != null)) {
                return true;
            }
        }
        return false;
    }

    private static Intent systemTuner(Context context, TvInputInfo info) {
        if (info.getType() != TvInputInfo.TYPE_TUNER
                || (info.getServiceInfo().applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) == 0) return null;
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(TvContract.buildChannelsUriForInput(info.getId()), TvContract.Channels.CONTENT_TYPE);
        return intent.resolveActivity(context.getPackageManager()) == null ? null : intent;
    }

    /** List the TV input framework's HDMI, analog and tuner sources. */
    private void showAvailableInputs() {
        if (openPopup != null) openPopup.dismiss();
        View panel = getLayoutInflater().inflate(R.layout.popup_inputs, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);

        int width = Math.round(170 * density);
        final PopupWindow popup = glassPopup(panel, width);

        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        boolean sawNonHdmi = false;
        Intent liveTv = null;
        boolean tunerIsHw = false;
        boolean tunerIsAnalog = false;
        if (tim != null) {
            List<TvInputInfo> inputs = new ArrayList<>(tim.getTvInputList());
            // HDMI ports first in port order, then AV and the rest.
            Collections.sort(inputs, (a, b) -> {
                boolean ha = a.getType() == TvInputInfo.TYPE_HDMI, hb = b.getType() == TvInputInfo.TYPE_HDMI;
                if (ha != hb) return ha ? -1 : 1;
                return String.valueOf(a.loadLabel(this)).compareToIgnoreCase(String.valueOf(b.loadLabel(this)));
            });
            // An HDMI-CEC device (an Apple TV, a soundbar) gets an input of its own whose parent is the
            // port it sits on, so the port and the device would each get a row (Vestel MT7332: "HDMI 1"
            // and "HDMI Apple TV"). The device takes its port's row instead, and a bare port is listed
            // only when nothing on it speaks CEC.
            Set<String> inputIds = new HashSet<>();
            for (TvInputInfo info : inputs) inputIds.add(info.getId());
            Map<String, List<TvInputInfo>> cecDevices = new HashMap<>();
            for (TvInputInfo info : inputs) {
                String parent = info.getParentId();
                if (parent == null || !inputIds.contains(parent)) continue;
                if (!info.isPassthroughInput() || info.isHidden(this)) continue;
                List<TvInputInfo> onPort = cecDevices.get(parent);
                if (onPort == null) cecDevices.put(parent, onPort = new ArrayList<>());
                onPort.add(info);
            }
            // Some TVs (Sony) report every HDMI port as connected whether or not anything is plugged in,
            // so drop the HDMI status then. A TV with every port really in use loses it too.
            int hdmiPorts = 0, hdmiConnected = 0;
            for (TvInputInfo info : inputs) {
                if (!info.isPassthroughInput() || info.getType() != TvInputInfo.TYPE_HDMI) continue;
                if (info.getParentId() != null && inputIds.contains(info.getParentId())) continue;
                hdmiPorts++;
                if (tim.getInputState(info.getId()) == TvInputManager.INPUT_STATE_CONNECTED) hdmiConnected++;
            }
            boolean hdmiStateBogus = hdmiPorts > 1 && hdmiConnected == hdmiPorts;
            for (TvInputInfo info : inputs) {
                if (info.isHidden(this)) continue;
                if (!info.isPassthroughInput()) {
                    Intent tuner = systemTuner(this, info);
                    if (tuner == null) continue;
                    boolean hardware = info.getId().matches(".*/HW\\d+$");
                    boolean analog = info.getId().toLowerCase(Locale.ROOT).contains("analog");
                    if (liveTv == null || (hardware && !tunerIsHw)
                            || (hardware == tunerIsHw && tunerIsAnalog && !analog)) {
                        liveTv = tuner;
                        tunerIsHw = hardware;
                        tunerIsAnalog = analog;
                    }
                    continue;
                }
                // A CEC device's row is added with its port, below.
                if (info.getParentId() != null && inputIds.contains(info.getParentId())) continue;
                CharSequence l = info.loadLabel(this);
                String label = l == null ? info.getId() : l.toString();
                boolean hdmi = info.getType() == TvInputInfo.TYPE_HDMI;
                if (hdmi && !label.toUpperCase(Locale.ROOT).contains("HDMI")) label = "HDMI " + label;
                CharSequence custom = info.loadCustomLabel(this);
                boolean named = custom != null && custom.length() > 0 && !custom.toString().equals(label);
                if (!hdmi && rows.getChildCount() > 0 && !sawNonHdmi) addSeparator(rows);
                if (!hdmi) sawNonHdmi = true;
                List<TvInputInfo> devices = cecDevices.get(info.getId());
                if (devices != null) {
                    // "Apple TV · HDMI 1": the device's own name (or the one given to it or to its port in
                    // Settings > Inputs), then the port. Opening the device's input also makes it the CEC
                    // active source, which wakes it.
                    for (TvInputInfo device : devices) {
                        CharSequence name = device.loadCustomLabel(this);
                        if (name == null || name.length() == 0) name = named ? custom : device.loadLabel(this);
                        String deviceLabel = name == null || name.length() == 0 ? label : name + " \u00B7 " + label;
                        final String deviceId = device.getId();
                        int state = hdmiStateBogus ? -1 : tim.getInputState(deviceId);
                        addInputRow(rows, popup, R.drawable.ic_input, deviceLabel, state, () -> openInput(deviceId));
                    }
                    continue;
                }
                // The name given in Settings > Inputs (e.g. "MacBook Pro") goes first, the port after it.
                if (named) label = custom + " \u00B7 " + label;
                final String id = info.getId();
                // Analog AV jacks have no hotplug detection, and some TVs report them as always connected
                // (TCL Smart TV Pro G03 says "Connected" with nothing plugged in), so AV rows show no state.
                int state = !hdmi || hdmiStateBogus ? -1 : tim.getInputState(id);
                addInputRow(rows, popup, hdmi ? R.drawable.ic_input : R.drawable.ic_av, label, state,
                        () -> openInput(id));
            }
        }
        if (liveTv != null) {
            if (rows.getChildCount() > 0) addSeparator(rows);
            final Intent liveTvIntent = liveTv;
            addInputRow(rows, popup, R.drawable.ic_livetv, getString(R.string.live_tv), -1, () -> open(liveTvIntent));
        }
        if (rows.getChildCount() == 0) {
            openPopup = null;
            restartIdleClock();
            Toast.makeText(this, R.string.no_inputs, Toast.LENGTH_SHORT).show();
            return;
        }

        // Fit the widest row: TVs that report a status on every port (Sony) would otherwise squeeze the names out.
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        popup.setWidth(Math.max(width, Math.min(panel.getMeasuredWidth(), (int) (360 * density))));

        int inset = Math.round(32 * density);
        popup.setHeight(Math.min(panel.getMeasuredHeight(), Math.max(1, root.getHeight() - 2 * inset)));
        popup.showAtLocation(root, Gravity.TOP | Gravity.END, inset, inset);
        rows.getChildAt(0).requestFocus();
    }

    private PopupWindow glassPopup(View panel, int width) {
        final PopupWindow popup = new PopupWindow(panel, width, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));   // needed for Back to dismiss
        popup.setOutsideTouchable(true);
        popup.setAnimationStyle(0);
        popup.setElevation(0f);
        popup.setOnDismissListener(() -> {
            if (openPopup == popup) {
                openPopup = null;
                if (started && !isFinishing() && !isDestroyed()) restartIdleClock();
            }
        });
        root.removeCallbacks(showIdleClock);
        openPopup = popup;
        return popup;
    }

    /** Drop in: fade and unfold from the top edge, hanging under the anchor pill. */
    private void dropIn(PopupWindow popup, View panel, View anchor, int gravity) {
        panel.setAlpha(0f);
        panel.setPivotY(0f);
        panel.setScaleY(0.92f);
        panel.setTranslationY(-8 * density);
        popup.showAsDropDown(anchor, 0, (int) (10 * density), gravity);
        panel.animate().alpha(1f).scaleY(1f).translationY(0f).setDuration(reducedMotion ? Motion.REDUCED_MS : 220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
    }

    private void addSeparator(LinearLayout rows) {
        View line = new View(this);
        line.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) density);
        int m = (int) (6 * density), h = (int) (12 * density);
        lp.setMargins(h, m, h, m);
        rows.addView(line, lp);
    }

    private void addInputRow(LinearLayout rows, PopupWindow popup, int iconRes, String title, int state, Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_input, rows, false);
        ((ImageView) row.findViewById(R.id.icon)).setImageResource(iconRes);
        ((TextView) row.findViewById(R.id.title)).setText(title);
        TextView status = row.findViewById(R.id.status);
        View dot = row.findViewById(R.id.dot);
        // This TV reports "standby" for every port whether or not something is plugged in, so only
        // definite states are shown.
        if (state == TvInputManager.INPUT_STATE_CONNECTED) {
            status.setText(R.string.connected);
            dot.setVisibility(View.VISIBLE);
        } else if (state == TvInputManager.INPUT_STATE_DISCONNECTED) {
            status.setText(R.string.not_connected);
            dot.setVisibility(View.GONE);
        } else {
            status.setVisibility(View.GONE);
            dot.setVisibility(View.GONE);
        }
        row.setOnClickListener(v -> {
            popup.dismiss();
            action.run();
        });
        rows.addView(row);
    }

    // ---- launcher settings and application menu ---------------------------------------------------

    /**
     * Hold OK on a tile: a glass menu next to it. Move starts reorder mode with this tile already picked up;
     * Remove from Home takes the shortcut off (only with the app library on, where one press adds it back);
     * App info opens the TV's page for the app, which is what holding OK used to do.
     */
    @Override
    public void onTileLongPress(int position, View card) {
        if (reordering) return;
        String key = adapter.keyAt(position);
        String pkg = adapter.packageAt(position);
        // Empty dock slots and the Default-home tile carry the launcher's own package: no menu for them.
        if (key == null || pkg == null || pkg.equals(getPackageName())) return;
        View panel = getLayoutInflater().inflate(R.layout.popup_inputs, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);
        PopupWindow popup = glassPopup(panel, (int) (200 * density));
        if (dockRow && position < adapter.movableCount()) {
            boolean inDock = position < adapter.dockSlotCount();
            addSettingsMenuRow(rows, popup, inDock ? R.string.tile_replace_in_dock : R.string.tile_add_to_dock,
                    () -> startDockEditFor(key, inDock));
        }
        if (position < adapter.movableCount()) addSettingsMenuRow(rows, popup, R.string.tile_move, () -> {
            if (!beginReorder()) return;
            int at = adapter.positionOf(key);   // beginReorder can rebuild the tiles
            if (at < 0) return;
            focusTile(at);
            pickUp(at);
            Toast.makeText(this, R.string.reorder_hint, Toast.LENGTH_LONG).show();
        });
        if (appLibraryEnabled) addSettingsMenuRow(rows, popup, R.string.library_remove_shortcut, () -> {
            if (LibraryApps.save(this, pkg, false)) reloadApps(false);
            else Toast.makeText(this, R.string.library_save_failed, Toast.LENGTH_LONG).show();
        });
        addSettingsMenuRow(rows, popup, R.string.library_app_info, () -> open(new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))));
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        popup.setWidth(Math.max((int) (200 * density), panel.getMeasuredWidth()));
        // Dock tiles sit near the bottom of the screen: open the menu above the tile when it would not fit below.
        int[] at = new int[2];
        card.getLocationInWindow(at);
        int gap = (int) (10 * density), height = panel.getMeasuredHeight();
        if (at[1] + card.getHeight() + gap + height <= root.getHeight()) {
            dropIn(popup, panel, card, Gravity.START);
        } else {
            panel.setAlpha(0f);
            panel.setPivotY(height);
            panel.setScaleY(0.92f);
            panel.setTranslationY(8 * density);
            popup.showAtLocation(root, Gravity.NO_GRAVITY, at[0], Math.max(0, at[1] - gap - height));
            panel.animate().alpha(1f).scaleY(1f).translationY(0f).setDuration(220)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
        }
        rows.getChildAt(0).requestFocus();
    }

    private void addSettingsMenuRow(LinearLayout rows, PopupWindow popup, int title, Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_input, rows, false);
        row.findViewById(R.id.icon).setVisibility(View.GONE);
        row.findViewById(R.id.dot).setVisibility(View.GONE);
        row.findViewById(R.id.status).setVisibility(View.GONE);
        ((TextView) row.findViewById(R.id.title)).setText(title);
        row.setOnClickListener(v -> {
            popup.dismiss();
            action.run();
        });
        // The OK-up after opening the menu must not activate its first row.
        final boolean[] pressed = {false};
        row.setOnKeyListener((v, code, event) -> {
            if (code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) pressed[0] = true;
                return true;
            }
            boolean activate = pressed[0];
            pressed[0] = false;
            if (activate) {
                popup.dismiss();
                action.run();
            }
            return true;
        });
        rows.addView(row);
    }

}
