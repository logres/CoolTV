package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** Small edition selector shared by the Home viewer and both pages of the preset editor. */
final class WallpaperVersionRail {
    private static final int LEFT=1606, RIGHT=1830, TOP=201, HEIGHT=126, STEP=147;
    private static final int WHITE=0xfffbfcff,INK=PosterStyle.INK;
    private static final long SLIDE=145;
    private final View owner;
    private final Map<Integer,Bitmap> covers=new HashMap<>();
    private final Path clip=new Path();
    private final RectF image=new RectF();
    private final LinearGradient edge=new LinearGradient(1480,0,1920,0,
            0x00031024,0xa0031024,Shader.TileMode.CLAMP);
    private final LinearGradient caption=new LinearGradient(0,68,0,HEIGHT,
            0x00040c19,0xf5040c19,Shader.TileMode.CLAMP);
    private WallpaperVersions group;
    private int focus,first,saved=-1;
    private int shift;
    private long start;
    private volatile int generation;

    WallpaperVersionRail(View owner) { this.owner=owner; }

    void clear() {
        if(group==null) return;
        generation++;
        group=null;
        covers.clear();
        shift=0;
    }

    void show(WallpaperVersions next,int index,int picked) {
        if(next==null || next.size()<2 || index<0) { clear(); return; }
        saved=picked;
        boolean same=next==group;
        if(same && focus==index) return;
        int from=first;
        if(!same) covers.clear();
        group=next;
        focus=index;
        first=group.firstVisible(index);
        shift=same && Math.abs(first-from)==1 && EdgeMotion.allowed(owner)?first-from:0;
        start=SystemClock.uptimeMillis();
        int ticket=++generation;
        int lo=Math.max(0,first-1),hi=Math.min(group.size(),first+WallpaperVersions.WINDOW+1);
        covers.keySet().removeIf(i->i<lo || i>=hi);
        request(index,ticket);
        for(int i=first;i<Math.min(group.size(),first+WallpaperVersions.WINDOW);i++)
            if(i!=index) request(i,ticket);
        if(lo<first) request(lo,ticket);
        if(hi>first+WallpaperVersions.WINDOW) request(hi-1,ticket);
    }

    private void request(int i,int ticket) {
        if(covers.containsKey(i)) return;
        String key=group.cacheKey(i);
        Bitmap ready=WallpaperFrames.peek(key);
        if(ready!=null) { covers.put(i,ready); return; }
        boolean video=group.entry(i).video;
        boolean diskOnly=video && (group.entry(focus).video || i<first || i>=first+WallpaperVersions.WINDOW);
        WallpaperFrames.requestCover(owner.getContext(),new File(group.entry(i).path),key,video,diskOnly,
                ()->generation==ticket,b->owner.post(()->{
                    if(generation!=ticket) return;
                    covers.put(i,b);
                    owner.invalidate();
                }));
    }

    private int count() { return Math.min(WallpaperVersions.WINDOW,group.size()); }

    // A tap only moves the preview cursor. Confirming the choice is a separate action.
    boolean contains(float x,float y) {
        return group!=null && x>=LEFT-18 && x<=RIGHT+18 && y>=TOP-67 && y<TOP+count()*STEP-10;
    }

    int delta(float y) {
        int row=(int)Math.floor((y-TOP+10)/STEP);
        return row<0 || row>=count()?0:first+row-focus;
    }

