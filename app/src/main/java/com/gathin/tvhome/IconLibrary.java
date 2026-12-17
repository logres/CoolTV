package com.gathin.tvhome;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Stable, distinct identities across local imports and multiple catalogs in a paired OSS repository. */
final class IconLibrary {
    static final String DIRECTORY=OssWallpaperSource.PREFIX+"icons/";
    static final String EXTENSION=".coolicons";
    // Single, readable file stem. Never interpolate an arbitrary repository key into a private path.
    private static final Pattern NAME=Pattern.compile("[A-Za-z0-9一-鿿][A-Za-z0-9一-鿿 _-]{0,31}");

    static boolean validName(String name) {
        return name!=null && NAME.matcher(name).matches() && !name.endsWith(" ");
    }

    static boolean local(String id) { return family(id,IconPlan.LOCAL); }
    static boolean web(String id) { return id!=null && id.matches("https@[0-9a-f]{64}"); }
    static boolean online(String id) { return web(id) || remote(id); }
    static boolean remote(String id) {
        return family(id,IconPlan.OSS) || id!=null && id.startsWith("oss@") && id.length()>=68
                && id.substring(4,68).matches("[0-9a-f]{64}") && family(id,id.substring(0,68));
    }
    private static boolean family(String id,String family) {
        return family.equals(id) || id!=null && id.startsWith(family+":") && validName(id.substring(family.length()+1));
    }

    static String name(String id) {
        int colon=id.indexOf(':');
        return colon<0?"":id.substring(colon+1);
    }

    static String offline(String remote) {
        if (!remote(remote)) throw new IllegalArgumentException();
        if (remote.startsWith("oss@") && name(remote).isEmpty()) return "local:OSS-"+remote.substring(4,12);
        return name(remote).isEmpty()?IconPlan.LOCAL:IconPlan.LOCAL+":"+name(remote);
    }

    static String fromKey(String key) {
        if (OssWallpaperSource.ICONS_KEY.equals(key)) return IconPlan.OSS;
        if (key==null || !key.startsWith(DIRECTORY) || !key.endsWith(EXTENSION)) return null;
        String name=key.substring(DIRECTORY.length(),key.length()-EXTENSION.length());
        return validName(name) ? IconPlan.OSS+":"+name : null;
    }

    static Map<String,WallpaperFeed.Item> catalogs(List<WallpaperFeed.Item> objects,String only) throws IOException {
        if (only!=null && !remote(only)) throw new IOException("unknown icon library");
        Map<String,WallpaperFeed.Item> all=new LinkedHashMap<>();
        for (WallpaperFeed.Item item:objects) {
            String id=fromKey(item.key);
            if (id==null || only!=null && !only.equals(id)) continue;
            if (all.put(id,item)!=null) throw new IOException("duplicate icon catalog");
        }
        return all;
    }

    static String title(String id) {
        if (IconPlan.ORIGINAL.equals(id)) return "应用原图";
        if (IconPlan.BUILTIN.equals(id)) return "CoolTV 内置";
        if (IconPlan.LOCAL.equals(id)) return "本地图标";
        if (remote(id) && name(id).isEmpty()) return "OSS 图标库";
        if (web(id)) return "订阅图标库";
        return name(id);
    }
}
