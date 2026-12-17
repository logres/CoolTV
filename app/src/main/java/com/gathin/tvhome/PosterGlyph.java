package com.gathin.tvhome;

/** Accept a foreground silhouette only when its backing is unambiguous.
 * Photographs and complex edge-to-edge icons keep the app-supplied artwork. */
final class PosterGlyph {
    static int[] silhouette(int[] pixels, int side, boolean monochrome) {
        if (side < 12 || pixels.length != side*side) return null;
        int n = pixels.length, depth = Math.max(2,side/14), rim = 0, empty = 0;
        int[] border = new int[n];
        long r=0,g=0,b=0;
        for (int i=0; i<n; i++) {
            int x = i%side, y = i/side;
            if (x >= depth && x < side-depth && y >= depth && y < side-depth) continue;
            int c = pixels[i];
            if ((c >>> 24) < 35) { empty++; continue; }
            border[rim++] = c;
            r += c >> 16 & 255; g += c >> 8 & 255; b += c & 255;
        }
        boolean transparent = monochrome || empty > (empty+rim)*.89;
        int red=0, green=0, blue=0;
        if (!transparent) {
            if (rim < (empty+rim)*.7 || rim == 0) return null;
            red=(int)(r/rim); green=(int)(g/rim); blue=(int)(b/rim);
            int consistent=0;
            for (int i=0;i<rim;i++) if (difference(border[i],red,green,blue) < 22) consistent++;
            if (consistent < .93*rim) return null;
        }
        int[] mask = new int[n];
        int strong = 0, left=side, top=side, right=0, bottom=0;
        for (int i=0; i<n; i++) {
            int c=pixels[i], alpha=c>>>24;
            if (!transparent) alpha = alpha * Math.max(0, Math.min(255, (difference(c,red,green,blue)-20)*4))/255;
            mask[i] = alpha<<24 | 0xffffff;
            if (alpha >= 145) {
                strong++;
                left=Math.min(left,i%side); right=Math.max(right,i%side);
                top=Math.min(top,i/side); bottom=Math.max(bottom,i/side);
            }
        }
        if (monochrome && strong>0) return mask;
        int area=(right-left+1)*(bottom-top+1);
        if (strong<n*.08 || strong>n*.71 || strong>area*.84 || strong < area*.18) return null;
        return mask;
    }

    private static int difference(int color, int r, int g, int b) {
        return Math.max(Math.abs((color>>16 & 255)-r),
               Math.max(Math.abs((color>>8 & 255)-g),Math.abs((color & 255)-b)));
    }
}
