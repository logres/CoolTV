package com.gathin.tvhome;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static com.gathin.tvhome.PosterStyle.INK;
import static com.gathin.tvhome.PosterStyle.WHITE;

/** Shared TV surface for resource lists and the icon contact sheet. Each action has a real target. */
final class LibraryBrowser extends Dialog {
    interface Sample { void draw(Canvas canvas,PosterPaint pen,float left,float cy,float width,int ink); }

    static final class Action {
        final String label,glyph;
        final Runnable click;
        final Boolean toggle;
        Action(String label,String glyph,Runnable click) { this(label,glyph,null,click); }
        Action(String label,boolean toggle,Runnable click) { this(label,"",toggle,click); }
        Action(String label,String glyph,Boolean toggle,Runnable click) {
            this.label=label; this.glyph=glyph; this.toggle=toggle; this.click=click;
        }
        int width() {
            if (toggle!=null) return Math.max(304,148+label.length()*37);
            return Math.max(176,96+label.length()*39);
        }
    }

    static final class Item {
        final String key,name,meta;
        final Sample sample;
        final boolean active;
        final Runnable open;
        boolean leadingCover;
        Item withCover() { leadingCover=true; return this; }
        final List<Action> actions;
        Item(String key,String name,String meta,boolean active,Sample sample,Runnable open,Action... controls) {
            this.key=key; this.name=name; this.meta=meta; this.sample=sample; this.active=active;
            this.open=open; actions=Arrays.asList(controls);
        }
    }

    static final class Page {
        final String title,summary,empty;
        final List<Action> tools=new ArrayList<>();
        final List<Item> rows=new ArrayList<>();
        final Runnable up;
        final int columns;
        Page(String title,String summary,String empty,Runnable up) { this(title,summary,empty,up,1); }
        Page(String title,String summary,String empty,Runnable up,int columns) {
            this.title=title; this.summary=summary; this.up=up; this.empty=empty; this.columns=columns;
        }
        int limit() { return columns==1?4:columns*3; }
    }

    private final Surface surface;
    private final RemotePress press=new RemotePress();
    private final PageMotion motion=new PageMotion();
    private Page page;
    private int cursor,option,start,tool;
    private boolean header;

    LibraryBrowser(Activity owner) {
        super(owner,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w=getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.getDecorView().setSystemUiVisibility(5894);
        PageMotion.dialog(w,false);
        surface=new Surface(owner);
        setContentView(surface);
    }

    void display(Page next,String preferred,int direction) {
        press.cancel();
        boolean refresh=direction==0 && page!=null;
        if (refresh && preferred==null && !page.rows.isEmpty()) preferred=page.rows.get(cursor).key;
        cursor=refresh?Math.min(cursor,Math.max(0,next.rows.size()-1)):0;
        for (int i=0;i<next.rows.size();i++) if (next.rows.get(i).key.equals(preferred)) cursor=i;
        page=next;
        setTitle(page.title);
        if (!refresh) { option=0; tool=0; }
        if (!page.rows.isEmpty()) option=Math.min(option,page.rows.get(cursor).actions.size());
        tool=Math.min(tool,Math.max(0,page.tools.size()-1));
        header=!page.tools.isEmpty() && (page.rows.isEmpty() || refresh && header);
        start=page.columns==1?Math.max(0,Math.min(refresh?start:cursor,Math.max(0,page.rows.size()-4))):cursor/page.limit()*page.limit();
        if (isShowing() && direction!=0) motion.shift(surface,direction>0);
        update();
    }

    void repaint() { surface.postInvalidateOnAnimation(); }
    @Override public void show() {
        super.show();
        getWindow().setLayout(-1,-1);
        update();
    }
    @Override protected void onStop() { motion.stop(); super.onStop(); }
    @Override public void onBackPressed() {
        if (page.up!=null) page.up.run(); else dismiss();
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) press.cancel();
    }

    private void update() {
        if (!header && !page.rows.isEmpty()) {
            if (page.columns==1) start=Math.min(cursor,Math.max(start,cursor-3));
            else start=cursor/page.limit()*page.limit();
        }
        surface.bind();
    }

