package com.gathin.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.widget.Toast;

/** One sheet over Home. External activities never own or rewrite launcher preferences. */
final class DesktopSettings {
    private final MainActivity home;
    private final WallpaperSheet sheet;
    private final SharedPreferences choices;
    private final SystemSettings system, homePicker, accessibility;
    private final boolean inputs;
    private WallpaperMenus.Gear desktopPage;
    private boolean motion;
    private boolean changed;

    DesktopSettings(MainActivity home, WallpaperSheet sheet) {
        this.home=home;
        this.sheet=sheet;
        choices=home.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        system=SystemSettings.main(home);
        homePicker=SystemSettings.standard(home,Settings.ACTION_HOME_SETTINGS,0);
        accessibility=SystemSettings.standard(home,Settings.ACTION_ACCESSIBILITY_SETTINGS,0);
        inputs=SidebarDestinations.hasSystemInputs(home) || MainActivity.hasQuickPanelInputs(home);
        motion=Config.inspect(home).animations;
    }

    boolean changed() { return changed; }

    void show(boolean desktop) {
        WallpaperMenus.Gear panel=desktop ? desktopPanel() :
                new WallpaperMenus.Gear(inputs,system==null ? null : home.getString(system.title));
        sheet.page(panel.page,null,i -> activate(panel.action(i)));
    }

    private WallpaperMenus.Gear desktopPanel() {
        desktopPage=new WallpaperMenus.Gear(motion,homePicker==null ? null : defaultHome(),resetScope(),extensionStatus());
        return desktopPage;
    }

    void refresh() {
        if(desktopPage!=null && sheet.displays(desktopPage.page)) {
            WallpaperMenus.Gear panel=desktopPanel();
            sheet.replacePage(panel.page,i -> activate(panel.action(i)));
        }
    }

    private String defaultHome() {
        PackageManager pm=home.getPackageManager();
        ResolveInfo match=pm.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY);
        if(match==null || match.activityInfo==null || "android".equals(match.activityInfo.packageName))
            return "未指定";
        if(home.getPackageName().equals(match.activityInfo.packageName)) return "CoolTV";
        return match.activityInfo.applicationInfo.loadLabel(pm).toString();
    }

    private void activate(WallpaperMenus.Setting action) {
        switch(action) {
            case INPUTS: home.showInputs(); break;
            case SYSTEM: open(system); break;
            case DESKTOP:
                WallpaperMenus.Gear panel=desktopPanel();
                sheet.push(panel.page,i -> activate(panel.action(i)));
                break;
            case SIDEBAR: showExtension(); break;
            case MOTION:
                motion=!motion;
                choices.edit().putBoolean("animations",motion).remove("advanced_effects").apply();
                EdgeMotion.setEnabled(motion);
                refresh();
                break;
            case STORAGE: storage(); break;
            case HOME: open(homePicker); break;
            case RESET: reset(); break;
        }
    }

    private boolean requested() {
        try {
            String services=Settings.Secure.getString(home.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if(services!=null) {
                ComponentName self=new ComponentName(home,SidebarService.class);
                for(String item:services.split(":"))
                    if(self.equals(ComponentName.unflattenFromString(item))) return true;
            }
        } catch(SecurityException ignored) { }
        return false;
    }

    private String extensionStatus() {
        if(SidebarService.running()) return "已开启";
        if(accessibility==null) return null;
        return requested() ? "待连接" : "未开启";
    }

    private void showExtension() {
        boolean running=SidebarService.running();
        sheet.push(WallpaperMenus.sidebar(running),index -> {
            sheet.onBackPressed();
            // Never apply a different action if the service reconnected while choosing.
            if(index!=1 || running!=SidebarService.running()) return;
            if(running) SidebarService.turnOff();
            else open(accessibility);
        },this::refresh);
    }

    private void storage() {
        WallpaperMenu waiting=new WallpaperMenu("存储空间",0,-1,java.util.Collections.singletonList(
                new WallpaperMenu.Row("clock","正在统计")));
        sheet.push(waiting,i->{});
        inspect(waiting);
    }

    private void inspect(WallpaperMenu previous) {
        WallpaperSubscription.runOnWorker(()->{
            try {
                WallpaperStorage data=WallpaperStorage.inspect(home);
                long bytes=data.plan.bytes;
                String digest=data.plan.fingerprint();
                WallpaperMenu menu=new WallpaperMenu("存储空间",0,-1,java.util.Collections.singletonList(
                        bytes>0 ? new WallpaperMenu.Row("remove","清理退订壁纸") : new WallpaperMenu.Row("back","返回")));
                menu.storage=data;
                if(bytes>0) menu.caption("退订满 7 天自动清理");
                home.runOnUiThread(()->{
                    if(!sheet.displays(previous)) return;
                    sheet.replacePage(menu,i->{
                        if(bytes==0) { sheet.onBackPressed(); return; }
                        confirm("清理 "+WallpaperStorage.format(bytes)+"？","清理",()->clean(menu,digest));
                    });
                });
            } catch(Exception unavailable) {
                home.runOnUiThread(()->{
                    if(sheet.displays(previous)) {
                        sheet.onBackPressed();
                        Toast.makeText(home,"存储暂不可用",Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void clean(WallpaperMenu menu,String digest) {
        WallpaperMenu waiting=new WallpaperMenu("存储空间",0,-1,java.util.Collections.singletonList(
                new WallpaperMenu.Row("clock","正在清理")));
        if(!sheet.displays(menu)) return;
        sheet.replacePage(waiting,i->{});
        WallpaperSubscription.runOnWorker(()->{
            try { WallpaperStorage.clean(home,digest); }
            catch(Exception changed) {
                home.runOnUiThread(()->{ if(sheet.displays(waiting))
                    Toast.makeText(home,"清单已变化，请重新确认",Toast.LENGTH_SHORT).show(); });
            }
            inspect(waiting);
        });
    }

    private String resetScope() {
        return PosterSlots.imageChoice(home)!=null ? "主题壁纸" : null;
    }

    private void reset() {
        if(resetScope()==null) return;
        confirm("恢复主题壁纸？","恢复",() -> {
            PosterSlots.prefs(home).edit().remove(Config.WALLPAPER_CHOICE_KEY).apply();
            choices.edit().remove(Config.WALLPAPER_CHOICE_KEY).apply();
            changed=true;
            refresh();
        });
    }

    private void confirm(String title,String action,Runnable yes) {
        sheet.push(WallpaperMenus.confirm(title,action),index -> {
            sheet.onBackPressed();
            if(index==1) yes.run();
        },this::refresh);
    }

    private void open(SystemSettings target) {
        if(target==null || !SidebarDestinations.openActivity(home,target.intent))
            Toast.makeText(home,R.string.not_available,Toast.LENGTH_SHORT).show();
    }
}
