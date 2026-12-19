package com.gathin.tvhome;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static com.gathin.tvhome.LibraryBrowser.*;

/** The catalogue is flat by default. These are alternate views of the same local index. */
final class GallerySources {
    private static final int OSS=0, WEB=1, LOCAL=2;
    private static final String[] NAMES={"OSS","HTTPS 订阅","本地图集"};
    private final WallpaperLibraryActivity activity;
    private final UnifiedWallpaperLibrary gallery;
    private final LibraryBrowser ui;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Map<String,Bitmap> covers=new LinkedHashMap<>();
    private int category=-1;
    private boolean updating;

    static String key(WallpaperFeed.Item item) { return item.source()+":"+item.sourceScope; }

    static final class Group {
        final String id;
        String title;
        final java.util.Set<String> topics=new java.util.LinkedHashSet<>();
        final int type;
        final OssRepositories.Repo repo;
        final HttpsSubscription.Feed feed;
        final List<WallpaperFeed.Item> art=new ArrayList<>();
        int count,versions;
        long bytes;
        Group(String id,String title,int type,OssRepositories.Repo repo,HttpsSubscription.Feed feed) {
            this.id=id; this.title=title; this.type=type; this.repo=repo; this.feed=feed;
        }
        void add(WallpaperWorks.Work work) {
            count++;
            WallpaperFeed.Item item=work.selected;
            String title=item.collection.trim();
            if (title.isEmpty() || title.equals("全部") || title.equals("未分类")) title=item.title.trim();
            if (!title.isEmpty() && topics.size()<3) topics.add(title);
            versions+=work.variants.size();
            for (WallpaperFeed.Item version:work.variants) bytes+=version.size;
            if (art.size()<4) art.add(work.selected);
        }
        String suggestedTitle() {
            if (!title.isEmpty()) return title;
            if (topics.isEmpty()) return type==OSS?"OSS 图集":type==WEB?"订阅图集":"本地图集";
            List<String> names=new ArrayList<>(topics);
            String name=names.get(0);
            if (names.size()>1 && name.length()<=14) name+="、"+names.get(1);
            return name+(names.size()>2?"…":"");
        }
        String stats() {
            return count+" 件    "+versions+" 版"+(bytes==0?"":"    "+UnifiedWallpaperLibrary.formatBytes(bytes));
        }
        String address() { return repo!=null?repo.host:feed!=null?feed.url:""; }
    }

    static List<Group> groups(WallpaperLibraryActivity activity) {
        Map<String,Group> all=new LinkedHashMap<>();
        for (OssRepositories.Repo r:OssRepositories.all(activity)) {
            String key="oss:"+r.scope;
            all.put(key,new Group(key,"",OSS,r,null));
        }
        for (HttpsSubscription.Feed f:HttpsSubscription.all(activity)) {
            String key="https:"+f.scope;
            all.put(key,new Group(key,"",f.oss?OSS:WEB,null,f));
        }
        for (WallpaperWorks.Work work:WallpaperSubscription.visibleWorks(activity,LocalWallpapers.removed(activity),false)) {
            WallpaperFeed.Item item=work.selected;
            String id=key(item);
            Group group=all.get(id);
            if (group==null) {
                group=new Group(id,item.imported?item.kit:"",LOCAL,null,null);
                all.put(id,group);
            }
            group.add(work);
        }
        Map<String,Integer> used=new LinkedHashMap<>();
        for (Group g:all.values()) {
            String title=SourceNames.get(activity,"gallery",g.id,g.suggestedTitle());
            int n=used.merge(title,1,Integer::sum);
            g.title=n==1?title:title+"  "+n;
        }
        return new ArrayList<>(all.values());
    }

    GallerySources(WallpaperLibraryActivity activity,UnifiedWallpaperLibrary gallery) {
        this.activity=activity;
        this.gallery=gallery;
        ui=new LibraryBrowser(activity);
        ui.setOnDismissListener(d->{ io.shutdownNow(); covers.clear(); });
    }

