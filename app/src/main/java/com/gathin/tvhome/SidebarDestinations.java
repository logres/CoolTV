package com.gathin.tvhome;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;

/** Resolves the launcher sidebar's destinations for the current device and user. */
final class SidebarDestinations {
    interface Target {
        boolean open();
    }

    private final EnumMap<SideTools, List<Target>> destinations = new EnumMap<>(SideTools.class);

    private final EnumMap<SideTools, Integer> labels = new EnumMap<>(SideTools.class);

    int title(SideTools tool) {
        Integer label = labels.get(tool);
        return label == null ? tool.title : label;
    }

    SidebarDestinations(Context context) {
        List<Target> inputs = inputPickers(context);
        if (MainActivity.hasQuickPanelInputs(context)) {
            Intent open = new Intent(context, MainActivity.class).setAction(MainActivity.ACTION_VIEW_INPUTS);
            inputs.add(() -> openActivity(context, open));
        }
        destinations.put(SideTools.SOURCE, inputs);
        route(SideTools.DISPLAY, context, SystemSettings.picture(context));
        route(SideTools.NETWORK, context, SystemSettings.network(context));
        destinations.put(SideTools.DEVICES, activityTargets(context, new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        route(SideTools.SETTINGS, context, SystemSettings.main(context));
        destinations.put(SideTools.GAMEPAD, XiaomiSidebar.gamepad(context));
        put(SideTools.LAMP, XiaomiSidebar.lamp(context));
        put(SideTools.BRIGHTNESS, XiaomiSidebar.brightness(context));
    }

    private void route(SideTools tool, Context context, SystemSettings route) {
        if (route == null) return;
        labels.put(tool, route.title);
        put(tool, () -> openActivity(context, route.intent));
    }

    private void put(SideTools tool, Target target) {
        if (target != null) destinations.put(tool, Collections.singletonList(target));
    }

    boolean available(SideTools tool) {
        List<Target> targets = destinations.get(tool);
        return targets != null && !targets.isEmpty();
    }

    boolean open(SideTools tool) {
        List<Target> targets = destinations.get(tool);
        return targets != null && openFirst(targets);
    }

    static boolean hasSystemInputs(Context context) {
        return !inputPickers(context).isEmpty();
    }

    static boolean openSystemInputs(Context context) {
        return openFirst(inputPickers(context));
    }

    static boolean openFirst(List<Target> targets) {
        for (Target target : targets) {
            if (target.open()) return true;
        }
        return false;
    }

    private static List<Target> inputPickers(Context context) {
        List<Target> targets = activityTargets(context, new Intent(MainActivity.ACTION_VIEW_INPUTS));
        Target xiaomi = XiaomiSidebar.inputPicker(context);
        if (xiaomi != null) targets.add(xiaomi);
        return targets;
    }

    static List<Target> activityTargets(Context context, Intent intent) {
        List<Target> targets = new ArrayList<>();
        PackageManager manager = context.getPackageManager();
        for (ResolveInfo match : manager.queryIntentActivities(intent,
                PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY)) {
            ActivityInfo info = match.activityInfo;
            if (!isCallableSystemComponent(context, info)) continue;
            Intent open = new Intent(intent).setComponent(new ComponentName(info.packageName, info.name));
            targets.add(() -> openActivity(context, open));
        }
        return targets;
    }

    static boolean isCallableSystemComponent(Context context, ActivityInfo info) {
        return info != null && info.applicationInfo != null
                && info.enabled && info.applicationInfo.enabled && info.exported
                && !context.getPackageName().equals(info.packageName)
                && (info.applicationInfo.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                && (info.permission == null
                    || context.checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED);
    }

    static boolean openActivity(Context context, Intent intent) {
        try {
            context.startActivity(new Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }
}
