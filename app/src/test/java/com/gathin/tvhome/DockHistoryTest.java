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

    @Test public void ignoresMissingAndDuplicatePackages() {
        List<String> chosen = DockHistory.choose(
                Arrays.asList("a", "b", "c"), new HashSet<>(Arrays.asList("missing", "b")),
                Arrays.asList("missing", "b", "a", "a"), Arrays.asList("c"), 4);

        assertEquals(Arrays.asList("b", "a", "c"), chosen);
    }
}
