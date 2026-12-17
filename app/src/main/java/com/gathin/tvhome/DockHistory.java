package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Ordered home pins, launch recency and the small on-device frequency window. */
final class DockHistory {
    static final int SLOTS = 4;
    static final String PREFS = "all_apps";
    private static final String LEGACY = "favorites", PINS = "pinned_apps";
    private static final String RECENT = "recent_apps", USES = "launch_window", REVISION = "dock_revision";
    private static final int HISTORY_LIMIT = 32, WINDOW = 64;

    private DockHistory() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static List<String> read(SharedPreferences prefs, String key) {
        List<String> result = new ArrayList<>();
        for (String pkg : prefs.getString(key, "").split("\n")) if (!pkg.isEmpty()) result.add(pkg);
        return result;
    }

    static List<String> pins(Context context) {
        SharedPreferences p = prefs(context);
        if (p.contains(PINS)) return read(p, PINS);
        return new ArrayList<>(p.getStringSet(LEGACY, Collections.emptySet()));
    }

    /** Legacy stars had no order. Preserve the exact visible order supplied by the 1.2 adapter. */
    static List<String> orderedPins(Context context, List<String> available, boolean migrate) {
        SharedPreferences p = prefs(context);
        if (p.contains(PINS)) return pins(context);
        Set<String> old = p.getStringSet(LEGACY, Collections.emptySet());
        List<String> ordered = new ArrayList<>();
        for (String pkg : available) if (old.contains(pkg) && ordered.size()<SLOTS) ordered.add(pkg);
        if (migrate && (old.isEmpty() || !ordered.isEmpty())) savePins(context,ordered);
        return ordered;
    }

    static void savePins(Context context, List<String> pins) {
        if (pins.size()>SLOTS || new HashSet<>(pins).size()!=pins.size()) throw new IllegalArgumentException();
        SharedPreferences p = prefs(context);
        p.edit().putString(PINS,String.join("\n",pins)).remove(LEGACY)
                .putLong(REVISION,revision(context)+1).apply();
    }

    static List<String> recent(Context context) { return read(prefs(context),RECENT); }
    static long revision(Context context) { return prefs(context).getLong(REVISION, 0); }

    /** Every successful launch counts. Reopening the first app need not rebuild Home. */
    static void record(Context context, String pkg) {
        SharedPreferences p = prefs(context);
        List<String> window = read(p, USES);
        window.add(0, pkg);
        if (window.size()>WINDOW) window.subList(WINDOW,window.size()).clear();
        SharedPreferences.Editor edit = p.edit().putString(USES,String.join("\n",window));
        List<String> old = recent(context);
        if (old.isEmpty() || !old.get(0).equals(pkg)) {
            edit.putString(RECENT,String.join("\n",afterLaunch(old,pkg)))
                    .putLong(REVISION,revision(context)+1);
        }
        edit.apply();
    }

    /** The two rows share no applications. Only real repeats qualify for the first row. */
    static final class Shelf {
        final List<String> apps;
        final int frequentCount;
        Shelf(List<String> window, List<String> recent, Set<String> installed, int columns) {
            List<String> ranked = frequent(window,installed);
            frequentCount = Math.min(columns,ranked.size());
            apps = new ArrayList<>(ranked.subList(0,frequentCount));
            for (String pkg : recent) {
                if (apps.size()>=frequentCount+columns) break;
                if (installed.contains(pkg) && !apps.contains(pkg)) apps.add(pkg);
            }
        }
    }

    static Shelf shelf(Context context, Set<String> installed, int columns) {
        return new Shelf(read(prefs(context), USES),recent(context),installed,columns);
    }

    /** Stable ties by last launch. Do not infer frequency from the old de-duplicated history. */
    static List<String> frequent(List<String> newestFirst, Set<String> installed) {
        Map<String,Integer> count = new HashMap<>();
        List<String> result = new ArrayList<>();
        for (String pkg : newestFirst) {
            if (!installed.contains(pkg)) continue;
            if (!count.containsKey(pkg)) result.add(pkg);
            count.put(pkg, count.getOrDefault(pkg,0)+1);
        }
        result.removeIf(pkg -> count.get(pkg)<2);
        result.sort((a,b) -> Integer.compare(count.get(b),count.get(a)));
        return result;
    }

    static List<String> afterLaunch(List<String> previous, String pkg) {
        List<String> history = new ArrayList<>();
        history.add(pkg);
        for (String other : previous) {
            if (history.size() == HISTORY_LIMIT) break;
            if (!history.contains(other)) history.add(other);
        }
        return history;
    }

    static List<String> choose(List<String> available, List<String> pins,
                               List<String> recent, List<String> fallback, int limit) {
        Set<String> remaining = new HashSet<>(available);
        List<String> result = new ArrayList<>();
        for (List<String> group : java.util.Arrays.asList(pins,recent,fallback)) {
            for (String pkg : group) {
                if (result.size() >= limit) return result;
                if (remaining.remove(pkg)) result.add(pkg);
            }
        }
        return result;
    }
}
