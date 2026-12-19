package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import static com.gathin.tvhome.WallpaperMenu.*;

/** Shared remote actions. The originating card stays on the unobstructed side. */
final class AppActionMenu {
    private final Activity host;
    private final String pkg, label;
    private final WallpaperSheet sheet;
    private final List<String> pins = new ArrayList<>();
    private final List<String> names = new ArrayList<>();
    private boolean changed;

    static WallpaperSheet open(Activity host, View card, String pkg, String label, int accent,
                               Runnable update, Runnable closed) {
        AppActionMenu menu = new AppActionMenu(host,card,pkg,label,accent);
        menu.sheet.setOnDismissListener(dialog -> {
            if (host.isDestroyed() || host.isFinishing()) return;
            if (menu.changed) update.run();
            closed.run();
        });
        menu.actions();
        menu.sheet.show();
        return menu.sheet;
    }

    private AppActionMenu(Activity host, View card, String pkg, String label, int accent) {
        this.host=host;
        this.pkg=pkg;
        this.label=label;
        int[] xy=new int[2];
        card.getLocationOnScreen(xy);
        boolean right=2*xy[0]+card.getWidth()<host.getResources().getDisplayMetrics().widthPixels;
        sheet=new WallpaperSheet(host,right,accent);
        PackageManager pm=host.getPackageManager();
        for (String id:DockHistory.pins(host)) {
            try {
                ApplicationInfo info=pm.getApplicationInfo(id,0);
                if (!info.enabled) continue;
                pins.add(id);
                names.add(BuiltinAppIcons.friendlyName(id,pm.getApplicationLabel(info).toString()));
            } catch (PackageManager.NameNotFoundException ignored) { /* No unavailable slot in the picker. */ }
        }
    }

    private void actions() {
        int from=pins.indexOf(pkg);
        boolean full=pins.size()>=DockHistory.SLOTS;
        List<Row> rows=new ArrayList<>();
        rows.add(from>=0 ? new Row("unpin","取消固定") :
                full ? link("pin","替换桌面应用") : new Row("pin","固定到桌面"));
        if (from>=0 && pins.size()>1) rows.add(link("order","调整位置"));
        int category=rows.size();
        rows.add(link("folder","分类",AppCategory.current(host,pkg,label)));
        rows.add(new Row("info","系统应用详情"));
        WallpaperMenu page=new WallpaperMenu(label,0,category,rows);
        java.util.function.IntConsumer action=which -> {
            if (which==category) { categories(); return; }
            if (which==category+1) { details(); return; }
            if (which==1 || from<0 && full) { positions(from); return; }
            if (from>=0) pins.remove(from);
            else pins.add(pkg);
            save();
        };
        if (sheet.isShowing()) sheet.replacePage(page,action);
        else sheet.page(page,null,action);
    }

    private void positions(int from) {
        List<Row> rows=new ArrayList<>();
        for (int i=0;i<pins.size();i++)
            rows.add(choice("","0"+(i+1)+"    "+names.get(i),i==from));
        String title=from<0 ? "替换哪个应用" : "调整位置";
        sheet.push(new WallpaperMenu(title, from<0 ? rows.size()-1 : from,-1,rows), to -> {
            if (to==from) { sheet.onBackPressed(); return; }
            if (from<0) pins.set(to,pkg);
            else pins.add(to,pins.remove(from));
            save();
        });
    }

    private void save() {
        DockHistory.savePins(host,pins);
        changed=true;
        sheet.leave();
    }

    private void categories() {
        SharedPreferences p=host.getSharedPreferences(DockHistory.PREFS,Activity.MODE_PRIVATE);
        String key=AppCategory.key(pkg);
        String current=AppCategory.manual(p.getString(key,null));
        List<Row> rows=new ArrayList<>();
        rows.add(choice("","自动分类",current==null));
        int selected=0;
        for (String category:AppCategory.GROUPS) {
            if (category.equals(current)) selected=rows.size();
            rows.add(choice("",category,category.equals(current)));
        }
        sheet.push(new WallpaperMenu("分类",selected,1,rows),index -> {
            if (index==0) p.edit().remove(key).apply();
            else p.edit().putString(key,AppCategory.GROUPS[index-1]).apply();
            changed=true;
            sheet.onBackPressed();
            actions();
        });
    }

    private void details() {
        try {
            host.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",pkg,null)));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(host,R.string.not_available,Toast.LENGTH_SHORT).show();
        }
    }
}
