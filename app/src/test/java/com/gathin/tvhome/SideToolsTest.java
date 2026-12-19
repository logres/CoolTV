package com.gathin.tvhome;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;

import static com.gathin.tvhome.SideTools.*;
import static org.junit.Assert.*;

public class SideToolsTest {
    @Test public void genericDeviceShowsOnlyItsResolvedSettingsInRemoteOrder() {
        EnumSet<SideTools> available = EnumSet.of(DISPLAY, NETWORK, DEVICES, SETTINGS);
        assertArrayEquals(new SideTools[]{DISPLAY, DEVICES, SETTINGS}, SideTools.main(available::contains));
        assertEquals(0, DEVICES.children(available::contains).length);
    }

    @Test public void networkOnlyWhenSystemMenuUnavailable() {
        assertArrayEquals(new SideTools[]{NETWORK},SideTools.main(item -> item==NETWORK));
    }

    @Test public void unavailableSpecializedSettingsLeaveOnlyGeneralSettings() {
        assertArrayEquals(new SideTools[]{SETTINGS}, SideTools.main(item -> item == SETTINGS));
        assertEquals(0, SideTools.main(item -> false).length);
    }

    @Test public void bluetoothFolderRequiresTwoAvailableDestinations() {
        EnumSet<SideTools> available = EnumSet.of(GAMEPAD);
        assertArrayEquals(new SideTools[]{GAMEPAD}, SideTools.main(available::contains));
        available.add(DEVICES);
        assertArrayEquals(new SideTools[]{BLUETOOTH}, SideTools.main(available::contains));
        assertArrayEquals(new SideTools[]{DEVICES, GAMEPAD}, BLUETOOTH.children(available::contains));
    }

    @Test public void vendorControlsAreIndependentOfEachOtherAndOfGeneralSettings() {
        EnumSet<SideTools> available = EnumSet.of(SOURCE, DISPLAY, NETWORK, LAMP, SETTINGS);
        assertArrayEquals(new SideTools[]{SOURCE, DISPLAY, LAMP, SETTINGS}, SideTools.main(available::contains));
        available.remove(LAMP);
        available.add(BRIGHTNESS);
        assertArrayEquals(new SideTools[]{SOURCE, DISPLAY, BRIGHTNESS, SETTINGS},
                SideTools.main(available::contains));
    }

    @Test public void failedLaunchTriesTheNextResolvedDestinationAndStopsOnSuccess() {
        assertTrue(SidebarDestinations.openFirst(Arrays.asList(
                () -> false,
                () -> true,
                () -> { throw new AssertionError("A destination already opened"); })));
        assertFalse(SidebarDestinations.openFirst(Collections.singletonList(() -> false)));
        assertFalse(SidebarDestinations.openFirst(Collections.emptyList()));
    }
}
