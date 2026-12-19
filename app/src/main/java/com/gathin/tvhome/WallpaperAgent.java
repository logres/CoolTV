package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.List;

import static com.gathin.tvhome.WallpaperAgentProtocol.object;

/** Operations exposed only by WallpaperPairReceiver's existing DUMP permission. */
final class WallpaperAgent {
    static final String PLAYBACK_CHANGE="agent_playback_revision";

    private WallpaperAgent() { }

    static String respond(Context app,String raw) {
        JSONObject result;
        try { result=dispatch(app,WallpaperAgentProtocol.decode(raw)); }
        catch (WallpaperAgentProtocol.Invalid rejected) { result=object("ok",false,"error",rejected.getMessage()); }
        catch (Exception | OutOfMemoryError failure) { result=object("ok",false,"error","无法处理命令"); }
        return WallpaperAgentProtocol.encode(result);
    }

    private static JSONObject dispatch(Context app,WallpaperAgentProtocol.Request request) throws Exception {
        switch (request.op) {
            case "storage": return WallpaperStorage.inspect(app).report();
            case "cleanup": return object("ok",true,"freed",WallpaperStorage.clean(app,request.fingerprint));
            case "status": return status(app);
            case "dock": return dock(app);
            case "icons": case "setIcons": return icons(app,request);
            case "list": return page(WallpaperSubscription.works(app,true),request.offset,request.limit);
            case "use": return use(app,request);
            case "preset": return preset(app,request.number);
            case "import": case "oss": case "refresh": case "subscribeIcons": case "stopIcons": case "subscribe": return WallpaperAgentTasks.enqueue(app,request);
            case "unsubscribe":
                List<HttpsSubscription.Feed> feeds=HttpsSubscription.all(app);
                String id=null;
                if (request.scope==null && feeds.size()>1) throw new WallpaperAgentProtocol.Invalid("请指定要退订的 scope");
                if (request.scope!=null) {
                    for (HttpsSubscription.Feed f:feeds) if (request.scope.equals(scope(f.scope))) id=f.id;
                    if (id==null) throw new WallpaperAgentProtocol.Invalid("未找到该订阅");
                }
                if (WallpaperAgentTasks.busy(WallpaperAgentTasks.last(app)) || !HttpsSubscription.stop(app,id))
                    throw new WallpaperAgentProtocol.Invalid("正在处理订阅，请稍后重试");
                return object("ok",true,"https",HttpsSubscription.enabled(app),"paired",WallpaperPairReceiver.paired(app));
            case "result":
                JSONObject receipt=WallpaperAgentTasks.get(app,request.token);
                return receipt==null?object("ok",false,"error","任务不存在"):receipt;
            default: throw new WallpaperAgentProtocol.Invalid("命令无效");
        }
    }

    private static JSONObject icons(Context app,WallpaperAgentProtocol.Request request) throws Exception {
        String pkg=request.id, label=null;
        CloudIconSubscription.Snapshot snapshot=CloudIconSubscription.ready(app);
        JSONArray choices=new JSONArray(),libraries=new JSONArray();
        boolean built=false;
        if (pkg!=null) {
            for (AllAppsActivity.AppEntry entry:AllAppsActivity.launchable(app))
                if (entry.pkg.equals(pkg)) { label=entry.label; break; }
            if (label==null) throw new WallpaperAgentProtocol.Invalid("未找到可启动的应用");
            built=BuiltinAppIcons.find(app,pkg,label)!=null;
        }
        if ("setIcons".equals(request.op)) {
            try { snapshot=CloudIconSubscription.choose(app,request.source); }
            catch (IllegalArgumentException unavailable) { throw new WallpaperAgentProtocol.Invalid("图标库不可用"); }
        }
        String primary=snapshot.plan.mode;
        int builtin=IconResources.builtin(app).size();
        choices.put(IconPlan.ORIGINAL).put(IconPlan.BUILTIN);
        for (String library:snapshot.packs.keySet()) choices.put(library);
        for (int i=0;i<choices.length();i++) {
            String library=choices.getString(i);
            int count=IconPlan.ORIGINAL.equals(library)?AllAppsActivity.launchable(app).size():
                    IconPlan.BUILTIN.equals(library)?builtin:snapshot.pack(library).size();
            HttpsIconFeeds.Feed f=IconLibrary.web(library)?HttpsIconFeeds.find(app,library):null;
            libraries.put(object("id",library,"name",SourceNames.icon(app,library),"count",count,
                    "updatable",IconLibrary.online(library),"active",primary.equals(library),
                    "host",f==null?null:f.uri.getHost(),"scope",f==null?null:f.id.substring(6)));
        }
        return object("ok",true,"mode",primary,"app",pkg,"label",label,"selected",primary,
                "effective",pkg==null ? null : snapshot.source(pkg,built),"libraries",libraries,
                "available",choices,"autoUpdate",CloudIconSubscription.automatic(app),
                "builtin",builtin,"local",snapshot.count(true),"oss",snapshot.count(false));
    }

