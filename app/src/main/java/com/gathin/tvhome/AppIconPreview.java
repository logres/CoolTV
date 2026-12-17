package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Display the exact artwork used by the dock, including the native, untinted version. */
final class AppIconPreview implements WallpaperSheet.Preview {
    private static final int PAGE=12;
    private final List<PosterIcon> icons=new ArrayList<>();
    private final List<String> labels=new ArrayList<>();
    private final String title;
    private String summary="";
    private int page;

    private AppIconPreview(String title) { this.title=title; }

    static AppIconPreview scheme(Context context,CloudIconSubscription.Snapshot cache,
                                 String mode,List<AllAppsActivity.AppEntry> installed) {
        IconPlan plan=cache.plan.select(mode);
        AppIconPreview out=new AppIconPreview("桌面预览");
        out.summary=IconPlan.label(mode);
        // Show the affected apps first, followed by the actual native fallbacks.
        for (int pass=0;pass<2;pass++) for (AllAppsActivity.AppEntry app:installed) {
            if (out.icons.size()==PAGE) return out;
            CloudIconArtwork builtin=BuiltinAppIcons.find(context,app.pkg,app.label);
            String source=plan.resolve(app.pkg,cache.localPack().containsKey(app.pkg),
                    cache.cloudPack().containsKey(app.pkg),builtin!=null);
            if (IconPlan.ORIGINAL.equals(source)!=(pass==1)) continue;
            out.add(BuiltinAppIcons.friendlyName(app.pkg,app.label),
                    PosterIcon.candidate(context,cache,app.pkg,builtin,source,()->null));
        }
        return out;
    }

    static AppIconPreview pack(String title,Map<String,CloudIconArtwork> catalog) {
        AppIconPreview out=new AppIconPreview(title);
        for (CloudIconArtwork icon:catalog.values()) out.add(icon.label,PosterIcon.vector(icon));
        out.summary=out.icons.size()+" 枚";
        return out;
    }

    private void add(String label,PosterIcon icon) {
        if (icon==null) return;
        labels.add(label);
        icons.add(icon);
    }

    static WallpaperSheet.Preview compare(String title,List<PosterIcon> icons,List<String> sources,int index,String base) {
        PosterIcon icon=icons.get(index);
        String name=IconPlan.label(index==0?base:sources.get(index));
        return (c,pen)->{
            c.drawColor(0xf20c182b);
            pen.text(c,title,111,140,54,Color.WHITE,2,641,false,false);
            pen.textEnd(c,name,1080,143,36,0xffc5def6,1,314);
            pen.box(c,111,221,1080,223,1,0x42eff7ff);
            if (icon==null) return;
            icon.draw(c,595,502,304,Color.WHITE);
            pen.mark(c,362,771,462,124,PosterRibbon.PAPER,PosterRibbon.SKY);
            icon.draw(c,437,833,75,PosterStyle.INK);
            pen.text(c,title,510,833,49,PosterStyle.INK,2,275,false,false);
        };
    }

    boolean multiple() { return icons.size()>PAGE; }
    void next() { page=(page+1)%Math.max(1,(icons.size()+PAGE-1)/PAGE); }

    @Override public void draw(Canvas c,PosterPaint pen) {
        c.drawColor(0xf20c182b);
        pen.text(c,title,111,140,54,Color.WHITE,2,523,false,false);
        String count=multiple()?summary+"    "+(page+1)+" / "+((icons.size()+PAGE-1)/PAGE):summary;
        pen.textEnd(c,count,1080,143,35,0xffc5def6,1,426);
        pen.box(c,111,221,1080,223,1,0x42eff7ff);
        int first=page*PAGE;
        for (int i=0;i<PAGE && first+i<icons.size();i++) {
            float x=226+(i%4)*245,y=343+(i/4)*235;
            icons.get(first+i).draw(c,x,y,125,Color.WHITE);
            pen.text(c,labels.get(first+i),x,y+96,34,0xfff2f6fb,1,226,true,false);
        }
        if (icons.isEmpty()) pen.text(c,"暂无图标",592,530,42,Color.WHITE,1,817,true,false);
    }
}
