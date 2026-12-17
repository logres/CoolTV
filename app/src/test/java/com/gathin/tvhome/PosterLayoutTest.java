package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.*;

public final class PosterLayoutTest {
    @Test public void openingGlobalIconsNeverCommitsTheWallpaperPreview() {
        PosterLayoutEditor e = new PosterLayoutEditor(PAPER,PosterLayout.FOLLOW,false);
        e.select(PosterLayoutEditor.ADVANCED);
        e.move(0,1);
        assertEquals(PosterLayoutEditor.ICONS,e.focus());
        assertFalse(e.advanced());
        assertFalse(e.confirm());
        assertTrue(e.draft().follows());
        e.move(0,-1);
        assertEquals(PosterLayoutEditor.ADVANCED,e.focus());
        assertFalse(e.confirm());
        assertTrue(e.advanced());
    }

    @Test public void theMeasuredMarginAppliesToTheRecommendedEdgeOnly() throws Exception {
        WallpaperDesign auto = WallpaperDesign.read(PAPER.json().put("desktopScale",100));
        PosterLayout original = PosterLayout.FOLLOW;
        assertEquals(0,new PosterStyle(auto,original,false).shade);
        assertEquals(100,new PosterStyle(auto,original,false).scale);
        assertEquals(78,new PosterStyle(auto,original.withPosition(1),false).scale);
        assertEquals(73,new PosterStyle(auto,original.withPosition(2),false).scale);
        assertEquals(73,new PosterStyle(PAPER,original.withScale(100),false).shade);
        WallpaperDesign manual=WallpaperDesign.read(auto.json().put("mode","manual").put("foreground","#FFFFFF").put("shade",45));
        PosterStyle edited = new PosterStyle(manual,original,false);
        assertEquals(45,edited.shade);
        assertEquals(PosterStyle.WHITE,edited.text);
        assertEquals(100,new PosterStyle(manual,original.withPosition(2),false).scale);
    }

    @Test public void advancedControlsAreOptionalAndBackingOutNeverPinsAPreview() {
        PosterLayoutEditor e = new PosterLayoutEditor(PAPER,PosterLayout.FOLLOW,false);
        assertFalse(e.advanced());
        assertTrue(e.draft().follows());
        e.move(1,0);
        assertEquals(1,e.draft().position);
        e.move(0,1);
        e.move(0,1);
        assertEquals(PosterLayoutEditor.ADVANCED,e.focus());
        assertFalse(e.confirm());
        assertTrue(e.advanced());
        assertEquals(78,e.style().scale);
        assertTrue(e.draft().follows());
        e.move(1,0);
        assertEquals("cover",e.style().fit);
        assertEquals(100,e.style().scale);
        e.move(-1,0);
        assertEquals("paper",e.style().fit);
        e.move(0,1);
        for(int n=0;n<32;n++) e.move(-1,0);
        assertEquals(70,e.style().scale);
        assertFalse(e.back());
        assertTrue(e.draft().follows());
        assertTrue(e.back());
        e.confirm();
        e.move(0,1);
        e.move(1,0);
        assertFalse(e.confirm());
        assertTrue(e.confirm());
        PosterLayout saved=PosterLayout.read(e.draft().encode());
        assertEquals(79,saved.scale);
        assertNull(saved.fit);
        assertEquals(-1,saved.position);
        PosterLayoutEditor reopen=new PosterLayoutEditor(PAPER,saved,false);
        assertEquals(79,reopen.style().scale);
        reopen.move(1,0);
        assertTrue(reopen.confirm());
        assertEquals(1,reopen.draft().position);
        assertEquals(79,reopen.draft().scale);
        reopen.select(PosterLayoutEditor.FOLLOW);
        assertTrue(reopen.confirm());
        assertTrue(reopen.draft().follows());
        assertEquals(78,reopen.style().scale);
    }

    @Test public void advancedResetKeepsThePinnedSideAndVideoCyclesBetweenTwoModes() {
        PosterLayout previous = PosterLayout.read("bottom-right").withFit("contain").withScale(87);
        PosterLayoutEditor e = new PosterLayoutEditor(COVER,previous,true);
        e.select(PosterLayoutEditor.ADVANCED);
        e.confirm();
        assertEquals(2,e.fitCount());
        for(int i=0;i<4;i++) {
            e.move(1,0);
            assertNotEquals("paper",e.style().fit);
        }
        e.move(0,1);
        for(int i=0;i<20;i++) e.move(1,0);
        assertEquals(100,e.style().scale);
        e.move(0,1);
        e.move(-1,0);
        assertFalse(e.confirm());
        assertEquals("bottom-right",e.draft().encode());
        assertEquals(3,e.style().anchor);
        assertEquals("cover",e.style().fit);
        assertTrue(e.confirm());
    }

