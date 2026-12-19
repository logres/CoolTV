package com.gathin.tvhome;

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
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;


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
public class MainActivity extends Activity {

    /** Sent by QuickSettingsActivity: open Launcher settings from here so Home rebuilds when they close. */
    static final String ACTION_WALLPAPER_CONTROLS = "com.gathin.tvhome.action.WALLPAPER_CONTROLS";
    static final String ACTION_LAUNCHER_SETTINGS = "com.gathin.tvhome.action.LAUNCHER_SETTINGS";
    /** Internal request to open the launcher's input picker. */
    static final String ACTION_VIEW_INPUTS = "com.android.tv.action.VIEW_INPUTS";
    private static final long MINUTE_MS = 60_000L;
    /** Idle time on Home before ClockActivity; 0 is off (config.xml, home_idle_clock_minutes). */
    private long idleClockMs;
    private boolean wallpaperOnly;
    private boolean returningFromApp;
    private final RemotePress wallpaperPress = new RemotePress();
    private WallpaperVersionDialog versionDialog;
    private File versionPressFile;
    private boolean awaitingArt;
    private final Runnable versionHold=()->{
        if(wallpaperPress.pending() || awaitingArt) showVersions();
    };
    private final Runnable expireVersionHold=this::cancelWallpaperPress;

    private void cancelWallpaperPress() {
        wallpaperPress.cancel();
        versionPressFile=null;
        awaitingArt=false;
        if(root!=null) {
            root.removeCallbacks(versionHold);
            root.removeCallbacks(expireVersionHold);
        }
    }

    private boolean showVersions() {
        File file=versionPressFile;
        if(!wallpaperOnly || versionDialog!=null || !hasWindowFocus() || file==null) return false;
        WallpaperVersions versions=WallpaperSubscription.versions(this,file);
        if(versions==null) return false;
        // A cover can precede the first video frame. The hold belongs only to this request.
        if(!wallpaperPlayer.settledOn(file)) {
            cancelWallpaperPress();
            if(file.equals(wallpaperPlayer.versionTarget())) {
                awaitingArt=true;
                versionPressFile=file;
                root.postDelayed(expireVersionHold,2500);
            }
            return true;
        }
        cancelWallpaperPress();
        WallpaperPlayer owner=wallpaperPlayer;
        String source=new WallpaperPlaylistStore(this).playbackSource();
        WallpaperVersionDialog dialog=new WallpaperVersionDialog(this,versions,file.getPath());
        versionDialog=dialog;
        owner.setEditing(true,true);
        dialog.setOnDismissListener(d->{
            if(versionDialog!=dialog) return;
            versionDialog=null;
            if(owner!=wallpaperPlayer || isDestroyed() || isFinishing()) return;
            try {
                if(dialog.result!=null && wallpaperOnly) owner.changeVersion(source,file,versions,dialog.result);
            } catch(IOException stale) {
                Toast.makeText(this,"壁纸已更新，请重新选择",Toast.LENGTH_SHORT).show();
            } finally {
                owner.setEditing(false,false);
            }
        });
        dialog.show();
        return true;
    }

    // Back can arrive here as an orphaned release from the input picker or a different app.
    private boolean wallpaperRelease(KeyEvent event) {
        if(!hasWindowFocus() || event.isCanceled()) { cancelWallpaperPress(); return false; }
        int key=event.getKeyCode();
        boolean ok=key==KeyEvent.KEYCODE_DPAD_CENTER || key==KeyEvent.KEYCODE_ENTER
                || key==KeyEvent.KEYCODE_NUMPAD_ENTER;
        if(awaitingArt && event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0)
            cancelWallpaperPress();
        if(wallpaperPress.begin(event,wallpaperOnly)) {
            root.removeCallbacks(versionHold);
            versionPressFile=wallpaperOnly && ok?wallpaperPlayer.versionTarget():null;
            if(versionPressFile!=null) root.postDelayed(versionHold,Math.max(0,event.getDownTime()
                    +android.view.ViewConfiguration.getLongPressTimeout()-android.os.SystemClock.uptimeMillis()));
        } else if(ok && event.isLongPress() && wallpaperPress.pending()) {
            showVersions();
        }
        if(!wallpaperPress.finish(event,wallpaperOnly)) return false;
        root.removeCallbacks(versionHold);
        if(ok && event.getEventTime()-event.getDownTime()>=android.view.ViewConfiguration.getLongPressTimeout()
                && showVersions()) return false;
        versionPressFile=null;
        return true;
    }
    private final java.util.ArrayList<View> wallpaperHidden = new java.util.ArrayList<>();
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
    private final SideKeys dialogMenuKeys=new SideKeys(android.view.ViewConfiguration.getLongPressTimeout());
    private java.lang.ref.WeakReference<Dialog> menuOwner=new java.lang.ref.WeakReference<>(null);

