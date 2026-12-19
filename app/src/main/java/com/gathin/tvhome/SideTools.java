package com.gathin.tvhome;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

enum SideTools {
    SOURCE(R.string.inputs, 0),
    DISPLAY(R.string.sidebar_display, 1),
    NETWORK(R.string.sidebar_network, 3),
    LAMP(R.string.sidebar_lamp, 6),
    BRIGHTNESS(R.string.sidebar_brightness, 4),
    DEVICES(R.string.sidebar_bluetooth, 5),
    GAMEPAD(R.string.sidebar_gamepad, 2),
    BLUETOOTH(R.string.sidebar_combo, 5),
    SETTINGS(R.string.settings, 7);

    final int title;
    final int icon;

    SideTools(int title, int icon) {
        this.title = title;
        this.icon = icon;
    }

    static SideTools[] main(Predicate<SideTools> available) {
        List<SideTools> rows = new ArrayList<>();
        for (SideTools item : new SideTools[]{SOURCE, DISPLAY, BLUETOOTH, NETWORK, LAMP, BRIGHTNESS, SETTINGS}) {
            if (item == NETWORK && available.test(SETTINGS)) continue;
            if (item == BLUETOOTH) {
                SideTools[] children = item.children(available);
                if (children.length == 1) rows.add(children[0]);
                if (children.length == 2) rows.add(item);
            } else if (available.test(item)) {
                rows.add(item);
            }
        }
        return rows.toArray(new SideTools[0]);
    }

    SideTools[] children(Predicate<SideTools> available) {
        if (this != BLUETOOTH) return new SideTools[0];
        List<SideTools> children = new ArrayList<>();
        if (available.test(DEVICES)) children.add(DEVICES);
        if (available.test(GAMEPAD)) children.add(GAMEPAD);
        return children.toArray(new SideTools[0]);
    }
}
