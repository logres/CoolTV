package com.gathin.tvhome;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** One switching menu for both the quick sidebar and the preset editor. */
final class PlaylistEditor {
    interface Change { boolean apply(int seconds,boolean shuffle); }
    private static final String[] LABELS={"手动","每 15 秒","每 1 分钟","每 5 分钟","每 30 分钟"};
    private PlaylistEditor() {}

    static String interval(int seconds) { return LABELS[index(seconds)]; }

    private static int index(int seconds) {
        if(seconds==0) return 0;
        int[] values=WallpaperPlaylistStore.INTERVAL_OPTIONS_SECONDS;
        for(int i=0;i<values.length;i++) if(values[i]==seconds) return i+1;
        return 3;
    }

    static int step(int seconds,int direction) {
        return seconds(Math.floorMod(index(seconds)+direction,LABELS.length));
    }

    static int seconds(int choice) {
        return choice==0?0:WallpaperPlaylistStore.INTERVAL_OPTIONS_SECONDS[choice-1];
    }

    static WallpaperMenu choices(int seconds) {
        List<WallpaperMenu.Row> rows=new ArrayList<>();
        int selected=index(seconds);
        for(int i=0;i<LABELS.length;i++)
            rows.add(WallpaperMenu.choice(i==0?"hand":"clock",LABELS[i],i==selected));
        return new WallpaperMenu("切换方式",selected,-1,rows);
    }

    static void page(WallpaperSheet sheet, int number, int seconds, boolean shuffle, Change change) {
        render(sheet,number,seconds,shuffle,change,0);
    }

    private static void render(WallpaperSheet sheet,int number,int seconds,boolean shuffle,
                               Change change,int focus) {
        WallpaperMenu menu=new WallpaperMenu("轮换设置  "+PosterSlots.number(number),focus,-1,Arrays.asList(
                new WallpaperMenu.Row(shuffle?"shuffle":"forward","播放顺序",shuffle?"随机":"顺序"),
                WallpaperMenu.link(seconds==0?"hand":"clock","切换方式",interval(seconds))));
        sheet.page(menu,null,which->{
            if(which==0) {
                if(change.apply(seconds,!shuffle)) render(sheet,number,seconds,!shuffle,change,0);
                return;
            }
            sheet.push(choices(seconds),i->{
                int next=seconds(i);
                boolean ok=seconds==next || change.apply(next,shuffle);
                render(sheet,number,ok?next:seconds,shuffle,change,1);
            });
        });
    }
}
