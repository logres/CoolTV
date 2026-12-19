package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.media.AudioManager;
import android.net.Uri;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.exoplayer.ExoPlayer;

/** Displays and rotates a theme's local wallpaper images while Home is visible. */
final class WallpaperPlayer {
    private final FrameLayout root, art;
    private final UhdLayer uhd;
    private final Runnable enhance=this::enhanceIfSettled;
    private final ImageView image;
    private final ImageView matte;
    private File visibleFile, stillFile;
    private java.util.function.Consumer<File> presentation, coverTone;
    private File coveredFile;
    private PosterStyle poster;
    private boolean fullscreen;
    private boolean editing;
    private boolean containVideo;
    private File matteSource;
    private final TextureView video;
    private final List<File> files;
    private final long interval;
    private final String order;
    private final SharedPreferences preferences;
    private final SharedPreferences libraryPreferences;
    private final WallpaperPlaylistStore playlistStore;
    private WallpaperPlaylistStore.Playlist playlist;
    private int playlistIndex = -1;
    private WallpaperPlaylistStore.Playlist fixedGroup;
    private String fixedCursor;
    private boolean sourceChanged;
    private int direction = 1;
    private volatile int warmRevision;
    private final Runnable neighbor = this::prepareNeighbor;
    private long playlistRemainingMs;
    private long playlistDeadlineMs;
    private final Runnable playlistTick = this::advancePlaylist;
    private final Set<String> failedPlaylistPaths = new HashSet<>();
    private volatile int playlistGeneration;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final ExecutorService ahead = Executors.newSingleThreadExecutor();
    private final WallpaperDecode<Bitmap> stills;
    private final Random random = new Random();
    private final java.util.ArrayDeque<String> shuffleHistory=new java.util.ArrayDeque<>();
    private final int width;
    /** config wallpaper_true_color: ARGB_8888 instead of RGB_565. */
    private final Bitmap.Config bitmapConfig;
    private final int height;
    /** The picture on screen, released once the next one has been drawn. */
    private Bitmap current;
    private boolean active;
    private boolean rotationFrozen;
    private boolean closed;
    private boolean loading;
    private String displayed = "";
    /** wallpaper_captions: the shown picture's name from wallpapers/captions.txt; null when off or there are none. */
    private final TextView caption;
    private final Map<String, String> names;
    private File activeVideo;
    private ExoPlayer mediaPlayer;
    private Player.Listener videoEvents;
    private final Runnable retireVideo = () -> {
        if (activeVideo == null) releaseVideo();
    };
    private boolean videoPrepared;
    private boolean videoFirstFrame;
    private boolean hasAudioTrack;
    private final AudioManager audioManager;
    private File parkedVideo;
    private long parkedAt;
    private boolean soundAllowed;
    private boolean hasAudioFocus, focusRequested;
    private final AudioManager.OnAudioFocusChangeListener audioFocusListener = focus -> {
        hasAudioFocus = focus == AudioManager.AUDIOFOCUS_GAIN && focusRequested && soundAllowed && active && !editing && !closed;
        updateVideoVolume();
    };
    private ImageView transition;
    private Bitmap transitionBitmap;
    private final Runnable transitionTimeout = () -> finishTransition(false);
    private WallpaperRecovery recovery = new WallpaperRecovery();
    private final Runnable reopen = this::retryWhileVisible;
    private boolean covered;
    private boolean waitingForLibrary;

    private void retryWhileVisible() {
        if (active && !closed && !covered && !loading && activeVideo != null && mediaPlayer == null) openVideo();
    }

