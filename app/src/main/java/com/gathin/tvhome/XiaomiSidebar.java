package com.gathin.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;

import java.util.List;

/** Optional MI TV panels exposed by the installed system settings app. */
final class XiaomiSidebar {
    private static final String PACKAGE = "com.xiaomi.mitv.settings";
    private static final ComponentName RECEIVER = new ComponentName(PACKAGE, PACKAGE + ".SettingsBroadcastReceiver");
    private static final ComponentName LAMP_PANEL =
            new ComponentName(PACKAGE, PACKAGE + ".entry.SettingsBusinessActivity");

    static SidebarDestinations.Target inputPicker(Context context) {
        return popup(context, PACKAGE + ".INPUTSOURCE_POPUP");
    }

    static SidebarDestinations.Target brightness(Context context) {
        return popup(context, PACKAGE + ".DISPLAY_SETTINGS_POPUP");
    }

    static List<SidebarDestinations.Target> gamepad(Context context) {
        Intent intent = new Intent(PACKAGE + ".ADD_GAMEPAD").setPackage(PACKAGE);
        return SidebarDestinations.activityTargets(context, intent);
    }

    static SidebarDestinations.Target lamp(Context context) {
        try {
            ActivityInfo activity = context.getPackageManager().getActivityInfo(LAMP_PANEL, 0);
            if (!SidebarDestinations.isCallableSystemComponent(context, activity)) return null;
            // Several models share this activity. A lamp mode published by firmware identifies
            // hardware with atmosphere lights, including lights that are currently off.
            int mode = Settings.Global.getInt(context.getContentResolver(), "atmosphere_light_switcher_pm2", -1);
            if (mode < 0 || mode > 4) return null;
            Intent open = new Intent().setComponent(LAMP_PANEL).putExtra("extra_view_type", 23);
            return () -> SidebarDestinations.openActivity(context, open);
        } catch (PackageManager.NameNotFoundException | SecurityException unavailable) {
            return null;
        }
    }

    private static SidebarDestinations.Target popup(Context context, String action) {
        Intent popup = new Intent(action).setPackage(PACKAGE);
        for (ResolveInfo match : context.getPackageManager().queryBroadcastReceivers(popup,
                PackageManager.MATCH_SYSTEM_ONLY)) {
            ActivityInfo receiver = match.activityInfo;
            if (SidebarDestinations.isCallableSystemComponent(context, receiver)
                    && RECEIVER.getClassName().equals(receiver.name)) {
                return () -> {
                    try {
                        context.sendBroadcast(new Intent(popup).setComponent(RECEIVER));
                        return true;
                    } catch (SecurityException unavailable) {
                        return false;
                    }
                };
            }
        }
        return null;
    }

    private XiaomiSidebar() { }
}
