package com.gathin.tvhome;

import java.util.Locale;

/** Shared by offline imports and unindexed artwork. Analyse one downsampled frame, never a running stream. */
final class PosterSample {
    static final int W=80, H=45;
    private static final class Window {
        double count, sum, squares, edges, dim, peak;
        void add(double y,double detail,double weight) {
            count+=weight;
            sum+=weight*y;
            squares+=weight*y*y;
            edges+=weight*detail;
            if(y<.58) dim+=weight;
            peak=Math.max(peak,y);
        }
        double average() { return sum/count; }
        double score() {
            double deviation=Math.sqrt(Math.max(0,squares/count-average()*average()));
            return edges/count*1.9 + deviation*.7 + (.5-Math.abs(average()-.5))*.11;
        }
    }

    static WallpaperDesign recommend(int[] rgb, boolean video) {
        return recommend(rgb,video,"cover",16/9.0);
    }

    static WallpaperDesign recommend(int[] rgb,boolean video,String fit,double aspect) {
        if (rgb==null || rgb.length!=W*H || !(aspect>0)) return null;
        double linearSum=0;
        int highlights=0;
        Window[] regions={new Window(),new Window(),new Window(),new Window()};
        int[] palette=new int[512],red=new int[512],green=new int[512],blue=new int[512];
        int border=0, white=0;
        double[] grey=new double[rgb.length];
        for (int y=0;y<H;y++) for(int x=0;x<W;x++) {
            int i=y*W+x, c=rgb[i], r=c>>16&255, g=c>>8&255, b=c&255;
            double opacity=(c>>>24)/255.0;
            double l=grey[i]=opacity*(.2126*r+.7152*g+.0722*b)/255;
            double light=PosterStyle.luminance(c)*opacity;
            linearSum+=light;
            if(light>=.65) highlights++;
            int max=Math.max(r,Math.max(g,b)),min=Math.min(r,Math.min(g,b));
            if (x<2 || x>=W-2 || y<2 || y>=H-2) {border++; if (opacity>.95 && min>242) white++;}
            if (opacity>.8 && max-min>=42 && l>.18 && l<.83) {
                int bucket=((r>>5)<<6)+((g>>5)<<3)+(b>>5);
                palette[bucket]++;red[bucket]+=r;green[bucket]+=g;blue[bucket]+=b;
            }
        }
        // Score the visible crop including the lower action row, not just the average behind the clock.
        double scaleX=aspect*H/W, scaleY=1/scaleX;
        boolean contain="contain".equals(fit);
        scaleX=contain?Math.min(1,scaleX):Math.max(1,scaleX);
        scaleY=contain?Math.min(1,scaleY):Math.max(1,scaleY);
        double[] screen=new double[grey.length];
        for (int y=0;y<H;y++) for(int x=0;x<W;x++) {
            int sx=(int)Math.floor((x+.5-W/2.0)/scaleX+W/2.0);
            int sy=(int)Math.floor((y+.5-H/2.0)/scaleY+H/2.0);
            int i=y*W+x;
            double l=screen[i]=sx>=0 && sy>=0 && sx<W && sy<H ? grey[sy*W+sx] : .12;
            double detail=(x>0?Math.abs(l-screen[i-1]):0)+(y>0?Math.abs(l-screen[i-W]):0);
            if (y>=3 && y<42) {
                double weight=y>=38?2.5:1;
                if (x>=4 && x<21) regions[0].add(l,detail,weight);
                if (x>=59 && x<76) regions[1].add(l,detail,weight);
            }
            if (y>=37 && y<43 && x>=4 && x<76) {
                regions[2].add(l,detail,x<36?1.6:.8);
                regions[3].add(l,detail,x>43?1.6:.8);
            }
        }
        boolean paper=!video && !contain && white>border*.93;
        int choice=0;
        double best=Double.MAX_VALUE;
        for(int i=0;i<(paper?2:4);i++){
            double score=regions[i].score()+(i>1?.048:0);
            if (score<best) {choice=i;best=score;}
        }
        Window area=regions[choice];
        boolean dark=paper || area.average()>.71 && area.dim<area.count*.08;
        int bucket=0;
        for(int i=1;i<palette.length;i++) if(palette[i]>palette[bucket]) bucket=i;
        int n=palette[bucket];
        String accent=n>=10?String.format(Locale.ROOT,"#%02X%02X%02X",red[bucket]/n,green[bucket]/n,blue[bucket]/n)
                : dark ? "#28476F" : "#7197D5";
        if(dark && !paper && n>=10 && PosterStyle.luminance(Integer.parseInt(accent.substring(1),16))>.30)
            accent=String.format(Locale.ROOT,"#%02X%02X%02X",red[bucket]/n/2,green[bucket]/n/2,blue[bucket]/n/2);
        double contrast=dark?1-area.average():area.average();
        int shade=paper || !dark && area.peak<.34 ? 0 : (int)Math.min(84,27+Math.round(contrast*48+best*28));
        double exposure=(linearSum+.13*highlights)/rgb.length;
        int tone=exposure>=.64?85:exposure>=.46?90:exposure>=.30?95:100;
        return WallpaperDesign.automatic(choice,!dark,accent,shade,paper?"paper":fit,tone);
    }
}
