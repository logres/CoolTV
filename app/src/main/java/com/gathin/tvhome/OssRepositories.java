package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Each pairing keeps its own credentials, catalog revision, switches and cache namespace. */
final class OssRepositories {
    private static final String OTHERS="oss.additional";
    static final String ENVELOPE="device_envelope";

    static final class Repo {
        final boolean primary;
        final String id,scope,host,iconId;
        Repo(boolean primary,String id,String legacy,String host) {
            this.primary=primary;
            this.id=id;
            this.scope=id.equals(legacy)?"":id;
            this.host=host;
            this.iconId=primary ? IconPlan.OSS : "oss@"+id;
        }
        String key(String key) { return primary?key:"repo."+id+"."+key; }
        String envelope() { return key(ENVELOPE); }
        String label() { return host.isEmpty()?"私有 OSS":host.split("[.]")[0]; }
        boolean automatic(SharedPreferences p) { return p.getBoolean(key("auto"),true); }
        boolean owns(String library) { return iconId.equals(library) || library.startsWith(iconId+":"); }
    }

    static Set<String> extras(SharedPreferences p) {
        return new LinkedHashSet<>(p.getStringSet(OTHERS,Collections.emptySet()));
    }

    static List<Repo> all(Context app) {
        SharedPreferences p=WallpaperSubscription.prefs(app);
        String legacy=p.getString("legacyCloudSource","");
        List<Repo> result=new ArrayList<>();
        if (p.contains(ENVELOPE)) {
            String main=p.getString(WallpaperPairReceiver.BOUND_SOURCE,"");
            result.add(new Repo(true,main,legacy,p.getString("oss.host","")));
        }
        for (String id:new TreeSet<>(extras(p))) {
            if (!id.matches("[0-9a-f]{64}")) continue;
            Repo repo=new Repo(false,id,legacy,p.getString("repo."+id+".oss.host",""));
            if (p.contains(repo.envelope())) result.add(repo);
        }
        return result;
    }

    static Repo find(Context app,String id) {
        for (Repo r:all(app)) if (id.equals(r.id)) return r;
        return null;
    }

    static Repo owner(Context app,String library) {
        for (Repo r:all(app)) if (r.owns(library)) return r;
        return null;
    }

    static boolean automatic(Context app) {
        SharedPreferences p=WallpaperSubscription.prefs(app);
        for (Repo r:all(app)) if (r.automatic(p)) return true;
        return false;
    }

    static void setAutomatic(Context app,Repo single,boolean auto) {
        SharedPreferences p=WallpaperSubscription.prefs(app);
        SharedPreferences.Editor edit=p.edit();
        for (Repo r:all(app)) if (single==null || r.id.equals(single.id)) edit.putBoolean(r.key("auto"),auto);
        edit.apply();
        WallpaperSyncJob.reconcile(app);
    }

    static void hydrate(Context app) {
        SharedPreferences p=WallpaperSubscription.prefs(app);
        for (Repo repo:all(app)) {
            if (!repo.host.isEmpty() && !repo.id.isEmpty()) continue;
            try {
                OssWallpaperSource source=WallpaperPairReceiver.source(app,repo);
                if (!p.contains(repo.envelope())) continue;
                SharedPreferences.Editor changes=p.edit().putString(repo.key("oss.host"),source.host());
                if (repo.primary && repo.id.isEmpty()) changes.putString(WallpaperPairReceiver.BOUND_SOURCE,source.scope())
                        .putString("legacyCloudSource",source.scope());
                changes.apply();
            } catch (Exception unavailable) { /* Offline cache remains available. */ }
        }
    }

    static boolean register(Context app,String envelope,OssWallpaperSource source,boolean manual) throws Exception {
        return register(app,envelope,source,manual,false);
    }

    static boolean register(Context app,String envelope,OssWallpaperSource source,boolean manual,boolean iconsOnly) throws Exception {
        SharedPreferences p=WallpaperSubscription.prefs(app);
        String id=source.scope();
        boolean first=all(app).isEmpty();
        Repo repo=new Repo(!p.contains(ENVELOPE),id,p.getString("legacyCloudSource",""),source.host());
        SharedPreferences.Editor edit=p.edit().putString(repo.envelope(),envelope)
                .putString(repo.key("oss.host"),repo.host).putBoolean(repo.key("auto"),!manual && !iconsOnly);
        for (String key:new String[]{"attempt","success","status","failed","catalog","catalogETag","catalogSource"})
            edit.remove(repo.key(key));
        if (repo.primary) edit.putString(WallpaperPairReceiver.BOUND_SOURCE,id);
        else {
            Set<String> more=extras(p);
            more.add(id);
            edit.putStringSet(OTHERS,more);
        }
        if (first && !HttpsIconFeeds.enabled(app)) {
            if (manual || !p.contains(CloudIconSubscription.AUTOMATIC)) edit.putBoolean(CloudIconSubscription.AUTOMATIC,!manual);
            edit.remove(CloudIconSubscription.CHECKED).remove(CloudIconSubscription.FAILED);
        }
        return edit.commit();
    }

    static boolean remove(Context app,Repo repo) {
        SharedPreferences p=WallpaperSubscription.prefs(app);
        if (find(app,repo.id)==null) return false;
        SharedPreferences.Editor edit=p.edit().remove(repo.envelope());
        for (String key:new String[]{"auto","attempt","success","status","failed","catalog","catalogETag","catalogSource","oss.host","icons.attempt"})
            edit.remove(repo.key(key));
        if (repo.owns(CloudIconSubscription.ready(app).plan.mode)) edit.putString(CloudIconSubscription.MODE,IconPlan.ORIGINAL);
        if (repo.primary) edit.remove(WallpaperPairReceiver.BOUND_SOURCE);
        else {
            Set<String> more=extras(p);
            more.remove(repo.id);
            edit.putStringSet(OTHERS,more);
        }
        return WallpaperStorage.disconnect(app,repo.scope,edit);
    }
}