    private void move(int dx,int dy) {
        if (header) {
            if (dy>0 && !page.rows.isEmpty()) header=false;
            else tool=Math.max(0,Math.min(page.tools.size()-1,tool+dx));
        } else if (!page.rows.isEmpty()) {
            int cols=page.columns;
            if (dy<0 && cursor<cols) {
                if (!page.tools.isEmpty()) { header=true; tool=0; }
            } else if (dy!=0) {
                if (dy<0 || (cursor/cols+1)*cols<page.rows.size())
                    cursor=Math.min(page.rows.size()-1,Math.max(0,cursor+dy*cols));
                option=Math.min(option,page.rows.get(cursor).actions.size());
            } else if (cols>1) {
                int next=cursor+dx;
                if (next>=0 && next<page.rows.size()) cursor=next;
            } else option=Math.max(0,Math.min(page.rows.get(cursor).actions.size(),option+dx));
        }
        update();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int k=event.getKeyCode();
        int dx=k==KeyEvent.KEYCODE_DPAD_LEFT?-1:k==KeyEvent.KEYCODE_DPAD_RIGHT?1:0;
        int dy=k==KeyEvent.KEYCODE_DPAD_UP?-1:k==KeyEvent.KEYCODE_DPAD_DOWN?1:0;
        boolean ok=k==KeyEvent.KEYCODE_DPAD_CENTER || k==KeyEvent.KEYCODE_ENTER || k==KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (!ok && dx==0 && dy==0 && k!=KeyEvent.KEYCODE_MENU) return super.dispatchKeyEvent(event);
        if (event.isCanceled()) { press.cancel(); return true; }
        if (ok) {
            View target=surface.focus;
            if (target==null) return true;
            if (event.getAction()==KeyEvent.ACTION_DOWN) press.begin(event,target);
            else if (press.finish(event,target)) target.performClick();
        } else if (event.getAction()==KeyEvent.ACTION_DOWN) {
            press.cancel();
            if (k==KeyEvent.KEYCODE_MENU) {
                if (!page.tools.isEmpty()) { header=true; tool=0; update(); }
            } else {
                surface.playSoundEffect(dx<0?SoundEffectConstants.NAVIGATION_LEFT:dx>0?SoundEffectConstants.NAVIGATION_RIGHT:
                        dy>0?SoundEffectConstants.NAVIGATION_DOWN:SoundEffectConstants.NAVIGATION_UP);
                move(dx,dy);
            }
        }
        return true;
    }

    private final class Surface extends FrameLayout {
        private final PosterPaint pen;
        private final List<View> targets=new ArrayList<>();
        private final LinearGradient shade=new LinearGradient(0,0,1700,1050,0xff1b3049,0xff0a101e,Shader.TileMode.CLAMP);
        private View focus;
        private int used;

        Surface(Activity context) {
            super(context);
            pen=new PosterPaint(context);
            setWillNotDraw(false);
        }

        private void target(int x,int y,int w,int h,String name,boolean on,Runnable action) {
            if (used==targets.size()) {
                View v=new View(getContext());
                v.setFocusable(true); v.setFocusableInTouchMode(true);
                v.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
                addView(v); targets.add(v);
            }
            View v=targets.get(used++);
            v.setVisibility(VISIBLE);
            v.setTag(new int[]{x,y,x+w,y+h});
            v.setContentDescription(name);
            v.setOnClickListener(clicked->{ if (isShowing()) action.run(); });
            v.setSelected(on);
            if (on) focus=v;
        }

        private int left() {
            int x=1813;
            for (Action a:page.tools) x-=a.width()+22;
            return x+22;
        }

        private int cut(Item item) {
            int x=1794;
            for (Action a:item.actions) x-=a.width()+15;
            return x;
        }

        void bind() {
            used=0; focus=null;
            target(60,60,91,109,"返回",false,LibraryBrowser.this::onBackPressed);
            int x=left();
            for (int i=0;i<page.tools.size();i++) {
                Action a=page.tools.get(i);
                target(x,69,a.width(),93,description(a),header && tool==i,a.click);
                x+=a.width()+22;
            }
            for (int i=start;i<Math.min(start+page.limit(),page.rows.size());i++) {
                Item item=page.rows.get(i);
                boolean chosen=!header && cursor==i;
                String label=item.name+"，"+item.meta+(item.active?"，使用中":"");
                int slot=i-start;
                if (page.columns>1) {
                    target(98+slot%6*288,229+slot/6*262,272,244,label,chosen,item.open);
                    continue;
                }
                int y=229+slot*192;
                int end=cut(item);
                target(100,y,end-100,174,label,chosen && option==0,item.open);
                for (int j=0;j<item.actions.size();j++) {
                    Action a=item.actions.get(j);
                    target(end+15,y+32,a.width(),109,description(a),chosen && option==j+1,a.click);
                    end+=a.width()+15;
                }
            }
            for (int i=used;i<targets.size();i++) targets.get(i).setVisibility(GONE);
            if (focus!=null) focus.requestFocus();
            requestLayout();
            invalidate();
        }

        private String description(Action action) {
            return action.label+(action.toggle==null?"":action.toggle?"，已开启":"，已关闭");
        }

        @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
            for (int i=0;i<used;i++) {
                View v=targets.get(i);
                int[] p=(int[])v.getTag();
                v.layout(p[0]*getWidth()/1920,p[1]*getHeight()/1080,p[2]*getWidth()/1920,p[3]*getHeight()/1080);
            }
        }

