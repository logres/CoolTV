package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.widget.FrameLayout;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.gathin.tvhome.PosterStyle.INK;
import static com.gathin.tvhome.PosterStyle.WHITE;

/** The focusable cells show only launchable apps. Native artwork loads off the input thread. */
final class AppIconBoard extends FrameLayout {
    static final int PACK=-2, RESOURCES=-1;
    private static final int COLS=6, PAGE=COLS*3;
    private final PosterPaint pen;
    private final View[] cells=new View[PAGE];
    private final View pack,resources;
    private final PosterIcon[] icons=new PosterIcon[PAGE];
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final LinearGradient shade=new LinearGradient(0,0,1920,1080,0xf11a304a,0xf5081020,Shader.TileMode.CLAMP);
    private final RemotePress press=new RemotePress();
    private final java.util.function.IntConsumer select;
    private CloudIconSubscription.Snapshot state;
    private List<AllAppsActivity.AppEntry> apps=Collections.emptyList();
    private int cursor,first;
    private volatile int generation;
    private boolean loaded;

    AppIconBoard(Context context,java.util.function.IntConsumer onSelect) {
        super(context);
        pen=new PosterPaint(context);
        select=onSelect;
        setWillNotDraw(false);
        pack=target(PACK);
        resources=target(RESOURCES);
        resources.setContentDescription("外部资源");
        for (int i=0;i<PAGE;i++) cells[i]=target(i);
        state=CloudIconSubscription.snapshot(context);
        update();
        Context app=context.getApplicationContext();
        io.execute(()->{
            List<AllAppsActivity.AppEntry> list=AllAppsActivity.launchable(app);
            CloudIconSubscription.Snapshot snapshot=CloudIconSubscription.ready(app);
            // Put apps with a choice first. Keep positions stable while the user edits.
            list.sort(java.util.Comparator.comparingInt(a->
                    snapshot.plan.picks.containsKey(a.pkg) ? 0 :
                    snapshot.localPack().containsKey(a.pkg) || snapshot.cloudPack().containsKey(a.pkg)
                            || BuiltinAppIcons.find(app,a.pkg,a.label)!=null ? 1 : 2));
            post(()->{
                if (io.isShutdown()) return;
                apps=list;
                loaded=true;
                if (apps.isEmpty()) cursor=PACK;
                refresh();
            });
        });
    }