    private static JSONObject dock(Context app) {
        List<String> pins=DockHistory.pins(app);
        List<String> recent=DockHistory.recent(app);
        JSONArray slots=new JSONArray();
        for (AppAdapter.Entry entry:AppAdapter.currentDock(app)) {
            String reason=pins.contains(entry.pkg)?"pinned":recent.contains(entry.pkg)?"recent":"fallback";
            slots.put(object("label",BuiltinAppIcons.friendlyName(entry.pkg,entry.label),
                    "package",entry.pkg,"reason",reason));
        }
        return object("ok",true,"slots",slots);
    }

    private static JSONObject status(Context app) {
        List<WallpaperWorks.Work> works=WallpaperSubscription.works(app,true);
        int count=0;
        for (WallpaperWorks.Work work:works) count+=work.variants.size();
        JSONArray presets=new JSONArray();
        for (WallpaperPlaylistStore.Playlist preset:new WallpaperPlaylistStore(app).list()) {
            if (preset.number>0) presets.put(object("number",preset.number,"name",preset.name,
                    "count",preset.entries.size()));
        }
        JSONArray feeds=new JSONArray();
        for (HttpsSubscription.Feed feed:HttpsSubscription.all(app))
            feeds.put(object("host",feed.host,"scope",scope(feed.scope),"oss",feed.oss,
                    "autoUpdate",feed.automatic(WallpaperSubscription.prefs(app))));
        JSONArray iconFeeds=new JSONArray();
        for (HttpsIconFeeds.Feed feed:HttpsIconFeeds.all(app))
            iconFeeds.put(object("host",feed.uri.getHost(),"scope",feed.id.substring(6),"oss",feed.oss,
                    "name",SourceNames.icon(app,feed.id),"cached",!CloudIconSubscription.ready(app).pack(feed.id).isEmpty()));
        JSONObject last=WallpaperAgentTasks.last(app);
        return object("ok",true,"paired",WallpaperPairReceiver.paired(app),"busy",WallpaperSubscription.busy() || WallpaperAgentTasks.busy(last),
                "https",HttpsSubscription.enabled(app),"httpsHost",HttpsSubscription.host(app),"packages",true,
                "iconMode",CloudIconSubscription.ready(app).plan.mode,"iconLibraries",true,
                "iconFeeds",iconFeeds.length(),"iconSubscriptions",iconFeeds,"iconSync",CloudIconSubscription.connected(app) && CloudIconSubscription.automatic(app),
                "privateBuckets",OssRepositories.all(app).size(),"httpsFeeds",feeds,
                "ossWallpapers",OssRepositories.automatic(app),
                "httpsSync",HttpsSubscription.enabled(app) && HttpsSubscription.automatic(app),
                "scheduled",WallpaperSyncJob.scheduled(app),"intervalMinutes",WallpaperSubscription.INTERVAL/60000,
                "ossChecked",WallpaperSubscription.prefs(app).getLong("success",0),
                "iconsChecked",WallpaperSubscription.prefs(app).getLong(CloudIconSubscription.CHECKED,0),
                "iconsFailed",WallpaperSubscription.prefs(app).getBoolean(CloudIconSubscription.FAILED,false),
                "localIcons",CloudIconSubscription.localCount(app),"ossIcons",WallpaperPairReceiver.paired(app) && CloudIconSubscription.automatic(app),
                "works",works.size(),"versions",count,"presets",presets,"active",active(app),"last",last);
    }

    private static JSONObject active(Context app) {
        if (FixedWallpaper.active(app)) {
            WallpaperPlaylistStore.Entry entry=FixedWallpaper.saved(app);
            WallpaperFeed.Item item=entry==null?null:WallpaperSubscription.localItem(app,new File(entry.path));
            return item==null?null:object("kind","fixed","id",item.catalogId(),"source",source(item),"scope",scope(item),"variant",item.variantId());
        }
        WallpaperPlaylistStore store=new WallpaperPlaylistStore(app);
        String source=PlaylistStart.source(PosterSlots.prefs(app));
        if (PosterSlots.builtin(source)) return null;
        WallpaperPlaylistStore.Playlist active=store.get(source);
        return active!=null && active.number>0?object("kind","preset","number",active.number):null;
    }

