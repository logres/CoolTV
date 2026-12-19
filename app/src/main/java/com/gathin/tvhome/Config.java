package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Color;
import android.os.Environment;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Home defaults, an optional application-scoped config.json, and explicit on-TV choices. */
final class Config {
    private static final String TAG = "TvHome.Config";
    static final String FILE_NAME = "config.json";
    static final String WALLPAPER_NAME = "wallpaper.jpg";
    static final String SETTINGS_NAME = "launcher_settings";
    static final String WALLPAPER_CHOICE_KEY = "wallpaper_choice";

    final List<String> dockApps;
    /** Grid apps fill the dock slots dock_apps leaves free (config.xml, fill_dock); on by default, false leaves the slots empty. */
    final boolean fillDock;
    final List<String> hiddenApps;
    /** Package to the name its tile shows instead of the app's label (config.xml, app_labels). */
    final Map<String, String> appLabels;
    final boolean animations;
    /** Decode wallpapers in 32-bit colour instead of RGB_565 (config.xml wallpaper_true_color). */
    final boolean wallpaperTrueColor;
    /** Background colour behind everything, #RRGGBB; black unless a theme says otherwise. */
    final int backgroundColor;
    /** Remote keycodes that open Settings from Home (config.xml, settings_key_keycodes). */
    final int[] settingsKeycodes;
    /** Extra keycodes that open the input switcher from Home (config.xml input_key_keycodes). */
    final int[] inputKeycodes;
    /** The Settings button opens the quick settings panel instead of the TV's Settings (settings_key_panel). */
    final boolean settingsKeyPanel;
    /** Whether themes may show a wallpaper (config.json, wallpaper). */
    final boolean wallpaperEnabled;
    /** Full-screen picture behind the launcher, or null for the plain colour. */
    final File wallpaper;
    /** Rotating theme images, or the single wallpaper when no collection is configured. */
    final List<File> wallpapers;
    final int wallpaperRotationMinutes;
    /**
     * Playback order for a wallpaper collection: {@code sequential} or {@code shuffle}. Missing or
     * invalid values keep the historical shuffle so existing themes rotate exactly as before.
     */
    final String wallpaperOrder;
    /** Minutes Home may sit untouched before the clock screensaver (config.xml, home_idle_clock_minutes); 0 is off. */
    final int homeIdleClockMinutes;
    /** Show each rotating wallpaper's name from wallpapers/captions.txt (config.xml / theme wallpaper_captions). */
    final boolean wallpaperCaptions;

    private Config(List<String> dockApps, boolean fillDock, List<String> hiddenApps,
                   Map<String, String> appLabels, boolean animations, boolean wallpaperTrueColor,
                   int backgroundColor, int[] settingsKeycodes, boolean settingsKeyPanel,
                   boolean wallpaperEnabled, File wallpaper, List<File> wallpapers, int wallpaperRotationMinutes,
                   String wallpaperOrder, int[] inputKeycodes, int homeIdleClockMinutes, boolean wallpaperCaptions) {
        this.inputKeycodes = inputKeycodes;
        this.dockApps = Collections.unmodifiableList(dockApps);
        this.fillDock = fillDock;
        this.hiddenApps = Collections.unmodifiableList(hiddenApps);
        this.appLabels = Collections.unmodifiableMap(appLabels);
        this.animations = animations;
        this.wallpaperTrueColor = wallpaperTrueColor;
        this.backgroundColor = backgroundColor;
        this.settingsKeycodes = settingsKeycodes;
        this.settingsKeyPanel = settingsKeyPanel;
        this.wallpaperEnabled = wallpaperEnabled;
        this.wallpaper = wallpaper;
        this.wallpapers = Collections.unmodifiableList(wallpapers);
        this.wallpaperRotationMinutes = wallpaperRotationMinutes;
        this.wallpaperOrder = wallpaperOrder;
        this.homeIdleClockMinutes = homeIdleClockMinutes;
        this.wallpaperCaptions = wallpaperCaptions;
    }


    /** The folder the theme tools push into; null when external storage is unavailable. */
    static File dir(Context ctx) {
        return ctx.getExternalFilesDir(null);
    }

    static Config load(Context ctx) { return load(ctx, true); }

    static Config inspect(Context ctx) { return load(ctx, false); }

