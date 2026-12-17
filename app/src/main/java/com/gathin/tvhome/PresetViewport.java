package com.gathin.tvhome;

/** The editor paints in a 1920 by 1080 design grid. Round each edge once, before layout. */
final class PresetViewport {
    static final int LEFT=950, TOP=291, RIGHT=1840, BOTTOM=792, RADIUS=12;
    int left,top,right,bottom;

    void set(int w,int h,boolean full) {
        left=full?0:Math.round(w*LEFT/1920f);
        top=full?0:Math.round(h*TOP/1080f);
        right=full?w:Math.round(w*RIGHT/1920f);
        bottom=full?h:Math.round(h*BOTTOM/1080f);
    }

    int width() { return right-left; }
    int height() { return bottom-top; }
}