    private View target(int slot) {
        View v=new View(getContext());
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);
        v.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        v.setOnClickListener(view->{
            int index=slot<0 ? slot : first+slot;
            if (index>=apps.size()) return;
            moveTo(index);
            select.accept(index);
        });
        addView(v);
        return v;
    }

    List<AllAppsActivity.AppEntry> apps() { return apps; }
    void dispose() { ++generation; io.shutdownNow(); }
    void cancel() { press.cancel(); }

    void refresh() {
        if (io.isShutdown()) return;
        state=CloudIconSubscription.snapshot(getContext());
        pack.setContentDescription("整套使用，"+IconPlan.label(state.plan.mode));
        renderPage(false);
    }

    private void renderPage(boolean clear) {
        int token=++generation;
        if (clear) java.util.Arrays.fill(icons,null);
        update();
        int start=first,end=Math.min(first+PAGE,apps.size());
        CloudIconSubscription.Snapshot snapshot=state;
        Context app=getContext().getApplicationContext();
        List<AllAppsActivity.AppEntry> list=apps;
        if (start>=end) return;
        io.execute(()->{
            for (int i=start;i<end && token==generation;i++) {
                int slot=i-start;
                AllAppsActivity.AppEntry a=list.get(i);
                PosterIcon art=PosterIcon.resolve(app,snapshot,a.pkg,a.label,()->null);
                post(()->{
                    if (token!=generation) return;
                    icons[slot]=art;
                    postInvalidateOnAnimation();
                });
            }
        });
    }

    private void update() {
        for (int i=0;i<PAGE;i++) {
            boolean visible=first+i<apps.size();
            cells[i].setVisibility(visible ? VISIBLE : GONE);
            if (visible) {
                AllAppsActivity.AppEntry a=apps.get(first+i);
                String pick=state.plan.chosen(a.pkg);
                cells[i].setContentDescription(BuiltinAppIcons.friendlyName(a.pkg,a.label)+"，"+IconPlan.label(pick));
            }
        }
        View focus=focused();
        if (focus!=null) focus.requestFocus();
        invalidate();
    }

    private View focused() {
        return cursor==PACK ? pack : cursor==RESOURCES ? resources : cursor<apps.size() ? cells[cursor-first] : null;
    }

    private void moveTo(int next) {
        if (next==cursor) return;
        press.cancel();
        cursor=next;
        if (next>=0 && next/PAGE*PAGE!=first) {
            first=next/PAGE*PAGE;
            renderPage(true);
        } else update();
    }

    boolean key(KeyEvent event) {
        int k=event.getKeyCode();
        boolean ok=k==KeyEvent.KEYCODE_ENTER || k==KeyEvent.KEYCODE_DPAD_CENTER || k==KeyEvent.KEYCODE_NUMPAD_ENTER;
        int dx=k==KeyEvent.KEYCODE_DPAD_LEFT?-1:k==KeyEvent.KEYCODE_DPAD_RIGHT?1:0;
        int dy=k==KeyEvent.KEYCODE_DPAD_UP?-1:k==KeyEvent.KEYCODE_DPAD_DOWN?1:0;
        if (!ok && dx==0 && dy==0 && k!=KeyEvent.KEYCODE_MENU) return false;
        if (event.isCanceled()) { press.cancel(); return true; }
        if (ok) {
            View focus=focused();
            if (focus==null) return true;
            if (event.getAction()==KeyEvent.ACTION_DOWN) press.begin(event,focus);
            else if (press.finish(event,focus)) focus.performClick();
            return true;
        }
        if (event.getAction()!=KeyEvent.ACTION_DOWN) return true;
        press.cancel();
        int next=cursor;
        if (k==KeyEvent.KEYCODE_MENU) next=PACK;
        else if (cursor<0) {
            if (dx!=0) next=dx>0 ? RESOURCES : PACK;
            if (dy>0 && !apps.isEmpty()) next=Math.min(first+(cursor==PACK?3:5),apps.size()-1);
        } else if (!apps.isEmpty()) {
            if (dx!=0 && cursor%COLS+dx>=0 && cursor%COLS+dx<COLS) next=Math.min(cursor+dx,apps.size()-1);
            if (dy<0) next=cursor<COLS ? (cursor<4?PACK:RESOURCES) : cursor-COLS;
            if (dy>0 && (cursor/COLS+1)*COLS<apps.size()) next=Math.min(cursor+COLS,apps.size()-1);
        }
        if (cursor!=next) {
            playSoundEffect(dx<0?SoundEffectConstants.NAVIGATION_LEFT:dx>0?SoundEffectConstants.NAVIGATION_RIGHT:
                    dy>0?SoundEffectConstants.NAVIGATION_DOWN:SoundEffectConstants.NAVIGATION_UP);
            moveTo(next);
        }
        return true;
    }

    private void place(View v,int x,int y,int w,int h) {
        v.layout(x*getWidth()/1920,y*getHeight()/1080,(x+w)*getWidth()/1920,(y+h)*getHeight()/1080);
    }

    @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
        place(pack,1024,70,458,94);
        place(resources,1510,70,308,94);
        for (int i=0;i<PAGE;i++) place(cells[i],100+i%COLS*288,230+i/COLS*262,272,244);
    }

    private void action(Canvas c,int index,int x,int width,String glyph,String label) {
        boolean on=cursor==index;
        if (on) pen.mark(c,x+9,71,width-12,90,PosterRibbon.PAPER,PosterRibbon.SKY);
        else pen.box(c,x,73,x+width,159,16,0x1affffff);
        pen.icon(c,glyph,x+51,116,39,on?INK:PosterRibbon.SKY);
        pen.text(c,label,x+93,116,38,on?INK:WHITE,2,width-113,false,false);
    }

    @Override protected void onDraw(Canvas c) {
        c.save();
        c.scale(getWidth()/1920f,getHeight()/1080f);
        pen.fill(Color.WHITE);
        pen.brush.setShader(shade);
        c.drawRect(0,0,1920,1080,pen.brush);
        pen.brush.setShader(null);
        pen.text(c,"应用图标",111,113,60,WHITE,2,300,false,false);
        if (apps.size()>PAGE) pen.text(c,(first/PAGE+1)+" / "+((apps.size()+PAGE-1)/PAGE),410,119,35,0xffa9c4dc,1,201,false,false);
        action(c,PACK,1024,458,"stack","整套使用    "+IconPlan.label(state.plan.mode));
        action(c,RESOURCES,1510,308,"folder","外部资源");
        pen.box(c,109,198,1815,200,1,0x3effffff);
        if (loaded && apps.isEmpty()) pen.text(c,"暂无可显示的应用",960,540,45,WHITE,1,780,true,false);
        for (int i=0;i<PAGE && first+i<apps.size();i++) {
            int x=236+i%COLS*288,y=327+i/COLS*262;
            AllAppsActivity.AppEntry a=apps.get(first+i);
            boolean on=cursor==first+i;
            if (on) {
                pen.box(c,x-133,y-96,x+133,y+145,25,0x28ffffff);
                pen.outline(c,x-133,y-96,x+133,y+145,25,4,0xffb8e2ff);
                pen.mark(c,x-105,y+79,213,60,PosterRibbon.PAPER,PosterRibbon.SKY);
            }
            if (icons[i]!=null) icons[i].draw(c,x,y-4,on?147:128,WHITE);
            else pen.icon(c,"artwork",x,y-4,76,0x6affffff);
            if (!IconPlan.FOLLOW.equals(state.plan.chosen(a.pkg))) {
                pen.box(c,x+76,y-83,x+114,y-45,19,0xff97e6d2);
                pen.icon(c,"tick",x+95,y-64,23,INK);
            }
            pen.text(c,BuiltinAppIcons.friendlyName(a.pkg,a.label),x,y+109,35,on?INK:WHITE,on?2:1,on?193:254,true,false);
        }
        c.restore();
    }
}
