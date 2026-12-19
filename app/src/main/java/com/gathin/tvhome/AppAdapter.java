package com.gathin.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.widget.Toast;


import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resolves the home shortcuts. PosterHome owns their views, focus and styling. */
final class AppAdapter {
    static final class Entry {
        final String label,pkg;
        final ComponentName component;
        final Drawable icon;

        Entry(String label,ComponentName component,Drawable icon) {
            this.label=label;
            this.component=component;
            this.pkg=component.getPackageName();
            this.icon=icon;
        }
    }

    private final Context ctx;
    private final List<String> favourites;
    private final boolean fillDock;
    private final Set<String> hidden;
    private final Map<String,String> appLabels;
    private final Map<String,Integer> savedRanks;
    private final int savedDocked;
    private final List<Entry> items=new ArrayList<>();
    private Set<String> leanbackPackages=Collections.emptySet();

    AppAdapter(Context ctx,Config cfg) {
        this.ctx=ctx;
        favourites=cfg.dockApps;
        fillDock=cfg.fillDock;
        hidden=new HashSet<>(cfg.hiddenApps);
        appLabels=cfg.appLabels;
        Order saved=Order.load(Order.file(ctx));
        savedRanks=Order.ranks(saved,favourites);
        savedDocked=Order.docked(saved,favourites);
    }

    static List<Entry> currentDock(Context ctx) {
        return new AppAdapter(ctx,Config.inspect(ctx)).resolveDock(null);
    }

    void reload() {
        Map<ComponentName, ResolveInfo> artwork = new HashMap<>();
        List<Entry> displayed = resolveDock(artwork);
        PackageManager pm = ctx.getPackageManager();
        // Resolve only visible artwork. A launch can change the order each time we return.
        items.clear();
        for (Entry entry : displayed) {
            ResolveInfo info = artwork.get(entry.component);
            if (info == null) { items.add(entry); continue; }
            items.add(new Entry(entry.label,entry.component,info.loadIcon(pm)));
        }
    }

