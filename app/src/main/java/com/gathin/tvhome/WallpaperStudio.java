package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.widget.Toast;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;
import com.gathin.tvhome.WallpaperPlaylistStore.Playlist;
import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Full-bleed browser. All multi-selection and draft state belongs to the separate preset editor. */
@android.annotation.SuppressLint("ViewConstructor")
final class WallpaperStudio extends View {
    private enum Zone { TABS, STRIP }
    private static final int WHITE=0xfff8faff, SOFT=0xffd9e9fa, INK=PosterStyle.INK, PAPER=PosterRibbon.PAPER;
    private static final int SLOTS=PosterSlots.COUNT;
    private final MainActivity host;
    private final PosterChannelDialog owner;
    private final PosterPaint pen;
    private final WallpaperBadges.Painter badges=new WallpaperBadges.Painter();
    private final ExecutorService work=Executors.newSingleThreadExecutor();
    private final PreviewRequest<Bitmap> preview=new PreviewRequest<>(this::post);
    private WallpaperPresets library;
    private WallpaperPresetEditor editor;
    private int slot,index,tab,request;
    private final RemotePress press=new RemotePress();
    private Zone zone=Zone.TABS;
    private boolean closed,dirty;
    private volatile int artRevision;
    private final Bitmap[] covers=new Bitmap[5];
    private final String[] lastPath=new String[SLOTS];
    private final PageMotion pages=new PageMotion();
    private Bitmap hero;
    private String heroPath,meta="",title="";
    private String heroFit="cover";
    private final RectF box=new RectF();
    private final RectF[] tabBounds=new RectF[SLOTS], tiles=new RectF[5];
    private final Path clip=new Path();
    private final LinearGradient shade=new LinearGradient(0,0,0,1080,
            new int[]{0xc5071224,0x77061224,0x00061020,0x0008101b,0x60081327,0xca061023,0xfc060f20},
            new float[]{0,.10f,.25f,.43f,.55f,.76f,1},Shader.TileMode.CLAMP);

    WallpaperStudio(MainActivity host,PosterChannelDialog owner,int initial,String path) {
        super(host);
        this.host=host;
        this.owner=owner;
        pen=new PosterPaint(host);
        slot=tab=Math.max(0,Math.min(SLOTS-1,initial));
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClickable(true);
        for(int i=0;i<tabBounds.length;i++) tabBounds[i]=new RectF();
        for(int i=0;i<tiles.length;i++) tiles[i]=new RectF();
        load(path);
    }

    void dispose() {
        if (closed) return;
        closed=true;
        ++request;
        ++artRevision;
        preview.cancel();
        if (editor!=null) { editor.setOnDismissListener(null); editor.dismiss(); editor=null; }
        work.shutdownNow();
        pages.stop();
        // The non-interactive exit layer owns its last frame until removal.
    }

    void sourceChanged() {
        if (editor!=null) dirty=true;
        else load(currentPath());
    }

    private void load(String path) {
        if (closed) return;
        int revision=++request;
        dirty=false;
        android.content.Context app=host.getApplicationContext();
        work.execute(()->{
            WallpaperPresets next=new WallpaperPresets(app);
            host.runOnUiThread(()->{
                if (closed || revision!=request) return;
                if (editor!=null) { dirty=true; return; }
                boolean entering=library==null;
                String chosen=entering?path:currentPath();
                library=next;
                index=WallpaperPresets.find(entries(),chosen);
                tab=slot;
                if(entries().isEmpty()) zone=Zone.TABS;
                if(entering) PageMotion.arrive(this);
                frame();
            });
        });
    }

    private List<Entry> entries() {
        if(library==null) return Collections.emptyList();
        return library.at(slot).entries;
    }

    private int first() { return Math.max(0,Math.min(index-2,entries().size()-5)); }
    private int count() { return Math.min(5,entries().size()); }
    private String currentPath() { return entries().isEmpty()?null:entries().get(index).path; }

