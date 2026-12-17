package com.gathin.tvhome;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Source choices are relative to a package. They never pin an old copy of the vector. */
final class IconPlan {
    static final String AUTO="auto", BUILTIN="builtin", OSS="oss", LOCAL="local",
            ORIGINAL="original", MIX="mix", FOLLOW="follow";
    static final IconPlan DEFAULT=new IconPlan(AUTO,AUTO,Collections.emptyMap());
    final String mode, base;
    final Map<String,String> picks;

    IconPlan(String mode, String base, Map<String,String> picks) {
        this.base=whole(base) ? base : AUTO;
        this.mode=whole(mode) || MIX.equals(mode) && !picks.isEmpty() ? mode : AUTO;
        this.picks=Collections.unmodifiableMap(new LinkedHashMap<>(picks));
    }

    static boolean explicit(String name) {
        return LOCAL.equals(name) || OSS.equals(name) || BUILTIN.equals(name) || ORIGINAL.equals(name);
    }

    static boolean whole(String name) { return AUTO.equals(name) || explicit(name); }

    static String label(String name) {
        switch (name) {
            case AUTO: return "自动";
            case BUILTIN: return "内置";
            case OSS: return "云端";
            case LOCAL: return "本地";
            case ORIGINAL: return "应用原图";
            case MIX: return "我的搭配";
            default: return "跟随整套";
        }
    }

    static IconPlan read(String mode,String base,Set<String> saved) {
        Map<String,String> choices=new LinkedHashMap<>();
        for (String entry:saved) {
            int i=entry.indexOf('=');
            if (i>0 && explicit(entry.substring(i+1))) choices.put(entry.substring(0,i),entry.substring(i+1));
        }
        return new IconPlan(mode,base,choices);
    }

    Set<String> entries() {
        Set<String> out=new LinkedHashSet<>();
        for (Map.Entry<String,String> item:picks.entrySet()) out.add(item.getKey()+"="+item.getValue());
        return out;
    }

    IconPlan select(String next) {
        if (!whole(next) && !(MIX.equals(next) && !picks.isEmpty())) throw new IllegalArgumentException();
        return new IconPlan(next,base,picks);
    }

    String foundation() { return MIX.equals(mode) ? base : mode; }
    String chosen(String pkg) { return MIX.equals(mode) ? picks.getOrDefault(pkg,FOLLOW) : FOLLOW; }

    IconPlan pick(String pkg,String value) {
        if (!explicit(value) && !FOLLOW.equals(value)) throw new IllegalArgumentException();
        if (FOLLOW.equals(value) && !MIX.equals(mode)) return this;
        Map<String,String> next=MIX.equals(mode) ? new LinkedHashMap<>(picks) : new LinkedHashMap<>();
        if (FOLLOW.equals(value)) next.remove(pkg); else next.put(pkg,value);
        return new IconPlan(next.isEmpty() ? foundation() : MIX,foundation(),next);
    }

    /** A missing explicitly selected pack falls back to the application's own artwork.
     * A missing individual override temporarily follows the base without erasing the choice. */
    String resolve(String pkg,boolean local,boolean oss,boolean builtin) {
        String pick=chosen(pkg);
        if (available(pick,local,oss,builtin)) return pick;
        String main=foundation();
        if (AUTO.equals(main)) return local ? LOCAL : oss ? OSS : builtin ? BUILTIN : AUTO;
        return available(main,local,oss,builtin) ? main : ORIGINAL;
    }

    private static boolean available(String name,boolean local,boolean oss,boolean builtin) {
        return ORIGINAL.equals(name) || LOCAL.equals(name) && local || OSS.equals(name) && oss
                || BUILTIN.equals(name) && builtin;
    }
}
