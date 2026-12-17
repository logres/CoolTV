package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DockOpacityTest {
    private static int read(Object value) throws Exception {
        return Config.integer(new org.json.JSONObject().put("dock_opacity", value), "dock_opacity",80,30,100);
    }

    @Test public void allowsTheTwoBoundsAndIntermediateOpacity() throws Exception {
        assertEquals(30,read(30));
        assertEquals(63,read(63));
        assertEquals(100,read(100));
    }

    @Test public void ignoresOutOfRangeOrFractionalValues() throws Exception {
        for(Object value:new Object[]{29,101,4294967346L,40.51}) assertEquals(80,read(value));
    }

    @Test public void ignoresMissingOrMistypedInput() throws Exception {
        assertEquals(80,read(null));
        assertEquals(80,read("42"));
        assertEquals(80,read(false));
    }
}
