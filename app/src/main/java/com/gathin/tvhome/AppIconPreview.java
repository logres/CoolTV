package com.gathin.tvhome;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.KeyEvent;
import android.view.View;
import java.util.List;

/** A read-only close-up. Moving between glyphs cannot change the selected library. */
final class AppIconPreview extends Dialog {
    private final List<IconResources.Glyph> glyphs;
    private final View surface;
    private int index;

    AppIconPreview(Activity host,List<IconResources.Glyph> glyphs,int initial) {
        super(host,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        this.glyphs=glyphs;
        index=initial;
        getWindow().setBackgroundDrawable(new ColorDrawable(0xff101b2d));
        getWindow().getDecorView().setSystemUiVisibility(5894);
        PageMotion.dialog(getWindow(),true);
        PosterPaint pen=new PosterPaint(host);
        surface=new View(host) {
            @Override protected void onDraw(Canvas c) {
                IconResources.Glyph glyph=glyphs.get(index);
                c.save();
                c.scale(getWidth()/1920f,getHeight()/1080f);
                pen.text(c,glyph.label,186,150,57,Color.WHITE,2,1200,false,false);
                pen.textEnd(c,(index+1)+" / "+glyphs.size(),1730,150,39,0xffc4d8ea,1,281);
                pen.box(c,185,245,941,916,32,PosterRibbon.PAPER);
                pen.box(c,977,245,1733,916,32,0xff203754);
                glyph.icon.draw(c,563,580,394,PosterStyle.INK);
                glyph.icon.draw(c,1355,580,394,Color.WHITE);
                if (index>0) pen.icon(c,"left",108,580,52,PosterRibbon.SKY);
                if (index+1<glyphs.size()) pen.icon(c,"right",1812,580,52,PosterRibbon.SKY);
                c.restore();
            }
        };
        surface.setOnClickListener(v->dismiss());
        surface.setContentDescription(glyphs.get(index).label);
        setContentView(surface);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int k=event.getKeyCode();
        int d=k==KeyEvent.KEYCODE_DPAD_LEFT?-1:k==KeyEvent.KEYCODE_DPAD_RIGHT?1:0;
        if (d!=0) {
            if (event.getAction()==KeyEvent.ACTION_DOWN) {
                index=Math.min(glyphs.size()-1,Math.max(0,index+d));
                surface.setContentDescription(glyphs.get(index).label);
                surface.invalidate();
            }
            return true;
        }
        if (k==KeyEvent.KEYCODE_DPAD_CENTER || k==KeyEvent.KEYCODE_ENTER || k==KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled()) dismiss();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
