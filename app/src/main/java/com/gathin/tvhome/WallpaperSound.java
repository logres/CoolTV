package com.gathin.tvhome;

import android.content.SharedPreferences;

/** One local playback preference. Silent previews never request Home's audio focus. */
enum WallpaperSound {
    MUTED("静音","muted"), FULL("仅全屏","soundScreen"), ALWAYS("始终有声","sound");

    private static final String KEY="wallpaper_sound_mode", LEGACY="fullscreen_sound";
    final String label,icon;

    WallpaperSound(String label,String icon) { this.label=label; this.icon=icon; }

    WallpaperSound step(int direction) {
        WallpaperSound[] modes=values();
        return modes[Math.floorMod(ordinal()+direction,modes.length)];
    }

    static WallpaperSound from(String value,boolean legacy) {
        for(WallpaperSound mode:values()) if(mode.name().equals(value)) return mode;
        return legacy?FULL:MUTED;
    }

    static WallpaperSound read(SharedPreferences p) {
        return from(p.getString(KEY,""),p.getBoolean(LEGACY,true));
    }

    void save(SharedPreferences p) {
        p.edit().putString(KEY,name()).putBoolean(LEGACY,this!=MUTED).apply();
    }

    boolean audible(boolean fullscreen,boolean active,boolean editing) {
        return active && !editing && (this==ALWAYS || (this==FULL && fullscreen));
    }
}
