package com.gathin.tvhome;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class WallpaperMenuTest {
    @Test public void sidebarAndGalleryReadTheSamePolicy() {
        for(WallpaperSound mode:WallpaperSound.values()) {
            WallpaperMenu options=WallpaperMenus.sound(mode);
            assertEquals(3,options.rows.size());
            assertTrue(options.current().checked);
            assertEquals(mode.label,options.current().label);
            options.move(1);
            assertTrue(options.rows.get(mode.ordinal()).checked);
            assertEquals(1,options.rows.stream().filter(r->r.checked).count());
        }
    }

    @Test public void legacySoundOnlyAppliesInFullscreenAndPreviewsStaySilent() {
        assertEquals(WallpaperSound.FULL,WallpaperSound.from("",true));
        assertEquals(WallpaperSound.MUTED,WallpaperSound.from("",false));
        assertEquals(WallpaperSound.FULL,WallpaperSound.from("unknown",true));
        assertEquals(WallpaperSound.ALWAYS,WallpaperSound.from("ALWAYS",false));
        for(WallpaperSound mode:WallpaperSound.values()) {
            for(boolean full:new boolean[]{false,true}) {
                assertFalse(mode.audible(full,false,false));
                assertFalse(mode.audible(full,true,true));
                assertEquals(mode==WallpaperSound.ALWAYS || mode==WallpaperSound.FULL && full,
                        mode.audible(full,true,false));
            }
        }
    }

    @Test public void focusAndHitAreaStayOnScreenEvenWithManyTeams() {
        List<WallpaperMenu.Row> rows=new ArrayList<>();
        for (int i=0;i<22;i++) rows.add(new WallpaperMenu.Row("stack","JRPG"+i));
        WallpaperMenu m=new WallpaperMenu("加入预设",0,1,rows);
        for (int i=0;i<22;i++) {
            assertTrue(m.first <= i && m.end() > i);
            assertTrue(m.end()-m.first<=6);
            assertTrue(m.center(i) >= 240 && m.center(i) <= 965);
            assertEquals("JRPG"+i,m.current().label);
            m.move(1);
        }
        assertEquals(21,m.focus);
        m.move(-21);
        assertEquals(0,m.first);
        assertTrue(m.center(1)-m.center(0)>m.center(2)-m.center(1));
    }

    @Test public void choosingAnImagePreservesTheTimer() {
        assertEquals(PlaylistStart.ROTATE,PlaylistStart.forSelection("poster:featured"));
        assertEquals(PlaylistStart.ROTATE,PlaylistStart.forSelection("custom"));
        assertEquals(PlaylistStart.STILL,PlaylistStart.forSelection(""));
        assertEquals(PlaylistStart.STILL,PlaylistStart.forSelection(null));
    }
}
