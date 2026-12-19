package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.gathin.tvhome.WallpaperBar.Effect.*;
import static com.gathin.tvhome.WallpaperBar.Focus;

public class WallpaperBarTest {
    @Test public void browsingNeverAppliesUntilOkAndWindowTracksTheRow() {
        WallpaperBar b=new WallpaperBar();
        b.bind(6,0,false,true);
        for(int i=0;i<6;i++) {
            assertEquals(i,b.group);
            assertEquals(3,b.end()-b.first());
            assertTrue(i>=b.first() && i<b.end());
            assertEquals(FRAME,b.move(-1,0));
            assertEquals(FRAME,b.move(1,0));
            assertEquals(APPLY,b.activate());
            if(i<5) assertEquals(PREVIEW,b.move(0,1));
        }
        assertEquals(3,b.first());
        b.move(0,1);
        assertEquals(GALLERY,b.activate());
        b.move(1,0);
        assertEquals(MANAGE_PRESETS,b.activate());
        b.move(1,0);
        assertEquals(ADJUST,b.activate());
        assertEquals(Focus.ORDER,b.focus);
        assertEquals(VALUE,b.move(1,0));
        b.move(0,1);
        assertEquals(Focus.TIMING,b.focus);
        assertEquals(RETURN,b.back());
        assertEquals(Focus.TUNE,b.focus);
        b.move(0,-1);
        assertEquals(5,b.group);
        assertEquals(CLOSE,b.back());
    }

    @Test public void fixedHasNoPresetOrRotationControlsAndCannotStep() {
        WallpaperBar b=new WallpaperBar();
        b.bind(3,0,false,true);
        b.move(0,-1);
        assertEquals(MODE,b.move(-1,0));
        b.move(0,1);
        assertEquals(NONE,b.move(1,0));
        assertEquals(APPLY,b.activate());
        b.move(0,1);
        b.move(1,0);
        assertEquals(ADJUST,b.activate());
        b.move(0,-1);
        assertEquals(Focus.SOUND,b.focus);
        b.move(0,1);
        assertEquals(Focus.UHD,b.focus);
        assertEquals(TOGGLE,b.activate());
        assertEquals(VALUE,b.move(-1,0));
        assertEquals(VALUE,b.move(1,0));
        assertTrue(b.tuning());
        b.move(0,1);
        assertEquals(Focus.TONE,b.focus);
        assertEquals(VALUE,b.move(-1,0));
        assertEquals(RESET,b.activate());
        assertEquals(RETURN,b.back());
        b.move(0,-1);
        b.move(0,-1);
        b.move(1,0);
        b.move(0,1);
        assertEquals(FRAME,b.move(1,0));
    }

    @Test public void missingSourcesLeaveAnActionableGalleryAndNoStaleSelection() {
        WallpaperBar b=new WallpaperBar();
        b.bind(6,5,false,true);
        b.bind(0,5,false,false);
        assertEquals(0,b.end());
        assertEquals(GALLERY,b.activate());
        b.tab(true,true);
        assertEquals(GALLERY,b.activate());
        b.tab(false,true);
        b.bind(2,5,false,false);
        assertEquals(1,b.group);
        assertEquals(0,b.first());
    }
}