        private void action(Canvas c,Action a,int x,int y,boolean on) {
            int w=a.width(),fg=on?INK:WHITE;
            if (on) pen.mark(c,x+7,y-43,w-13,86,PosterRibbon.PAPER,PosterRibbon.SKY);
            else pen.box(c,x,y-42,x+w,y+42,17,0x16ffffff);
            if (a.toggle!=null) {
                pen.text(c,a.label,x+28,y,36,fg,2,w-134,false,false);
                pen.box(c,x+w-103,y-22,x+w-25,y+22,22,a.toggle?(on?0xff226291:0xff86ddca):0xff52667e);
                pen.fill(a.toggle&&!on?INK:WHITE);
                c.drawCircle(a.toggle?x+w-48:x+w-80,y,16,pen.brush);
            } else {
                boolean icon=!a.glyph.isEmpty();
                if (icon) pen.icon(c,a.glyph,x+45,y,37,on?INK:PosterRibbon.SKY);
                pen.text(c,a.label,x+w/2f+(icon?22:0),y,36,fg,on?2:1,w-(icon?88:22),true,false);
            }
        }

        private void row(Canvas c,Item item,int i) {
            boolean on=!header && cursor==i && option==0;
            int y=316+(i-start)*192,cut=cut(item);
            int fg=on?INK:WHITE;
            if (on) {
                pen.box(c,100,y-85,cut,y+85,23,PosterRibbon.PAPER);
                pen.box(c,115,y-40,122,y+40,4,0xff397cad);
            } else pen.box(c,100,y-85,cut,y+85,23,0x13ffffff);
            int x=154;
            if (item.leadingCover) {
                pen.box(c,x-10,y-63,x+214,y+63,12,0x29091325);
                if (item.sample!=null) item.sample.draw(c,pen,x-10,y,224,fg);
                else pen.icon(c,"gallery",x+102,y,62,fg);
                x+=248;
            }
            int span=cut-306;
            int titleWidth=item.leadingCover?cut-x-92:item.sample==null?cut-251:Math.min(610,span/2+60);
            if (item.active) {
                pen.icon(c,"tick",179,y-27,39,on?0xff116857:0xff89e2c9);
                pen.text(c,item.name,213,y-27,46,fg,2,titleWidth-62,false,false);
            } else pen.text(c,item.name,x,y-27,46,fg,2,titleWidth,false,false);
            pen.text(c,item.meta,x,y+34,32,on?0xff364e63:0xffb6cbe1,1,
                    item.sample==null || item.leadingCover?titleWidth:titleWidth+10,false,false);
            if (item.sample!=null && !item.leadingCover) {
                float l=177+titleWidth;
                item.sample.draw(c,pen,l,y,cut-l-112,fg);
            }
            pen.icon(c,"right",cut-53,y,36,on?0xff365876:0xff9ab6cf);
            int pos=cut+15;
            for (int k=0;k<item.actions.size();k++) {
                Action a=item.actions.get(k);
                action(c,a,pos,y,!header && cursor==i && option==k+1);
                pos+=a.width()+15;
            }
        }

        private void tile(Canvas c,Item item,int i) {
            int slot=i-start,x=234+slot%6*288,y=328+slot/6*262;
            boolean on=!header && cursor==i;
            if (on) {
                pen.box(c,x-132,y-94,x+132,y+142,22,0x24ffffff);
                pen.outline(c,x-132,y-94,x+132,y+142,22,4,0xffb9e3ff);
                pen.mark(c,x-106,y+77,214,59,PosterRibbon.PAPER,PosterRibbon.SKY);
            }
            if (item.sample!=null) item.sample.draw(c,pen,x-80,y-4,160,WHITE);
            pen.text(c,item.name,x,y+106,34,on?INK:WHITE,on?2:1,on?195:252,true,false);
        }

        @Override protected void onDraw(Canvas c) {
            if (page==null) return;
            c.save();
            c.scale(getWidth()/1920f,getHeight()/1080f);
            pen.fill(Color.WHITE);
            pen.brush.setShader(shade);
            c.drawRect(0,0,1920,1080,pen.brush);
            pen.brush.setShader(null);
            motion.content(c);
            pen.icon(c,"left",104,105,43,PosterRibbon.SKY);
            int x=left();
            pen.text(c,page.title,166,96,57,WHITE,2,x-203,false,false);
            pen.text(c,page.summary,166,162,32,0xffb9cee4,1,x-192,false,false);
            for (int i=0;i<page.tools.size();i++) {
                Action a=page.tools.get(i);
                action(c,a,x,116,header && tool==i);
                x+=a.width()+22;
            }
            if (page.rows.isEmpty()) pen.text(c,page.empty,960,551,43,0xffcedcef,1,1260,true,false);
            for (int i=start;i<Math.min(start+page.limit(),page.rows.size());i++) {
                if (page.columns>1) tile(c,page.rows.get(i),i); else row(c,page.rows.get(i),i);
            }
            if (page.rows.size()>page.limit()) {
                float fraction=(float)page.limit()/page.rows.size();
                float track=Math.max(64,745*fraction);
                float offset=(745-track)*Math.min(1f,(float)start/(page.rows.size()-page.limit()));
                pen.box(c,1846,237,1851,982,3,0x30ffffff);
                pen.box(c,1845,237+offset,1852,237+offset+track,4,PosterRibbon.SKY);
            }
            c.restore();
        }
    }
}
