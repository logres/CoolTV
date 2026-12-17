package com.gathin.tvhome;

import android.app.Activity;
import android.content.SharedPreferences;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntConsumer;

import static com.gathin.tvhome.WallpaperMenu.*;

/** Source and per-app choices share the same selection rules as the launcher and CLI. */
final class AppIconMenu {
    private final MainActivity home;
    private final WallpaperSheet panel;
    private final List<AllAppsActivity.AppEntry> installed;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=this::iconsChanged;
    private CloudIconSubscription.Snapshot snapshot;
    private AppIconPreview preview;
    private WallpaperMenu modes,apps;
    private List<String> sources;
    private final List<AllAppsActivity.AppEntry> candidates=new ArrayList<>();
    private boolean saving;
    private AllAppsActivity.AppEntry comparing;

    private AppIconMenu(MainActivity home) {
        this.home=home;
        installed=AllAppsActivity.launchable(home);
        panel=new WallpaperSheet(home,new PosterStyle(null,1));
        panel.highlight(this::highlight);
    }

    static WallpaperSheet open(MainActivity home,Runnable dismissed) {
        AppIconMenu menu=new AppIconMenu(home);
        SharedPreferences prefs=CloudIconSubscription.prefs(home);
        menu.panel.setOnDismissListener(d->{
            prefs.unregisterOnSharedPreferenceChangeListener(menu.listener);
            dismissed.run();
        });
        menu.refresh();
        menu.panel.show();
        prefs.registerOnSharedPreferenceChangeListener(menu.listener);
        return menu.panel;
    }

    private void iconsChanged(SharedPreferences prefs,String key) {
        if (CloudIconSubscription.CHANGE.equals(key) && panel.isShowing() && !saving && !panel.nested()) refresh();
    }

    private void refresh() {
        snapshot=CloudIconSubscription.ready(home);
        preview=AppIconPreview.current(home,snapshot,installed);
        draw();
    }

    private void highlight(WallpaperMenu menu) {
        if (menu==modes) {
            String source=sources.get(menu.focus);
            panel.preview(AppIconPreview.scheme(home,snapshot,source,installed));
        } else if (menu==apps && !candidates.isEmpty()) {
            comparing=candidates.get(menu.focus);
            panel.preview(AppIconPreview.compare(home,snapshot,comparing));
        } else if (comparing!=null && panel.nested()) {
            panel.preview(AppIconPreview.compare(home,snapshot,comparing));
        } else { comparing=null; panel.preview(preview); }
    }

    private void draw() {
        List<Row> rows=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        rows.add(link("stack","整套使用",IconPlan.label(snapshot.plan.mode)));
        actions.add(this::whole);
        rows.add(link("apps","逐个选择"));
        actions.add(()->individual(false));
        if (preview.pages()>1) {
            rows.add(new Row("cycle","下一页",preview.counter()));
            actions.add(()->{ preview.next(); draw(); });
        }
        int separator=rows.size();
        if (WallpaperPairReceiver.paired(home)) {
            boolean use=CloudIconSubscription.useOss(home);
            rows.add(toggle("cloud","启用云端",use));
            actions.add(()->{
                CloudIconSubscription.useOss(home,!use);
                if (!use) WallpaperSubscription.refreshIcons(home);
            });
        }
        if (!snapshot.localPack().isEmpty()) {
            rows.add(link("remove","移除本地包",snapshot.localPack().size()+" 枚"));
            actions.add(()->panel.push(new WallpaperMenu("移除本地包？",0,-1,Arrays.asList(
                    new Row("back","取消"),new Row("remove","移除"))),i->{
                panel.onBackPressed();
                if (i==1) clear();
            }));
        }
        WallpaperMenu page=new WallpaperMenu("应用图标",0,separator,rows);
        IntConsumer action=which->{ if (!saving) actions.get(which).run(); };
        if (panel.isShowing()) panel.replacePage(page,action);
        else panel.page(page,null,action);
    }

