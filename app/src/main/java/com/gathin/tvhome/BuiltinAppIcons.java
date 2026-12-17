package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Path;
import android.util.Log;

import androidx.core.graphics.PathParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Map;

/** App artwork available as soon as the launcher is installed. */
final class BuiltinAppIcons {
    static final String ASSET = "app-icons.v1.json";
    private static final String MOONLIGHT = "com.limelight";
    private static final String BILIBILI = "com.xiaodianshi.tv.yst";
    private static final String SMARTTUBE = "org.smarttube.beta";
    private static final String ANI = "me.him188.ani.tv";
    private static Map<String, CloudIconArtwork> refined;

    static CloudIconArtwork find(Context context, String pkg, String label) {
        if (pkg == null) return null;
        Map<String, CloudIconArtwork> icons = refined(context);
        CloudIconArtwork icon = icons.get(pkg);
        if (icon != null) return icon;
        switch (pkg) {
            case "com.android.tv":
            case "com.google.android.tv":
            case "com.google.android.youtube.tv":
                return Legacy.LIVE;
            case "com.google.android.play.games":
                return Legacy.GAMEPAD;
            case "com.android.vending":
                return Legacy.BAG;
            case "com.android.tv.settings":
            case "com.android.settings":
                return Legacy.SETTINGS;
            case "com.google.android.youtube.tvmusic":
                return Legacy.MUSIC;
            default:
                return icons.get(alias(pkg, label));
        }
    }

    static String friendlyName(String pkg, String label) {
        if (pkg == null) return label;
        switch (alias(pkg, label)) {
            case MOONLIGHT: return "Moonlight";
            case BILIBILI: return "哔哩哔哩";
            case SMARTTUBE: return "SmartTube";
            case ANI: return "Ani";
            default: return label;
        }
    }

    private static String alias(String pkg, String label) {
        if (MOONLIGHT.equals(pkg) || label.startsWith("Moonlight")) return MOONLIGHT;
        if (BILIBILI.equals(pkg) || label.contains("哔哩") || label.contains("云视听小电视")) return BILIBILI;
        if (pkg.startsWith("org.smarttube") || label.startsWith("SmartTube")) return SMARTTUBE;
        if (ANI.equals(pkg) || "Ani".equalsIgnoreCase(label)) return ANI;
        return pkg;
    }

    private static synchronized Map<String, CloudIconArtwork> refined(Context context) {
        if (refined == null) {
            try (InputStream in = context.getAssets().open(ASSET);
                 ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] chunk = new byte[4096];
                int count;
                while ((count = in.read(chunk)) != -1) bytes.write(chunk, 0, count);
                refined = CloudIconArtwork.compile(CloudIconCatalog.parse(bytes.toByteArray()));
            } catch (IOException | RuntimeException failure) {
                Log.w("TvHome.Icons", "Could not load built-in app icons", failure);
                refined = Collections.emptyMap();
            }
        }
        return refined;
    }

    static Path settingsPath() {
        return Legacy.GEAR;
    }

    private static final class Legacy {
        static final Path GEAR = PathParser.createPathFromPathData("M9,4L10,2H14L15,4L17,5L20,5L22,9L20,11V13L22,15L20,19H17L15,20L14,22H10L9,20L7,19H4L2,15L4,13V11L2,9L4,5H7Z M15.5,12A3.5,3.5 0,1 1,8.5 12A3.5,3.5 0,1 1,15.5 12");
        static final CloudIconArtwork SETTINGS = new CloudIconArtwork(GEAR, 1.72f);
        static final CloudIconArtwork LIVE = outline("M3,4 H21 Q22,4 22,6 V16 Q22,18 20,18 H4 Q2,18 2,16 V6 Q2,4 3,4 Z M7,21 H17 M10,8 L15,11 L10,14 Z");
        static final CloudIconArtwork GAMEPAD = outline("M7,5 H17 Q20,5 21,10 L22,16 C23,21 20,22 17,18 L15,16 H9 L7,18 C4,22 1,21 2,16 L3,10 Q4,5 7,5 Z M5.5,11 H10 M7.75,8.75 V13.25 M15,12 H15.3 M17.3,9.5 H17.6");
        static final CloudIconArtwork BAG = outline("M4,7 H20 L21,19 Q21,21 19,21 H5 Q3,21 3,19 Z M8,9 V6 A4,4 0,0 1,16 6 V9 M9,14 Q12,17 15,14");
        static final CloudIconArtwork MUSIC = outline("M21,12 A9,9 0,1 1,3 12 A9,9 0,1 1,21 12 M13,14 V7 L17,8 M13,14 A2.5,2 0,1 1,8 14 A2.5,2 0,1 1,13 14");

        private static CloudIconArtwork outline(String data) {
            return new CloudIconArtwork(PathParser.createPathFromPathData(data), 1.72f);
        }
    }
}
