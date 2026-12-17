package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.*;

public class PosterStyleTest {
    @Test public void onlyOneVersionOfEachWorkEntersRotation() {
        WallpaperFeed.Item a = new WallpaperFeed.Item(OssWallpaperSource.PREFIX+"works/a/clean.jpg","aa",400);
        WallpaperFeed.Item b = new WallpaperFeed.Item(OssWallpaperSource.PREFIX+"works/b/logo.jpg","bb",300);
        WallpaperFeed.Item c = new WallpaperFeed.Item(OssWallpaperSource.PREFIX+"works/b/clean.jpg","cc",800);
        b.preferred=true;
        java.util.List<WallpaperWorks.Work> works=WallpaperWorks.group(java.util.Arrays.asList(a,b,c),java.util.Collections.emptyMap());
        assertSame(b,works.get(1).selected);
        assertEquals(2,works.get(1).variants.size());
        assertEquals(2,works.size());
    }

    @Test public void bottomRowsNeverOverlapTimeOrTools() {
        for (int anchor = 2; anchor < 4; anchor++) for (int n=1; n<=5; n++) for(int focus=0;focus<n;focus++) {
            PosterStyle s = new PosterStyle(null, anchor);
            float edge = 0;
            for (int i=0;i<n;i++) {
                float x = s.appStart(i,focus,n);
                // Only the selected app has a leading stripe and a trailing slanted edge.
                assertTrue(x - (focus == i ? 12 : 0) >= edge);
                edge = x+s.appWidth(i,focus)+(focus == i ? 16 : 0);
                assertTrue(x >= 80 && edge <= 1840);
                if (s.right) assertTrue(x-12 > 956 && s.toolsLeft() == 98);
                else assertTrue(edge < 950 && s.toolsLeft() > 1400);
            }
        }
    }

    @Test public void lightArtRetainsAspectOnOppositeSide() {
        for (float ratio : new float[]{.5625f,1f,1.6f,16f/9,2.4f}) for(int anchor=0;anchor<4;anchor++) {
            PosterStyle style = new PosterStyle(null,anchor);
            float[] r=style.paperBounds(ratio);
            assertEquals(ratio,r[2]/r[3],.0001f);
            assertTrue(r[0]>=0 && r[1]>=0 && r[0]+r[2]<=1920.01f && r[1]+r[3]<=1080.01f);
            if (anchor==0) assertTrue(r[0] >= 420);
            if (anchor==1) assertTrue(r[0]+r[2] < 1500);
            if (anchor>1) assertTrue(r[1]+r[3] <= 864.01f);
        }
    }

    @Test public void accentInkIsReadableAcrossTheColorRange() {
        for (int r=0;r<=255;r+=15) for(int g=0;g<=255;g+=15) for(int b=0;b<=255;b+=15) {
            int bg = 0xff000000 | r<<16 | g<<8 | b;
            double a = PosterStyle.luminance(bg)+.05, c=PosterStyle.luminance(PosterStyle.textOn(bg))+.05;
            assertTrue(Math.max(a,c)/Math.min(a,c) >= 4.5);
        }
    }

    @Test public void savedLayoutFollowsThisEditionAcrossDownloadsButNotOtherVersions() {
        WallpaperFeed.Item one = new WallpaperFeed.Item(OssWallpaperSource.PREFIX + "works/atelier/clean.jpg", "v1", 8);
        WallpaperFeed.Item next = new WallpaperFeed.Item(OssWallpaperSource.PREFIX + "works/atelier/clean.jpg", "v2", 10);
        WallpaperFeed.Item logo = new WallpaperFeed.Item(OssWallpaperSource.PREFIX + "works/atelier/logo.jpg", "v1", 8);
        java.io.File file = new java.io.File("/local/gallery/wall.jpg");
        String key = PosterStyle.layoutKey(one, file);
        assertEquals("variant:atelier/clean", key);
        assertEquals(key, PosterStyle.layoutKey(next, new java.io.File("/changed/clean.jpg")));
        assertNotEquals(key, PosterStyle.layoutKey(logo, file));
        assertEquals("local:" + file.getAbsolutePath(), PosterStyle.layoutKey(null, file));
        assertNull(PosterStyle.layoutKey(null, null));
        WallpaperDesign changed = WallpaperDesign.read("right","#FFFFFF","#125889",34,"cover","auto");
        assertEquals(2, new PosterStyle(changed,PosterStyle.anchor("bottom-left")).anchor);
        assertEquals(1, new PosterStyle(changed,PosterStyle.anchor("")).anchor);
    }

    @Test public void localOverridesChangeOnlyTheLayoutAndNecessaryContrast() {
        WallpaperDesign d=WallpaperDesign.read("bottom-right","#FFFFFF","#125889",34,"contain","manual");
        PosterStyle local=new PosterStyle(d,0);
        assertFalse(local.row);
        assertTrue(local.shade>=70);
        assertEquals(0xff125889,local.accent);
        assertEquals("contain",local.fit);
        PosterStyle auto=new PosterStyle(d,-1);
        assertTrue(auto.row && auto.right);
        assertEquals(34,auto.shade);
        assertEquals(3,auto.anchor);
        assertEquals(0,new PosterStyle(null,-1).anchor);
        assertEquals(-1,PosterStyle.anchor("unknown"));
    }
}
