package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** Reflow only the visible thumbnails. A new key starts at the last drawn positions. */
final class PresetMotion {
    private static final float LIFT=1.045f;
    private static final int SLIDE_MS=140, LIFT_MS=128, DROP_MS=132;
    private final float[] dx,dy,priorX,priorY;
    private long slideAt,scaleAt,scrollAt;
    private int scaled=-1;
    private float left,scale=1,startScale=1,targetScale=1,scrollStart;
    float offset;

    PresetMotion(int page) {
        dx=new float[page]; dy=new float[page];
        priorX=new float[page]; priorY=new float[page];
    }

    void reset() {
        left=offset=0;
        scaled=-1;
        scale=startScale=targetScale=1;
    }

    void lift(View view) {
        reset();
        scaleAt=SystemClock.uptimeMillis();
        targetScale=LIFT;
        if(!EdgeMotion.allowed(view)) scale=LIFT;
    }

    void drop(View view,int index) {
        scaled=index;
        startScale=scale;
        targetScale=1;
        scaleAt=SystemClock.uptimeMillis();
        if(!EdgeMotion.allowed(view)) reset();
    }

    void scroll(View view,int rows) {
        left=0;
        if(!EdgeMotion.allowed(view) || Math.abs(rows)!=1) { offset=0; return; }
        scrollAt=SystemClock.uptimeMillis();
        offset=scrollStart=Math.max(-1,Math.min(1,offset+rows));
    }

    void insert(View view,int from,int to,RectF[] tiles,int columns) {
        shift(view,from,to,tiles,columns);
    }

    // No tile inherits the removed artwork. A tile entering from outside the
    // visible page gets the same short horizontal step as a wrapping neighbor.
    void closeGap(View view,int from,RectF[] tiles,int columns) {
        shift(view,from,tiles.length,tiles,columns);
    }

    private void shift(View view,int from,int to,RectF[] tiles,int columns) {
        if(!EdgeMotion.allowed(view)) { left=0; return; }
        // Each destination inherits its item's current visual position, including
        // the displacement of any interrupted animation.
        for(int i=0;i<tiles.length;i++) {
            priorX[i]=dx[i]*left;
            priorY[i]=dy[i]*left;
        }
        for(int i=0;i<tiles.length;i++) {
            int old=i==to?from:i>=from && i<to?i+1:i>to && i<=from?i-1:i;
            if(old>=tiles.length || (Math.abs(old-i)==1 && old/columns!=i/columns)) {
                // A wrapping neighbor enters from the near edge instead of crossing the row.
                dx[i]=old<i?-58:58;
                dy[i]=0;
            } else {
                dx[i]=tiles[old].left-tiles[i].left+priorX[old];
                dy[i]=tiles[old].top-tiles[i].top+priorY[old];
            }
        }
        slideAt=SystemClock.uptimeMillis();
        left=1;
    }

    private static float remaining(long elapsed,int duration) {
        float t=Math.max(0,1-elapsed/(float)duration);
        return t*t*t;
    }

    void frame(View view) {
        if(left==0 && offset==0 && scale==targetScale) return;
        long now=SystemClock.uptimeMillis();
        if(offset!=0) offset=scrollStart*remaining(now-scrollAt,SLIDE_MS);
        if(left>0) left=remaining(now-slideAt,SLIDE_MS);
        if(scale!=targetScale) {
            float rest=remaining(now-scaleAt,scaled<0?LIFT_MS:DROP_MS);
            scale=targetScale+(startScale-targetScale)*rest;
        }
        if(left>0 || offset!=0 || scale!=targetScale) view.postInvalidateOnAnimation();
    }

    void transform(Canvas c,int i,RectF tile,boolean held) {
        if(left>0) c.translate(dx[i]*left,dy[i]*left);
        if((held || i==scaled) && scale!=1) c.scale(scale,scale,tile.centerX(),tile.centerY());
    }
}
