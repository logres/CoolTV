package com.gathin.tvhome;

/** One library per device. Imports and refreshes never implicitly select the first available pack. */
final class IconPlan {
    static final String BUILTIN="builtin", OSS="oss", LOCAL="local", ORIGINAL="original";
    static final IconPlan DEFAULT=new IconPlan(ORIGINAL);
    final String mode;

    private IconPlan(String mode) { this.mode=mode; }

    static boolean whole(String id) {
        return ORIGINAL.equals(id) || BUILTIN.equals(id) || IconLibrary.local(id) || IconLibrary.online(id);
    }

    static IconPlan read(String stored,String legacyBase) {
        String primary="mix".equals(stored)?legacyBase:stored;
        return whole(primary) ? new IconPlan(primary) : DEFAULT;
    }

    String resolve(boolean inPrimary,boolean builtin) {
        if (BUILTIN.equals(mode)) return builtin?BUILTIN:ORIGINAL;
        return inPrimary ? mode : ORIGINAL;
    }
}
