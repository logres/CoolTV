package com.gathin.tvhome;

import android.content.Context;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** A stable, source-scoped set of playable alternatives for a single work. */
final class WallpaperVersions {
    private final List<WallpaperFeed.Item> items=new ArrayList<>();
    private final List<Entry> entries=new ArrayList<>();

    void add(WallpaperFeed.Item item,File file) {
        String path=file.getAbsolutePath();
        if(index(path)>=0) return;
        items.add(item);
        entries.add(new Entry(path,item.label(),item.video()));
    }

    static final int WINDOW=3;

    int size() { return entries.size(); }
    int firstVisible(int focus) {
        return Math.max(0,Math.min(focus-1,size()-WINDOW));
    }

    // The saved choice and the preview cursor are independent.
    static String action(Entry saved,Entry preview) {
        if(saved==null) return "加入";
        return saved.path.equals(preview.path)?"":"选用";
    }

    String cacheKey(int i) {
        WallpaperFeed.Item item=at(i);
        File file=new File(entry(i).path);
        return item.stamp>0 ? WallpaperThumbnailCache.localKey(file,item.size,item.stamp)
                : WallpaperThumbnailCache.key(file,null);
    }

    String caption(int i) {
        String label=at(i).variantLabel.trim();
        return label.isEmpty()?(entry(i).video?"视频":"图片")+" "+PosterSlots.number(i+1):label;
    }
    int step(int index,int delta) { return Math.floorMod(index+delta,size()); }
    WallpaperFeed.Item at(int index) { return items.get(index); }
    Entry entry(int index) { return entries.get(index); }

    int index(String path) {
        for(int i=0;i<size();i++) if(entry(i).path.equals(path)) return i;
        return -1;
    }

    int position(List<Entry> queue) {
        for(int i=0;i<queue.size();i++) if(index(queue.get(i).path)>=0) return i;
        return -1;
    }

    // A type filter may surface a video even if the default edition is a still.
    Entry matching(Entry current,int type) {
        if(type==0 || current.video==(type==2)) return current;
        for(Entry e:entries) if(e.video==(type==2)) return e;
        return null;
    }

    /** Changing a cover in place invalidates the visible page even when its scroll offset did not move. */
    boolean bindGallery(List<Entry> cells,Entry chosen,int type) {
        int cell=position(cells);
        if(cell<0 || index(chosen.path)<0) return false;
        Entry match=matching(chosen,type);
        if(match==null || cells.get(cell).path.equals(match.path)) return false;
        cells.set(cell,match);
        return true;
    }

    boolean replace(List<Entry> queue,String from,String to) {
        int next=index(to),pos=position(queue);
        if(next<0 || pos<0 || !from.equals(queue.get(pos).path)) return false;
        queue.set(pos,entry(next));
        return true;
    }

    boolean available(Context context,int index) {
        WallpaperFeed.Item live=WallpaperSubscription.localItem(context,new File(entry(index).path));
        return at(index).same(live) && live.subscribed &&
                !LocalWallpapers.removed(context).contains(LocalWallpapers.id(live));
    }

    String label(int index) {
        WallpaperFeed.Item item=at(index);
        String label=item.variantLabel.trim();
        String type=item.video()?"视频":"图片";
        return label.isEmpty() || label.equals(type)?type:label+"   "+type;
    }
}
