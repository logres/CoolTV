package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

import static com.gathin.tvhome.WallpaperMenu.*;

/** Global app artwork. No pointer to the wallpaper or its layout draft. */
final class AppIconMenu {
    static final int PICK=914;
    private final MainActivity home;
    private final WallpaperSheet panel;

    private AppIconMenu(MainActivity home) {
        this.home=home;
        panel=new WallpaperSheet(home,new PosterStyle(null,1));
    }

    static WallpaperSheet open(MainActivity home,Runnable dismissed) {
        AppIconMenu menu=new AppIconMenu(home);
        menu.panel.setOnDismissListener(d->dismissed.run());
        menu.draw();
        menu.panel.show();
        return menu.panel;
    }

    private void draw() {
        int count=CloudIconSubscription.localCount(home);
        boolean paired=WallpaperPairReceiver.paired(home);
        boolean use=CloudIconSubscription.useOss(home);
        List<Row> rows=new ArrayList<>();
        rows.add(link("folder","导入图标包",count>0?count+" 枚":""));
        if (paired) rows.add(toggle("cloud","OSS 图标",use));
        if (count>0) rows.add(new Row("back","恢复默认图标"));
        WallpaperMenu page=new WallpaperMenu("应用图标",0,count>0 ? rows.size()-1 : -1,rows);
        IntConsumer action=which->{
            if (which==0) choose();
            else if (paired && which==1) {
                CloudIconSubscription.useOss(home,!use);
                if (!use) WallpaperSubscription.refreshIcons(home);
                draw();
            } else {
                TvStyle.dialog(home).setTitle("移除本地图标包？")
                        .setNegativeButton("取消",null).setPositiveButton("移除",(d,i)->clear()).show();
            }
        };
        if (panel.isShowing()) panel.replacePage(page,action);
        else panel.page(page,null,action);
    }

    private void clear() {
        WallpaperSubscription.runOnWorker(()->{
            try {
                CloudIconSubscription.clearLocal(home.getApplicationContext());
                home.runOnUiThread(()->{ if(panel.isShowing()) draw(); });
            } catch(Exception invalid) {
                home.runOnUiThread(()->toast(home,"无法恢复图标"));
            }
        });
    }

    private void choose() {
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        if (!WallpaperLibraryActivity.realPicker(home,intent)) intent.setAction(Intent.ACTION_GET_CONTENT);
        try {
            if (WallpaperLibraryActivity.realPicker(home,intent)) {
                home.startActivityForResult(intent,PICK);
                panel.dismiss();
                return;
            }
        } catch (ActivityNotFoundException | SecurityException unavailable) { /* Show the alternative below. */ }
        TvStyle.dialog(home).setTitle("没有可用的文件选择器")
                .setMessage("可用电脑发送 .coolicons 图标包。").setPositiveButton(android.R.string.ok,null).show();
    }

    static void returnFromPicker(MainActivity home,int result,Intent data,Runnable reopen) {
        if (result!=Activity.RESULT_OK || data==null) { home.getWindow().getDecorView().post(reopen); return; }
        try {
            List<Uri> files=ImportNodes.selection(data);
            LibraryImport.submit(home.getApplicationContext(),app -> ImportNodes.selection(app,files,ImportNodes.ICONS),message->{
                if (home.isDestroyed() || home.isFinishing()) return;
                toast(home,message);
                reopen.run();
            });
        } catch (RuntimeException invalid) { toast(home,"无法读取图标包"); }
    }

    private static void toast(Activity home,String text) {
        if(!home.isFinishing() && !home.isDestroyed()) Toast.makeText(home,text,Toast.LENGTH_SHORT).show();
    }
}
