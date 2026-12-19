package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** Reflow only the visible thumbnails. A new key starts at the last drawn positions. */
final class PresetMotion {
    private static final float LIFT=1.022f;
    private static final int SLIDE_MS=140, LIFT_MS=128, DROP_MS=132;
    private final float[] dx,dy,priorX,priorY;
    private long slideAt,scaleAt,scrollAt;
    private int scaled=-1;
    private float left,scale=1,startScale=1,targetScale=1,scrollStart;
    float offset;

    // The model changes immediately on confirmation. Only a drawing finishes the trip.
    private long swipeAt;
    private int swipeRow=-1,swipeMs,slideMs=SLIDE_MS;
    private boolean open,exiting,closingGap;
    private float extent,startExtent,departure,hint,lag,startLag,focus=1;
    private int returning=-1,renumberAt;
    private float progress=1;
    private long returnAt;
    private float returnFrom,returnRest,returnAlpha=1;

    void reveal(View view,int row) {
        if(row<0 ? !open : open && row==swipeRow) return;
        if(row>=0 && (row!=swipeRow || exiting)) extent=lag=0;
        if(row>=0) swipeRow=row;
        open=row>=0;
        exiting=false;
        startExtent=extent;
        startLag=lag;
        departure=hint=0;
        swipeAt=SystemClock.uptimeMillis();
        float distance=Math.min(1,Math.abs((open?1:0)-extent));
        swipeMs=Math.max(68,Math.round((open?215:178)*(float)Math.sqrt(distance)));
        if(!EdgeMotion.allowed(view)) {
            extent=lag=open?1:0;
            if(!open) swipeRow=-1;
            swipeAt=-1;
        }
        view.invalidate();
    }

    boolean dismissRow(View view) {
        open=false;
        if(swipeRow<0 || !EdgeMotion.allowed(view)) { clearSwipe(); return false; }
        startExtent=extent;
        swipeAt=SystemClock.uptimeMillis();
        swipeMs=146+Math.round(20*Math.min(1,extent));
        exiting=true;
        hint=0;
        return true;
    }

    private void clearSwipe() {
        swipeRow=-1;
        open=exiting=false;
        startExtent=extent=departure=hint=lag=startLag=0;
    }

    private void advanceSwipe(View view,long now) {
        if(swipeRow<0 || swipeAt<0) return;
        long elapsed=now-swipeAt;
        float t=Math.min(1,elapsed/(float)swipeMs);
        if(exiting) {
            // An early second press carries the row's momentum through the exit.
            departure=t*(startExtent<.9f?.61f+.39f*t:.24f+.76f*t);
            if(t>=1) { clearSwipe(); return; }
        } else {
            float to=open?1:0;
            float peak=to+(to-startExtent)*(open?.024f:.009f);
            float trail=to+(startLag-to)*(open?.095f:.076f);
            if(t<.76f) {
                float f=1-t/.76f;
                extent=peak+(startExtent-peak)*f*f*f;
                lag=trail+(startLag-trail)*f*f*f;
            } else {
                float f=(1-t)/.24f;
                extent=to+(peak-to)*f*f;
                lag=to+(trail-to)*f*f;
            }
            boolean cue=open && startExtent<.5f && elapsed<309;
            if(cue && elapsed>124) hint=(float)Math.sin(Math.PI*(elapsed-124)/185f);
            if(t>=1 && !cue) {
                hint=0;
                swipeAt=-1;
                if(!open) clearSwipe();
                return;
            }
        }
        view.postInvalidateOnAnimation();
    }

    float extent(int position) { return position==swipeRow && !exiting ? extent : 0; }
    float cue() { return hint; }
    float trail() { return extent-lag; }
    boolean exiting() { return exiting; }
    float departure() { return departure; }
    float departingExtent() { return startExtent; }
    float focus() { return focus; }
    float countScale() {
        if(!closingGap && returning<0) return 1;
        return progress<.68f?.86f+.20f*(progress/.68f):1+.06f*(1-progress)/.32f;
    }
    int previousNumber(int position) {
        if(position<renumberAt || progress>=.87f) return position+1;
        if(closingGap) return position+2;
        return returning>=0?position:position+1;
    }
    float progress() { return progress; }
    float opacity(int slot) { return returning==slot?returnAlpha:1; }

    private void finishReturn() {
        returning=-1;
        returnRest=0;
        returnAlpha=1;
    }

    PresetMotion(int page) {
        dx=new float[page]; dy=new float[page];
        priorX=new float[page]; priorY=new float[page];
    }