    void close() { ui.dismiss(); }
    boolean showing() { return ui.isShowing(); }
    void open(int selected,String preferred) {
        category=selected;
        draw(preferred,0);
        ui.show();
    }

    void refresh() { if (showing()) draw(null,0); }

    private void draw(String preferred,int direction) {
        List<Group> groups=groups(activity);
        if (category<0) {
            Group total=total(groups,-1);
            Page page=new Page("壁纸来源",total.stats(),"",null);
            for (int i=0;i<NAMES.length;i++) {
                final int type=i;
                Group sum=total(groups,i);
                page.rows.add(new Item(NAMES[i],NAMES[i],sum.title+"    "+sum.stats(),false,sample(sum),
                        ()->{ category=type; draw(null,1); }));
            }
            ui.display(page,preferred,direction);
            return;
        }
        int type=category;
        Group sum=total(groups,type);
        Page page=new Page(NAMES[type],sum.title+"    "+sum.stats(),
                type==LOCAL?"用电脑通过 CoolTV CLI 导入图集":"尚未添加地址",
                ()->{ category=-1; draw(NAMES[type],-1); });
        if (type==LOCAL) {
            page.tools.add(new Action("电脑导入方法","input",()->SourceForm.computer(activity,false)));
            if (WallpaperLibraryActivity.realPicker(activity,new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("*/*")))
                page.tools.add(new Action("选择文件","folder",this::pickFiles));
        } else {
            page.tools.add(new Action(type==OSS?"添加 OSS":"添加链接","plus",
                    ()->SourceForm.add(activity,type==OSS,false,()->{
                        if (gallery.isShowing()) { activity.galleryChanged(); gallery.refresh(); }
                    })));
        }
        for (Group g:groups) if (g.type==type) {
            Runnable open=()->{
                if (g.count==0) { info(g); return; }
                ui.dismiss();
                gallery.viewSource(g,type);
            };
            if (type==LOCAL) page.rows.add(new Item(g.id,g.title,g.stats(),false,sample(g),open,
                    new Action("改名","rename",()->rename(g))));
            else {
                SharedPreferences p=WallpaperSubscription.prefs(activity);
                boolean auto=g.repo!=null?g.repo.automatic(p):g.feed.automatic(p);
                boolean failed=p.getBoolean(g.repo!=null?g.repo.key("failed"):g.feed.key("failed"),false);
                String hint=failed?"待重试":g.repo!=null?"已授权":g.feed.oss?"公开":"";
                String meta=hint.isEmpty()?g.stats():hint+"    "+g.stats();
                page.rows.add(new Item(g.id,g.title,meta,false,sample(g,true),open,
                        new Action("更新","refresh",()->update(g)),
                        new Action("此来源自动更新",auto,()->{
                            if (updating) return;
                            if (g.repo!=null) OssRepositories.setAutomatic(activity,g.repo,!auto);
                            else HttpsSubscription.automatic(activity,g.feed,!auto);
                            draw(g.id,0);
                            if (!auto) update(g);
                        }),new Action("管理","gear",()->info(g))).withCover());
            }
        }
        ui.display(page,preferred,direction);
    }

    private Group total(List<Group> groups,int type) {
        int n=0;
        for (Group g:groups) if (type<0 || g.type==type) n++;
        Group sum=new Group("",n+(type==LOCAL?" 套":" 个地址"),type,null,null);
        for (Group g:groups) if (type<0 || g.type==type) {
            sum.count+=g.count; sum.versions+=g.versions; sum.bytes+=g.bytes;
            if (sum.art.size()<4) sum.art.addAll(g.art);
        }
        return sum;
    }

    private Sample sample(Group group) { return sample(group,false); }

