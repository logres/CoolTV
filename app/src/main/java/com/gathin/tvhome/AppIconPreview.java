package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Artwork is drawn by the same renderer as the dock, including original application icons. */
final class AppIconPreview implements WallpaperSheet.Preview {
    private static final int PAGE=12;
    private final List<PosterIcon> icons=new ArrayList<>();
    private final List<String> labels=new ArrayList<>();
    private final String title;
    private String summary="";
    private int page;
    private boolean compare;

    private AppIconPreview(String title) { this.title=title; }

    private void add(String label,PosterIcon icon) {
        if (icon==null) return;
        labels.add(label);
        icons.add(icon);
    }

    static AppIconPreview current(Context context,CloudIconSubscription.Snapshot cache,
                                  List<AllAppsActivity.AppEntry> installed) {
        return scheme(context,cache,cache.plan.mode,installed);
    }

    static AppIconPreview scheme(Context context,CloudIconSubscription.Snapshot cache,
                                 String mode,List<AllAppsActivity.AppEntry> installed) {
        IconPlan plan=cache.plan.select(mode);
        AppIconPreview out=new AppIconPreview("图标预览");
        if (IconPlan.ORIGINAL.equals(mode)) {
            for (AllAppsActivity.AppEntry app:installed) {
                out.add(BuiltinAppIcons.friendlyName(app.pkg,app.label),
                        PosterIcon.candidate(context,cache,app.pkg,null,mode,()->null));
            }
            out.summary="应用原图  "+out.icons.size();
            return out;
        }
        Map<String,CloudIconArtwork> catalog=new LinkedHashMap<>(cache.localPack());
        cache.cloudPack().forEach(catalog::putIfAbsent);
        BuiltinAppIcons.refined(context).forEach(catalog::putIfAbsent);
        int local=0,oss=0,built=0;
        for (AllAppsActivity.AppEntry app:installed) {
            if (catalog.containsKey(app.pkg)) continue;
            CloudIconArtwork builtIn=BuiltinAppIcons.find(context,app.pkg,app.label);
            if (builtIn==null || !IconPlan.BUILTIN.equals(plan.resolve(app.pkg,false,false,true))) continue;
            out.add(BuiltinAppIcons.friendlyName(app.pkg,app.label),PosterIcon.vector(builtIn));
            built++;
        }
        for (Map.Entry<String,CloudIconArtwork> entry:catalog.entrySet()) {
            String pkg=entry.getKey();
            CloudIconArtwork builtin=BuiltinAppIcons.refined(context).get(pkg);
            String source=plan.resolve(pkg,cache.localPack().containsKey(pkg),cache.cloudPack().containsKey(pkg),builtin!=null);
            if (IconPlan.ORIGINAL.equals(source)) {
                if (IconPlan.ORIGINAL.equals(plan.chosen(pkg))) {
                    out.add(entry.getValue().label,PosterIcon.candidate(context,cache,pkg,null,source,()->null));
                }
                continue;
            }
            CloudIconArtwork icon=cache.vector(pkg,source,builtin);
            if (icon==null) continue;
            if (IconPlan.LOCAL.equals(source)) local++;
            else if (IconPlan.OSS.equals(source)) oss++;
            else built++;
            out.add(icon.label,PosterIcon.vector(icon));
        }
        out.summary=((local>0 ? "本地 "+local+"    " : "")+(oss>0 ? "云端 "+oss+"    " : "")
                +(built>0 ? "内置 "+built : "")).trim();
        return out;
    }

    static AppIconPreview compare(Context context,CloudIconSubscription.Snapshot cache,AllAppsActivity.AppEntry app) {
        AppIconPreview out=new AppIconPreview(BuiltinAppIcons.friendlyName(app.pkg,app.label));
        out.compare=true;
        CloudIconArtwork builtin=BuiltinAppIcons.find(context,app.pkg,app.label);
        for (String source:new String[]{IconPlan.BUILTIN,IconPlan.OSS,IconPlan.LOCAL,IconPlan.ORIGINAL}) {
            if (cache.vector(app.pkg,source,builtin)==null && !IconPlan.ORIGINAL.equals(source)) continue;
            out.add(IconPlan.label(source),PosterIcon.candidate(context,cache,app.pkg,builtin,source,()->null));
        }
        out.summary="当前    "+IconPlan.label(cache.source(app.pkg,builtin!=null));
        return out;
    }

    int pages() { return Math.max(1,(icons.size()+PAGE-1)/PAGE); }
    String counter() { return (page+1)+" / "+pages(); }
    void next() { page=(page+1)%pages(); }

    @Override public void draw(Canvas c,PosterPaint pen) {
        c.save();
        c.drawColor(0xdc081426);
        pen.text(c,title,111,140,54,Color.WHITE,2,compare?640:413,false,false);
        pen.textEnd(c,summary,1080,143,34,0xffc5def6,1,compare?315:555);
        pen.box(c,111,221,1080,223,1,0x42eff7ff);
        int first=page*PAGE;
        for (int i=0;i<PAGE && first+i<icons.size();i++) {
            float x=compare ? 595+(i-(icons.size()-1)/2f)*Math.min(325,976/icons.size()) : 226+(i%4)*245;
            float y=compare ? 485 : 343+(i/4)*235;
            icons.get(first+i).draw(c,x,y,compare?168:117,Color.WHITE);
            pen.text(c,labels.get(first+i),x,y+(compare?145:91),compare?40:34,0xfff2f6fb,1,226,true,false);
        }
        if (icons.isEmpty()) pen.text(c,"没有可用的图标",592,530,42,Color.WHITE,1,817,true,false);
        c.restore();
    }
}
