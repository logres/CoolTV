package com.gathin.tvhome;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class DockHistoryTest {
    @Test public void pinsLeadInUserOrderThenRecentThenConfiguredFallback() {
        List<String> chosen = DockHistory.choose(
                Arrays.asList("files", "moonlight", "settings", "video", "music"),
                Arrays.asList("video", "files"),
                Arrays.asList("moonlight", "files", "music"),
                Arrays.asList("settings", "video", "files", "moonlight"), 4);

        assertEquals(Arrays.asList("video", "files", "moonlight", "music"), chosen);
    }

    @Test public void relaunchPromotesAnUnpinnedAppAheadOfPreviouslySavedPlaces() {
        List<String> available = Arrays.asList("video", "music", "files", "game", "tv", "settings");
        List<String> pins = Arrays.asList("video", "music");
        List<String> old = Arrays.asList("files", "music", "game", "tv");
        List<String> next = DockHistory.afterLaunch(old, "tv");
        assertEquals(Arrays.asList("video", "music", "tv", "files"),
                DockHistory.choose(available, pins, next, available, 4));
        assertEquals(Arrays.asList("video", "music", "tv", "files"),
                DockHistory.choose(available, pins, DockHistory.afterLaunch(next, "music"), available, 4));
        assertEquals(Arrays.asList("tv", "files", "music", "game"),
                DockHistory.choose(available, java.util.Collections.emptyList(), next, available, 4));
        assertEquals(Arrays.asList("files", "music", "game", "tv"), old);
    }

    @Test public void aFullPinnedRowNeverShiftsWhenOpeningAnotherApp() {
        List<String> available = Arrays.asList("video", "music", "files", "game", "tv");
        assertEquals(available.subList(0,4), DockHistory.choose(available,available.subList(0,4),
                Arrays.asList("tv","video"),available,4));
        List<String> history = new java.util.ArrayList<>();
        for (int i=0; i<40; i++) history=DockHistory.afterLaunch(history,"app"+i);
        assertEquals(32,history.size());
        assertEquals("app8",history.get(31));
    }

    @Test public void frequentCountsRepeatsAndBreaksTiesByRecency() {
        assertEquals(Arrays.asList("c","a","b"),DockHistory.frequent(
                Arrays.asList("a","b","c","x","x","c","b","a","d","c"),
                new HashSet<>(Arrays.asList("a","b","c","d"))));
    }

    @Test public void firstOpenAppearsBelowActualRepeatsWithoutDuplication() {
        List<String> recent=Arrays.asList("weather","video","music","removed");
        HashSet<String> installed=new HashSet<>(Arrays.asList("video","weather","music"));
        DockHistory.Shelf shelf=new DockHistory.Shelf(Arrays.asList("weather","video","video"),recent,installed,5);
        assertEquals(1,shelf.frequentCount);
        assertEquals(Arrays.asList("video","weather","music"),shelf.apps);
        DockHistory.Shelf migrated=new DockHistory.Shelf(java.util.Collections.emptyList(),recent,installed,5);
        assertEquals(0,migrated.frequentCount);
        assertEquals(Arrays.asList("weather","video","music"),migrated.apps);
    }

    @Test public void ignoresMissingAndDuplicatePackages() {
        List<String> chosen = DockHistory.choose(
                Arrays.asList("a", "b", "c"), Arrays.asList("missing", "b"),
                Arrays.asList("missing", "b", "a", "a"), Arrays.asList("c"), 4);

        assertEquals(Arrays.asList("b", "a", "c"), chosen);
    }
}
