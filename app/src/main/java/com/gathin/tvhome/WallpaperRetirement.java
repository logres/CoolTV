package com.gathin.tvhome;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/** Only subscription-owned files with a committed retirement record can be reclaimed. */
final class WallpaperRetirement {
    static final long GRACE_MS = 7L * 24 * 60 * 60 * 1000;
    final JSONObject history=new JSONObject();
    final TreeMap<String,Long> eligible=new TreeMap<>();
    final Set<String> live=new HashSet<>();
    final Set<String> pins;
    final File folder;
    long bytes, protectedBytes, next=Long.MAX_VALUE;

    private static boolean owned(String name) {
        return name.startsWith("oss-") && WallpaperFeed.managed(name);
    }

    WallpaperRetirement(File folder,List<WallpaperFeed.Item> before,List<WallpaperFeed.Item> after,
                        Set<String> pins,JSONObject previous,long now) throws Exception {
        this.folder=folder;
        this.pins=pins;
        if(!folder.getAbsoluteFile().equals(folder.getCanonicalFile())) throw new IOException("Invalid cache path");
        for(WallpaperFeed.Item item:after) {
            if(item.imported || item.subscribed)
                live.add(item.original.isEmpty()?item.name():item.original);
        }
        JSONObject candidates=new JSONObject(previous.toString());
        // Also pick up pre-upgrade opt-outs still in the index. Never use the download date.
        for(List<WallpaperFeed.Item> entries:java.util.Arrays.asList(before,after)) {
            for(WallpaperFeed.Item item:entries) {
                if(item.imported || !item.original.isEmpty()) continue;
                String name=item.name();
                if(!live.contains(name) && !candidates.has(name)) candidates.put(name,now);
            }
        }
        for(Iterator<String> it=candidates.keys();it.hasNext();) {
            String name=it.next();
            if(!owned(name) || live.contains(name)) continue;
            File f=new File(folder,name);
            if(Files.isSymbolicLink(f.toPath()) || !f.isFile()) continue;
            long start=candidates.optLong(name,now);
            if(start<=0 || start>now) start=now;
            history.put(name,start);
            if(pins.contains(name)) {
                protectedBytes+=f.length();
                continue;
            }
            eligible.put(name,f.length());
            bytes+=f.length();
            next=Math.min(next,start+GRACE_MS);
        }
    }

    String fingerprint() throws Exception {
        return OssWallpaperSource.digest(eligible.toString());
    }

    long clear(long now,boolean manual) throws Exception {
        long reclaimed=0;
        for(String name:eligible.keySet()) {
            if(!manual && now-history.getLong(name)<GRACE_MS) continue;
            File f=new File(folder,name);
            try {
                if(!f.isFile() || Files.isSymbolicLink(f.toPath()) || f.length()!=eligible.get(name)
                        || !f.getAbsoluteFile().equals(f.getCanonicalFile())) continue;
                if(Files.deleteIfExists(f.toPath())) {
                    reclaimed+=eligible.get(name);
                    history.remove(name);
                }
            } catch(IOException | SecurityException retryLater) { /* Keep the timestamp for retry. */ }
        }
        return reclaimed;
    }
}
