package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import com.gathin.tvhome.WallpaperFeed.Item;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;
import com.gathin.tvhome.WallpaperPlaylistStore.Playlist;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONObject;

/** Explicit edition upgrades in one OSS work. A normal opt-out never edits a local preset. */
final class WallpaperReplacements {
    private WallpaperReplacements() {}

    static final class Change {
        final Item from,to;
        final Entry target;
        Change(Item from,Item to,File file) {
            this.from=from;
            this.to=to;
            target=new Entry(file.getAbsolutePath(),to.label(),to.video());
        }
    }

    static Map<String,Change> resolve(JSONObject works,String scope,List<Item> index,File folder,
                                      Set<String> hidden) throws Exception {
        Map<String,Change> result=new HashMap<>();
        Map<String,Item> targets=new HashMap<>();
        Map<String,Item> unique=null;
        for(Item item:index) {
            if(!item.imported && item.sourceScope.equals(scope) && item.subscribed)
                targets.put(LocalWallpapers.id(item),item);
        }
        for(Item old:index) {
            if(old.imported || old.subscribed || !old.sourceScope.equals(scope)
                    || hidden.contains(LocalWallpapers.id(old))) continue;
            JSONObject work=works.optJSONObject(old.catalogId());
            JSONObject rules=work==null?null:work.optJSONObject("replacements");
            if(rules==null || !(rules.opt(old.variantId()) instanceof String)) continue;
            String id=rules.optString(old.variantId());
            Item next=targets.get(old.workId()+"/"+id);
            if(next==null || next.video()!=old.video() || !old.workId().equals(next.workId())
                    || hidden.contains(LocalWallpapers.id(next))) continue;
            if(unique==null) unique=WallpaperWorks.localItems(index,folder);
            File before=old.local(folder),after=next.local(folder);
            if(WallpaperWorks.localItem(unique,before)!=old || WallpaperWorks.localItem(unique,after)!=next) continue;
            result.put(before.getAbsolutePath(),new Change(old,next,after));
        }
        return result;
    }

    static int update(List<Playlist> lists,Map<String,Change> rules) {
        int count=0;
        for(int i=0;i<lists.size();i++) {
            Playlist list=lists.get(i);
            if(list.number<=0) continue;
            List<Entry> changed=null;
            for(int j=0;j<list.entries.size();j++) {
                Change change=rules.get(list.entries.get(j).path);
                if(change==null) continue;
                if(changed==null) changed=new ArrayList<>(list.entries);
                changed.set(j,change.target);
                count++;
            }
            if(changed!=null) lists.set(i,list.withEntries(changed));
        }
        return count;
    }

    // Both file references and version choices live in one editor. Idempotent on retry.
    static void apply(Context context,Map<String,Change> rules) throws Exception {
        if(rules.isEmpty()) return;
        SharedPreferences local=PosterSlots.prefs(context);
        SharedPreferences.Editor edit=local.edit();
        List<Playlist> lists=WallpaperPlaylistStore.readJson(local.getString(WallpaperPlaylistStore.LIST_KEY,"[]"));
        int count=update(lists,rules);
        if(count>0) edit.putString(WallpaperPlaylistStore.LIST_KEY,WallpaperPlaylistStore.toJson(lists));
        boolean changed=FixedWallpaper.redirect(local,edit,rules);
        Map<String,Object> choices=PosterSlots.choices(context);
        String image=PosterSlots.imageChoice(context);
        String video=local.getString("active_video","");
        for(Map.Entry<String,Change> rule:rules.entrySet()) {
            Change change=rule.getValue();
            if(change.from.variantId().equals(choices.get(change.from.preferenceKey()))) {
                edit.putString(change.to.preferenceKey(),change.to.variantId());
                changed=true;
            }
            if(change.target.video && rule.getKey().equals(video)) {
                edit.putString("active_video",change.target.path);
                edit.putString("video_title_"+new File(change.target.path).getName(),change.target.title);
                changed=true;
            } else if(!change.target.video && new File(rule.getKey()).getName().equals(image)) {
                edit.putString(Config.WALLPAPER_CHOICE_KEY,new File(change.target.path).getName());
                changed=true;
            }
        }
        if(!changed && count==0) return;
        if(!edit.commit()) throw new WallpaperFeed.Failure("等待更新本地版本");
        android.util.Log.i("TvHome.Subscription","replaced preset entries="+count+" other references="+changed);
    }
}
