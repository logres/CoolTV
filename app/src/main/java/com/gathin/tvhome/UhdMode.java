package com.gathin.tvhome;

/** Only UHD videos benefit from paying for another surface. A number of TVs
 * report the size of the UI for Display.Mode as well, so don't gate on that value. */
final class UhdMode {
    static final String KEY = "fullscreen_uhd";
    static final int WIDTH = 3840, HEIGHT = 2160;
    static final int SETTLE_MS = 650;

    private UhdMode() {}

    static boolean fits(int width, int height) {
        // Keep non-widescreen video on the regular compositor to preserve its framing.
        return width >= WIDTH && height >= HEIGHT &&
                Math.abs(9L * width - 16L * height) <= height / 24;
    }
}
