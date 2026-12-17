package com.gathin.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.widget.Toast;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import static com.gathin.tvhome.WallpaperMenu.*;

/** Global app artwork. The layout preview stays independent of icon changes. */
final class AppIconMenu {
    static final int PICK=914;
    private final MainActivity home;
    private final WallpaperSheet panel;
    private AppIconPreview preview;
    private Pending pending;
    private boolean saving, reading;
    private int source;
    private static final String[] SOURCES={"当前组合","内置","云端","本地"};
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=this::iconsChanged;

    private AppIconMenu(MainActivity home,Pending pending) {
        this.home=home;
        this.pending=pending;
        panel=new WallpaperSheet(home,new PosterStyle(null,1));
    }

    static WallpaperSheet open(MainActivity home,Pending pending,Runnable dismissed) {
        AppIconMenu menu=new AppIconMenu(home,pending);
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

    private void iconsChanged(SharedPreferences p,String key) {
        if (CloudIconSubscription.CHANGE.equals(key) && panel.isShowing() && pending==null && !saving && !panel.nested()) refresh();
    }

    private void refresh() {
        if (pending==null) {
            CloudIconSubscription.localCount(home);
            Map<String,CloudIconArtwork> pack=pack(source);
            if (pack==null || pack.isEmpty()) source=0;
            preview=source==0 ? AppIconPreview.current(home)
                    : new AppIconPreview(pack,SOURCES[source]+"图标包",pack.size()+" 枚");
        } else preview=pending.preview;
        panel.preview(preview);
        draw();
    }

    private Map<String,CloudIconArtwork> pack(int index) {
        CloudIconSubscription.Snapshot cache=CloudIconSubscription.snapshot(home);
        if (index==1) return BuiltinAppIcons.refined(home);
        if (index==2 && WallpaperPairReceiver.paired(home)) return cache.cachedCloud();
        if (index==3) return cache.localPack();
        return null;
    }

    private void sources() {
        List<Row> options=new ArrayList<>();
        List<Integer> ids=new ArrayList<>();
        for (int i=0;i<SOURCES.length;i++) {
            Map<String,CloudIconArtwork> pack=pack(i);
            if (i!=0 && (pack==null || pack.isEmpty())) continue;
            ids.add(i);
            options.add(choice("",i==0 ? SOURCES[i] : SOURCES[i]+"    "+pack.size()+" 枚",i==source));
        }
        panel.push(new WallpaperMenu("预览范围",Math.max(0,ids.indexOf(source)),1,options),which->{
            source=ids.get(which);
            panel.onBackPressed();
            refresh();
        });
    }

    private void draw() {
        boolean paired=WallpaperPairReceiver.paired(home);
        boolean use=CloudIconSubscription.useOss(home);
        int local=CloudIconSubscription.snapshot(home).localPack().size();
        List<Row> rows=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        if (preview.pages()>1) {
            rows.add(new Row("cycle","下一页",preview.counter()));
            actions.add(()->{ preview.next(); draw(); });
        }
        int separator=-1;
        if (pending!=null) {
            rows.add(new Row("tick",local>0 ? "替换本地包" : "应用图标包"));
            actions.add(()->save(pending.bytes));
            rows.add(new Row("back","取消"));
            actions.add(this::cancelImport);
        } else {
            rows.add(link("stack","预览范围",SOURCES[source]));
            actions.add(this::sources);
            File received=inbox();
            if (received!=null) {
                rows.add(link("folder","收到的图标包"));
                actions.add(()->readInbox(received));
            }
            Intent picker=picker();
            if (picker!=null) {
                rows.add(link("folder","导入图标包"));
                actions.add(()->choose(picker));
            }
            if (paired) {
                rows.add(toggle("cloud","云端图标",use));
                actions.add(()->{
                    source=0;
                    CloudIconSubscription.useOss(home,!use);
                    if (!use) WallpaperSubscription.refreshIcons(home);
                });
            }
            if (local>0) {
                separator=rows.size();
                rows.add(link("remove","移除本地包",local+" 枚"));
                actions.add(()->panel.push(new WallpaperMenu("移除本地包？",0,-1,Arrays.asList(
                        new Row("back","取消"),new Row("remove","移除"))),i->{
                    panel.onBackPressed();
                    if (i==1) save(null);
                }));
            }
        }
        WallpaperMenu page=new WallpaperMenu(pending==null ? "应用图标" : "导入图标包",0,separator,rows);
        IntConsumer action=which->{ if (!saving) actions.get(which).run(); };
        if (!panel.isShowing() || pending!=null && !panel.nested()) panel.page(page,pending==null ? null : this::cancelImport,action);
        else if (pending==null && panel.nested()) panel.page(page,null,action);
        else panel.replacePage(page,action);
    }

    private void cancelImport() {
        if (saving) return;
        pending=null;
        refresh();
    }

    private void save(byte[] data) {
        if (saving) return;
        saving=true;
        Context app=home.getApplicationContext();
        WallpaperSubscription.runOnWorker(()->{
            try {
                if (data==null) CloudIconSubscription.clearLocal(app);
                else CloudIconSubscription.installLocal(app,data);
                home.runOnUiThread(()->{
                    if (!panel.isShowing()) return;
                    saving=false;
                    pending=null;
                    source=0;
                    refresh();
                    toast(home,data==null ? "已移除本地包" : "图标包已应用");
                });
            } catch (Exception | OutOfMemoryError invalid) {
                home.runOnUiThread(()->{ saving=false; toast(home,"图标未更改"); });
            }
        });
    }

    private Intent picker() {
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        if (WallpaperLibraryActivity.realPicker(home,intent)) return intent;
        // TV photo and video pickers claim */* but cannot open an arbitrary icon file.
        intent.setAction(Intent.ACTION_GET_CONTENT).setType("application/octet-stream");
        return WallpaperLibraryActivity.realPicker(home,intent) ? intent : null;
    }

    private void choose(Intent intent) {
        try {
            home.startActivityForResult(intent,PICK);
            panel.dismiss();
        } catch (RuntimeException unavailable) { toast(home,"无法选择文件"); }
    }

    private File inbox() {
        File base=home.getExternalFilesDir(null);
        if (base==null) return null;
        File folder=new File(base,"inbox");
        File file=new File(folder,"icons.coolicons");
        return Files.isDirectory(folder.toPath(),LinkOption.NOFOLLOW_LINKS)
                && Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS) ? file : null;
    }