    private static Config load(Context ctx, boolean cacheForBoot) {
        Resources res = ctx.getResources();
        List<String> dock = new ArrayList<>(Arrays.asList(res.getStringArray(R.array.dock_apps)));
        boolean fillDock = res.getBoolean(R.bool.fill_dock);
        List<String> hidden = new ArrayList<>(Arrays.asList(res.getStringArray(R.array.hidden_apps)));
        List<String> appLabels = new ArrayList<>(Arrays.asList(res.getStringArray(R.array.app_labels)));
        boolean animations = res.getBoolean(R.bool.animations);
        boolean wallpaperTrueColor = res.getBoolean(R.bool.wallpaper_true_color);
        boolean wallpaperCaptions = res.getBoolean(R.bool.wallpaper_captions);
        int background = 0xFF102139;
        int[] settingsKeycodes = res.getIntArray(R.array.settings_key_keycodes);
        boolean settingsKeyPanel = res.getBoolean(R.bool.settings_key_panel);
        int[] inputKeycodes = res.getIntArray(R.array.input_key_keycodes);
        int idleClockMinutes = res.getInteger(R.integer.home_idle_clock_minutes);

        File dir = dir(ctx);
        File file = dir != null ? new File(dir, FILE_NAME) : null;
        boolean mounted = Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState());
        JSONObject json = cacheForBoot ? readOverlay(ctx, file, mounted)
                : read(mounted ? file : new File(ctx.getFilesDir(), FILE_NAME));
        if (json != null) {
            dock = stringList(json, "dock_apps", dock);
            fillDock = bool(json, "fill_dock", fillDock);
            hidden = stringList(json, "hidden_apps", hidden);
            appLabels = stringList(json, "app_labels", appLabels);
            animations = bool(json, "animations", animations);
            wallpaperTrueColor = bool(json, "wallpaper_true_color", wallpaperTrueColor);
            wallpaperCaptions = bool(json, "wallpaper_captions", wallpaperCaptions);
            background = color(json, "background_color", background);
            settingsKeycodes = intArray(json, "settings_key_keycodes", settingsKeycodes);
            settingsKeyPanel = bool(json, "settings_key_panel", settingsKeyPanel);
            inputKeycodes = intArray(json, "input_key_keycodes", inputKeycodes);
            idleClockMinutes = integer(json, "home_idle_clock_minutes", idleClockMinutes, 0, 1440);
        }
        // Device choices survive edits to unrelated desktop settings and wallpaper updates.
        SharedPreferences choices = ctx.getSharedPreferences(SETTINGS_NAME, Context.MODE_PRIVATE);
        // A legacy reduced-motion theme starts off until the user explicitly chooses a preference.
        animations = choices.getBoolean("animations", animations && (json==null || !bool(json,"reduced_motion",false)));
        File wallpaper = dir != null ? new File(dir, WALLPAPER_NAME) : null;
        if (wallpaper != null && !(wallpaper.isFile() && wallpaper.length() > 0)) wallpaper = null;
        // A theme can also switch the wallpaper off while the file is still there.
        boolean wallpaperEnabled = json == null || bool(json, "wallpaper", true);
        if (!wallpaperEnabled) wallpaper = null;
        int rotationMinutes = json == null ? 0 : integer(json, "wallpaper_rotation_minutes", 0, 0, 1440);
        String wallpaperOrder = json == null ? WallpaperRotation.ORDER_SHUFFLE
                : string(json, "wallpaper_order", WallpaperRotation.ORDER_SHUFFLE);
        // An unknown order must not silently change how an existing collection rotates.
        if (!WallpaperRotation.validOrder(wallpaperOrder)) wallpaperOrder = WallpaperRotation.ORDER_SHUFFLE;
        List<File> wallpapers = new ArrayList<>();
        List<File> folderImages = null;
        if (rotationMinutes > 0 && dir != null && wallpaperEnabled) {
            folderImages = WallpaperRotation.images(new File(dir, "wallpapers"));
            wallpapers.addAll(folderImages);
        }
        if (wallpapers.isEmpty() && wallpaper != null) wallpapers.add(wallpaper);
        // An on-TV wallpaper pick overrides the theme: a filename from the wallpapers/
        // collection, or "none". Unset means the theme decides (off by default).
        String wallpaperChoice = PosterSlots.imageChoice(ctx);
        if ("none".equals(wallpaperChoice)) {
            wallpapers.clear();
            wallpaper = null;
            wallpaperEnabled = false;
        } else if (wallpaperChoice != null && dir != null) {
            File picked = folderImages == null
                    ? WallpaperRotation.findLocal(new File(dir, "wallpapers"), wallpaperChoice)
                    : WallpaperRotation.find(folderImages, wallpaperChoice);
            if (picked == null) picked = WallpaperSubscription.find(ctx, wallpaperChoice);
            if (picked == null && wallpaperChoice.equals(
                    wallpaper != null ? wallpaper.getName() : "")) picked = wallpaper;
            if (picked != null) {
                wallpapers.clear();
                wallpapers.add(picked);
                wallpaper = picked;
                wallpaperEnabled = true;
            }
        }
        return new Config(dock, fillDock, hidden, packageMap(appLabels), animations, wallpaperTrueColor,
                background, settingsKeycodes, settingsKeyPanel, wallpaperEnabled, wallpaper, wallpapers,
                rotationMinutes, wallpaperOrder, inputKeycodes, Math.max(0,idleClockMinutes), wallpaperCaptions);
    }

    /** During early boot, the external files directory may not be mounted yet. */
    private static JSONObject readOverlay(Context ctx, File file, boolean mounted) {
        File copy = new File(ctx.getFilesDir(), FILE_NAME);
        if (!mounted) return read(copy);
        JSONObject json = read(file);
        if (json == null) {
            copy.delete();
        } else {
            try (FileOutputStream out = new FileOutputStream(copy)) {
                out.write(json.toString().getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                Log.w(TAG, "could not keep a copy of " + file + ": " + e.getMessage());
            }
        }
        return json;
    }

    private static JSONObject read(File file) {
        if (file == null || !file.isFile()) return null;
        if (file.length() > 64 * 1024) {
            Log.w(TAG, "ignoring " + file + ": larger than 64 KB");
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[(int) file.length()];
            int n = 0, r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            String text = new String(buf, 0, n, StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) text = text.substring(1);   // Windows editors add a BOM
            return new JSONObject(text);
        } catch (Exception e) {
            Log.w(TAG, "ignoring " + file + ": " + e.getMessage());
            return null;
        }
    }

    private static String string(JSONObject o, String key, String fallback) {
        Object v = o.opt(key);
        return v instanceof String ? ((String) v).trim() : fallback;
    }

    private static boolean bool(JSONObject o, String key, boolean fallback) {
        Object v = o.opt(key);
        return v instanceof Boolean ? (Boolean) v : fallback;
    }

    static int integer(JSONObject o, String key, int fallback, int min, int max) {
        Object v = o.opt(key);
        if (!(v instanceof Number)) return fallback;
        double i = ((Number) v).doubleValue();
        return i >= min && i <= max && i == Math.rint(i) ? (int) i : fallback;
    }

    private static int color(JSONObject o, String key, int fallback) {
        Object v = o.opt(key);
        if (!(v instanceof String)) return fallback;
        try {
            int c = Color.parseColor(((String) v).trim());
            return c | 0xFF000000;   // always opaque: the window behind is black anyway
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    /** Positive keycodes only (vendor remotes use codes in the thousands); a list with anything else in it is ignored as a whole. */
    private static int[] intArray(JSONObject o, String key, int[] fallback) {
        Object v = o.opt(key);
        if (!(v instanceof JSONArray)) return fallback;
        JSONArray a = (JSONArray) v;
        int[] out = new int[a.length()];
        for (int i = 0; i < a.length(); i++) {
            Object item = a.opt(i);
            if (!(item instanceof Number)) return fallback;
            double code = ((Number) item).doubleValue();
            if (!(code >= 1 && code <= Integer.MAX_VALUE && code == Math.rint(code))) return fallback;
            out[i] = (int) code;
        }
        return out;
    }

    /** "package=value" entries; an entry without both halves is skipped, and a later entry for a package wins. */
    static Map<String, String> packageMap(List<String> entries) {
        Map<String, String> out = new HashMap<>();
        for (String entry : entries) {
            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            String pkg = entry.substring(0, eq).trim(), value = entry.substring(eq + 1).trim();
            if (!pkg.isEmpty() && !value.isEmpty()) out.put(pkg, value);
        }
        return out;
    }

    private static List<String> stringList(JSONObject o, String key, List<String> fallback) {
        Object v = o.opt(key);
        if (!(v instanceof JSONArray)) return fallback;
        JSONArray a = (JSONArray) v;
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            Object item = a.opt(i);
            if (item instanceof String && !((String) item).trim().isEmpty()) out.add(((String) item).trim());
        }
        return out;
    }
}
