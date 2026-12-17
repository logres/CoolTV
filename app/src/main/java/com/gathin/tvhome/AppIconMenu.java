package com.gathin.tvhome;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static com.gathin.tvhome.LibraryBrowser.*;

/** Browse packages, not per-app overrides. Only the explicit primary button changes the desktop. */
final class AppIconMenu {
    private final MainActivity home;
    private final LibraryBrowser ui;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final SharedPreferences.OnSharedPreferenceChangeListener listener=this::changed;
    private final List<IconResources.Glyph> originals=new ArrayList<>();
    private final List<IconResources.Glyph> builtin=new ArrayList<>();
    private String detail;
    private boolean loading=true,working;
    private Dialog zoom;

    private AppIconMenu(MainActivity activity) {
        home=activity;
        ui=new LibraryBrowser(home);
    }

    static Dialog open(MainActivity home,Runnable dismissed) {
        AppIconMenu menu=new AppIconMenu(home);
        menu.ui.setOnDismissListener(d->dismissed.run());
        menu.ui.getWindow().getDecorView().addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(android.view.View view) {}
            @Override public void onViewDetachedFromWindow(android.view.View view) {
                CloudIconSubscription.prefs(home).unregisterOnSharedPreferenceChangeListener(menu.listener);
                menu.io.shutdownNow();
                if (menu.zoom!=null) menu.zoom.dismiss();
            }
        });
        menu.start();
        return menu.ui;
    }

    private void start() {
        CloudIconSubscription.prefs(home).registerOnSharedPreferenceChangeListener(listener);
        builtin.addAll(IconResources.builtin(home));
        index(null,0);
        ui.show();
        io.execute(()->{
            List<IconResources.Glyph> apps=IconResources.originals(home.getApplicationContext());
            home.runOnUiThread(()->{
                if (!ui.isShowing()) return;
                loading=false;
                originals.addAll(apps);
                refresh();
            });
        });
    }

    private void changed(SharedPreferences preferences,String key) {
        if (ui.isShowing() && !working && (CloudIconSubscription.CHANGE.equals(key)
                || CloudIconSubscription.USE_OSS.equals(key))) refresh();
    }

    private void refresh() {
        if (detail==null) index(null,0);
        else show(detail,0);
    }

    private List<IconResources.Glyph> icons(String id,CloudIconSubscription.Snapshot snapshot) {
        if (IconPlan.ORIGINAL.equals(id)) return originals;
        if (IconPlan.BUILTIN.equals(id)) return builtin;
        return IconResources.vector(snapshot.pack(id));
    }

    private String source(String id) {
        if (IconPlan.ORIGINAL.equals(id)) return "本机应用";
        if (IconPlan.BUILTIN.equals(id)) return "内置";
        if (IconLibrary.local(id)) return "本地导入";
        OssRepositories.Repo repo=OssRepositories.owner(home,id);
        return repo==null?"OSS":"OSS    "+repo.label();
    }

    private void index(String preferred,int direction) {
        detail=null;
        CloudIconSubscription.Snapshot state=CloudIconSubscription.snapshot(home);
        Page list=new Page("图标库","一次只用一套，缺少的图标显示应用原图","",null);
        if (WallpaperPairReceiver.paired(home)) {
            boolean auto=CloudIconSubscription.useOss(home);
            list.tools.add(new Action(working?"更新中":"全部更新","refresh",()->update(null)));
            list.tools.add(new Action("自动更新",auto,()->{
                if (working) return;
                CloudIconSubscription.useOss(home,!auto);
                if (!auto) update(null);
            }));
        }
        List<String> ids=new ArrayList<>();
        ids.add(IconPlan.ORIGINAL);
        ids.add(IconPlan.BUILTIN);
        ids.addAll(state.packs.keySet());
        for (String id:ids) {
            List<IconResources.Glyph> art=icons(id,state);
            boolean active=id.equals(state.plan.mode);
            String count=loading && id.equals(IconPlan.ORIGINAL)?"读取中":art.size()+" 枚";
            String meta=(active?"使用中    ":"")+source(id)+"    "+count;
            list.rows.add(new Item(id,IconLibrary.title(id),meta,active,IconResources.strip(art),()->show(id,1)));
        }
        ui.display(list,preferred,direction);
    }

    private void show(String id,int direction) {
        CloudIconSubscription.Snapshot state=CloudIconSubscription.snapshot(home);
        List<IconResources.Glyph> art=icons(id,state);
        if (art.isEmpty() && !IconPlan.ORIGINAL.equals(id) && !IconPlan.BUILTIN.equals(id)) {
            index(null,-1);
            return;
        }
        detail=id;
        String title=IconLibrary.title(id);
        Page page=new Page(title,source(id)+"    "+art.size()+" 枚",loading?"正在读取应用":"暂无图标",()->index(id,-1),6);
        boolean active=id.equals(state.plan.mode);
        page.tools.add(new Action(active?"使用中":"设为主用",active?"tick":"artwork",()->{
            if (working) return;
            try {
                if (!active) CloudIconSubscription.choose(home,id);
                index(id,-1);
            } catch (IllegalArgumentException unavailable) { toast("图标库已变化"); index(null,-1); }
        }));
        if (IconLibrary.remote(id)) {
            page.tools.add(new Action(working?"更新中":"更新","refresh",()->update(id)));
            page.tools.add(new Action("存到本地","folder",()->copy(id)));
        } else if (IconLibrary.local(id)) {
            page.tools.add(new Action("移除","remove",()->{
                if (!working) confirm(active?"移除后将使用应用原图":"移除这个本地图标库？","移除",()->write(id,false,false));
            }));
        }
        for (int i=0;i<art.size();i++) {
            int n=i;
            IconResources.Glyph glyph=art.get(i);
            page.rows.add(new Item(glyph.pkg,glyph.label,glyph.pkg,false,
                    (c,pen,l,y,w,ink)->glyph.icon.draw(c,l+w/2,y,132,ink),()->{
                if (zoom!=null && zoom.isShowing()) return;
                zoom=new AppIconPreview(home,art,n);
                zoom.show();
            }));
        }
        ui.display(page,null,direction);
    }

    private void update(String only) {
        if (working) return;
        working=true;
        refresh();
        WallpaperSubscription.refreshIcons(home,true,only,ok->{
            working=false;
            if (!ui.isShowing()) return;
            refresh();
            toast(!ok?"更新未完成，已保留可用缓存":only==null?"图标库已更新":
                    CloudIconSubscription.ready(home).pack(only).isEmpty()?"来源已移除这套图标":"这套图标已更新");
        });
    }

    private void copy(String id) {
        if (working) return;
        boolean exists=!CloudIconSubscription.ready(home).pack(IconLibrary.offline(id)).isEmpty();
        if (exists) confirm("替换同名本地库？","替换",()->write(id,true,true));
        else write(id,true,false);
    }

    private void confirm(String title,String label,Runnable action) {
        TvStyle.dialog(home).setTitle(title).setNegativeButton("取消",null)
                .setPositiveButton(label,(dialog,which)->action.run()).show();
    }

    private void write(String id,boolean copy,boolean replace) {
        working=true;
        WallpaperSubscription.runOnWorker(()->{
            String result;
            try {
                if (copy) result="已保存 "+CloudIconSubscription.importOnce(home,id,replace)+" 枚图标";
                else { CloudIconSubscription.clearLocal(home,id); result="本地库已移除"; }
            } catch (WallpaperFeed.Failure issue) { result=issue.getMessage(); }
            catch (Exception | OutOfMemoryError failure) { result="操作未完成"; }
            String text=result;
            home.runOnUiThread(()->{
                working=false;
                if (!ui.isShowing()) return;
                index(copy?IconLibrary.offline(id):null,-1);
                toast(text);
            });
        });
    }

    private void toast(String text) { Toast.makeText(home,text,Toast.LENGTH_SHORT).show(); }
}