    private List<Entry> resolveDock(Map<ComponentName, ResolveInfo> artwork) {
        PackageManager pm = ctx.getPackageManager();
        List<ResolveInfo> found = new ArrayList<>(pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0));
        Set<String> tvPackages = new HashSet<>();
        for (ResolveInfo ri : found) if (ri.activityInfo != null) tvPackages.add(ri.activityInfo.packageName);
        leanbackPackages = tvPackages;
        Set<String> added = new HashSet<>(LibraryApps.load(ctx));
        List<String> pins = DockHistory.pins(ctx);
        List<String> history = DockHistory.recent(ctx);
        added.addAll(pins);
        added.addAll(history);
        Set<String> removed = new HashSet<>(LibraryApps.loadRemoved(ctx));
        removed.removeAll(pins);
        if (!added.isEmpty()) {
            Set<String> seen = new HashSet<>(tvPackages);
            for (ResolveInfo ri : pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
                if (ri.activityInfo != null && added.contains(ri.activityInfo.packageName)
                        && seen.add(ri.activityInfo.packageName)) found.add(ri);
            }
        }
        List<Entry> available = new ArrayList<>();
        // Some system apps declare two leanback entry points under one name (Sony's Timers & Clock on the
        // BRAVIA VU31), which would show as two identical tiles: keep the first per package and label.
        Set<String> seen = new HashSet<>();
        for (ResolveInfo ri : found) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(ctx.getPackageName()) || !ri.activityInfo.exported
                    || !LibraryApps.visible(tvPackages.contains(pkg), hidden.contains(pkg), added.contains(pkg), removed.contains(pkg))) continue;
            ComponentName component = new ComponentName(pkg, ri.activityInfo.name);
            String label = cleanLabel(
                    appLabels.containsKey(pkg) ? appLabels.get(pkg) : String.valueOf(ri.loadLabel(pm)), pkg);
            if (!seen.add(pkg + '\n' + label)) continue;
            if (artwork != null) artwork.put(component, ri);
            available.add(new Entry(label, component, null));
        }
        available.sort((a, b) -> {
            int saved = Order.compare(savedRanks, a.component.flattenToShortString(), b.component.flattenToShortString());
            if (saved != 0) return saved;
            int label = a.label.compareToIgnoreCase(b.label);
            return label != 0 ? label : a.pkg.compareTo(b.pkg);
        });
        List<String> availablePackages = new ArrayList<>();
        List<String> fallback = new ArrayList<>();
        Map<String, Entry> byPackage = new HashMap<>();
        for (Entry entry : available) {
            if (byPackage.putIfAbsent(entry.pkg, entry) != null) continue;
            availablePackages.add(entry.pkg);
            if (isSavedDockApp(entry)) fallback.add(entry.pkg);
        }
        fallback.addAll(favourites);
        if (fillDock) fallback.addAll(availablePackages);
        int limit = DockHistory.SLOTS;
        pins = DockHistory.orderedPins(ctx, availablePackages, artwork != null);
        List<String> dockPackages = DockHistory.choose(availablePackages, pins, history, fallback, limit);
        List<Entry> displayed = new ArrayList<>();
        for (String pkg : dockPackages) displayed.add(byPackage.get(pkg));
        if (artwork == null) return displayed;
        displayed.add(new Entry(ctx.getString(R.string.quick_apps),
                new ComponentName(ctx,AllAppsActivity.class),ctx.getDrawable(R.drawable.ic_apps)));
        return displayed;
    }

    static String cleanLabel(String s, String fallback) {
        if (s == null) return fallback;
        StringBuilder b = new StringBuilder(Math.min(s.length(), 48));
        boolean space = true;   // leading spaces are dropped too
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int type = Character.getType(c);
            boolean blank = c == ' ' || Character.isISOControl(c) || Character.isWhitespace(c) || type == Character.FORMAT
                    || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.SPACE_SEPARATOR;
            if (blank) {
                if (!space) b.append(' ');
                space = true;
                continue;
            }
            boolean pair = Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1));
            if (b.length() + (pair ? 2 : 1) > 40) break;
            b.append(c);
            if (pair) b.append(s.charAt(++i));
            space = false;
        }
        String out = b.toString().trim();
        return out.isEmpty() ? fallback : out;
    }

    void clear() { items.clear(); }
    int appCount() { return items.size(); }

    void launchAt(int index) {
        if (index >= 0 && index < items.size()) launch(items.get(index));
    }

    Drawable iconAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).icon : null;
    }

    private void launch(Entry e) {
        if (e.component.getClassName().equals(AllAppsActivity.class.getName())) { ctx.startActivity(new Intent(ctx, AllAppsActivity.class)); return; }
        Intent i = new Intent(Intent.ACTION_MAIN)
                .setComponent(e.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        // TV apps launch with the same leanback intent as from the stock launcher or the remote, so an app
        // already running resumes instead of restarting; only phone apps added from the library use plain MAIN.
        if (leanbackPackages.contains(e.pkg)) i.addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        try {
            ctx.startActivity(i);
            DockHistory.record(ctx, e.pkg);
        } catch (Exception ex) {
            Toast.makeText(ctx, ctx.getString(R.string.cant_open, e.label), Toast.LENGTH_SHORT).show();
        }
    }

    /** Saved members fill spare positions before the configured fallback. */
    private boolean isSavedDockApp(Entry e) {
        Integer rank = savedRanks.get(e.component.flattenToShortString());
        return rank != null && rank < savedDocked;
    }
    String keyAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).component.flattenToShortString() : null;
    }
    String labelAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).label : "";
    }

    String packageAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).pkg : null;
    }

    boolean isAllAppsAt(int position) {
        return position >= 0 && position < items.size() && AllAppsActivity.class.getName().equals(items.get(position).component.getClassName());
    }
}