    private void frame() {
        int token=++artRevision;
        preview.cancel();
        java.util.Arrays.fill(covers,null);
        List<Entry> list=entries();
        if (list.isEmpty()) {
            hero=null;
            heroPath=null;
            title=library.at(slot).id.isEmpty()?"预设 "+PosterSlots.number(slot+1):library.at(slot).name;
            meta="";
            describe();
            return;
        }
        Entry current=list.get(index);
        File file=new File(current.path);
        WallpaperFeed.Item info=WallpaperSubscription.localItem(host,file);
        String fit=info==null || info.design==null ? "cover" : info.design.fit;
        title=current.title.replaceFirst(" #\\d+$","").replaceFirst("^(《[^》]+》)先导视觉图$","$1");
        meta=PosterSlots.number(index+1)+" / "+PosterSlots.number(list.size());
        if(info!=null && info.width>0 && info.height>0) meta+="      "+info.width+" × "+info.height;
        if(current.video) meta+=info!=null && info.audio?"      有声视频":"      视频";
        String key=WallpaperThumbnailCache.key(file,null);
        int start=first(),chosen=index-start;
        for(int i=0;i<count();i++) {
            Entry e=list.get(start+i);
            covers[i]=WallpaperFrames.peek(WallpaperThumbnailCache.key(new File(e.path),null));
        }
        WallpaperFrames.show(host,preview,file,key,current.video,covers[chosen],bitmap->{
            if(closed || token!=artRevision) return;
            hero=bitmap; heroPath=current.path; heroFit=fit;
            invalidate();
        });
        for(int delta=0;delta<count();delta++) {
            int i=(chosen+delta)%count();
            if(covers[i]!=null) continue;
            Entry item=list.get(start+i);
            work.execute(()->{
                if(token!=artRevision) return;
                Bitmap image=WallpaperFrames.cover(host.getApplicationContext(),new File(item.path),item.video);
                if(image==null || token!=artRevision) return;
                post(()->{
                    if(closed || token!=artRevision) return;
                    covers[i]=image;
                    if(i==chosen && !current.path.equals(heroPath)) {
                        hero=image; heroPath=current.path; heroFit=fit;
                    }
                    invalidate();
                });
            });
        }
        describe();
    }

    private void describe() {
        String label;
        if (zone==Zone.STRIP && !entries().isEmpty()) {
            label=title+"，编辑预设";
        } else label=(library.at(tab).id.isEmpty()?"新建预设 ":"编辑预设 ")+PosterSlots.number(tab+1)+"，"+library.at(tab).name;
        setContentDescription(label);
        invalidate();
    }

    private void chooseTab(int next) {
        zone=Zone.TABS;
        tab=next;
        if(next<SLOTS && next!=slot) {
            lastPath[slot]=currentPath();
            pages.shift(this,next>slot);
            slot=next;
            index=WallpaperPresets.find(entries(),lastPath[slot]);
            frame();
        }
        else describe();
    }

    private void step(int delta) {
        if(entries().isEmpty()) return;
        zone=Zone.STRIP;
        index=Math.floorMod(index+delta,entries().size());
        frame();
    }

    private void edit() {
        if (editor!=null || library==null || closed) return;
        ++artRevision;
        preview.cancel();
        WallpaperPresetEditor dialog=new WallpaperPresetEditor(host,library,slot,currentPath());
        editor=dialog;
        dialog.setOnDismissListener(d->{
            if(closed || editor!=dialog) return;
            editor=null;
            press.cancel();
            requestFocus();
            if(dialog.result!=null) {
                library=dialog.result;
                index=WallpaperPresets.find(entries(),dialog.anchor);
                tab=slot;
                if(entries().isEmpty()) zone=Zone.TABS;
                host.onWallpaperPresetsSaved(library);
            }
            if(dirty) load(currentPath());
            frame();
        });
        dialog.show();
    }

    private void activateTab(int i) {
        chooseTab(i);
        edit();
    }

    private void navigate(int dx,int dy) {
        if (dy<0) { zone=Zone.TABS; tab=slot; }
        else if (dy>0) { if (!entries().isEmpty()) zone=Zone.STRIP; }
        else if (zone==Zone.STRIP) { step(dx); return; }
        else { chooseTab(Math.max(0,Math.min(SLOTS-1,tab+dx))); return; }
        describe();
    }

