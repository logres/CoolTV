package com.gathin.tvhome;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class DockHistoryTest {
    @Test public void favoritesLeadThenRecentThenConfiguredFallback() {
        List<String> chosen = DockHistory.choose(
                Arrays.asList("files", "moonlight", "settings", "video", "music"),
                new HashSet<>(Arrays.asList("video", "files")),
                Arrays.asList("moonlight", "files", "music"),
                Arrays.asList("settings", "video", "files", "moonlight"), 4);

        assertEquals(Arrays.asList("files", "video", "moonlight", "music"), chosen);
    }

    @Test public void relaunchPromotesANonStarAheadOfPreviouslySavedPlaces() {
        List<String> available = Arrays.asList("video", "music", "files", "game", "tv", "settings");
        HashSet<String> stars = new HashSet<>(Arrays.asList("music", "video"));
        List<String> old = Arrays.asList("files", "music", "game", "tv");
        List<String> next = DockHistory.afterLaunch(old, "tv");
        assertEquals(Arrays.asList("video", "music", "tv", "files"),
                DockHistory.choose(available, stars, next, available, 4));
        assertEquals(Arrays.asList("video", "music", "tv", "files"),
                DockHistory.choose(available, stars, DockHistory.afterLaunch(next, "music"), available, 4));
        assertEquals(Arrays.asList("tv", "files", "music", "game"),
                DockHistory.choose(available, new HashSet<>(), next, available, 4));
        assertEquals(Arrays.asList("files", "music", "game", "tv"), old);
    }

    @Test public void aFullStarRowNeverShiftsWhenOpeningAnotherApp() {
        List<String> available = Arrays.asList("video", "music", "files", "game", "tv");
        assertEquals(available.subList(0,4), DockHistory.choose(available,new HashSet<>(available),
                Arrays.asList("tv","video"),available,4));
        List<String> history = new java.util.ArrayList<>();
        for (int i=0; i<40; i++) history=DockHistory.afterLaunch(history,"app"+i);
        assertEquals(32,history.size());
        assertEquals("app8",history.get(31));
    }

    @Test public void ignoresMissingAndDuplicatePackages() {
        List<String> chosen = DockHistory.choose(
                Arrays.asList("a", "b", "c"), new HashSet<>(Arrays.asList("missing", "b")),
                Arrays.asList("missing", "b", "a", "a"), Arrays.asList("c"), 4);

        assertEquals(Arrays.asList("b", "a", "c"), chosen);
    }
}