    private void whole() {
        sources=new ArrayList<>();
        if (!snapshot.plan.picks.isEmpty()) sources.add(IconPlan.MIX);
        sources.add(IconPlan.AUTO);
        sources.add(IconPlan.BUILTIN);
        if (!snapshot.cloudPack().isEmpty() || IconPlan.OSS.equals(snapshot.plan.mode)) sources.add(IconPlan.OSS);
        if (!snapshot.localPack().isEmpty() || IconPlan.LOCAL.equals(snapshot.plan.mode)) sources.add(IconPlan.LOCAL);
        sources.add(IconPlan.ORIGINAL);
        List<Row> rows=new ArrayList<>();
        for (String name:sources) rows.add(choice("",IconPlan.label(name),name.equals(snapshot.plan.mode)));
        modes=new WallpaperMenu("整套使用",Math.max(0,sources.indexOf(snapshot.plan.mode)),
                sources.indexOf(IconPlan.BUILTIN),rows);
        panel.push(modes,index->{
            try { CloudIconSubscription.choose(home,null,sources.get(index)); }
            catch (IllegalArgumentException unavailable) { Toast.makeText(home,"图标来源不可用",Toast.LENGTH_SHORT).show(); }
            panel.onBackPressed();
            refresh();
        });
    }

    private void individual(boolean replace) {
        snapshot=CloudIconSubscription.ready(home);
        List<Row> rows=new ArrayList<>();
        candidates.clear();
        for (AllAppsActivity.AppEntry app:installed) {
            String pkg=app.pkg;
            CloudIconArtwork builtin=BuiltinAppIcons.find(home,pkg,app.label);
            if (builtin==null && !snapshot.cloudPack().containsKey(pkg) && !snapshot.localPack().containsKey(pkg)
                    && !snapshot.plan.picks.containsKey(pkg)) continue;
            candidates.add(app);
            String effective=snapshot.source(pkg,builtin!=null);
            rows.add(link("",BuiltinAppIcons.friendlyName(pkg,app.label),IconPlan.label(effective)));
        }
        if (rows.isEmpty()) {
            if (replace) panel.onBackPressed();
            Toast.makeText(home,"暂无匹配的图标",Toast.LENGTH_SHORT).show();
            return;
        }
        apps=new WallpaperMenu("逐个选择",0,-1,rows);
        IntConsumer select=index->{
            AllAppsActivity.AppEntry app=candidates.get(index);
            pick(home,panel,app.pkg,app.label,()->{
                panel.onBackPressed();
                preview=AppIconPreview.current(home,CloudIconSubscription.ready(home),installed);
                individual(true);
            });
        };
        if (replace) panel.replacePage(apps,select);
        else panel.push(apps,select,this::refresh);
    }

    static void pick(Activity home, WallpaperSheet panel, String pkg, String label, Runnable done) {
        CloudIconSubscription.Snapshot state=CloudIconSubscription.ready(home);
        CloudIconArtwork builtin=BuiltinAppIcons.find(home,pkg,label);
        List<String> values=new ArrayList<>();
        values.add(IconPlan.FOLLOW);
        if (builtin!=null) values.add(IconPlan.BUILTIN);
        if (state.cloudPack().containsKey(pkg)) values.add(IconPlan.OSS);
        if (state.localPack().containsKey(pkg)) values.add(IconPlan.LOCAL);
        values.add(IconPlan.ORIGINAL);
        String selected=state.plan.chosen(pkg);
        List<Row> rows=new ArrayList<>();
        for (String source:values) {
            boolean follow=IconPlan.FOLLOW.equals(source);
            Row row=choice(follow ? "stack" : "apps",IconPlan.label(source),source.equals(selected));
            rows.add(row);
            if (!follow) panel.artwork(row,PosterIcon.candidate(home,state,pkg,builtin,source,()->null));
        }
        panel.push(new WallpaperMenu(BuiltinAppIcons.friendlyName(pkg,label),
                Math.max(0,values.indexOf(selected)),1,rows),index->{
            try { CloudIconSubscription.choose(home,pkg,values.get(index)); }
            catch (IllegalArgumentException unavailable) { Toast.makeText(home,"图标来源不可用",Toast.LENGTH_SHORT).show(); }
            done.run();
        });
    }

    private void clear() {
        saving=true;
        WallpaperSubscription.runOnWorker(()->{
            boolean removed;
            try { CloudIconSubscription.clearLocal(home.getApplicationContext()); removed=true; }
            catch (Exception unavailable) { removed=false; }
            boolean success=removed;
            home.runOnUiThread(()->{
                if (!panel.isShowing()) return;
                saving=false;
                refresh();
                if (!success) Toast.makeText(home,"无法移除图标包",Toast.LENGTH_SHORT).show();
            });
        });
    }
}
