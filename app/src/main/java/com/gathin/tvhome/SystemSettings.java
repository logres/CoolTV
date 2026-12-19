package com.gathin.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;

/** The label and the explicit activity are resolved together, for all entry points. */
final class SystemSettings {
    private static final String MI = "com.xiaomi.mitv.settings";
    final int title;
    final Intent intent;

    private SystemSettings(int title, Intent intent) {
        this.title = title;
        this.intent = intent;
    }

    static SystemSettings main(Context context) {
        SystemSettings mi = resolve(context, new Intent(MI + ".SETTINGS").setPackage(MI),
                R.string.tv_xiaomi_settings);
        if (mi != null) return mi;
        for (String value : context.getResources().getStringArray(R.array.settings_fallback_components)) {
            ComponentName component = ComponentName.unflattenFromString(value);
            if (component == null) continue;
            boolean xiaomi = MI.equals(component.getPackageName());
            SystemSettings vendor = resolve(context, new Intent().setComponent(component),
                    xiaomi ? R.string.tv_xiaomi_settings : R.string.tv_settings);
            if (vendor != null) return vendor;
        }
        return standard(context, Settings.ACTION_SETTINGS, R.string.tv_android_settings);
    }

    static SystemSettings picture(Context context) {
        SystemSettings mi = resolve(context, new Intent(MI + ".DISPLAYSOUND_SETTINGS").setPackage(MI),
                R.string.sidebar_display);
        if (mi != null) return mi;
        SystemSettings display = standard(context, Settings.ACTION_DISPLAY_SETTINGS, R.string.quick_picture);
        if (display != null) return display;
        SystemSettings sound = standard(context, Settings.ACTION_SOUND_SETTINGS, R.string.sidebar_sound);
        if (sound != null && sound.intent.getComponent().getClassName().endsWith("DisplaySoundActivity"))
            return new SystemSettings(R.string.sidebar_display, sound.intent);
        return sound;
    }

    static SystemSettings network(Context context) {
        SystemSettings wifi = standard(context, Settings.ACTION_WIFI_SETTINGS, R.string.sidebar_wifi);
        if (wifi == null) return resolve(context, new Intent(MI + ".WIFI_SETTINGS").setPackage(MI),
                R.string.sidebar_wifi);
        if (wifi.intent.getComponent().getClassName().endsWith("NetworkActivity"))
            return new SystemSettings(R.string.sidebar_network, wifi.intent);
        return wifi;
    }

    static SystemSettings standard(Context context, String action, int title) {
        return resolve(context, new Intent(action), title);
    }

    private static SystemSettings resolve(Context context, Intent request, int title) {
        PackageManager manager = context.getPackageManager();
        try {
            ResolveInfo match = manager.resolveActivity(request,
                    PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY);
            ActivityInfo info = match == null ? null : match.activityInfo;
            if (!SidebarDestinations.isCallableSystemComponent(context, info)
                    || info.name.contains("CTSDummy") || info.name.endsWith("ResolverActivity")) return null;
            return new SystemSettings(title, new Intent(request).setClassName(info.packageName, info.name));
        } catch (SecurityException unavailable) {
            return null;
        }
    }
}
