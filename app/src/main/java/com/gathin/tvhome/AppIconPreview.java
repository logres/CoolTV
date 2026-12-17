package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One sheet for the effective vector set and the file awaiting approval. */
final class AppIconPreview implements WallpaperSheet.Preview {
    private static final int PAGE=12;
    private final List<CloudIconArtwork> icons;
    private final String title, summary;
    private int page;

    static AppIconPreview current(Context context) {
        CloudIconSubscription.Snapshot cache=CloudIconSubscription.snapshot(context);
        Map<String,CloudIconArtwork> merged=new LinkedHashMap<>(cache.localPack());
        int local=merged.size();
        cache.cloudPack().forEach(merged::putIfAbsent);
        int remote=merged.size()-local;
        BuiltinAppIcons.refined(context).forEach(merged::putIfAbsent);
        int builtin=merged.size()-local-remote;
        return new AppIconPreview(merged,"图标预览",(local>0 ? "本地 "+local+"    " : "")
                +(remote>0 ? "云端 "+remote+"    " : "")+"内置 "+builtin);
    }

    AppIconPreview(Map<String,CloudIconArtwork> source,String title,String summary) {
        this.title=title;
        this.summary=summary;
        icons=new ArrayList<>(source.values());
    }

    int pages() { return Math.max(1,(icons.size()+PAGE-1)/PAGE); }
    String counter() { return (page+1)+" / "+pages(); }
    void next() { page=(page+1)%pages(); }

    @Override public void draw(Canvas c,PosterPaint pen) {
        c.save();
        c.drawColor(0xdc081426);
        pen.text(c,title,111,140,54,Color.WHITE,2,413,false,false);
        pen.textEnd(c,summary,1080,143,34,0xffc5def6,1,555);
        pen.box(c,111,221,1080,223,1,0x42eff7ff);
        int first=page*PAGE;
        for (int i=0;i<PAGE && first+i<icons.size();i++) {
            CloudIconArtwork art=icons.get(first+i);
            float x=226+(i%4)*245, y=343+(i/4)*235;
            art.draw(c,x,y,117,Color.WHITE,null);
            pen.text(c,art.label,x,y+91,34,0xfff2f6fb,1,226,true,false);
        }
        if (icons.isEmpty()) pen.text(c,"没有启用的图标",592,530,42,Color.WHITE,1,817,true,false);
        c.restore();
    }
}
