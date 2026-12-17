package com.gathin.tvhome;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class LocalWallpaperDesignTest {
    private static final int WIDTH = PosterSample.W, HEIGHT = PosterSample.H;

    @Test public void putsTheMenuOnTheQuietSideOfTheImage() {
        int[] pixels = new int[WIDTH * HEIGHT];
        for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) {
            boolean quietSide = x >= WIDTH / 2;
            pixels[y * WIDTH + x] = quietSide ? 0xff102636
                    : (x + y) % 2 == 0 ? 0xff284e70 : 0xffa9d9ff;
        }
        WallpaperDesign design = PosterSample.recommend(pixels,false);
        assertEquals("right", design.layout);
        assertEquals("#FFFFFF", design.foreground);
        assertEquals(0, design.shade);
        assertTrue(design.accent.matches("#[0-9A-F]{6}"));
    }

    @Test public void darkBottomControlsDoNotDisappearUnderABrightSky() {
        int[] pixels=new int[WIDTH * HEIGHT];
        Arrays.fill(pixels,0xffdceaff);
        Arrays.fill(pixels,WIDTH * 37,pixels.length,0xff113244);
        WallpaperDesign design=PosterSample.recommend(pixels,false);
        assertEquals("#FFFFFF",design.foreground);
        assertTrue(design.shade>0 || design.layout.startsWith("bottom-"));
    }

    @Test public void appliesSteppedToneForBroadHighlightsAndLeavesGlintsAlone() {
        int[] pixels = new int[WIDTH * HEIGHT];
        Arrays.fill(pixels, 0xffffffff);
        WallpaperDesign daylight = PosterSample.recommend(pixels,false);
        assertEquals(85, daylight.tone);
        assertEquals("#161C2C", daylight.foreground);

        Arrays.fill(pixels, 0xff182938);
        pixels[360] = 0xffffffff;
        WallpaperDesign night = PosterSample.recommend(pixels,false);
        assertEquals(100, night.tone);
    }
}
