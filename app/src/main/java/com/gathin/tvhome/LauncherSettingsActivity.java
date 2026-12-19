package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import java.util.function.IntConsumer;
import android.widget.Toast;


/** Remote-friendly settings owned by the launcher; system settings stay one row away. */
public final class LauncherSettingsActivity extends Activity {
    static final String MENU_SHORT_PRESS_KEY = "remote_menu_short_press";
    static final int MENU_DEFAULT = 0;
    static final int MENU_WALLPAPER_ONLY = 2;
    static final int MENU_LAUNCHER_SETTINGS = 3;
    static final int MENU_GEAR = 4;
    // Old preset shortcut (1) falls back to the wallpaper bar. Retain other explicit choices.
    private static final int[] MENU_IDS = {MENU_DEFAULT, MENU_GEAR, MENU_WALLPAPER_ONLY, MENU_LAUNCHER_SETTINGS};
    private static final String[] MENU_ACTIONS = {"壁纸栏", "设置菜单", "全屏观赏", "桌面设置"};
    private static final int REQUEST_WALLPAPER_LIBRARY = 41;
    private SharedPreferences choices;
    private WallpaperSheet sheet;
    private boolean animations, effects;
    private WallpaperMenu rootPage;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        choices=getSharedPreferences(Config.SETTINGS_NAME,MODE_PRIVATE);
        loadValues();
        setContentView(TvStyle.wallpaperStage(this,false));
        if(getIntent().getBooleanExtra("open_wallpaper",false)) {
            if(state==null) showWallpaperPicker();
            return;
        }
        sheet=new WallpaperSheet(this,new PosterStyle(null,-1));
        sheet.setOnDismissListener(d -> finish());
        mainPage();
        sheet.show();
    }

    private void loadValues() {
        Config cfg=Config.load(this);
        animations=cfg.animations;
        effects=animations && cfg.advancedEffects;
    }

    private void mainPage() {
        int remote=menuIndex(choices.getInt(MENU_SHORT_PRESS_KEY,MENU_DEFAULT));
        rootPage=WallpaperMenus.desktop(MENU_ACTIONS[remote],SidebarService.running());
        IntConsumer action=option -> {
            if(option==0) {
                choose("菜单键短按","remote",MENU_ACTIONS,remote,index ->
                        choices.edit().putInt(MENU_SHORT_PRESS_KEY,MENU_IDS[index]).apply(),this::mainPage);
            } else if(option==1) {
                if(!SidebarService.running()) open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                else confirm("仅在桌面使用？","其他应用中将无法双击菜单键打开侧栏。","仅桌面",() -> {
                    SidebarService.turnOff();
                    getWindow().getDecorView().postDelayed(this::refreshHome,650);
                });
            } else advanced(true);
        };
        if(sheet.isShowing()) sheet.replacePage(rootPage,action);
        else sheet.page(rootPage,null,action);
    }

    private void refreshHome() {
        if(!isFinishing() && !isDestroyed() && sheet!=null && sheet.displays(rootPage)) mainPage();
    }
    @Override protected void onResume() {
        super.onResume();
        refreshHome();
    }

    private void choose(String title,String icon,String[] labels,int active,IntConsumer apply,Runnable redraw) {
        sheet.push(WallpaperMenus.choose(title,icon,labels,active),index -> {
            if(active!=index) apply.accept(index);
            sheet.onBackPressed();
            redraw.run();
        });
    }

    private void advanced(boolean enter) {
        WallpaperMenu menu=WallpaperMenus.advanced(animations,effects);
        IntConsumer select=which -> {
            if(which==0) {
                animations=!animations;
                saveEffects(animations && effects);
                return;
            }
            if(animations && which==1) {
                if(effects) saveEffects(false);
                else confirm(getString(R.string.advanced_effects),getString(R.string.advanced_effects_warning),
                        getString(R.string.enable),() -> saveEffects(true));
                return;
            }
            switch(which-menu.separator) {
                case 0:
                    Toast.makeText(this,R.string.home_settings_help,Toast.LENGTH_LONG).show();
                    open(new Intent(Settings.ACTION_HOME_SETTINGS)); break;
                case 1: open(SystemSettings.intent(this,Settings.ACTION_SETTINGS)); break;
                case 2:
                    if(!hasOnTvChoices()) {
                        Toast.makeText(this,"已跟随主题",Toast.LENGTH_SHORT).show();
                        return;
                    }
                    confirm("恢复主题？","恢复默认动画和主题壁纸，保留固定壁纸与预设。","恢复",() -> {
                        PosterSlots.prefs(this).edit().remove(Config.WALLPAPER_CHOICE_KEY).apply();
                        choices.edit().remove("animations").remove("advanced_effects")
                                .remove(Config.WALLPAPER_CHOICE_KEY).apply();
                        loadValues();
                        setResult(RESULT_OK);
                        advanced(false);
                    });
                    break;
            }
        };
        if(enter) sheet.push(menu,select); else sheet.replacePage(menu,select);
    }

    private void saveEffects(boolean value) {
        effects=value;
        choices.edit().putBoolean("animations",animations).putBoolean("advanced_effects",effects).apply();
        setResult(RESULT_OK);
        advanced(false);
    }

    private void confirm(String title,String message,String action,Runnable yes) {
        TvStyle.dialog(this).setTitle(title).setMessage(message).setNegativeButton("取消",null)
                .setPositiveButton(action,(d,i)->yes.run()).show();
    }

    private void showWallpaperPicker() {
        startActivityForResult(new Intent(this,WallpaperLibraryActivity.class),REQUEST_WALLPAPER_LIBRARY);
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request!=REQUEST_WALLPAPER_LIBRARY) return;
        if(result==RESULT_OK) setResult(RESULT_OK);
        if(getIntent().getBooleanExtra("open_wallpaper",false)) finish();
    }
    @Override protected void onDestroy() {
        if(sheet!=null) {
            sheet.setOnDismissListener(null);
            sheet.dismiss();
        }
        super.onDestroy();
    }

    static int menuIndex(int id) {
        for(int i=1;i<MENU_IDS.length;i++) if(MENU_IDS[i]==id) return i;
        return 0;
    }

    static int menuAction(SharedPreferences settings) {
        return MENU_IDS[menuIndex(settings.getInt(MENU_SHORT_PRESS_KEY,MENU_DEFAULT))];
    }

    private boolean hasOnTvChoices() {
        return choices.contains("animations") || choices.contains("advanced_effects")
                || PosterSlots.imageChoice(this)!=null;
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_LONG).show();
        }
    }
}