    private void readInbox(File file) {
        if (reading) return;
        reading=true;
        Context app=home.getApplicationContext();
        WallpaperSubscription.runOnWorker(()->{
            try (LocalImport batch=LocalImport.icons(new ImportNodes.Disk(file,true))) {
                Pending next=new Pending(app,batch.iconBytes());
                home.runOnUiThread(()->{
                    reading=false;
                    if (!panel.isShowing() || saving || pending!=null || panel.nested()) return;
                    pending=next;
                    preview=next.preview;
                    panel.preview(preview);
                    draw();
                });
            } catch (Exception | OutOfMemoryError invalid) {
                home.runOnUiThread(()->{ reading=false; if (panel.isShowing()) toast(home,"没有可用的图标，原图标已保留"); });
            }
        });
    }

    static final class Pending {
        final byte[] bytes;
        final AppIconPreview preview;
        Pending(Context app,byte[] data) {
            bytes=data;
            Map<String,CloudIconArtwork> icons=CloudIconArtwork.compile(CloudIconCatalog.parse(data));
            if (icons.isEmpty()) throw new IllegalArgumentException("Empty icon pack");
            Set<String> installed=new HashSet<>();
            for (String category:new String[]{Intent.CATEGORY_LAUNCHER,Intent.CATEGORY_LEANBACK_LAUNCHER}) {
                Intent query=new Intent(Intent.ACTION_MAIN).addCategory(category);
                for (android.content.pm.ResolveInfo info:app.getPackageManager().queryIntentActivities(query,0))
                    if (info.activityInfo!=null && info.activityInfo.exported) installed.add(info.activityInfo.packageName);
            }
            installed.retainAll(icons.keySet());
            preview=new AppIconPreview(icons,"图标包预览","本机匹配  "+installed.size()+" / "+icons.size());
        }
    }

    static void returnFromPicker(MainActivity home,int result,Intent data,Consumer<Pending> reopen) {
        if (result!=Activity.RESULT_OK || data==null) { reopen.accept(null); return; }
        Context app=home.getApplicationContext();
        WallpaperSubscription.runOnWorker(()->{
            try {
                List<Uri> files=ImportNodes.selection(data);
                try (LocalImport batch=ImportNodes.selection(app,files,ImportNodes.ICONS)) {
                    Pending next=new Pending(app,batch.iconBytes());
                    home.runOnUiThread(()->reopen.accept(next));
                }
            } catch (Exception | OutOfMemoryError invalid) {
                home.runOnUiThread(()->{
                    toast(home,"没有可用的图标，原图标已保留");
                    reopen.accept(null);
                });
            }
        });
    }

    private static void toast(Activity home,String text) {
        if(!home.isFinishing() && !home.isDestroyed()) Toast.makeText(home,text,Toast.LENGTH_SHORT).show();
    }
}