    @Test public void onlyTheMenuMakesRoomAndThePictureNeverStretches() {
        for (int side=0; side<4; side++) for (int width : new int[]{70,78,81,99,100}) {
            PosterLayout local=PosterLayout.FOLLOW.withPosition(side).withScale(width);
            PosterStyle paper=new PosterStyle(PAPER,local,false);
            float[] bounds=paper.paperBounds(16f/9);
            assertEquals(width*19.2f,bounds[2],.55f);
            assertEquals(width*10.8f,bounds[3],.55f);
            assertEquals(16f/9,bounds[2]/bounds[3],.001f);
            assertTrue(bounds[0]>=-.01f && bounds[1]>=-.01f);
            assertTrue(bounds[0]+bounds[2]<=1920.1f && bounds[1]+bounds[3]<=1080.1f);
            if (side==0) assertEquals(1920,bounds[0]+bounds[2],.01f);
            if (side==1) assertEquals(0,bounds[0],.01f);
            if (side>=2) assertEquals(960,bounds[0]+bounds[2]/2,.01f);
            for(boolean video:new boolean[]{false,true}) {
                PosterStyle image=new PosterStyle(COVER,local,video);
                assertEquals(width/100f,image.surfaceScale(false),.0001f);
                assertEquals(1f,image.surfaceScale(true),.0001f);
                assertEquals(0f,image.offsetX(true),.0001f);
                assertEquals(0f,image.offsetY(true),.0001f);
                assertEquals(side==0?(100-width)*.005f:side==1?(width-100)*.005f:0f,image.offsetX(false),.0001f);
                assertTrue(Math.abs(image.offsetY(false))<=(100-width)*.005f+.0001f);
            }
        }
    }

    static final WallpaperDesign PAPER = WallpaperDesign.read("left","#161C2C","#C41A1A",0,"paper","auto");
    static final WallpaperDesign COVER = WallpaperDesign.read("right","#FFFFFF","#1B559C",52,"cover","auto");

    @Test public void theSubscriptionLeadsAndOnlyEditedPropertiesStickAfterRestart() throws Exception {
        PosterLayout original=PosterLayout.read("");
        assertTrue(original.follows());
        PosterStyle first=new PosterStyle(PAPER,original,false);
        assertEquals(78,first.scale);
        assertEquals(73,new PosterStyle(PAPER,PosterLayout.read("bottom-right"),false).scale);
        assertEquals(100,new PosterStyle(COVER,original,false).scale);
        assertEquals("bottom-left",PosterLayout.read("bottom-left").encode());
        PosterLayout custom=PosterLayout.read(original.withScale(89).encode());
        assertEquals(-1,custom.position);
        assertEquals("paper",new PosterStyle(PAPER,custom,false).fit);
        assertEquals(1,new PosterStyle(COVER,custom,false).anchor);
        assertEquals(89,new PosterStyle(COVER,custom,false).scale);
        PosterLayout pinned=PosterLayout.read(custom.withPosition(2).withFit("contain").encode());
        PosterStyle applied=new PosterStyle(PAPER,pinned,false);
        assertEquals(2,applied.anchor);
        assertEquals("contain",applied.fit);
        assertEquals(89,applied.scale);
        assertTrue(PosterLayout.read("bad").follows());
        assertTrue(PosterLayout.read("{broken").follows());
        assertTrue(PosterLayout.read("{\"desktopScale\":200,\"fit\":\"broken\"}").follows());
        WallpaperDesign preset=WallpaperDesign.read(PAPER.json().put("desktopScale",84));
        assertEquals(84,new PosterStyle(preset,original,false).scale);
        assertEquals(100,new PosterStyle(preset,original.withFit("cover"),false).scale);
        assertEquals(89,new PosterStyle(preset,custom,false).scale);
        assertNotEquals("paper",new PosterStyle(PAPER,original,true).fit);
        assertEquals("",original.encode());
    }
}