    void draw(Canvas c,PosterPaint p,PresetPreview preview) {
        if(group==null) return;
        p.fill(WHITE);
        p.brush.setShader(edge);
        c.drawRect(1480,0,1920,1080,p.brush);
        if(group.size()>WallpaperVersions.WINDOW) {
            p.text(c,"版本",LEFT,157,30,WHITE,2,72,false,true);
            p.text(c,PosterSlots.number(focus+1)+" / "+PosterSlots.number(group.size()),RIGHT-61,157,
                    30,WHITE,2,133,true,true);
        } else {
            p.icon(c,"stack",LEFT+15,157,30,WHITE);
            p.text(c,"版本",LEFT+43,157,30,WHITE,2,86,false,true);
        }
        int count=count();
        int bottom=TOP+count*STEP-(STEP-HEIGHT);
        float offset=0;
        if(shift!=0) {
            float t=Math.max(0f,1f-(SystemClock.uptimeMillis()-start)/(float)SLIDE);
            offset=STEP*shift*t*t*t;
            if(t>0) owner.postInvalidateOnAnimation(); else shift=0;
        }
        c.save();
        c.clipRect(LEFT-16,TOP-12,RIGHT+16,bottom+12);
        for(int i=Math.max(0,first-(shift>0?1:0));i<Math.min(group.size(),first+count+(shift<0?1:0));i++) {
            c.save();
            c.translate(LEFT,TOP+(i-first)*STEP+offset);
            card(c,p,preview,i);
            c.restore();
        }
        c.restore();

    }

    private void card(Canvas c,PosterPaint p,PresetPreview preview,int i) {
        int w=RIGHT-LEFT;
        boolean active=i==focus;
        Bitmap b=covers.get(i);
        if(b==null) {
            b=WallpaperFrames.peek(group.cacheKey(i));
            if(b!=null) covers.put(i,b);
            else if(active) b=preview.posterFor(group.entry(i));
        }
        c.save();
        clip.rewind();
        clip.addRoundRect(0,0,w,HEIGHT,10,10,Path.Direction.CW);
        c.clipPath(clip);
        c.drawColor(0xff17283e);
        if(b!=null && !b.isRecycled()) {
            float scale=Math.max(w/(float)b.getWidth(),HEIGHT/(float)b.getHeight());
            float dx=(w-scale*b.getWidth())*.5f,dy=(HEIGHT-scale*b.getHeight())*.5f;
            image.set(dx,dy,w-dx,HEIGHT-dy);
            p.fill(WHITE);
            c.drawBitmap(b,null,image,p.brush);
            if(!active) c.drawColor(0x37031022);
        } else p.icon(c,group.entry(i).video?"play":"gallery",w/2f,48,42,0xa0edfbff);
        p.fill(WHITE);
        p.brush.setShader(caption);
        c.drawRect(0,68,w,HEIGHT,p.brush);
        boolean video=group.entry(i).video;
        if(video) p.icon(c,"play",24,104,42,WHITE);
        p.text(c,group.caption(i),video?43:13,104,26,WHITE,2,w-(video?53:24),false,true);
        if(i==saved) {
            p.mark(c,5,7,38,33,0xff83f5d6,0);
            p.icon(c,"tick",28,24,26,INK);
        }
        c.restore();
        if(active) {
            p.outline(c,-3,-3,w+3,HEIGHT+3,13,6,0xdf071527);
            p.outline(c,-6,-6,w+6,HEIGHT+6,15,5,WHITE);
        } else p.outline(c,0,0,w,HEIGHT,10,2,0x63ffffff);
    }

    static boolean backHit(float x,float y,String label) {
        float end=label.isEmpty()?1840:1560;
        return y>=904 && y<=1012 && x>=end-182 && x<=end;
    }

    static boolean actionHit(float x,float y,String label) {
        return !label.isEmpty() && x>=1592 && x<=1850 && y>=904 && y<=1012;
    }

    static void actions(Canvas c,PosterPaint p,String label) {
        float end=label.isEmpty()?1840:1560;
        p.icon(c,"back",end-118,958,36,WHITE);
        p.text(c,"返回",end-82,958,32,WHITE,2,80,false,true);
        if(label.isEmpty()) return;
        p.mark(c,1614,920,211,75,PosterRibbon.PAPER,PosterRibbon.SKY);
        p.outline(c,1644,934,1692,982,24,3,INK);
        p.text(c,"OK",1668,958,23,INK,2,44,true,false);
        p.text(c,label,1712,958,34,INK,2,102,false,false);
    }
}
