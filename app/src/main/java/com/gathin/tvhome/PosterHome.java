package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;

import java.io.File;
import java.util.Calendar;
import java.util.Locale;
import java.util.Objects;

/** A resolution-independent stage. Each painted command is backed by an Android focus target. */
final class PosterHome extends FrameLayout {
    private static final int GALLERY = 5, LAYOUT = 6, FULL = 7, SETTINGS = 8;
    private static final String[] TOOLS = {"壁纸", "布局", "全屏"};
    private static final String[] SYMBOLS = {"gallery", "layout", "screen"};
    private static final String[] WEEK = {"", "日", "一", "二", "三", "四", "五", "六"};
    private final AppAdapter apps;
    private final View[] targets = new View[9];
    private final int[] appIndex = new int[5];
    private final String[] appKeys = new String[5], names = new String[5], packages = new String[5];
    private final boolean[] allApps = new boolean[5];
    private final boolean[] pinned = new boolean[5];
    private final PosterIcon[] icons = new PosterIcon[5];
    private CloudIconSubscription.Snapshot iconSnapshot;
    private final SharedPreferences choices, returnFocus;
    private final MainActivity home;
    private final PosterPaint pen;
    private int count, selected, focused;
    private PosterLayout override = PosterLayout.FOLLOW;
    private boolean video;
    private String positionKey;
    private WallpaperDesign design, sample;
    private boolean subscribedDesign;
    private String sampled;
    private File file;
    private PosterStyle style = new PosterStyle(null, -1);
    private WallpaperPlayer player;
    private LinearGradient gradient;
    private String time = "", date = "";
    private boolean previewing, quickVisible;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateTime();
            postDelayed(this, 60_050 - System.currentTimeMillis() % 60_000);
        }
    };

    PosterHome(MainActivity context, AppAdapter adapter) {
        super(context);
        home = context;
        apps = adapter;
        choices = context.getSharedPreferences("poster_layout", Context.MODE_PRIVATE);
        returnFocus = context.getSharedPreferences("poster_focus", Context.MODE_PRIVATE);
        pen = new PosterPaint(context);
        setWillNotDraw(false);
        setClipChildren(false);
        for (int i = 0; i < targets.length; i++) {
            final int index = i;
            View button = new View(context);
            button.setFocusable(true);
            button.setFocusableInTouchMode(true);
            button.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            button.setOnFocusChangeListener((v, on) -> { if (on) highlight(index); });
            button.setOnClickListener(v -> {
                highlight(index);
                if (index < count) apps.launchAt(appIndex[index]);
                else if (index == GALLERY) home.openPosterChannels();
                else if (index == LAYOUT) home.choosePosterLayout();
                else if (index == FULL) home.showPosterFullscreen();
                else if (index == SETTINGS) home.showPosterMenu();
            });
            button.setOnLongClickListener(v -> {
                if (index < count && !allApps[index]) home.onTileLongPress(appIndex[index], v);
                else home.showPosterMenu();
                return true;
            });
            if (i >= GALLERY) button.setContentDescription(i == SETTINGS ? "设置" : TOOLS[i - GALLERY]);
            addView(button);
            targets[i] = button;
        }
        updateTime();
        reload();
        rebuild();
    }

    void reload() {
        String keep = selected < count ? appKeys[selected] : null;
        int old = selected;
        count = 0;
        iconSnapshot = CloudIconSubscription.snapshot(getContext());
        java.util.List<String> pins = DockHistory.pins(getContext());
        for (int i = 0; i < apps.appCount() && count < 5; i++) {
            String label = apps.labelAt(i);
            if (label == null || label.trim().isEmpty()) continue;
            int n = count++;
            appIndex[n] = i;
            allApps[n] = apps.isAllAppsAt(i);
            String pkg = apps.packageAt(i);
            packages[n] = getContext().getPackageName().equals(pkg) ? null : pkg;
            appKeys[n] = apps.keyAt(i);
            names[n] = BuiltinAppIcons.friendlyName(packages[n], label);
            prepareIcon(n);
            if (keep != null && keep.equals(appKeys[n])) old = n;
            pinned[n] = !allApps[n] && pins.contains(pkg);
            targets[n].setContentDescription(names[n]+(pinned[n] ? "，已固定" : ""));
        }
        selected = Math.max(0, Math.min(count - 1, old));
        if (focused < GALLERY) focused = count == 0 ? GALLERY : selected;
        for (int i = 0; i < GALLERY; i++) targets[i].setVisibility(i < count ? VISIBLE : GONE);
        requestLayout();
        invalidate();
        if (hasFocus()) restore();
    }

    /** Changes only the artwork, keeping existing focus targets and the selected app. */
    void refreshIcons() {
        CloudIconSubscription.Snapshot next = CloudIconSubscription.snapshot(getContext());
        CloudIconSubscription.Snapshot previous = iconSnapshot;
        if (next == previous) return;
        iconSnapshot = next;
        for (int i = 0; i < count; i++) {
            if (previous.find(packages[i]) != next.find(packages[i])) prepareIcon(i);
        }
        invalidate();
    }

    private void prepareIcon(int slot) {
        int index = appIndex[slot];
        icons[slot] = allApps[slot] ? null : PosterIcon.resolve(getContext(), iconSnapshot, packages[slot],
                apps.labelAt(index), () -> apps.iconAt(index));
    }

    void bind(WallpaperPlayer value) {
        player = value;
        if (sample == null) sampled = null;
        value.setPresentation(this::present,this::previewCover);
    }

    private void previewCover(File current) {
        if (previewing || current==null) return;
        WallpaperFeed.Item item=WallpaperSubscription.localItem(getContext(),current);
        WallpaperTone tone=home.previewTone(PosterStyle.layoutKey(item,current),item==null ? null : item.design);
        if (tone!=null) home.paintWallpaperTone(tone.value());
    }

    void refreshDesign() { if (player != null && !previewing) present(player.visibleFile()); }

    private void present(File current) {
        if (previewing) return;
        WallpaperFeed.Item item = WallpaperSubscription.localItem(getContext(), current);
        String key = PosterStyle.layoutKey(item, current);
        WallpaperDesign next = item == null ? null : item.design;
        subscribedDesign = next != null;
        home.showWallpaperTone(key,next);
        if (current != null && next == null) {
            String stamp = current.getAbsolutePath() + ":" + current.length() + ":" + current.lastModified();
            if (!stamp.equals(sampled)) {
                sample = null;
                sampled = stamp;
                player.sampleOnce(current, result -> {
                    if (!stamp.equals(sampled)) return;
                    sample = result;
                    refreshDesign();
                });
            }
            next = sample;
        } else {
            sampled = null;
            sample = null;
        }
        PosterLayout local = key == null ? PosterLayout.FOLLOW : PosterLayout.read(choices.getString(key, ""));
        boolean movie = item != null ? item.video() : player != null && player.showingVideo();
        boolean changed = !Objects.equals(file, current) || !Objects.equals(positionKey, key)
                || !Objects.equals(design, next) || !local.equals(override) || video != movie;
        file = current;
        positionKey = key;
        override = local;
        video = movie;
        design = next;
        if (changed) rebuild();
        else player.setPoster(style);
    }

    private void rebuild() {
        style = new PosterStyle(design, override, video);
        if (player != null) player.setPoster(style);
        int rgb = style.text == PosterStyle.WHITE ? 0x101522 : 0xffffff;
        int alpha = Math.round(255 * style.shade / 100f);
        int[] colors = {rgb | alpha << 24, rgb | Math.round(alpha * .91f) << 24,
                rgb | Math.round(alpha * .58f) << 24, rgb};
        gradient = style.row
                ? new LinearGradient(0, 1080, 0, 772, colors, new float[]{0, .34f, .56f, 1}, Shader.TileMode.CLAMP)
                : new LinearGradient(style.right ? 1920 : 0, 0, style.right ? 1056 : 864, 0,
                        colors, new float[]{0, .28f, .55f, 1}, Shader.TileMode.CLAMP);
        requestLayout();
        invalidate();
        if (!previewing) Log.i("TvHome.Poster", "layout=" + PosterStyle.LAYOUTS[style.anchor]
                + " fit=" + style.fit + " scale=" + style.scale + " source=" + (!override.follows() ? "local" : design == null ? "fallback" :
                        subscribedDesign ? design.mode : "sample")
                + " shade=" + style.shade + " tone=" + (home.currentTone()==null ? 100 : home.currentTone().value())
                + " color=" + Integer.toHexString(style.accent));
    }

    PosterLayoutEditor editor() { return new PosterLayoutEditor(design, override, video); }
    int savedPosition() { return override.position; }
    int suggested() { return design == null ? 0 : PosterStyle.anchor(design.layout); }
    boolean follows() { return override.follows(); }
    String followLabel() { return subscribedDesign ? "跟随推荐" : "自动推荐"; }
    String recommendationLabel() { return subscribedDesign && "manual".equals(design.mode) ? "预设" : "推荐"; }
    boolean canChoose() { return positionKey != null; }

    void preview(PosterLayout position) {
        previewing = true;
        override = position;
        rebuild();
    }

    void finishPreview(boolean save, PosterLayout which) {
        File now = player == null ? null : player.visibleFile();
        if (save && positionKey != null && Objects.equals(file, now)
                && positionKey.equals(PosterStyle.layoutKey(WallpaperSubscription.localItem(getContext(), now), now))) {
            SharedPreferences.Editor edit = choices.edit();
            if (which.follows()) edit.remove(positionKey);
            else edit.putString(positionKey, which.encode());
            edit.apply();
        }
        previewing = false;
        refreshDesign();
    }

    void updateTime() {
        Calendar now = Calendar.getInstance();
        time = String.format(Locale.CHINA, "%02d:%02d", now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE));
        date = (now.get(Calendar.MONTH) + 1) + "月" + now.get(Calendar.DAY_OF_MONTH) + "日    周"
                + WEEK[now.get(Calendar.DAY_OF_WEEK)];
        invalidate();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        removeCallbacks(tick);
        if (visibility == VISIBLE) tick.run();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    private void highlight(int index) {
        focused = index;
        if (index < count && selected != index) {
            selected = index;
            requestLayout();
        }
        invalidate();
    }

    PosterStyle menuStyle() { return style; }
    int focusedCommand() { return focused; }

    void restore(int command) {
        if (command >= 0 && command < targets.length && targets[command].getVisibility() == VISIBLE)
            highlight(command);
        restore();
    }

    void restore() { if (isShown()) targets[focused].requestFocus(); }

    // The dock is sorted again after a launch. Keep one return target, never an app history.
    void rememberControls() {
        if (focused < GALLERY && focused >= count) return;
        String app = selected < count ? appKeys[selected] : null;
        returnFocus.edit().putInt("command",focused).putString("app",app).apply();
    }

    void resumeControls() {
        // A dismissed drawer or an interrupted reveal must not leave an invisible dock on top of the art.
        showQuickPanel(false);
        setVisibility(VISIBLE);
        setAlpha(1f);
        int target = returnFocus.getInt("command",focused);
        String app = returnFocus.getString("app",null);
        if (app != null) {
            for (int i=0; i<count; i++) {
                if (!app.equals(appKeys[i])) continue;
                if (target < GALLERY) target=i;
                if (selected!=i) { selected=i; requestLayout(); }
                break;
            }
        }
        if (target < 0 || target >= targets.length || target < GALLERY && target >= count)
            target = count > 0 ? 0 : GALLERY;
        restore(target);
    }

    void first() {
        highlight(count > 0 ? 0 : GALLERY);
        rememberControls();
        restore();
    }

    int tile() { return count == 0 ? 0 : appIndex[selected]; }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        int dx = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
        int dy = code == KeyEvent.KEYCODE_DPAD_UP ? -1 : code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
        if (dx == 0 && dy == 0) return super.dispatchKeyEvent(event);
        if (event.getAction() != KeyEvent.ACTION_DOWN || previewing) return true;
        int next = focused;
        if (focused < count) {
            if (!style.row) {
                if (dx != 0) {
                    if (event.getRepeatCount() == 0) home.openPosters();
                    return true;
                }
                next = selected + dy;
                if (next < 0) next = SETTINGS;
                else if (next >= count) next = GALLERY;
            } else if (dx != 0) {
                next = selected + dx;
                if (next < 0 || next >= count) {
                    next = (dx > 0) != style.right ? SETTINGS : (next + count) % count;
                }
            } else next = dy < 0 ? GALLERY : SETTINGS;
        } else if (focused == SETTINGS) {
            if (style.row && dx != 0) next = (dx > 0) == style.right && count > 0 ? selected : GALLERY;
            else next = dy < 0 || count == 0 ? GALLERY : selected;
        } else if (dx != 0) {
            next = focused + dx;
            if (next < GALLERY || next > FULL) next = SETTINGS;
        } else if (count > 0) next = style.row ? selected : dy > 0 ? 0 : count - 1;
        else next = SETTINGS;
        if (next != focused) {
            playSoundEffect(android.view.SoundEffectConstants.getContantForFocusDirection(
                    dx < 0 ? FOCUS_LEFT : dx > 0 ? FOCUS_RIGHT : dy < 0 ? FOCUS_UP : FOCUS_DOWN));
            targets[next].requestFocus();
        }
        return true;
    }

    private void place(View child, float x, float y, float w, float h) {
        int left = Math.round(x * getWidth() / 1920), top = Math.round(y * getHeight() / 1080);
        int right = Math.round((x+w) * getWidth() / 1920), bottom = Math.round((y+h) * getHeight() / 1080);
        child.layout(left, top, right, bottom);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        for (int i = 0; i < count; i++) place(targets[i], style.appStart(i, selected, count),
                style.appTop(i), style.appWidth(i, selected), style.row ? 98 : 87);
        for (int i = 0; i < 3; i++) place(targets[GALLERY+i], style.toolsLeft() + i * 134,
                style.row ? 917 : 932, 126, 76);
        place(targets[SETTINGS], style.row ? (style.right ? 537 : 945) : style.appStart(0,0,1),
                style.row ? 915 : 78, style.row ? 432 : 392, style.row ? 84 : 160);
    }

    void showQuickPanel(boolean visible) {
        if (quickVisible == visible) return;
        quickVisible = visible;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        // The right column and the wide bottom strip intersect the drawer. The left
        // column can stay in sight, with the saved selection left entirely intact.
        if (quickVisible && (style.row || style.right)) return;
        c.save();
        c.scale(getWidth() / 1920f, getHeight() / 1080f);
        if (style.shade != 0) {
            pen.fill(PosterStyle.WHITE);
            pen.brush.setShader(gradient);
            c.drawRect(0, 0, 1920, 1080, pen.brush);
            pen.brush.setShader(null);
        }
        boolean row = style.row;
        boolean shadow = !"paper".equals(style.fit);
        int color = quickVisible ? (style.text & 0x00ffffff) | 0xd1000000 : style.text;
        for (int i = 0; i < count; i++) {
            boolean active = !quickVisible && i == focused;
            float x = style.appStart(i, selected, count), y = style.appTop(i);
            float width = style.appWidth(i, selected), h = row ? 98 : 87;
            int ink = active ? style.onAccent : color;
            if (active) pen.mark(c, x, y, width, h, style.accent, style.marker);
            boolean showName = !row || i == selected;
            float cx = x + (row && !showName ? 49 : active ? (row ? 68 : 60) : 50);
            float iconSize = row ? 47 : 43;
            pen.app(c, allApps[i], names[i], icons[i], cx, y+h/2, iconSize, ink);
            if (pinned[i]) pen.icon(c,"pin",cx+28,y+h/2-24,23,ink);
            if (showName) pen.text(c, names[i], cx+44, y+h/2, row ? 34 : 37,
                    ink, active ? 2 : 1, x+width-cx-57, false, !active && shadow);
        }
        boolean gear = !quickVisible && focused == SETTINGS;
        if (row) {
            float x = style.right ? 550 : 958;
            pen.text(c, time, x, 956, 53, color, 0, 138, false, shadow);
            pen.box(c, x+148, 940, x+150, 972, 1, color & 0x99ffffff);
            pen.text(c, date, x+165, 956, 25.5f, color, 1, 192, false, shadow);
            gear(c, x+386, 956, gear);
        } else {
            float x = style.appStart(0,0,1);
            pen.text(c, time, x, 126, 92, color, 0, 342, false, shadow);
            pen.text(c, date, x, 203, 28, color, 1, 303, false, shadow);
            gear(c, x+355, 203, gear);
            pen.box(c, x, 920, x+392, 922, 1, color & 0x40ffffff);
        }
        for (int i = 0; i < 3; i++) {
            float x = style.toolsLeft()+i*134, y = row ? 956 : 970;
            boolean active = !quickVisible && focused == i+GALLERY;
            int ink = active ? style.onAccent : color;
            if (active) pen.mark(c, x+3, y-33, 119, 66, style.accent, style.marker);
            pen.icon(c, SYMBOLS[i], x+30, y, 30, ink);
            pen.text(c, TOOLS[i], x+55, y, 27, ink, active ? 2 : 1, 65, false, shadow && !active);
        }
        c.restore();
    }

    private void gear(Canvas c, float x, float y, boolean active) {
        if (active) pen.box(c, x-32, y-32, x+32, y+32, 32, style.accent);
        pen.icon(c, "gear", x, y, active ? 39 : 29, active ? style.onAccent : style.text);
    }
}
