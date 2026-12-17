package com.gathin.tvhome;

import android.content.SharedPreferences;

/** One wallpaper version. A missing local key follows the current subscription, including future changes. */
final class WallpaperTone {
    static final int ORIGINAL=100;
    static final int MIN=20;
    private static final String PREFIX="tone/";
    private final SharedPreferences prefs;
    private final String key;
    final int recommended;
    private int local;

    private WallpaperTone(SharedPreferences prefs,String key,int recommended) {
        this.prefs=prefs;
        this.key=key;
        this.recommended=recommended;
        local=level(prefs.getInt(PREFIX+key,0));
    }

    static int level(Object raw) {
        if(!(raw instanceof Number)) return 0;
        double n=((Number)raw).doubleValue();
        return n>=MIN && n<=ORIGINAL && n==Math.rint(n) ? (int)n : 0;
    }

    static WallpaperTone load(SharedPreferences prefs,String key,WallpaperDesign design) {
        if(key==null) return null;
        return new WallpaperTone(prefs,key,design==null || design.tone==0 ? ORIGINAL : design.tone);
    }

    boolean matches(WallpaperTone other) { return other!=null && key.equals(other.key); }
    boolean follows() { return local==0; }
    int value() { return follows() ? recommended : local; }

    void set(int value) {
        int valid=level(value);
        if(valid==0 || valid==local) return;
        prefs.edit().putInt(PREFIX+key,valid).apply();
        local=valid;
    }

    void follow() {
        if(follows()) return;
        prefs.edit().remove(PREFIX+key).apply();
        local=0;
    }

    static int step(int value,int direction) {
        return Math.max(MIN,Math.min(ORIGINAL,value+5*direction));
    }

    static String label(int value) { return value==ORIGINAL ? "原画" : value+"%"; }
    static int overlay(int value) { return Math.round((ORIGINAL-value)*2.55f)<<24; }
}