    WallpaperPlayer(Context context, FrameLayout root, Config config) {
        this.root = root;
        art=new FrameLayout(context);
        root.addView(art,0,new FrameLayout.LayoutParams(-1,-1));
        stills = new WallpaperDecode<>(decoder,ahead,root::post,Bitmap::recycle);
        files = new ArrayList<>(config.wallpapers);
        interval = config.wallpaperRotationMinutes * 60_000L;
        bitmapConfig = config.wallpaperTrueColor ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
        order = config.wallpaperOrder;
        preferences = context.getSharedPreferences("wallpaper_rotation", Context.MODE_PRIVATE);
        libraryPreferences = context.getSharedPreferences("wallpaper_library", Context.MODE_PRIVATE);
        playlistStore = new WallpaperPlaylistStore(context);
        WallpaperPlaylistStore.Entry pinned=FixedWallpaper.onStart(context);
        if(pinned!=null && !pinned.video) {
            files.clear();
            files.add(new File(pinned.path));
        }
        playlist = playlistStore.getActive();
        audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        String videoPath = libraryPreferences.getString("active_video", "");
        activeVideo = pinned!=null ? (pinned.video ? new File(pinned.path) : null)
                : playlist != null || TextUtils.isEmpty(videoPath) ? null : new File(videoPath);
        if (activeVideo != null && (!activeVideo.isAbsolute() || !activeVideo.isFile())) {
            Log.w("TvHome.Wallpaper", "Clearing missing video wallpaper");
            if(pinned==null) libraryPreferences.edit().remove("active_video").apply();
            activeVideo = null;
        }
        waitingForLibrary = config.wallpaperEnabled && pinned == null && playlist == null
                && activeVideo == null && files.isEmpty() && PosterSlots.imageChoice(context) == null
                && playlistStore.resumeId().isEmpty();
        // Playback state belongs to one collection. Changing the collection starts from its first
        // picture instead of resuming a filename that belonged to the previous one.
        String collection = collectionKey(files);
        if (pinned==null && !collection.equals(preferences.getString("collection", ""))) {
            preferences.edit().putString("collection", collection)
                    .remove("image").remove("changed").apply();
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        width = metrics.widthPixels;
        height = metrics.heightPixels;
        matte = new ImageView(context);
        matte.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        matte.setScaleType(ImageView.ScaleType.CENTER_CROP);
        matte.setVisibility(View.INVISIBLE);
        matte.setBackgroundColor(0xff101522);
        matte.setColorFilter(0x4d101522);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            matte.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(44, 44,
                    android.graphics.Shader.TileMode.CLAMP));
        }
        image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        names = config.wallpaperCaptions && config.wallpaperEnabled && !files.isEmpty()
                ? WallpaperCaptions.read(files.get(0).getParentFile()) : Collections.emptyMap();
        caption = names.isEmpty() ? null : makeCaption(context, root);
        if (playlist != null || (pinned!=null || config.wallpaperEnabled) && !files.isEmpty()) {
            art.addView(image, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (playlist == null) showFirst();
        }
        video = new TextureView(context);
        uhd = new UhdLayer(root,art,video);
        video.setAlpha(0f); // Keep the static wallpaper visible until the first video frame is ready.
        video.setOpaque(true);
        video.addOnLayoutChangeListener((v, l, t, r, b, a, c, d, e) -> applyVideoTransform());
        video.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (activeVideo != null || playlist != null) {
            art.addView(video, image.getParent() == art ? 1 : 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    /**
     * The picture Home opens with is decoded right here, on the main thread, as the single wallpaper always was:
     * Home's first frame already has it instead of drawing the plain colour and the picture popping in later.
     * Only the later changes of a rotation decode in the background.
     */
    private void showFirst() {
        String previous = preferences.getString("image", "");
        File first = WallpaperRotation.find(files, previous);
        if (first == null) first = WallpaperRotation.pick(files, previous, order, random);
        while (first != null) {
            Bitmap bitmap = decode(first);
            if (bitmap != null) {
                stillFile = first;
                visibleFile = first;
                show(bitmap);
                // The picture covers the whole screen: the root's plain colour under it is overdraw.
                root.setBackground(null);
                displayed = first.getName();
                showCaption(false);
                if (!displayed.equals(previous) && !FixedWallpaper.active(root.getContext())) {
                    preferences.edit().putString("image", displayed)
                            .putLong("changed", System.currentTimeMillis()).apply();
                }
                return;
            }
            files.remove(first);   // unreadable or over 4K: try another, or keep the plain colour
            first = WallpaperRotation.pick(files, previous, order, random);
        }
    }

    // An empty Home adopts the first playable entry once. Subsequent imports do not change the selection.
    private boolean startLibrary() {
        if (!waitingForLibrary || !active || closed || editing || loading) return false;
        Context app = root.getContext();
        if (visibleFile != null || activeVideo != null || playlist != null || FixedWallpaper.active(app)
                || PosterSlots.imageChoice(app) != null || !playlistStore.resumeId().isEmpty()) {
            waitingForLibrary = false;
            return false;
        }
        if (WallpaperSubscription.empty(app)) return false;
        WallpaperPlaylistStore.Playlist source = PosterSlots.source(app, PosterSlots.ALL);
        if (source == null || source.entries.isEmpty()) return false;
        WallpaperPlaylistStore.Entry entry = source.entries.get(0);
        File file = new File(entry.path);
        try {
            PosterSlots.pin(app,file,entry.video,entry.title,null,PosterSlots.ALL,false);
        } catch (java.io.IOException unavailable) { return false; }
        waitingForLibrary = false;
        select(null,entry,null);
        return true;
    }

    void start() {
        active = true;
        scheduleEnhancement();
        refreshSound();
        if (covered) return;
        rotationFrozen = false;
        if (startLibrary()) return;
        if (loading && playlist == null) return;
        if (playlist != null) {
            if (playlistIndex < 0 || !loading && current == null && activeVideo == null) {
                playlistIndex = -1;
                advancePlaylist();
            }
            else {
                if (!loading && activeVideo != null) {
                    if (mediaPlayer == null) openVideo();
                    else { mediaPlayer.play(); revealVideo(); }
                }
                schedulePlaylist(playlistRemainingMs > 0 ? playlistRemainingMs : playlist.intervalSeconds * 1000L);
            }
            return;
        }
        if (activeVideo != null) {
            if (mediaPlayer == null) openVideo();
            else {
                if (videoPrepared) requestAudioFocus();
                mediaPlayer.play();
                revealVideo();
            }
            updateVideoVolume();
        }
        update();
    }

    void stop() {
        active = false;
        root.removeCallbacks(enhance);
        uhd.leave(false);
        trimAhead();
        if (playlist != null) {
            root.removeCallbacks(playlistTick);
            if (!editing) playlistRemainingMs = Math.max(1, playlistDeadlineMs - SystemClock.uptimeMillis());
            if (loading) {
                playlistGeneration++;
                stills.cancel();
                finishTransition(false);
                loading = false;
                playlistIndex = -1;
            }
        }
        abandonAudioFocus();
        parkVideo();
    }

    /** A pause alone keeps a 4K codec and its backing buffers allocated. */
    private void parkVideo() {
        root.removeCallbacks(reopen);
        if (mediaPlayer==null) return;
        if (activeVideo!=null) {
            parkedVideo=activeVideo;
            parkedAt=Math.max(0L,mediaPlayer.getCurrentPosition());
            if (transition==null && uhd.snapshot()!=null) {
                overlay(uhd.snapshot(),false);
                root.removeCallbacks(transitionTimeout);
            } else if (transition==null && showingVideo() && video.isAvailable()) {
                try {
                    Bitmap still=video.getBitmap(640,360);
                    if(still!=null) {
                        overlay(still,true);
                        root.removeCallbacks(transitionTimeout);
                    }
                } catch(RuntimeException | OutOfMemoryError ignored) { }
            }
        }
        releaseVideo();
        video.setAlpha(0f);
    }

    /** Freezes picture rotation for wallpaper-only mode, without pausing a selected video wallpaper. */
    void freezeStaticRotation() {
        rotationFrozen = true;
    }

    boolean isWallpaperView(View view) {
        return view == art || view == transition || uhd.owns(view);
    }

    /** Holds the outgoing wallpaper over this player's layers until its replacement is visible. */
    void transitionFrom(WallpaperPlayer previous) {
        Bitmap frame = previous.captureFrame();
        if (frame != null) {
            overlay(frame,true);
            if (activeVideo == null && playlist == null) finishTransition(true);
        }
        if (previous.active) start();
    }

    // Cached art can appear well before the full frame. Tint it without moving the playlist cursor.
    private void cover(File file, Bitmap frame) {
        overlay(frame,false);
        coveredFile=file;
        if (coverTone != null) coverTone.accept(file);
    }

    private void overlay(Bitmap frame, boolean owned) {
        finishTransition(false);
        // WallpaperFrames owns shared covers, only a private capture may be recycled here.
        transitionBitmap = owned ? frame : null;
        transition = new ImageView(root.getContext());
        transition.setScaleType(ImageView.ScaleType.CENTER_CROP);
        transition.setImageBitmap(frame);
        transition.setFocusable(false);
        transition.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int layer = root.indexOfChild(art);
        root.addView(transition,layer+1,new FrameLayout.LayoutParams(-1,-1));
        root.postDelayed(transitionTimeout,8000);
    }

    private Bitmap captureFrame() {
        try {
            if (uhd.snapshot()!=null) return uhd.snapshot().copy(Bitmap.Config.ARGB_8888,false);
            if (activeVideo != null && video.isAvailable() && video.getAlpha() > 0f) {
                Bitmap frame = video.getBitmap(Math.max(1, root.getWidth()), Math.max(1, root.getHeight()));
                if (frame != null) return frame;
            }
            if (current == null) return null;
            return current.copy(Bitmap.Config.ARGB_8888, false);
        } catch (RuntimeException | OutOfMemoryError failure) {
            Log.w("TvHome.Wallpaper", "Unable to capture outgoing wallpaper", failure);
            return null;
        }
    }

    private void finishTransition(boolean fade) {
        ImageView overlay = transition;
        if (overlay == null) return;
        root.removeCallbacks(transitionTimeout);
        overlay.animate().cancel();
        if (fade && !closed && EdgeMotion.allowed(overlay)) {
            overlay.animate().alpha(0f).setDuration(transitionBitmap == null ? 90 : 150).withEndAction(() -> removeTransition(overlay)).start();
        } else removeTransition(overlay);
    }

    private void removeTransition(ImageView overlay) {
        if (transition != overlay) return;
        root.removeView(overlay);
        overlay.setImageDrawable(null);
        transition = null;
        if (coveredFile != null) {
            boolean cancelled = !coveredFile.equals(visibleFile);
            coveredFile=null;
            if (cancelled && !closed && coverTone!=null) coverTone.accept(visibleFile);
        }
        Bitmap frame = transitionBitmap;
        transitionBitmap = null;
        if (frame != null) root.postDelayed(frame::recycle, 500);
    }

    void close() {
        active = false;
        closed = true;
        root.removeCallbacks(enhance);
        uhd.close();
        playlistGeneration++;
        root.removeCallbacks(playlistTick);
        trimAhead();
        stills.cancel();
        ahead.shutdownNow();
        decoder.shutdownNow();
        finishTransition(false);
        releaseVideo();
        image.animate().cancel();
        image.setImageDrawable(null);
        presentation = null;
        coverTone = null;
        matte.setImageDrawable(null);
        root.removeView(art);
        if (caption != null) {
            caption.animate().cancel();
            root.removeView(caption);
        }
        Bitmap old = current;
        current = null;
        // The render thread may still hold the ImageView's previous display list for this frame.
        if (old != null) root.postDelayed(old::recycle, 500);
    }

    void update() {
        if (playlist != null) return;
        if (!active || rotationFrozen || activeVideo != null || closed || loading || files.isEmpty()) return;
        String previous = preferences.getString("image", "");
        File selected = WallpaperRotation.find(files, previous);
        long changed = preferences.getLong("changed", 0);
        if (selected == null || WallpaperRotation.due(changed, System.currentTimeMillis(), interval)) {
            selected = WallpaperRotation.pick(files, previous, order, random);
        }
        if (selected == null || selected.getName().equals(displayed)) return;
        File next = selected;
        final int generation=playlistGeneration;
        loading = true;
        decoder.execute(() -> {
            if (generation != playlistGeneration) return;
            Bitmap bitmap = decode(next);
            root.post(() -> {
                if (generation != playlistGeneration) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                loading = false;
                if (closed || !active || rotationFrozen || playlist!=null) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                if (bitmap == null) {
                    files.remove(next);
                    Log.w("TvHome.Wallpaper", "Skipping unreadable image");
                    update();
                    return;
                }
                stillFile = next;
                show(bitmap);
                notifyArt(next);
                displayed = next.getName();
                showCaption(true);
                if (!displayed.equals(previous) || changed == 0) {
                    preferences.edit().putString("image", displayed)
                            .putLong("changed", System.currentTimeMillis()).apply();
                }
            });
        });
    }

    /**
     * Small light text under the top-right buttons, above everything else and never focusable. It sits where the
     * top bar ends in every layout, so it does not cover the clock, the stats line or the tiles.
     */
    private static TextView makeCaption(Context context, FrameLayout root) {
        float dp = context.getResources().getDisplayMetrics().density;
        TextView text = new TextView(context);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        text.setTextColor(0xD9FFFFFF);
        text.setShadowLayer(6 * dp, 0, dp, 0xCC000000);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setMaxWidth(Math.round(520 * dp));
        text.setFocusable(false);
        text.setAlpha(0f);
        try {
            text.setTypeface(UiFont.get(context, R.string.font_regular));
        } catch (Exception ignored) {
            // the system font is fine
        }
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        params.topMargin = Math.round(110 * dp);
        params.setMarginEnd(Math.round(62 * dp));
        root.addView(text, params);
        return text;
    }

    /** The displayed picture's name, faded across a change; a picture without a name hides the caption. */
    private void showCaption(boolean fade) {
        if (caption == null) return;
        String name = names.get(displayed);
        caption.animate().cancel();
        if (name == null) {
            caption.setAlpha(0f);
            return;
        }
        caption.setContentDescription(name);
        if (!fade || !EdgeMotion.allowed(caption) || caption.getAlpha() == 0f) {
            caption.setText(name);
            caption.setAlpha(1f);
            return;
        }
        caption.animate().alpha(0f).setDuration(250).withEndAction(() -> {
            caption.setText(name);
            caption.animate().alpha(1f).setDuration(350).start();
        }).start();
    }

    /** Names plus sizes: enough to notice a different collection without hashing every image. */
    private static String collectionKey(List<File> images) {
        StringBuilder key = new StringBuilder();
        for (File file : images) key.append(file.getName()).append(':').append(file.length()).append(';');
        return key.toString();
    }

    /** Puts a picture on screen and releases the previous one after a frame has drawn the new one. */
    private void show(Bitmap bitmap) {
        Bitmap old = current;
        current = bitmap;
        image.setImageBitmap(bitmap);
        if (old != null && old != bitmap) image.postDelayed(old::recycle, 500);
    }

    private Bitmap decode(File file) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), options);
            int width = options.outWidth, height = options.outHeight;
            if (width <= 0 || height <= 0) return null;
            int sample = WallpaperSize.sampleSize(width, height, this.width, this.height);
            if (!WallpaperSize.accepted(width / sample, height / sample)) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = sample;
            int[] scale = WallpaperSize.coverScale(width / sample, height / sample, this.width, this.height);
            if (scale != null) {
                options.inScaled = true;
                options.inDensity = scale[0];
                options.inTargetDensity = scale[1];
            }
            options.inPreferredConfig = bitmapConfig;
            options.inMutable = false;
            Bitmap decoded = BitmapFactory.decodeFile(file.getPath(), options);
            if (decoded == null) return null;
            // One copy in GPU memory instead of a software bitmap plus its texture; the decode stays off the UI
            // thread for rotations, and Home's return no longer uploads 4-8 MB to the GPU.
            Bitmap gpu = decoded.copy(Bitmap.Config.HARDWARE, false);
            if (gpu == null) return decoded;
            decoded.recycle();
            return gpu;
        } catch (Exception | OutOfMemoryError failure) {
            return null;
        }
    }

    private void openVideo() {
        if (active && !covered && !closed && activeVideo != null && mediaPlayer == null) switchVideo(activeVideo);
    }

    private void switchVideo(File file) {
        clearVideoItem();
        activeVideo = file;
        video.setAlpha(0f);
        if(!file.equals(parkedVideo)) { parkedVideo=null; parkedAt=0; }
        // Selecting a video under a dialog should only prepare it after the preview exits.
        if(covered || !active) return;
        if (video.getParent() != art) art.addView(video,art.indexOfChild(image)+1,
                new FrameLayout.LayoutParams(-1,-1));
        try {
            if (mediaPlayer == null) {
                mediaPlayer = WallpaperVideo.loop(video, true);
            }
            ExoPlayer player = mediaPlayer;
            videoEvents = new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    if (closed || this != videoEvents || state != Player.STATE_READY) return;
                    videoPrepared = true;
                    applyVideoTransform();
                    if (active) requestAudioFocus();
                    updateVideoVolume();
                    revealVideo();
                }
                @Override public void onTracksChanged(Tracks tracks) {
                    if (this != videoEvents) return;
                    hasAudioTrack = false;
                    for (Tracks.Group group : tracks.getGroups()) {
                        if (group.getType() == C.TRACK_TYPE_AUDIO && group.isSelected()) {
                            hasAudioTrack = true;
                            break;
                        }
                    }
                    if (active) requestAudioFocus();
                    updateVideoVolume();
                }
                @Override public void onVideoSizeChanged(androidx.media3.common.VideoSize size) {
                    if (this == videoEvents) applyVideoTransform();
                }
                @Override public void onRenderedFirstFrame() {
                    if (this != videoEvents || uhd.onFrame(player)) return;
                    videoFirstFrame = true;
                    revealVideo();
                }
                @Override public void onPlayerError(PlaybackException error) {
                    if (this != videoEvents || loading || uhd.recover(player)) return;
                    if (recovery.allow(error.errorCode,playlist != null,activeVideo != null && activeVideo.isFile())) {
                        Log.w("TvHome.Wallpaper","Restarting wallpaper decoder once: "+error.errorCode);
                        releaseVideo();
                        if (active && !covered) root.postDelayed(reopen,450);
                        return;
                    }
                    Log.e("TvHome.Wallpaper", "Video wallpaper failed", error);
                    failVideo();
                }
            };
            player.addListener(videoEvents);
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(activeVideo)));
            if(file.equals(parkedVideo) && parkedAt>0) player.seekTo(parkedAt);
            parkedVideo=null;
            parkedAt=0;
            updateVideoVolume();
            player.prepare();
            if (active && !covered) player.play();
        } catch (Exception failure) {
            Log.e("TvHome.Wallpaper", "Unable to open video wallpaper", failure);
            failVideo();
        }
    }

    /** Show the video only after Media3 reports a decoded frame. */
    private void revealVideo() {
        if (!closed && active && !loading && activeVideo != null && videoPrepared && videoFirstFrame && mediaPlayer != null && video.getAlpha() == 0f) {
            video.setAlpha(1f);
            notifyArt(activeVideo);
            finishTransition(true);
            planNext();
        }
    }

    File visibleFile() { return visibleFile; }
    boolean showingVideo() {
        return activeVideo != null && video.getAlpha() > 0f && activeVideo.equals(visibleFile);
    }

    void setPresentation(java.util.function.Consumer<File> callback, java.util.function.Consumer<File> tone) {
        presentation = callback;
        coverTone = tone;
        if (caption != null) caption.setVisibility(callback == null ? View.VISIBLE : View.INVISIBLE);
        if (callback != null) callback.accept(visibleFile);
        if (coverTone != null && coveredFile != null) coverTone.accept(coveredFile);
    }

    private void notifyArt(File file) {
        visibleFile = file;
        if (activeVideo==null) uhd.dismissFreeze();
        if (presentation != null) presentation.accept(file);
        scheduleEnhancement();
    }

    /** Gallery edits affect future choices without changing a stopped desktop. */
    void refreshMembers() {
        if (closed || playlist==null) return;
        WallpaperPlaylistStore.Playlist latest=playlistStore.getActive();
        if (latest==null) {
            root.removeCallbacks(playlistTick);
            playlist=null;
            playlistIndex=-1;
            if (visibleFile!=null && activeVideo==null) { files.clear(); files.add(visibleFile); }
            return;
        }
        rebase(latest);
    }

    /** Rebase edits on the displayed member, leaving a disabled rotation disabled. */
    void updatePreset(WallpaperPresets library) {
        if (!editing || closed) return;
        if(FixedWallpaper.active(root.getContext())) return;
        String active=PlaylistStart.source(libraryPreferences);
        WallpaperPlaylistStore.Playlist saved=library.findById(active);
        if(saved!=null && visibleFile!=null && library.versions.containsKey(visibleFile.getPath())) {
            int position=library.workIndex(saved.entries,visibleFile.getPath());
            if(position>=0 && !saved.entries.get(position).path.equals(visibleFile.getPath())) {
                invalidateSources();
                select(playlistStore.activeId().isEmpty()?null:saved,saved.entries.get(position),null);
                return;
            }
        }
        if(saved!=null) updatePreset(saved);
        else if(playlist!=null && !playlist.id.equals(active)) refreshMembers();
    }

    void updatePreset(WallpaperPlaylistStore.Playlist updated) {
        if (!editing || closed || updated==null) return;
        Context app=root.getContext();
        if (FixedWallpaper.active(app) || !updated.id.equals(PlaylistStart.source(libraryPreferences))) return;
        boolean manual=playlistStore.activeId().isEmpty();
        if (manual!=(playlist==null)) {
            root.removeCallbacks(playlistTick);
            ++playlistGeneration;
            loading=false;
            stills.cancel();
            finishTransition(false);
            failedPlaylistPaths.clear();
            playlistIndex=-1;
            playlist=manual?null:updated;
            playlistRemainingMs=manual?0L:updated.intervalSeconds*1000L;
            if(manual && visibleFile!=null && activeVideo==null) {
                files.clear();
                files.add(visibleFile);
            }
        }
        invalidateSources();
        if (playlist!=null) rebase(updated);
    }

    private void rebase(WallpaperPlaylistStore.Playlist updated) {
        int position=-1;
        if (visibleFile!=null) for (int i=0;i<updated.entries.size();i++) {
            if (updated.entries.get(i).path.equals(visibleFile.getAbsolutePath())) { position=i; break; }
        }
        if (playlist.intervalSeconds!=updated.intervalSeconds) playlistRemainingMs=updated.intervalSeconds*1000L;
        playlist=updated;
        playlistIndex=position;
    }

    void setEditing(boolean value, boolean opaque) {
        if (editing == value || closed) return;
        editing = value;
        if (value) {
            root.removeCallbacks(enhance);
            uhd.leave(false);
        } else scheduleEnhancement();
        boolean wasCovered = covered;
        covered = value && opaque;
        refreshSound();
        if (covered) parkVideo();
        else if (wasCovered && active && !loading && activeVideo != null) {
            if (mediaPlayer == null) root.postDelayed(reopen,90);
            else { mediaPlayer.play(); revealVideo(); }
        }
        if (value) {
            rotationFrozen = true;
            if (playlist != null) {
                root.removeCallbacks(playlistTick);
                playlistRemainingMs = Math.max(1, playlistDeadlineMs - SystemClock.uptimeMillis());
            }
        } else {
            rotationFrozen = fullscreen;
            if (active && playlist != null) {
                if (playlistIndex<0) advancePlaylist();
                else schedulePlaylist(Math.max(1000, playlistRemainingMs));
            }
        }
    }

    void sampleOnce(File file, java.util.function.Consumer<WallpaperDesign> ready) {
        if (closed || file == null || !file.equals(visibleFile)) return;
        boolean movie = file.equals(activeVideo) && video.isAvailable() && video.getAlpha()>0;
        if (movie) {
            Bitmap sample = null;
            try {
                sample = video.getBitmap(PosterSample.W,PosterSample.H);
                if (sample != null) {
                    int[] rgb = new int[PosterSample.W*PosterSample.H];
                    sample.getPixels(rgb,0,PosterSample.W,0,0,PosterSample.W,PosterSample.H);
                    WallpaperDesign result = PosterSample.recommend(rgb,true);
                    root.post(() -> { if (!closed && file.equals(visibleFile)) ready.accept(result); });
                }
            } catch (RuntimeException | OutOfMemoryError ignored) {
            } finally { if (sample != null) sample.recycle(); }
            return;
        }
        decoder.execute(() -> {
            Bitmap decoded = null, sample = null;
            try {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getPath(),options);
                if (options.outWidth<=0 || options.outHeight<=0) return;
                options.inSampleSize=1;
                while (options.outWidth/options.inSampleSize>320 || options.outHeight/options.inSampleSize>200)
                    options.inSampleSize*=2;
                options.inJustDecodeBounds=false;
                decoded=BitmapFactory.decodeFile(file.getPath(),options);
                if (decoded==null) return;
                int w=PosterSample.W,h=PosterSample.H;
                sample=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                Canvas pixels=new Canvas(sample);
                float scale=Math.max((float)w/decoded.getWidth(),(float)h/decoded.getHeight());
                float x=(w-scale*decoded.getWidth())/2f, y=(h-scale*decoded.getHeight())/2f;
                pixels.drawBitmap(decoded,null,new android.graphics.RectF(x,y,w-x,h-y),
                        new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
                int[] rgb=new int[w*h];
                sample.getPixels(rgb,0,w,0,0,w,h);
                WallpaperDesign result=PosterSample.recommend(rgb,false);
                root.post(() -> { if (!closed && file.equals(visibleFile)) ready.accept(result); });
            } catch (RuntimeException | OutOfMemoryError ignored) {
            } finally {
                if (decoded!=null) decoded.recycle();
                if (sample!=null) sample.recycle();
            }
        });
    }

    Bitmap previewFrame() {
        if (uhd.snapshot()!=null) return uhd.snapshot();
        if (activeVideo != null && video.getAlpha() > 0f && video.isAvailable()) {
            try { return video.getBitmap(320, 180); }
            catch (RuntimeException | OutOfMemoryError ignored) { return null; }
        }
        return current;
    }

    void setPoster(PosterStyle style) {
        poster = style;
        boolean movie = showingVideo();
        boolean paper = !movie && style != null && style.fit.equals("paper");
        boolean contain = style != null && (style.fit.equals("contain") || paper && fullscreen);
        image.setScaleType(contain || paper ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(paper ? 0xffffffff : 0x00000000);
        if (paper && !fullscreen && current != null) {
            float[] rect = style.paperBounds((float) current.getWidth() / current.getHeight());
            float sx = width / 1920f, sy = height / 1080f;
            image.setPadding(Math.round(rect[0] * sx), Math.round(rect[1] * sy),
                    Math.round((1920 - rect[0] - rect[2]) * sx), Math.round((1080 - rect[1] - rect[3]) * sy));
        } else image.setPadding(0, 0, 0, 0);
        float scale = style == null ? 1f : style.surfaceScale(fullscreen);
        image.setScaleX(scale);
        image.setScaleY(scale);
        image.setTranslationX(style == null ? 0f : width * style.offsetX(fullscreen));
        image.setTranslationY(style == null ? 0f : height * style.offsetY(fullscreen));
        containVideo = contain && movie;
        boolean backdrop = !paper && (contain || scale < 1f);
        image.setAlpha(backdrop && movie ? 0f : 1f);
        if (backdrop) {
            int layer = art.indexOfChild(image);
            if (layer < 0) layer = art.indexOfChild(video);
            if (layer >= 0 && matte.getParent() == null) art.addView(matte, layer,
                    new FrameLayout.LayoutParams(-1, -1));
            if (!movie) matte.setImageBitmap(current);
            else if (!activeVideo.equals(matteSource)) {
                try { matte.setImageBitmap(video.getBitmap(24, 14)); }
                catch (RuntimeException | OutOfMemoryError ignored) { matte.setImageDrawable(null); }
            }
            matteSource = movie ? activeVideo : null;
            matte.setVisibility(View.VISIBLE);
        } else {
            matte.setVisibility(View.INVISIBLE);
            matte.setImageDrawable(null);
            matteSource = null;
        }
        applyVideoTransform();
    }

    /** Use view scale for a letterbox so a TV with an opaque TextureView reveals the matte. */
    private void applyVideoTransform() {
        if (!videoPrepared || mediaPlayer == null || video.getWidth() == 0 || video.getHeight() == 0) return;
        int videoWidth = mediaPlayer.getVideoSize().width;
        int videoHeight = mediaPlayer.getVideoSize().height;
        if (videoWidth <= 0 || videoHeight <= 0) return;
        float sx = (float) video.getWidth() / videoWidth, sy = (float) video.getHeight() / videoHeight;
        float cover = containVideo ? Math.min(sx, sy) : Math.max(sx, sy);
        float scaleX = cover * videoWidth / video.getWidth();
        float scaleY = cover * videoHeight / video.getHeight();
        Matrix matrix = new Matrix();
        float desktop = poster == null ? 1f : poster.surfaceScale(fullscreen);
        video.setScaleX((containVideo ? scaleX : 1f) * desktop);
        video.setScaleY((containVideo ? scaleY : 1f) * desktop);
        video.setTranslationX(poster == null ? 0f : video.getWidth() * poster.offsetX(fullscreen));
        video.setTranslationY(poster == null ? 0f : video.getHeight() * poster.offsetY(fullscreen));
        if (!containVideo) matrix.setScale(scaleX, scaleY, video.getWidth() / 2f, video.getHeight() / 2f);
        video.setTransform(matrix);
    }

    private void failVideo() {
        // Decoder/service failures do not invalidate the user's saved wallpaper choice.
        if (playlist == null) android.widget.Toast.makeText(root.getContext(),
                "动态壁纸暂时播放失败，已保留选择；可重新应用，仍失败请重启电视", android.widget.Toast.LENGTH_LONG).show();
        if (playlist != null && activeVideo != null) failedPlaylistPaths.add(activeVideo.getPath());
        activeVideo = null;
        releaseVideo();
        video.setAlpha(0f);
        art.removeView(video);
        notifyArt(stillFile);
        finishTransition(false);
        if (playlist != null) advancePlaylist();
        else update();
    }

    // Show the last ordinary wallpaper if all members are unavailable.
    private WallpaperPlaylistStore.Entry ordinaryWallpaper() {
        String videoPath = libraryPreferences.getString("active_video","");
        File videoFile = new File(videoPath);
        if (videoFile.isAbsolute() && videoFile.isFile() && videoFile.length()>0
                && !failedPlaylistPaths.contains(videoPath))
            return new WallpaperPlaylistStore.Entry(videoPath, "", true);
        File chosen = WallpaperRotation.find(files, preferences.getString("image",""));
        if (chosen != null && chosen.isFile() && !failedPlaylistPaths.contains(chosen.getPath()))
            return new WallpaperPlaylistStore.Entry(chosen.getPath(),"",false);
        for (File file : files) if (file.isFile() && !failedPlaylistPaths.contains(file.getPath()))
            return new WallpaperPlaylistStore.Entry(file.getPath(),"",false);
        return null;
    }

    /** While the decoder starts, a long press targets the incoming wallpaper, never its predecessor. */
    File versionTarget() {
        if(loading) {
            if(coveredFile!=null) return coveredFile;
            if(playlist!=null && playlistIndex>=0 && playlistIndex<playlist.entries.size())
                return new File(playlist.entries.get(playlistIndex).path);
            if(fixedCursor!=null) return new File(fixedCursor);
        }
        return activeVideo==null?visibleFile:activeVideo;
    }

    boolean settledOn(File file) {
        return !loading && file.equals(visibleFile) && (activeVideo == null || showingVideo());
    }

    void trimAhead() {
        ++warmRevision;
        root.removeCallbacks(neighbor);
        stills.trim();
    }

    void invalidateSources() {
        sourceChanged = true;
        shuffleHistory.clear();
        fixedGroup = null;
        fixedCursor = null;
        trimAhead();
        startLibrary();
    }

    private void planNext() {
        root.removeCallbacks(neighbor);
        if (active && fullscreen && !closed && !editing && !loading && !FixedWallpaper.active(root.getContext())) root.postDelayed(neighbor,160);
    }

    /** Look only one screen ahead, after the user's last key. Nothing is persisted or played. */
    private void prepareNeighbor() {
        if (!active || closed || !fullscreen || loading || editing || visibleFile == null) return;
        final int revision = ++warmRevision;
        final String anchor = visibleFile.getPath();
        final int step = direction;
        final boolean pinned = playlist == null;
        final WallpaperPlaylistStore.Playlist currentGroup = pinned ? fixedGroup : playlist;
        final Context app = root.getContext().getApplicationContext();
        final Set<String> failed = new HashSet<>(failedPlaylistPaths);
        ahead.execute(() -> {
            if (revision != warmRevision) return;
            WallpaperPlaylistStore.Playlist group = currentGroup != null ? currentGroup
                    : PosterSlots.fixedSource(app,anchor);
            if (group == null || revision != warmRevision) return;
            if (group.random) {
                if(pinned) root.post(()->{ if(revision==warmRevision && playlist==null) fixedGroup=group; });
                return;
            }
            WallpaperPlaylistStore.Entry next = group.adjacent(anchor,step,failed);
            if (next == null || next.path.equals(anchor)) return;
            File file = new File(next.path);
            String key = WallpaperThumbnailCache.key(file,null);
            boolean preload = !next.video && (long)width*height <= 2_621_440L && fitsAhead(file);
            root.post(() -> {
                if (revision != warmRevision || !active || closed || !fullscreen || loading) return;
                if (pinned && playlist == null) fixedGroup = group;
                if (preload && !file.equals(stillFile))
                    stills.warm(key,() -> decode(file));
            });
            if (revision == warmRevision) WallpaperFrames.warmDisk(app,file,next.video);
            WallpaperPlaylistStore.Entry other = group.adjacent(anchor,-step,failed);
            if (other != null && !other.path.equals(next.path) && revision == warmRevision)
                WallpaperFrames.warmDisk(app,new File(other.path),other.video);
        });
    }

    private boolean fitsAhead(File file) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try { BitmapFactory.decodeFile(file.getPath(),bounds); }
        catch (RuntimeException | OutOfMemoryError unavailable) { return false; }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;
        int sample = WallpaperSize.sampleSize(bounds.outWidth,bounds.outHeight,width,height);
        return (long)(bounds.outWidth/sample)*(bounds.outHeight/sample) <= 2_621_440L;
    }

    /** In a shuffled group Left revisits the last actual item, even after a timed change. */
    private WallpaperPlaylistStore.Entry navigate(WallpaperPlaylistStore.Playlist group,String path,int step,Set<String> failed) {
        if(!group.random) return group.adjacent(path,step,failed);
        if(step<0) while(!shuffleHistory.isEmpty()) {
            String back=shuffleHistory.removeLast();
            if(back.equals(path) || failed.contains(back)) continue;
            for(WallpaperPlaylistStore.Entry e:group.entries) if(e.path.equals(back) && e.available()) return e;
        }
        int index=-1;
        for(int i=0;i<group.entries.size();i++) if(group.entries.get(i).path.equals(path)) { index=i; break; }
        WallpaperPlaylistStore.Entry choice=group.pick(index,failed,random);
        if(choice!=null && index>=0 && !choice.path.equals(path)) {
            if(shuffleHistory.size()>=100) shuffleHistory.removeFirst();
            shuffleHistory.addLast(path);
        }
        return choice;
    }

    void step(int step) throws java.io.IOException {
        if (!active || closed || editing || step == 0 || FixedWallpaper.active(root.getContext())) return;
        direction = Integer.signum(step);
        if (playlist != null) {
            advancePlaylist(step);
            return;
        }
        if (!playlistStore.activeId().isEmpty() && playlistStore.getActive()!=null) return;
        Context app = root.getContext();
        String anchor = fixedCursor != null ? fixedCursor : visibleFile == null ? null : visibleFile.getPath();
        if (fixedGroup == null) fixedGroup = PosterSlots.fixedSource(app,anchor);
        if (fixedGroup == null) return;
        WallpaperPlaylistStore.Entry entry = navigate(fixedGroup,anchor,step,Collections.emptySet());
        if (entry == null || entry.path.equals(anchor)) return;
        File file = new File(entry.path);
        WallpaperFeed.Item live = WallpaperSubscription.localItem(app,file);
        if (!validMember(fixedGroup,live)) throw new java.io.IOException();
        PosterSlots.pin(app,file,entry.video,entry.title,live!=null && live.subscribed ? live:null,fixedGroup.id,false);
        select(null,entry,null);
    }

    void changeVersion(String source,File from,WallpaperVersions versions,WallpaperPlaylistStore.Entry entry)
            throws java.io.IOException {
        if(closed || !editing || !from.equals(visibleFile)) throw new java.io.IOException("Wallpaper changed");
        WallpaperPlaylistStore.Playlist updated=playlistStore.useVersion(source,from,versions,entry);
        invalidateSources();
        select(updated,entry,null);
    }

    private static boolean validMember(WallpaperPlaylistStore.Playlist source, WallpaperFeed.Item item) {
        if (PosterSlots.ALL.equals(source.id)) return item != null && item.subscribed;
        return true;
    }

    /** An already validated sidebar selection or pin. Keep Home, its layers and the audio policy intact. */
    void select(WallpaperPlaylistStore.Playlist next, WallpaperPlaylistStore.Entry entry, Bitmap preview) {
        root.removeCallbacks(playlistTick);
        if (closed) return;
        failedPlaylistPaths.clear();
        playlist = next;
        playlistIndex = -1;
        playlistRemainingMs = next == null ? 0L : next.intervalSeconds * 1000L;
        fixedCursor = next == null ? entry.path : null;
        if (!fullscreen || next != null) {
            fixedGroup=null;
            shuffleHistory.clear();
        }
        if (next != null) {
            sourceChanged = false;
            for (int i=0; i<next.entries.size(); i++) {
                if (entry.path.equals(next.entries.get(i).path)) { playlistIndex=i; break; }
            }
        } else if (!entry.video) {
            File file = new File(entry.path);
            files.clear();
            files.add(file);
            if(!FixedWallpaper.active(root.getContext())) preferences.edit().putString("collection",collectionKey(files)).putString("image",file.getName())
                    .putLong("changed",System.currentTimeMillis()).apply();
        }
        showEntry(entry,preview,++playlistGeneration);
        if (next != null && next == playlist) schedulePlaylist(playlistRemainingMs);
    }

    private void advancePlaylist() { advancePlaylist(0); }

    /** Advance a mixed queue, omitting entries whose files have disappeared. */
    private void advancePlaylist(int step) {
        root.removeCallbacks(playlistTick);
        if (!active || closed || playlist == null) return;
        final int generation = ++playlistGeneration;
        // The superseded decode cannot clear this flag once we change generation.
        loading = false;
        boolean reuse = step != 0 && !sourceChanged && playlist.id.equals(playlistStore.activeId());
        WallpaperPlaylistStore.Playlist latest = reuse ? playlist : playlistStore.getActive();
        sourceChanged = false;
        if (latest == null || !latest.id.equals(playlist.id)) {
            stills.cancel();
            finishTransition(false);
            playlist = null;
            releaseVideo();
            activeVideo = null;
            video.setAlpha(0f);
            update();
            return;
        }
        // Index already points to the requested frame while an earlier decode is in flight.
        String anchor = playlistIndex >= 0 && playlistIndex < playlist.entries.size()
                ? playlist.entries.get(playlistIndex).path : visibleFile == null ? null : visibleFile.getPath();
        playlist = latest;
        WallpaperPlaylistStore.Entry chosen = null;
        if (step != 0) {
            chosen = navigate(latest,anchor,step,failedPlaylistPaths);
            if (reuse && chosen != null && PosterSlots.ALL.equals(latest.id)
                    && !validMember(latest,WallpaperSubscription.localItem(root.getContext(),new File(chosen.path)))) {
                sourceChanged = true;
                advancePlaylist(step);
                return;
            }
        }
        if (chosen==null) chosen=latest.random?navigate(latest,anchor,1,failedPlaylistPaths):latest.pick(playlistIndex,failedPlaylistPaths,random);
        playlistIndex = chosen == null ? -1 : latest.entries.indexOf(chosen);
        WallpaperPlaylistStore.Entry selected = chosen == null ? ordinaryWallpaper() : chosen;
        if (selected == null) {
            stills.cancel();
            releaseVideo();
            activeVideo = null;
            video.setAlpha(0f);
            finishTransition(false);
            schedulePlaylist(latest.intervalSeconds * 1000L);
            return;
        }
        showEntry(selected,null,generation);
        if (playlistGeneration == generation) schedulePlaylist(latest.intervalSeconds * 1000L);
    }

    private void showEntry(WallpaperPlaylistStore.Entry entry, Bitmap preview, int generation) {
        root.removeCallbacks(enhance);
        if (uhd.deferChange(() -> {
            if (!closed && generation==playlistGeneration) {
                showEntry(entry,preview,generation);
            }
        })) return;
        ++warmRevision;
        root.removeCallbacks(neighbor);
        loading = false;
        File file = new File(entry.path);
        if (image.getParent() == null) art.addView(image,0,new FrameLayout.LayoutParams(-1,-1));
        if (entry.video && file.equals(activeVideo) && mediaPlayer != null) {
            stills.cancel();
            if (active && !covered) { mediaPlayer.play(); revealVideo(); }
            if (videoPrepared) requestAudioFocus();
            updateVideoVolume();
            if (showingVideo()) {
                scheduleEnhancement();
                finishTransition(false);
                planNext();
            }
            return;
        }
        if (!entry.video && file.equals(stillFile) && current != null) {
            stills.cancel();
            finishTransition(false);
            showStill(file,current);
            return;
        }

        String key = WallpaperThumbnailCache.key(file,null);
        Bitmap cover = preview != null && !preview.isRecycled() ? preview : WallpaperFrames.best(root.getContext(),key);
        if (entry.video) {
            stills.cancel();
            if (cover != null) cover(file,cover);
            else if (uhd.snapshot()!=null) overlay(uhd.snapshot(),false);
            else if (showingVideo() && video.isAvailable()) {
                // No target cover. Keep a small private snapshot rather than read back a 4K texture.
                try {
                    Bitmap frame = video.getBitmap(640,360);
                    if (frame != null) overlay(frame,true);
                } catch (RuntimeException | OutOfMemoryError ignored) { }
            }
            recovery = new WallpaperRecovery();
            switchVideo(file);
            return;
        }
        loading = true;
        if (mediaPlayer != null) {
            mediaPlayer.pause();
            abandonAudioFocus();
        }
        stills.select(key,() -> decode(file),bitmap -> {
            if (closed || generation != playlistGeneration) {
                if (bitmap != null) bitmap.recycle();
                return;
            }
            loading = false;
            if (bitmap != null) {
                showStill(file,bitmap);
                return;
            }
            finishTransition(false);
            Log.w("TvHome.Wallpaper","Cannot decode selected image");
            if (playlist != null) {
                failedPlaylistPaths.add(file.getPath());
                advancePlaylist();
            } else {
                fixedCursor = null;
                if (mediaPlayer != null && active && !covered) { mediaPlayer.play(); revealVideo(); }
                android.widget.Toast.makeText(root.getContext(),"壁纸无法打开",android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        // A hot still has already been delivered synchronously. Never paint a thumbnail on top of it.
        if (loading && cover != null) cover(file,cover);
    }

    private void showStill(File file, Bitmap bitmap) {
        show(bitmap);
        if (activeVideo != null) clearVideoItem();
        activeVideo = null;
        parkedVideo=null;
        parkedAt=0;
        video.setAlpha(0f);
        stillFile = file;
        displayed = file.getName();
        showCaption(true);
        notifyArt(file);
        finishTransition(true);
        planNext();
        if (mediaPlayer != null) {
            // Draw the new image first. MediaCodec.release can otherwise stall the handoff.
            root.removeCallbacks(retireVideo);
            root.postDelayed(retireVideo,240);
        }
    }

    private void schedulePlaylist(long delayMs) {
        root.removeCallbacks(playlistTick);
        if (!active || closed || playlist == null || editing) return;
        playlistRemainingMs = delayMs;
        playlistDeadlineMs = SystemClock.uptimeMillis() + delayMs;
        root.postDelayed(playlistTick, delayMs);
    }

    private void clearVideoItem() {
        root.removeCallbacks(retireVideo);
        root.removeCallbacks(reopen);
        if (mediaPlayer != null) {
            if (videoEvents != null) mediaPlayer.removeListener(videoEvents);
            videoEvents = null;
            mediaPlayer.pause();
        }
        abandonAudioFocus();
        videoPrepared = false;
        videoFirstFrame = false;
        hasAudioTrack = false;
    }

    private void releaseVideo() {
        clearVideoItem();
        ExoPlayer player = mediaPlayer;
        mediaPlayer = null;
        if (player != null) {
            uhd.forget(player);
            player.clearVideoTextureView(video);
            player.release();
        }
    }

    private void scheduleEnhancement() {
        root.removeCallbacks(enhance);
        if (fullscreen && active && !closed && !editing && showingVideo() && libraryPreferences.getBoolean(UhdMode.KEY,true))
            root.postDelayed(enhance,UhdMode.SETTLE_MS);
    }

    private void enhanceIfSettled() {
        if (!fullscreen || closed || !active || editing || loading || visibleFile==null
                || !libraryPreferences.getBoolean(UhdMode.KEY,true) || !showingVideo()) return;
        if (transition!=null) {
            scheduleEnhancement();
            return;
        }
        if (mediaPlayer!=null && videoPrepared && videoFirstFrame)
            uhd.enter(visibleFile,mediaPlayer);
    }

    void setFullscreen(boolean fullscreen) {
        if (this.fullscreen != fullscreen) {
            this.fullscreen = fullscreen;
            if (poster != null) setPoster(poster);
            if (fullscreen) {
                planNext();
                scheduleEnhancement();
            } else {
                root.removeCallbacks(enhance);
                uhd.leave(true);
                fixedGroup = null;
                trimAhead();
            }
        }
        refreshSound();
    }

    private void refreshSound() {
        soundAllowed=WallpaperSound.read(libraryPreferences).audible(fullscreen,active,editing);
        if (soundAllowed) requestAudioFocus();
        else abandonAudioFocus();
        updateVideoVolume();
    }

    private void requestAudioFocus() {
        if (!soundAllowed || !active || editing || loading || activeVideo==null || !videoPrepared || !hasAudioTrack || audioManager == null || hasAudioFocus) return;
        focusRequested = true;
        hasAudioFocus = audioManager.requestAudioFocus(audioFocusListener, AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonAudioFocus() {
        if (audioManager != null && focusRequested) audioManager.abandonAudioFocus(audioFocusListener);
        focusRequested = false;
        hasAudioFocus = false;
        updateVideoVolume();
    }

    private void updateVideoVolume() {
        if (mediaPlayer != null) {
            float volume = soundAllowed && active && !editing && !loading && activeVideo != null
                    && hasAudioTrack && hasAudioFocus && !closed ? 1f : 0f;
            mediaPlayer.setVolume(volume);
        }
    }
}
