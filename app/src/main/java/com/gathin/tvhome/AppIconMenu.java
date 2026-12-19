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
    private static final int LIBRARIES=-2, SOURCES=-1, OSS=0, WEB=1, LOCAL=2;
    private static final String[] GROUPS={"OSS","HTTPS 订阅","本地导入"};
    private int group=LIBRARIES;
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
                || CloudIconSubscription.AUTOMATIC.equals(key))) refresh();
    }

    private void refresh() {
        if (detail!=null) show(detail,0);
        else if (group!=LIBRARIES) sources(group,null,0);
        else index(null,0);
    }

    private List<IconResources.Glyph> icons(String id,CloudIconSubscription.Snapshot snapshot) {
        if (IconPlan.ORIGINAL.equals(id)) return originals;
        if (IconPlan.BUILTIN.equals(id)) return builtin;
        return IconResources.vector(snapshot.pack(id));
    }

    private int type(String id) {
        if (IconLibrary.local(id)) return LOCAL;
        if (IconLibrary.web(id)) {
            HttpsIconFeeds.Feed feed=HttpsIconFeeds.find(home,id);
            return feed!=null && feed.oss?OSS:WEB;
        }
        return OSS;
    }

    private String source(String id) {
        if (IconPlan.ORIGINAL.equals(id)) return "随应用";
        if (IconPlan.BUILTIN.equals(id)) return "实心图标";
        int tag=type(id);
        return tag==OSS?"OSS 订阅":GROUPS[tag];
    }

    private void index(String preferred,int direction) {
        group=LIBRARIES;
        detail=null;
        CloudIconSubscription.Snapshot state=CloudIconSubscription.snapshot(home);
        Page list=new Page("图标库","一次只用一套，缺少的图标显示应用原图","",null);
        list.tools.add(new Action("管理来源","folder",()->sources(SOURCES,null,1)));
        if (CloudIconSubscription.connected(home)) {
            boolean auto=CloudIconSubscription.automatic(home);
            list.tools.add(new Action(working?"更新中":"全部更新","refresh",()->update(null)));
            list.tools.add(new Action("全部在线库自动更新",auto,()->{
                if (working) return;
                CloudIconSubscription.automatic(home,!auto);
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
            list.rows.add(new Item(id,SourceNames.icon(home,id),meta,active,IconResources.strip(art),()->show(id,1)));
        }
        ui.display(list,preferred,direction);
    }

    private void previous(String preferred) {
        if (group==LIBRARIES) index(preferred,-1);
        else sources(group,preferred,-1);
    }

    private void sources(int next,String preferred,int direction) {
        group=next; detail=null;
        CloudIconSubscription.Snapshot state=CloudIconSubscription.ready(home);
        if (next==SOURCES) {
            Page menu=new Page("图标来源","","",()->index(null,-1));
            for (int i=0;i<GROUPS.length;i++) {
                final int kind=i;
                List<IconResources.Glyph> preview=new ArrayList<>();
                int libraries=0,count=0;
                for (String id:state.packs.keySet()) if (type(id)==kind) {
                    libraries++; count+=state.pack(id).size();
                    if (preview.size()<7) preview.addAll(icons(id,state));
                }
                String label=libraries+" 套    "+count+" 枚";
                menu.rows.add(new Item(GROUPS[i],GROUPS[i],label,false,IconResources.strip(preview),
                        ()->sources(kind,null,1)));
            }
            ui.display(menu,preferred,direction);
            return;
        }
        Page page=new Page(GROUPS[next],"图标库",next==LOCAL?"用电脑通过 ADB 导入 .coolicons":"尚未添加图标库",
                ()->sources(SOURCES,GROUPS[next],-1));
        if (next==LOCAL) page.tools.add(new Action("电脑导入方法","input",()->SourceForm.computer(home,true)));
        else page.tools.add(new Action(next==OSS?"添加 OSS":"添加链接","plus",()->{
            if (!working) SourceForm.add(home,next==OSS,true,()->{ if (ui.isShowing()) refresh(); });
        }));
        for (String id:state.packs.keySet()) {
            if (type(id)!=next) continue;
            String name=SourceNames.icon(home,id);
            List<IconResources.Glyph> art=icons(id,state);
            boolean active=state.plan.mode.equals(id);
            String meta=(active?"使用中    ":"")+art.size()+" 枚";
            if (next==LOCAL) {
                page.rows.add(new Item(id,name,meta,active,IconResources.strip(art),()->show(id,1)));
            } else {
                boolean publicLink=IconLibrary.web(id);
                if (next==OSS) meta+=(publicLink?"    公开":"    已授权");
                page.rows.add(new Item(id,name,meta,active,IconResources.strip(art),()->show(id,1),
                        new Action("更新","refresh",()->update(id)),
                        new Action("管理","gear",()->manage(id))));
            }
        }
        // A valid connection with an empty or damaged cache must remain manageable.
        for (HttpsIconFeeds.Feed feed:HttpsIconFeeds.all(home)) {
            if ((feed.oss?OSS:WEB)!=next || state.packs.containsKey(feed.id)) continue;
            page.rows.add(new Item(feed.id,SourceNames.icon(home,feed.id),"等待更新",false,null,()->manage(feed.id),
                    new Action("更新","refresh",()->update(feed.id))));
        }
        if (next==OSS) for (OssRepositories.Repo r:OssRepositories.all(home)) {
            boolean visible=false;
            for (String id:state.packs.keySet()) if (r.owns(id)) visible=true;
            if (!visible) page.rows.add(new Item(r.iconId,SourceNames.icon(home,r.iconId),"已连接    暂无图标",false,null,
                    ()->manage(r.iconId),new Action("更新","refresh",()->refreshBucket(r))));
        }
        ui.display(page,preferred,direction);
    }

    private void refreshBucket(OssRepositories.Repo r) {
        if (working) return;
        working=true;
        WallpaperSubscription.initialRepository(home,r.id,true,ok->{
            working=false;
            if (ui.isShowing()) { refresh(); toast(ok?"已检查图标库":"更新未完成"); }
        });
    }

    private void manage(String id) {
        if (working) return;
        HttpsIconFeeds.Feed feed=HttpsIconFeeds.find(home,id);
        OssRepositories.Repo repo=OssRepositories.owner(home,id);
        if (feed==null && repo==null) { refresh(); return; }
        String name=SourceNames.icon(home,id);
        String address=feed!=null?feed.url:repo.host+"/tv/live/"+(IconLibrary.name(id).isEmpty()?
                "_icons.v1.json":"icons/"+IconLibrary.name(id)+".coolicons");
        String key=repo==null?id:repo.id+":"+IconLibrary.name(id);
        TvStyle.dialog(home).setTitle(name).setMessage(address)
                .setNegativeButton("返回",null)
                .setNeutralButton("改名",(d,i)->SourceNames.rename(home,"icon",key,name,this::refresh))
                .setPositiveButton(feed!=null?"停止订阅":"断开共享连接",(d,i)->{
                    if (feed!=null) {
                        confirm("停止订阅并保留本地图标？","停止订阅",()->{
                            working=true;
                            HttpsIconFeeds.stop(home,id,error->{
                                working=false;
                                if (ui.isShowing()) { refresh(); toast(error==null?"已停止订阅":error); }
                            });
                        });
                    } else SourceForm.disconnect(home,repo,this::refresh);
                }).show();
    }

    private String localCopy(String id) {
        HttpsIconFeeds.Feed feed=HttpsIconFeeds.find(home,id);
        return feed==null?IconLibrary.offline(id):HttpsIconFeeds.offline(home,feed);
    }

    private void show(String id,int direction) {
        CloudIconSubscription.Snapshot state=CloudIconSubscription.snapshot(home);
        List<IconResources.Glyph> art=icons(id,state);
        if (art.isEmpty() && !IconPlan.ORIGINAL.equals(id) && !IconPlan.BUILTIN.equals(id)) {
            previous(null);
            return;
        }
        detail=id;
        String title=SourceNames.icon(home,id);
        Page page=new Page(title,source(id)+"    "+art.size()+" 枚",loading?"正在读取应用":"暂无图标",()->previous(id),6);
        boolean active=id.equals(state.plan.mode);
        page.tools.add(new Action(active?"使用中":"设为主用",active?"tick":"artwork",()->{
            if (working) return;
            try {
                if (!active) CloudIconSubscription.choose(home,id);
                index(id,-1);
            } catch (IllegalArgumentException unavailable) { toast("图标库已变化"); index(null,-1); }
        }));
        if (IconLibrary.online(id)) {
            page.tools.add(new Action(working?"更新中":"更新","refresh",()->update(id)));
            page.tools.add(new Action("另存为本地库","folder",()->copy(id)));
        } else if (IconLibrary.local(id)) {
            page.tools.add(new Action("移除本地库","remove",()->{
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
        boolean exists=!CloudIconSubscription.ready(home).pack(localCopy(id)).isEmpty();
        if (exists) confirm("替换同名本地库？","替换",()->write(id,true,true));
        else write(id,true,false);
    }

    private void confirm(String title,String label,Runnable action) {
        TvStyle.dialog(home).setTitle(title).setNegativeButton("取消",null)
                .setPositiveButton(label,(dialog,which)->action.run()).show();
    }

    private void write(String id,boolean copy,boolean replace) {
        String target=copy?localCopy(id):null;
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
                if (copy) index(target,-1); else previous(null);
                toast(text);
            });
        });
    }

    private void toast(String text) { Toast.makeText(home,text,Toast.LENGTH_SHORT).show(); }
}
