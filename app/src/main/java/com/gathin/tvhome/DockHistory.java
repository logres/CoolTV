package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Shared favorite and launch-history state used to build the four app slots in the Home dock. */
final class DockHistory {
    static final String PREFS = "all_apps";
    static final String FAVORITES = "favorites";
    private static final String RECENT = "recent_apps";
    private static final String REVISION = "dock_revision";
    private static final int HISTORY_LIMIT = 32;

    private DockHistory() { }

    static Set<String> favorites(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getStringSet(FAVORITES, Collections.emptySet());
    }

    static List<String> recent(Context context) {
        String saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(RECENT, "");
        List<String> result = new ArrayList<>();
        if (saved.isEmpty()) return result;
        for (String pkg : saved.split("\\n")) if (!pkg.isEmpty() && !result.contains(pkg)) result.add(pkg);
        return result;
    }

    static long revision(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(REVISION, 0);
    }

    static void saveFavorites(Context context, Set<String> favorites) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().putStringSet(FAVORITES, new HashSet<>(favorites))
                .putLong(REVISION, prefs.getLong(REVISION, 0) + 1).apply();
    }

    /** Records only launches which Android accepted, newest first. */
    static void record(Context context, String pkg) {
        List<String> history = recent(context);
        history.remove(pkg);
        history.add(0, pkg);
        if (history.size() > HISTORY_LIMIT) history = history.subList(0, HISTORY_LIMIT);
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().putString(RECENT, android.text.TextUtils.join("\n", history))
                .putLong(REVISION, prefs.getLong(REVISION, 0) + 1).apply();
    }

    /**
     * Chooses packages for the dock. availableInFavoriteOrder must be stable (the adapter supplies label order).
     * Favorites win, recent launches fill remaining places, and the configured dock remains the cold-start fallback.
     */
    static List<String> choose(List<String> availableInFavoriteOrder, Set<String> favorites,
                               List<String> recent, List<String> fallback, int limit) {
        Set<String> available = new HashSet<>(availableInFavoriteOrder);
        List<String> result = new ArrayList<>();
        for (String pkg : availableInFavoriteOrder) {
            if (favorites.contains(pkg)) add(result, available, pkg, limit);
        }
        for (String pkg : recent) add(result, available, pkg, limit);
        for (String pkg : fallback) add(result, available, pkg, limit);
        return result;
    }

    private static void add(List<String> result, Set<String> available, String pkg, int limit) {
        if (result.size() < limit && available.contains(pkg) && !result.contains(pkg)) result.add(pkg);
    }
}
