package com.gathin.tvhome;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Whole library previews include artwork for applications which are not installed. */
final class IconResources {
    static final class Glyph {
        final String pkg,label;
        final PosterIcon icon;
        Glyph(String pkg,String label,PosterIcon icon) { this.pkg=pkg; this.label=label; this.icon=icon; }
    }

    static List<Glyph> originals(Context app) {
        List<Glyph> result=new ArrayList<>();
        CloudIconSubscription.Snapshot state=CloudIconSubscription.ready(app);
        for (AllAppsActivity.AppEntry a:AllAppsActivity.launchable(app)) {
            if (Thread.currentThread().isInterrupted()) break;
            try {
                PosterIcon icon=PosterIcon.candidate(app,state,a.pkg,BuiltinAppIcons.find(app,a.pkg,a.label),
                        IconPlan.ORIGINAL,()->null);
                if (icon!=null) result.add(new Glyph(a.pkg,BuiltinAppIcons.friendlyName(a.pkg,a.label),icon));
            } catch (RuntimeException ignored) { /* App was uninstalled while enumerating. */ }
        }
        return result;
    }

    static List<Glyph> vector(Map<String,CloudIconArtwork> icons) {
        List<Glyph> out=new ArrayList<>();
        icons.forEach((pkg,art)->out.add(new Glyph(pkg,art.label,PosterIcon.vector(art))));
        return out;
    }

    static List<Glyph> builtin(Context app) {
        List<Glyph> out=vector(BuiltinAppIcons.refined(app));
        String[][] extra={{"com.android.tv","电视"},{"com.google.android.play.games","游戏"},
                {"com.android.vending","应用商店"},{"com.android.tv.settings","系统设置"},
                {"com.google.android.youtube.tvmusic","音乐"}};
        for (String[] generic:extra) {
            CloudIconArtwork art=BuiltinAppIcons.find(app,generic[0],generic[1]);
            if (art!=null && !BuiltinAppIcons.refined(app).containsKey(generic[0]))
                out.add(new Glyph(generic[0],generic[1],PosterIcon.vector(art)));
        }
        return out;
    }

    static LibraryBrowser.Sample strip(List<Glyph> glyphs) {
        return (canvas,pen,left,y,width,ink)->{
            int n=Math.min(7,Math.min(glyphs.size(),(int)(width/106)));
            if (n==0) return;
            float step=Math.min(128,width/n);
            for (int i=0;i<n;i++) glyphs.get(i).icon.draw(canvas,left+width-step*(n-i-.5f),y,86,ink);
        };
    }
}