    private QuickSidebar shownSidebar;
    void showQuickPanel(QuickSidebar panel,boolean visible) {
        // A previous drawer may still be detaching when a new one opens.
        if(!visible && shownSidebar!=panel) return;
        shownSidebar=visible ? panel : null;
        if(posterHome!=null) posterHome.showQuickPanel(visible);
    }

    boolean allowsQuickPanel() { return posterPicker == null && posterChannels == null && settingsControls == null; }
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
    }

    // A pending long press may have arrived on a video cover before the first frame.
    void wallpaperReady(File file) {
        if(wallpaperOnly && awaitingArt && file!=null && file.equals(versionPressFile)
                && wallpaperPlayer.settledOn(file)) {
            root.removeCallbacks(versionHold);
            root.post(versionHold);
        }
    }

    private void exitWallpaperOnly() {
        if (!wallpaperOnly) return;
        wallpaperOnly = false;
        cancelWallpaperPress();
        if(versionDialog!=null) {
            versionDialog.setOnDismissListener(null);
            versionDialog.dismiss();
            versionDialog=null;
            wallpaperPlayer.setEditing(false,false);
        }
        wallpaperPlayer.setFullscreen(false);
        root.setKeepScreenOn(false);
        for (View child : wallpaperHidden) child.setVisibility(View.VISIBLE);
        wallpaperHidden.clear();
        if (posterHome != null) posterHome.restore(fullCommand);
        wallpaperPlayer.start();
        restartIdleClock();
    }
    private final Runnable showIdleClock = () -> startActivity(new Intent(this, ClockActivity.class));
    private AppAdapter adapter;
    private FrameLayout root;
    private WallpaperPlayer wallpaperPlayer;
    private final Runnable checkSubscription = new Runnable() {
        @Override public void run() {
            WallpaperSubscription.requestAll(MainActivity.this, false, null);
            root.postDelayed(this, WallpaperSubscription.INTERVAL);
        }
    };
    private float density;
    /** Additional remote key codes for settings and inputs while Home has focus. */
    private int[] settingsKeycodes = new int[0];
    private int[] inputKeycodes = new int[0];
    private boolean settingsKeyPanel;
    /** Between onStop and onStart: Home was fully covered by an app, not just by the translucent quick panel. */
    private boolean stopped;
    /** Between onStart and onStop: Home is (at least partly) on screen. */
    private boolean started;
    /** Rebuild the tiles on the way back to Home only when apps changed meanwhile (TileRefresh). */
    private final TileRefresh tileRefresh = new TileRefresh();
    /** PackageManager's change counter at the last rebuild, to catch a package broadcast that never arrived. */
    private int packageSequence;
    /** Pin and recent-app state used for the last dock build. */
    private long dockRevision = -1;
    /** A popup owned by Home, so onPause can close it. */
    private PopupWindow openPopup;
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
            reloadApps();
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
        EdgeMotion.configure(cfg);
        idleClockMs = cfg.homeIdleClockMinutes * MINUTE_MS;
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
        root.addView(wallpaperTint,
                new FrameLayout.LayoutParams(-1,-1));
        paintWallpaperTone(WallpaperTone.ORIGINAL);
        adapter = new AppAdapter(this, cfg);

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
        if(options.contains("illustrated_home") || options.contains("remote_menu_short_press"))
            options.edit().remove("illustrated_home").remove("remote_menu_short_press").apply();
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
    private android.app.Dialog settingsControls;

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

    private DesktopSettings desktopSettings;

    void refreshDesktopSettings() {
        if (desktopSettings!=null) desktopSettings.refresh();
    }

    void showPosterMenu() { showPosterMenu(false); }

    private void showPosterMenu(boolean desktop) {
        if (settingsControls!=null || isFinishing() || isDestroyed()) return;
        root.removeCallbacks(showIdleClock);
        WallpaperSheet sheet=new WallpaperSheet(this,posterHome==null ? null : posterHome.menuStyle());
        DesktopSettings page=new DesktopSettings(this,sheet);
        settingsControls=sheet;
        desktopSettings=page;
        float alpha=panelMotion.homeAlpha(posterHome);
        sheet.setOnDismissListener(d -> {
            if(settingsControls!=sheet) return;
            settingsControls=null;
            desktopSettings=null;
            if(posterHome!=null) panelMotion.reveal(posterHome, alpha);
            restartIdleClock();
            if(page.changed() && !isFinishing() && !isDestroyed()) recreate();
        });
        page.show(desktop);
        sheet.show();
        if(posterHome!=null) posterHome.setAlpha(0f);
    }

    private PosterChannelDialog posterChannels;
    private boolean backToWallpaperSidebar;
    private static final int NO_GALLERY_RETURN=-2;
    private int galleryNumber=NO_GALLERY_RETURN;
    private String galleryPath;

    void openPosterChannels() {
        if (isFinishing() || isDestroyed() || wallpaperOnly || posterPicker!=null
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
        if(galleryNumber!=NO_GALLERY_RETURN) channel.returnToGallery(galleryNumber,galleryPath);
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
        if (posterHome == null || posterPicker != null || wallpaperOnly) return;
        if (!posterHome.canChoose()) {
            Toast.makeText(this,"请先选一张壁纸",Toast.LENGTH_SHORT).show();
            return;
        }
        root.removeCallbacks(showIdleClock);
        wallpaperPlayer.setEditing(true, false);
        posterCommand = posterHome.focusedCommand();
        posterPicker = new PosterLayoutView(this, posterHome, wallpaperPlayer.previewFrame());
        PageMotion.layoutPreview(root,true,true);
        ((FrameLayout) findViewById(R.id.homeHost)).addView(posterPicker, new FrameLayout.LayoutParams(-1, -1));
        panelMotion.enter(posterPicker,EdgeMotion.menu(true));
        posterPicker.requestFocus();
    }

    void showAppIcons() {
        if (settingsControls!=null || posterHome==null || posterPicker!=null || wallpaperOnly
                || isFinishing() || isDestroyed()) return;
        root.removeCallbacks(showIdleClock);
        int command=posterHome.focusedCommand();
        settingsControls=AppIconMenu.open(this,()->{
            settingsControls=null;
            if (posterHome!=null) posterHome.restore(command);
            restartIdleClock();
        });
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
        root.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (wallpaperOnly) exitWallpaperOnly();
            showPosterMenu(true);
        });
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
        cancelWallpaperPress();
        if (openWallpaperControlsIfAsked(intent)) return;
        if (openLauncherSettingsIfAsked(intent)) return;
        if (openInputsIfAsked(intent)) return;
        if (intent == null || !intent.hasCategory(Intent.CATEGORY_HOME)) return;
        backToWallpaperSidebar=false;
        galleryNumber=NO_GALLERY_RETURN;
        galleryPath=null;
        if (posterChannels!=null) posterChannels.dismiss();
        closePosterPicker();
        if (wallpaperOnly) exitWallpaperOnly();
        // A HOME intent that brought us back from HDMI or an app must not erase its launch target.
        if (stopped || returningFromApp || !hasWindowFocus()) {
            return;
        }
        if (posterHome != null) posterHome.first();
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
        cancelWallpaperPress();
        returningFromApp = false;
        restartIdleClock();
        if (tileRefresh.onResume(packagesChangedSinceRebuild()) || dockRevision!=DockHistory.revision(this))
            reloadApps();
        wallpaperPlayer.start();
        SidebarService.homeResumed(this);
        refreshDesktopSettings();
        if (posterHome != null) {
            posterHome.updateTime();
            posterHome.refreshDesign();
            posterHome.refreshIcons();
            if (posterPicker == null && !wallpaperOnly && settingsControls == null
                    && posterChannels == null && homeQuickPanel == null) {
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

    private void reloadApps() {
        adapter.reload();
        dockRevision = DockHistory.revision(this);
        if (posterHome != null) posterHome.reload();
        packageSequence = currentPackageSequence(packageSequence);
    }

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
        cancelWallpaperPress();
        if (posterHome != null) posterHome.rememberControls();
        panelMotion.clear();
        cancelLocalMenu();
        if (homeQuickPanel != null) homeQuickPanel.dismiss();
        SidebarService.homeLeaving(this);
        root.removeCallbacks(checkSubscription);
        root.removeCallbacks(primeWallpapers);
        if (posterChannels!=null) posterChannels.dismiss();
        closePosterPicker();
        exitWallpaperOnly();
        root.removeCallbacks(showIdleClock);
        wallpaperPlayer.stop();
        handler.removeCallbacks(minuteTick);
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
        tileRefresh.invalidate();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            cancelWallpaperPress();
            cancelLocalMenu();
        }
    }

    @Override
    protected void onDestroy() {
        cancelWallpaperPress();
        if(versionDialog!=null) {
            versionDialog.setOnDismissListener(null);
            versionDialog.dismiss();
            versionDialog=null;
        }
        panelMotion.clear();
        super.onDestroy();
        if (posterChannels!=null) {
            posterChannels.setOnDismissListener(null);
            posterChannels.dismiss();
            posterChannels=null;
        }
        if (settingsControls != null) {
            desktopSettings=null;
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
            if (settingsKeyPanel) open(new Intent(this, QuickSettingsActivity.class));
            else {
                SystemSettings destination=SystemSettings.main(this);
                if (destination!=null) open(destination.intent);
                else showPosterMenu();
            }
        }
        return true;
    }

    private boolean isSettingsKey(int code) {
        if (code == KeyEvent.KEYCODE_SETTINGS) return true;
        for (int configured : settingsKeycodes) if (code == configured) return true;
        return false;
    }

    private void showHomeQuickPanel() {
        if (isFinishing() || isDestroyed() || homeQuickPanel != null) return;
        root.removeCallbacks(showIdleClock);
        homeQuickPanel = QuickSidebar.showOnHome(this,() -> {
            homeQuickPanel = null;
            if (started && hasWindowFocus() && !isFinishing() && !isDestroyed()) restartIdleClock();
        });
        if (homeQuickPanel == null) restartIdleClock();
    }

    // Only the topmost Home window owns the pending single tap.
    private void cancelPendingMenuTap() {
        if(localSingleTap!=null) handler.removeCallbacks(localSingleTap);
        localSingleTap=null;
    }

    private void cancelLocalMenu() {
        dialogMenuKeys.cancel();
        localMenuKeys.cancel();
        cancelPendingMenuTap();
    }

    private void onHomeMenuTap(Runnable action) {
        if(localSingleTap!=null) handler.removeCallbacks(localSingleTap);
        localSingleTap=()->{ localSingleTap=null; action.run(); };
        handler.postDelayed(localSingleTap,SideKeys.DOUBLE_TAP_MS+25);
    }

    private void menuGesture(KeyEvent event,SideKeys keys,Dialog owner) {
        boolean down=event.getAction()==KeyEvent.ACTION_DOWN;
        SideKeys.Reply reply=keys.event(SideKeys.MENU,down,event.getEventTime(),
                event.getRepeatCount(),event.isCanceled(),false);
        if(reply.consume) {
            cancelPendingMenuTap();
            if(reply.op==SideKeys.Op.OPEN) showHomeQuickPanel();
            return;
        }
        if(down || !keys.pendingTap()) return;
        if(owner instanceof PosterChannelDialog) {
            PosterChannelDialog bar=(PosterChannelDialog)owner;
            if(bar.canDismissFromMenu()) onHomeMenuTap(bar::dismissFromMenu);
        } else if(owner==null && !wallpaperOnly) {
            onHomeMenuTap(()->{
                if(homeControlsReady()) openPosterChannels();
            });
        }
    }

    // Dialogs receive MENU independently. Only the top-level wallpaper bar toggles on a single tap.
    boolean wallpaperMenu(KeyEvent event,Dialog window) {
        if(event.getKeyCode()!=KeyEvent.KEYCODE_MENU) {
            if(event.getAction()==KeyEvent.ACTION_DOWN) cancelLocalMenu();
            return false;
        }
        if(menuOwner.get()!=window) {
            menuOwner=new java.lang.ref.WeakReference<>(window);
            cancelLocalMenu();
        }
        if(event.getAction()==KeyEvent.ACTION_MULTIPLE || !window.isShowing()
                || !window.getWindow().getDecorView().hasWindowFocus()) {
            cancelLocalMenu();
            return true;
        }
        menuGesture(event,dialogMenuKeys,window);
        return true;
    }

    private boolean localMenu(KeyEvent event) {
        if(event.getKeyCode()!=KeyEvent.KEYCODE_MENU) {
            if(event.getAction()==KeyEvent.ACTION_DOWN && localMenuKeys.pendingTap()) cancelLocalMenu();
            return false;
        }
        if(!hasWindowFocus() || !allowsQuickPanel() || !wallpaperOnly && !homeControlsReady()
                || event.getAction()==KeyEvent.ACTION_MULTIPLE) return false;
        menuGesture(event,localMenuKeys,null);
        return true;
    }

    private boolean homeControlsReady() {
        return hasWindowFocus() && !isFinishing()
                && settingsControls == null && posterChannels == null && homeQuickPanel == null
                && !wallpaperOnly
                && (openPopup == null || !openPopup.isShowing());
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int wallpaperKey = event.getKeyCode();
        if (localMenu(event)) return true;
        if (posterPicker != null && posterPicker.handle(event)) return true;
        if (wallpaperOnly) {
            if (wallpaperKey == KeyEvent.KEYCODE_DPAD_LEFT || wallpaperKey == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && !event.isCanceled()) {
                    cancelWallpaperPress();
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
        } else if (homeControlsReady() && wallpaperKey == KeyEvent.KEYCODE_BACK) {
            if (wallpaperRelease(event)) enterWallpaperOnly();
            return true;
        }
        if (isInputKey(event.getKeyCode())) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) showInputs();
            return true;
        }
        if (handleSettingsKey(event)) return true;
        if (posterHome != null && !wallpaperOnly && posterPicker == null) {
            if (!posterHome.hasFocus()) posterHome.restore();
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean isInputKey(int code) {
        if (code == KeyEvent.KEYCODE_TV_INPUT || code == KeyEvent.KEYCODE_TV) return true;
        for (int configured : inputKeycodes) if (code == configured) return true;
        return false;
    }

    @Override
    public void onBackPressed() {
        if (posterPicker != null) closePosterPicker();
        else if (homeControlsReady()) enterWallpaperOnly();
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
    void showInputs() {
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

    void onTileLongPress(int position, View card) {
        if (settingsControls!=null || isFinishing() || isDestroyed()) return;
        String pkg=adapter.packageAt(position);
        if (pkg==null || getPackageName().equals(pkg)) return;
        String label=BuiltinAppIcons.friendlyName(pkg,adapter.labelAt(position));
        int accent=posterHome==null ? PosterRibbon.SKY : posterHome.menuStyle().marker;
        root.removeCallbacks(showIdleClock);
        settingsControls=AppActionMenu.open(this,card,pkg,label,accent,
                () -> { if (dockRevision!=DockHistory.revision(this)) reloadApps(); },
                () -> {
                    settingsControls=null;
                    if (posterHome!=null && !wallpaperOnly) posterHome.restore();
                    restartIdleClock();
                });
    }
}