    void goBack() {
        if(editor!=null) editor.onBackPressed();
        else owner.leaveStudio(slot,currentPath());
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if(!focused) press.cancel();
    }

    boolean key(KeyEvent event) {
        int k=event.getKeyCode();
        boolean enter=k==KeyEvent.KEYCODE_DPAD_CENTER || k==KeyEvent.KEYCODE_ENTER || k==KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean back=k==KeyEvent.KEYCODE_BACK || k==KeyEvent.KEYCODE_ESCAPE;
        int dx=k==KeyEvent.KEYCODE_DPAD_LEFT?-1:k==KeyEvent.KEYCODE_DPAD_RIGHT?1:0;
        int dy=k==KeyEvent.KEYCODE_DPAD_UP?-1:k==KeyEvent.KEYCODE_DPAD_DOWN?1:0;
        int num=k-KeyEvent.KEYCODE_0-1;
        boolean digit=num>=0 && num<SLOTS;
        if(!enter && !back && k!=KeyEvent.KEYCODE_MENU && !digit && dx==0 && dy==0) return false;
        if(event.isCanceled() || closed || editor!=null || library==null && !back) {
            press.cancel(); return true;
        }
        if(event.getAction()==KeyEvent.ACTION_DOWN) {
            if(dx!=0 || dy!=0 || digit) {
                press.cancel();
                if(event.getRepeatCount()%3!=0) return true;
                if(digit) chooseTab(num);
                else {
                    playSoundEffect(dx<0?SoundEffectConstants.NAVIGATION_LEFT:dx>0?SoundEffectConstants.NAVIGATION_RIGHT:
                            dy<0?SoundEffectConstants.NAVIGATION_UP:SoundEffectConstants.NAVIGATION_DOWN);
                    navigate(dx,dy);
                }
            } else press.begin(event,zone);
        } else if(press.finish(event,zone)) {
            if(back) goBack();
            else if(k==KeyEvent.KEYCODE_MENU) edit();
            else performClick();
        }
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        if(closed || editor!=null || library==null) return true;
        if(zone==Zone.TABS) activateTab(tab);
        else edit();
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if(event.getAction()!=MotionEvent.ACTION_UP || library==null || editor!=null || closed) return true;
        float x=event.getX()*1920f/getWidth(),y=event.getY()*1080f/getHeight();
        if(y<169) {
            if(x<375) goBack();
            else for(int i=0;i<tabBounds.length;i++) if(tabBounds[i].contains(x,y)) { activateTab(i); break; }
        } else if(y>795 && !entries().isEmpty()) {
            if(x<92) step(-1);
            else if(x>1828) step(1);
            else for(int i=0;i<count();i++) if(tiles[i].contains(x,y)) {
                int next=first()+i;
                boolean openEditor=zone==Zone.STRIP && next==index;
                zone=Zone.STRIP;
                index=next;
                frame();
                if(openEditor) performClick();
                break;
            }
        }
        return true;
    }

    private void image(Canvas c,Bitmap b,float l,float t,float r,float bottom,boolean fit) {
        if(b==null || b.isRecycled()) return;
        float x=(l+r)/2,y=(t+bottom)/2;
        float sx=(r-l)/b.getWidth(),sy=(bottom-t)/b.getHeight(),s=fit?Math.min(sx,sy):Math.max(sx,sy);
        float w=s*b.getWidth()/2,h=s*b.getHeight()/2;
        box.set(x-w,y-h,x+w,y+h);
        pen.fill(Color.WHITE);
        c.drawBitmap(b,null,box,pen.brush);
    }

    private void drawArt(Canvas c) {
        if(hero!=null && !hero.isRecycled()) {
            boolean paper="paper".equals(heroFit);
            boolean keep=paper || "contain".equals(heroFit);
            if(paper) c.drawColor(0xfffdfbf7);
            else if(keep) {
                image(c,hero,0,0,1920,1080,false);
                c.drawColor(0xb3051020);
            }
            image(c,hero,0,0,1920,paper?823:1080,keep);
        }
        pen.fill(Color.WHITE);
        pen.brush.setShader(shade);
        c.drawRect(0,0,1920,1080,pen.brush);
        if(entries().isEmpty()) c.drawColor(0x600a172a);
    }