    private Sample sample(Group group,boolean single) {
        if (group.art.isEmpty()) return null;
        File directory=WallpaperSubscription.directory(activity);
        Map<String,WallpaperFeed.Item> keys=new LinkedHashMap<>();
        for (WallpaperFeed.Item item:group.art) {
            if (keys.size()==(single?1:4)) break;
            String key=key(item)+"\n"+item.key+"\n"+item.etag;
            keys.put(key,item);
        }
        return (c,pen,left,cy,width,ink)->{
            float h=single?width*9/16:Math.min(101,(width-36)*9f/64);
            if (h<=0) return;
            float w=h*16/9;
            float x=left+width-keys.size()*(w+12)+12;
            for (String key:keys.keySet()) {
                if (!covers.containsKey(key) && !io.isShutdown()) {
                    covers.put(key,null);
                    WallpaperFeed.Item item=keys.get(key);
                    io.execute(()->{
                        try {
                            Bitmap result=WallpaperFrames.cover(activity.getApplicationContext(),item.local(directory),item.video());
                            activity.runOnUiThread(()->{
                                if (!showing()) return;
                                covers.put(key,result);
                                while (covers.size()>32) covers.remove(covers.keySet().iterator().next());
                                ui.repaint();
                            });
                        } catch (Exception ignored) { }
                    });
                }
                Bitmap b=covers.get(key);
                if (b!=null && !b.isRecycled()) {
                    pen.fill(0xffffffff);
                    RectF dest=new RectF(x,cy-h/2,x+w,cy+h/2);
                    int bw=b.getWidth(),bh=b.getHeight();
                    int dx=Math.max(0,(bw-bh*16/9)/2),dy=Math.max(0,(bh-bw*9/16)/2);
                    android.graphics.Path clip=new android.graphics.Path();
                    clip.addRoundRect(dest,12,12,android.graphics.Path.Direction.CW);
                    int save=c.save();
                    c.clipPath(clip);
                    c.drawBitmap(b,new android.graphics.Rect(dx,dy,bw-dx,bh-dy),dest,pen.brush);
                    c.restoreToCount(save);
                }
                x+=w+12;
            }
        };
    }

    private void rename(Group g) {
        SourceNames.rename(activity,"gallery",g.id,g.title,()->{
            gallery.renameSource(g.id,SourceNames.get(activity,"gallery",g.id,g.title));
            refresh();
        });
    }
    private void info(Group g) {
        TvStyle.dialog(activity).setTitle(g.title).setMessage(g.address()+"\n\n"+g.stats())
                .setNegativeButton("返回",null)
                .setNeutralButton("改名",(d,i)->rename(g))
                .setPositiveButton(g.repo!=null?"断开共享连接":"停止订阅",(d,i)->remove(g)).show();
    }

    private void pickFiles() {
        ui.dismiss();
        WallpaperSheet sheet=new WallpaperSheet(activity,null);
        sheet.page(WallpaperMenus.imports(),null,option->{ sheet.dismiss(); activity.chooseLocal(option); });
        sheet.show();
    }
    private void remove(Group group) {
        if (group.repo!=null) { SourceForm.disconnect(activity,group.repo,this::refresh); return; }
        TvStyle.dialog(activity).setTitle("停止订阅？")
                .setMessage(group.address()+"\n\n7 天后清理未使用的订阅壁纸。保留本地导入和预设。")
                .setNegativeButton("取消",null).setPositiveButton("停止订阅",(d,i)->{
                    if (!HttpsSubscription.stop(activity,group.feed.id)) toast("正在更新，请稍后重试");
                    else refresh();
                }).show();
    }
    private void update(Group group) {
        if (updating) return;
        updating=true;
        toast("正在更新 "+group.title);
        if (group.repo!=null) WallpaperSubscription.updateRepository(activity,group.repo.id,this::updated);
        else HttpsSubscription.connect(activity,group.feed.url,group.feed.oss,this::updated);
    }
    private void updated(boolean ok) {
        updating=false;
        if (!gallery.isShowing()) return;
        activity.galleryChanged();
        gallery.refresh();
        if (showing()) toast(ok?"已更新":"更新失败，已保留本地内容");
    }
    private void toast(String s) { Toast.makeText(activity,s,Toast.LENGTH_SHORT).show(); }
}
