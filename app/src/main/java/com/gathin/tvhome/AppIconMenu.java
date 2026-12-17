package com.gathin.tvhome;

import android.app.Activity;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.KeyEvent;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

import static com.gathin.tvhome.WallpaperMenu.*;

/** One grid for every installed app. Source browsing never changes the active plan. */
final class AppIconMenu extends Dialog {
    private final MainActivity home;
    private final AppIconBoard board;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=this::iconsChanged;
    private WallpaperSheet panel;

    private AppIconMenu(MainActivity activity) {
        super(activity,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        home=activity;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w=getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setWindowAnimations(0);
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.getDecorView().setSystemUiVisibility(5894);
        board=new AppIconBoard(home,this::select);
        setContentView(board);
        setTitle("应用图标");
    }

    static AppIconMenu open(MainActivity home,Runnable dismissed) {
        AppIconMenu dialog=new AppIconMenu(home);
        dialog.setOnDismissListener(d->dismissed.run());
        dialog.show();
        dialog.getWindow().setLayout(-1,-1);
        if (EdgeMotion.allowed(dialog.board)) {
            dialog.board.setAlpha(0f);
            dialog.board.animate().alpha(1f).setDuration(158).start();
        }
        return dialog;
    }

    @Override protected void onStart() {
        super.onStart();
        CloudIconSubscription.prefs(home).registerOnSharedPreferenceChangeListener(listener);
    }

    @Override protected void onStop() {
        CloudIconSubscription.prefs(home).unregisterOnSharedPreferenceChangeListener(listener);
        if (panel!=null) panel.dismiss();
        board.dispose();
        super.onStop();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return board.key(event) || super.dispatchKeyEvent(event);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) board.cancel();
    }

    private void iconsChanged(SharedPreferences prefs,String key) {
        if (CloudIconSubscription.CHANGE.equals(key) && isShowing()) board.refresh();
    }

    private void select(int index) {
        if (panel!=null || !isShowing()) return;
        WallpaperSheet sheet=new WallpaperSheet(home,new PosterStyle(null,1),this);
        panel=sheet;
        sheet.setOnDismissListener(d->{ if (panel==sheet) panel=null; });
        if (index==AppIconBoard.PACK) whole(sheet);
        else if (index==AppIconBoard.RESOURCES) new IconResources(home,sheet).open();
        else {
            AllAppsActivity.AppEntry app=board.apps().get(index);
            choose(home,sheet,app.pkg,app.label,sheet::leave,true);
        }
        sheet.show();
    }

    private void whole(WallpaperSheet sheet) {
        CloudIconSubscription.Snapshot snapshot=CloudIconSubscription.ready(home);
        List<String> sources=new ArrayList<>();
        if (!snapshot.plan.picks.isEmpty()) sources.add(IconPlan.MIX);
        sources.add(IconPlan.ORIGINAL);
        sources.add(IconPlan.BUILTIN);
        if (!snapshot.localPack().isEmpty()) sources.add(IconPlan.LOCAL);
        if (!snapshot.cloudPack().isEmpty()) sources.add(IconPlan.OSS);
        sources.add(IconPlan.AUTO);
        List<Row> rows=new ArrayList<>();
        for (String name:sources) rows.add(choice("",IconPlan.label(name),name.equals(snapshot.plan.mode)));
        WallpaperMenu modes=new WallpaperMenu("整套使用",Math.max(0,sources.indexOf(snapshot.plan.mode)),-1,rows);
        sheet.highlight(menu->sheet.preview(AppIconPreview.scheme(home,snapshot,sources.get(menu.focus),board.apps())));
        sheet.page(modes,null,index->{
            if (save(home,null,sources.get(index))) sheet.leave();
        });
    }

    static void pick(Activity home, WallpaperSheet panel, String pkg, String label, Runnable done) {
        choose(home,panel,pkg,label,done,false);
    }

    private static void choose(Activity home,WallpaperSheet panel,String pkg,String label,Runnable done,boolean large) {
        CloudIconSubscription.Snapshot state=CloudIconSubscription.ready(home);
        CloudIconArtwork builtin=BuiltinAppIcons.find(home,pkg,label);
        List<String> values=new ArrayList<>();
        values.add(IconPlan.FOLLOW);
        values.add(IconPlan.ORIGINAL);
        if (builtin!=null) values.add(IconPlan.BUILTIN);
        if (state.localPack().containsKey(pkg)) values.add(IconPlan.LOCAL);
        if (state.cloudPack().containsKey(pkg)) values.add(IconPlan.OSS);
        String selected=state.plan.chosen(pkg);
        List<Row> rows=new ArrayList<>();
        List<PosterIcon> art=new ArrayList<>();
        String base=state.plan.select(state.plan.foundation()).resolve(pkg,state.localPack().containsKey(pkg),
                state.cloudPack().containsKey(pkg),builtin!=null);
        for (String source:values) {
            boolean follow=IconPlan.FOLLOW.equals(source);
            Row row=choice(follow?"stack":"apps",IconPlan.label(source),source.equals(selected));
            rows.add(row);
            PosterIcon image=PosterIcon.candidate(home,state,pkg,builtin,follow?base:source,()->null);
            art.add(image);
            if (!follow) panel.artwork(row,image);
        }
        String title=BuiltinAppIcons.friendlyName(pkg,label);
        WallpaperMenu page=new WallpaperMenu(title,Math.max(0,values.indexOf(selected)),1,rows);
        IntConsumer action=i->{ if (save(home,pkg,values.get(i))) done.run(); };
        if (large) {
            panel.highlight(menu->panel.preview(AppIconPreview.compare(title,art,values,menu.focus,base)));
            panel.page(page,null,action);
        } else panel.push(page,action);
    }

    private static boolean save(Activity activity,String pkg,String source) {
        try { CloudIconSubscription.choose(activity,pkg,source); return true; }
        catch (IllegalArgumentException unavailable) {
            Toast.makeText(activity,"图标来源已变化，请重新选择",Toast.LENGTH_SHORT).show();
            return false;
        }
    }
}
