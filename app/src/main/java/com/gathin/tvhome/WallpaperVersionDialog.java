package com.gathin.tvhome;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;

/** Silent, reversible version preview for the playing wallpaper. */
final class WallpaperVersionDialog extends Dialog {
    private final MainActivity host;
    private final WallpaperVersions group;
    private final String selected;
    private final Surface board;
    private final RemotePress press=new RemotePress();
    private int index;
    private boolean closed;
    Entry result;

    WallpaperVersionDialog(MainActivity host,WallpaperVersions group,String start) {
        super(host,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        this.host=host;
        this.group=group;
        this.selected=start;
        index=Math.max(0,group.index(start));
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window=getWindow();
        PageMotion.dialog(window,false);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.getDecorView().setSystemUiVisibility(5894);
        setTitle("切换版本");
        board=new Surface();
        setContentView(board);
    }

    @Override public void show() {
        super.show();
        getWindow().setLayout(-1,-1);
        board.requestFocus();
        step(0);
    }

    @Override public void dismiss() {
        if(closed) return;
        closed=true;
        press.cancel();
        board.rail.clear();
        board.preview.clear();
        super.dismiss();
    }

    private String action() {
        return selected.equals(group.entry(index).path)?"":"选用";
    }

    private void step(int delta) {
        if(closed) return;
        index=group.step(index,delta);
        Entry entry=group.entry(index);
        board.preview.show(entry,group.cacheKey(index));
        board.rail.show(group,index,group.index(selected));
        board.setContentDescription(entry.title+"，"+group.label(index)+"，版本 "+(index+1)+" / "+group.size()
                +"，确定"+(action().isEmpty()?"返回":action()));
        board.invalidate();
    }

    private void accept() {
        if(closed) return;
        Entry entry=group.entry(index);
        if(!entry.path.equals(selected)) {
            if(!group.available(host,index)) {
                Toast.makeText(host,"这个版本已不可用",Toast.LENGTH_SHORT).show();
                dismiss();
                return;
            }
            result=entry;
        }
        dismiss();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code=event.getKeyCode();
        if(host.wallpaperMenu(event,this)) { press.cancel(); return true; }
        boolean back=code==KeyEvent.KEYCODE_BACK || code==KeyEvent.KEYCODE_ESCAPE;
        boolean ok=code==KeyEvent.KEYCODE_DPAD_CENTER || code==KeyEvent.KEYCODE_ENTER ||
                code==KeyEvent.KEYCODE_NUMPAD_ENTER;
        int delta=code==KeyEvent.KEYCODE_DPAD_LEFT || code==KeyEvent.KEYCODE_DPAD_UP?-1:
                code==KeyEvent.KEYCODE_DPAD_RIGHT || code==KeyEvent.KEYCODE_DPAD_DOWN?1:0;
        if(!back && !ok && delta==0) return super.dispatchKeyEvent(event);
        if(closed || event.isCanceled() || !board.hasWindowFocus()) { press.cancel(); return true; }
        if(delta!=0) {
            if(event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()%4==0) {
                press.cancel();
                step(delta);
            }
        } else if(!press.begin(event,this) && press.finish(event,this)) {
            if(back) dismiss(); else accept();
        }
        return true;
    }

    private final class Surface extends FrameLayout {
        private final PosterPaint pen=new PosterPaint(host);
        private final PresetPreview preview=new PresetPreview(this);
        private final RectF area=new RectF();
        private final LinearGradient fade=new LinearGradient(0,715,0,1080,0x00070e1b,0xe0071121,Shader.TileMode.CLAMP);
        private final WallpaperVersionRail rail=new WallpaperVersionRail(this);

        Surface() {
            super(host);
            setWillNotDraw(false);
            setFocusable(true);
            setFocusableInTouchMode(true);
            setClickable(true);
            preview.expanded(true);
            addView(preview,new FrameLayout.LayoutParams(-1,-1));
        }

        @Override public void onWindowFocusChanged(boolean focused) {
            super.onWindowFocusChanged(focused);
            if(!focused) press.cancel();
            if(!closed) preview.suspend(!focused);
        }

        @Override protected void onDraw(Canvas c) {
            if(preview.getAlpha()>0) { c.drawColor(Color.BLACK); return; }
            c.drawColor(Color.BLACK);
            Bitmap last=preview.poster!=null?preview.poster:WallpaperFrames.peek(group.cacheKey(index));
            if(last==null || last.isRecycled()) return;
            float scale=Math.min((float)getWidth()/last.getWidth(),(float)getHeight()/last.getHeight());
            float w=scale*last.getWidth(),h=scale*last.getHeight();
            float x=(getWidth()-w)/2,y=(getHeight()-h)/2;
            area.set(x,y,x+w,y+h);
            pen.fill(PosterStyle.WHITE);
            c.drawBitmap(last,null,area,pen.brush);
        }

        @Override protected void dispatchDraw(Canvas c) {
            super.dispatchDraw(c);
            c.save();
            c.scale(getWidth()/1920f,getHeight()/1080f);
            int white=PosterStyle.WHITE;
            pen.fill(white);
            pen.brush.setShader(fade);
            c.drawRect(0,715,1920,1080,pen.brush);
            rail.draw(c,pen,preview);
            WallpaperFeed.Item item=group.at(index);
            pen.text(c,item.label(),95,958,50,white,2,1260,false,true);
            WallpaperVersionRail.actions(c,pen,action());
            c.restore();
        }

        @Override public boolean performClick() { super.performClick(); accept(); return true; }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if(event.getActionMasked()==MotionEvent.ACTION_UP) {
                float x=event.getX()*1920/getWidth(),y=event.getY()*1080/getHeight();
                if(rail.contains(x,y)) step(rail.delta(y));
                else if(WallpaperVersionRail.backHit(x,y,action())) dismiss();
                else if(WallpaperVersionRail.actionHit(x,y,action())) performClick();
                else if(y<850) step(x<960?-1:1);
            }
            return true;
        }
    }
}
