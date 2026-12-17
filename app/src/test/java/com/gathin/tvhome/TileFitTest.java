package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Check focus clearance in the five-column app order editor at common TV densities. */
public class TileFitTest {
    @Test public void scaleUpLeavesHorizontalSpace() {
        for(float density:new float[]{1,1.5f,2,3,4}) {
            int width=Math.round(848*density);
            int tile=AppAdapter.tileWidthPx(width,Config.HOME_SLOTS,density);
            assertTrue(tile*AppAdapter.FOCUS_SCALE+11*density<=width/(float)Config.HOME_SLOTS);
            assertTrue(tile>135*density);
        }
    }

    @Test public void retainsWideArtworkAspectRatio() {
        for(int w:new int[]{80,145,180,240,288,360,492,718}) {
            assertTrue(Math.abs(AppAdapter.tileHeightPx(w)-w*101f/180f)<=.5f);
        }
    }

    @Test public void unmeasuredOrVeryWideCellsUseDesignSize() {
        assertEquals(360,AppAdapter.tileWidthPx(0,Config.HOME_SLOTS,2f));
        assertEquals(360,AppAdapter.tileWidthPx(1920,0,2f));
        assertEquals(360,AppAdapter.tileWidthPx(3840,Config.HOME_SLOTS,2f));
    }

    @Test public void tinyViewportPreservesMinimumSize() {
        assertEquals(160,AppAdapter.tileWidthPx(420,Config.HOME_SLOTS,2f));
    }
}