    private String tabLabel(Playlist preset) {
        String name=WallpaperPresets.brief(preset.name);
        return "自选壁纸".equals(name) ? preset.entries.size()+" 项" : name;
    }

    private void drawTop(Canvas c) {
        pen.icon(c,"left",110,91,41,WHITE);
        pen.text(c,"壁纸预设",149,90,44,WHITE,2,271,false,true);
        float total=0;
        for(int i=0;i<SLOTS;i++) {
            String id=library.at(i).id;
            String name=tabLabel(library.at(i));
            int maxWidth=zone==Zone.TABS && tab==i?405:238;
            int w=id.isEmpty()?119:Math.min(maxWidth,142+34*name.codePointCount(0,name.length()));
            tabBounds[i].set(0,52,w,131);
            total+=w+(i>0?17:0);
        }
        float x=1110-total/2;
        for(int i=0;i<SLOTS;i++) {
            Playlist preset=library.at(i);
            RectF bounds=tabBounds[i];
            bounds.offsetTo(x,52);
            boolean hot=zone==Zone.TABS && tab==i;
            if (hot) pen.mark(c,x,53,bounds.width()-6,78,PAPER,PosterRibbon.SKY);
            else if (slot==i) pen.box(c,x+16,128,bounds.right-16,132,2,WHITE);
            pen.text(c,PosterSlots.number(i+1),x+18,91,35,hot?0xff214f80:slot==i?WHITE:0xffb9dcfe,
                    2,52,false,!hot);
            if(preset.id.isEmpty()) pen.icon(c,"plus",x+86,91,30,hot?INK:SOFT);
            else {
                pen.text(c,tabLabel(preset),x+78,91,34,hot?INK:WHITE,slot==i || hot?2:1,bounds.width()-(hot?131:94),false,!hot);
                if(hot) pen.icon(c,"rename",bounds.right-27,91,29,INK);
            }
            x=bounds.right+17;
        }
    }

    private void drawCaption(Canvas c) {
        pen.text(c,title,title.startsWith("《")?75:100,entries().isEmpty()?908:678,62,WHITE,2,1700,false,true);
        if(!entries().isEmpty()) pen.text(c,meta,101,756,33,SOFT,1,1700,false,true);
    }

    private void drawStrip(Canvas c) {
        int n=count();
        float start=(1920f-327*n-(n-1)*20)/2;
        if(entries().size()>1) {
            pen.icon(c,"left",44,912,38,WHITE);
            pen.icon(c,"right",1876,912,38,WHITE);
        }
        for(int i=0;i<n;i++) {
            float x=start+i*347;
            RectF tile=tiles[i];
            tile.set(x,820,x+327,1004);
            int item=first()+i;
            Entry entry=entries().get(item);
            boolean here=item==index;
            c.save();
            clip.rewind();
            clip.addRoundRect(tile,9,9,Path.Direction.CW);
            c.clipPath(clip);
            c.drawColor(0xff1a2c43);
            Bitmap b=covers[i];
            if(b==null && entry.path.equals(heroPath)) b=hero;
            image(c,b,tile.left,tile.top,tile.right,tile.bottom,false);
            if(entry.video) badges.right(c,tile.right-11,tile.top+11,1.79f,WallpaperBadges.Media.PLAY,1);
            if(!here) c.drawColor(0x4b071528);
            c.restore();
            if(here && zone==Zone.STRIP)
                pen.outline(c,tile.left-6,tile.top-6,tile.right+6,tile.bottom+6,14,6,PAPER);
        }
    }

    @Override protected void onDraw(Canvas c) {
        c.save();
        c.scale(getWidth()/1920f,getHeight()/1080f);
        if(library==null) { c.restore(); return; }
        if(hero==null && entries().isEmpty()) c.drawColor(0xff102137);
        drawArt(c);
        drawTop(c);
        pages.content(c);
        drawCaption(c);
        if(!entries().isEmpty()) drawStrip(c);
        c.restore();
    }
}