    private static String source(WallpaperFeed.Item item) { return item.source(); }
    private static String scope(WallpaperFeed.Item item) {
        return scope(item.sourceScope);
    }
    private static String scope(String sourceScope) {
        if (sourceScope.isEmpty()) return null;
        // Expose an opaque selector, never a path or the value stored in the private index.
        try { return OssWallpaperSource.digest("agent-scope\n"+sourceScope); }
        catch (Exception unavailable) { return null; }
    }

    private static String display(String text,int limit) {
        return text.codePointCount(0,text.length())<=limit?text:text.substring(0,text.offsetByCodePoints(0,limit));
    }

    static JSONObject page(List<WallpaperWorks.Work> works,int offset,int limit) {
        JSONArray items=new JSONArray();
        int position=0;
        for (WallpaperWorks.Work work:works) for (WallpaperFeed.Item item:work.variants) {
            if (position++>=offset && items.length()<limit) {
                items.put(object("id",item.catalogId(),"source",source(item),"scope",scope(item),"kit",item.kit.isEmpty()?null:item.kit,"title",display(item.label(),150),"variant",item.variantId(),
                        "label",display(item.variantLabel,70),"preferred",item.preferred,"video",item.video(),"width",item.width,"height",item.height));
            }
        }
        return object("ok",true,"items",items,"total",position);
    }

    static WallpaperFeed.Item target(List<WallpaperWorks.Work> works,WallpaperAgentProtocol.Request request)
            throws WallpaperAgentProtocol.Invalid {
        WallpaperWorks.Work found=null;
        for (WallpaperWorks.Work work:works) {
            if (!work.selected.catalogId().equals(request.id) || request.source!=null && !source(work.selected).equals(request.source)) continue;
            if (request.scope!=null && !request.scope.equals(scope(work.selected))) continue;
            if (found!=null) throw new WallpaperAgentProtocol.Invalid("作品 ID 重复，请指定来源或来源编号");
            found=work;
        }
        if (found==null) throw new WallpaperAgentProtocol.Invalid("未找到已下载的作品");
        if (request.variant==null) return found.selected;
        WallpaperFeed.Item selected=null;
        for (WallpaperFeed.Item item:found.variants) if (item.variantId().equals(request.variant)) {
            if (selected!=null) throw new WallpaperAgentProtocol.Invalid("版本 ID 重复");
            selected=item;
        }
        if (selected==null) throw new WallpaperAgentProtocol.Invalid("未找到已下载的版本");
        return selected;
    }

    private static JSONObject use(Context app,WallpaperAgentProtocol.Request request) throws WallpaperAgentProtocol.Invalid {
        WallpaperFeed.Item selected=target(WallpaperSubscription.works(app,true),request);
        try { FixedWallpaper.replace(app,selected,null); }
        catch (IOException unavailable) { throw new WallpaperAgentProtocol.Invalid("壁纸不可用，请重新选择"); }
        playbackChanged(app);
        return object("ok",true,"active",object("kind","fixed","id",selected.catalogId(),"source",source(selected),"scope",scope(selected),
                "variant",selected.variantId()));
    }

    private static JSONObject preset(Context app,int number) throws WallpaperAgentProtocol.Invalid {
        WallpaperPlaylistStore store=new WallpaperPlaylistStore(app);
        for (WallpaperPlaylistStore.Playlist preset:store.list()) if (preset.number==number) {
            WallpaperPlaylistStore.Playlist playable=store.playable(preset.id);
            if (playable==null) break;
            List<WallpaperPlaylistStore.Entry> available=WallpaperPlaylistStore.available(playable.entries);
            if (available.isEmpty()) break;
            WallpaperPlaylistStore.Entry entry=available.get(0);
            if (PlaylistStart.timing(PosterSlots.prefs(app),preset.id,preset.intervalSeconds)==0) {
                File file=new File(entry.path);
                WallpaperFeed.Item live=WallpaperSubscription.localItem(app,file);
                try { PosterSlots.pin(app,file,entry.video,entry.title,live!=null && live.subscribed?live:null,preset.id); }
                catch (IOException unavailable) { throw new WallpaperAgentProtocol.Invalid("预设已变更，请重新选择"); }
            } else if (store.activate(preset.id,entry.path)==null) {
                throw new WallpaperAgentProtocol.Invalid("预设已变更，请重新选择");
            }
            playbackChanged(app);
            return object("ok",true,"active",object("kind","preset","number",number));
        }
        throw new WallpaperAgentProtocol.Invalid("预设为空或不存在");
    }

    private static void playbackChanged(Context app) {
        SharedPreferences prefs=WallpaperSubscription.prefs(app);
        prefs.edit().putLong(PLAYBACK_CHANGE,prefs.getLong(PLAYBACK_CHANGE,0)+1).apply();
    }
}