    void reset() {
        clearSwipe();
        settleRows();
        offset=0;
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

    private void settleRows() {
        finishReturn();
        left=0;
        closingGap=false;
        progress=focus=1;
        slideMs=SLIDE_MS;
    }

    void scroll(View view,int rows) {
        settleRows();
        if(!EdgeMotion.allowed(view) || Math.abs(rows)!=1) { offset=0; return; }
        scrollAt=SystemClock.uptimeMillis();
        offset=scrollStart=Math.max(-1,Math.min(1,offset+rows));
    }

    void insert(View view,int from,int to,RectF[] tiles,int columns) {
        shift(view,from,to,tiles,columns);
    }

    // On the last page the list can gain a row at the top. Keep the rows
    // below the removed item still and slide the preceding ones down instead.
    void closeGap(View view,int from,RectF[] tiles,boolean shiftedUp) {
        shift(view,from,shiftedUp?-1:tiles.length,tiles,1);
        if(!exiting || left==0) return;
        // Wait until the old card is almost clear before lighting the next one.
        slideAt=swipeAt+swipeMs-23;
        slideMs=157;
        closingGap=true;
        renumberAt=swipeRow;
        progress=focus=0;
    }

    void restore(View view,int slot,int position,RectF[] tiles,int topChange) {
        if(topChange<0 || topChange>1) { reset(); return; }
        boolean reverse=exiting && swipeRow==position;
        float travel=reverse?-departure*tiles[slot].width()*1.11f:-279;
        float pull=reverse?startExtent:0;
        clearSwipe();
        shift(view,topChange>0?-1:tiles.length,slot,tiles,1);
        if(left==0) return;
        dx[slot]=dy[slot]=0;
        slideMs=166;
        returning=slot;
        renumberAt=position+1;
        progress=0;
        returnAt=slideAt+(reverse?0:107);
        returnFrom=travel;
        returnRest=1;
        returnAlpha=reverse?1:0;
        if(reverse) {
            swipeRow=position;
            open=true;
            extent=lag=pull;
            reveal(view,-1);
        }
    }

    private void shift(View view,int from,int to,RectF[] tiles,int columns) {
        if(!EdgeMotion.allowed(view)) { settleRows(); return; }
        // Each destination inherits its item's current visual position, including
        // the displacement of any interrupted animation.
        for(int i=0;i<tiles.length;i++) {
            priorX[i]=horizontal(i);
            priorY[i]=vertical(i);
        }
        settleRows();
        for(int i=0;i<tiles.length;i++) {
            int old=i==to?from:i>=from && i<to?i+1:i>to && i<=from?i-1:i;
            if(columns==1 && (old<0 || old>=tiles.length)) {
                dx[i]=0;
                dy[i]=(old-i)*(tiles[1].top-tiles[0].top);
            } else if(old>=tiles.length || (columns>1 && Math.abs(old-i)==1 && old/columns!=i/columns)) {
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
        float t=Math.max(0,1-Math.max(0,elapsed)/(float)duration);
        return t*t*t;
    }

    void frame(View view) {
        long now=SystemClock.uptimeMillis();
        advanceSwipe(view,now);
        if(left==0 && offset==0 && scale==targetScale && returning<0) return;
        if(offset!=0) offset=scrollStart*remaining(now-scrollAt,SLIDE_MS);
        if(left>0) {
            left=remaining(now-slideAt,slideMs);
            progress=Math.min(1,Math.max(0,now-slideAt)/(float)slideMs);
            if(closingGap) focus=1-remaining(now-slideAt,115);
        }
        if(returning>=0) {
            returnRest=remaining(now-returnAt,181);
            returnAlpha=Math.max(returnAlpha,1-remaining(now-returnAt,119));
            if(returnRest==0) finishReturn();
        }
        if(scale!=targetScale) {
            float rest=remaining(now-scaleAt,scaled<0?LIFT_MS:DROP_MS);
            scale=targetScale+(startScale-targetScale)*rest;
        }
        if(left>0 || offset!=0 || scale!=targetScale || returning>=0) view.postInvalidateOnAnimation();
    }

    float horizontal(int i) {
        return dx[i]*left+(i==returning?returnFrom*returnRest:0);
    }

    float vertical(int i) { return dy[i]*left; }

    void transform(Canvas c,int i,RectF tile,boolean held) {
        if(left>0 || i==returning) c.translate(horizontal(i),vertical(i));
        if((held || i==scaled) && scale!=1) c.scale(scale,scale,tile.centerX(),tile.centerY());
    }
}
