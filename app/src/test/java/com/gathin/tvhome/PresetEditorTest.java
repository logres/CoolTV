package com.gathin.tvhome;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class PresetEditorTest {
    @Test public void rightPaneReturnsToTheSameEdgesAfterZoom() {
        PresetViewport v=new PresetViewport();
        for(int[] frame:new int[][]{{1920,1080,950,291,890,501},{3840,2160,1900,582,1780,1002},
                {1280,720,633,194,594,334}}) {
            for(boolean wide:new boolean[]{false,true,false}) {
                v.set(frame[0],frame[1],wide);
                assertEquals(wide?0:frame[2],v.left);
                assertEquals(wide?0:frame[3],v.top);
                assertEquals(wide?frame[0]:frame[4],v.width());
                assertEquals(wide?frame[1]:frame[5],v.height());
            }
        }
    }

    @Test public void onlyTabsChangePageAndTheyPreserveBothPositions() {
        PresetBoard b=new PresetBoard();
        b.resize(37,10,false);
        assertEquals(4,b.gallery.columns);
        assertEquals(24,b.gallery.end());
        b.gallery.select(1);
        for(int i=0;i<8;i++) b.arrow(0,1);
        assertEquals(33,b.gallery.index);
        assertEquals(37,b.gallery.end());
        b.arrow(0,1);
        assertEquals(33,b.gallery.index);
        b.arrow(-1,0);
        b.arrow(0,1);
        assertEquals(36,b.gallery.index);
        b.pickup();
        assertFalse(b.held());
        b.open(true);
        b.selected.select(2);
        b.pickup();
        b.arrow(0,1);
        assertEquals(3,b.grid.index);
        b.open(false);
        assertTrue(b.ordering());
        b.drop(true);
        assertEquals(2,b.grid.index);
        b.open(false);
        assertEquals(36,b.grid.index);
        assertEquals(16,b.grid.first());
        b.open(true);
        assertEquals(2,b.grid.index);
    }

    @Test public void tabsBelongToTheGridAndUndoOnlyAppearsAfterRemoval() {
        PresetBoard b=new PresetBoard();
        b.resize(37,0,false);
        b.arrow(0,-1);
        assertEquals(PresetBoard.Zone.TABS,b.zone);
        assertEquals(PresetBoard.GALLERY,b.choice);
        b.arrow(1,0);
        assertEquals(PresetBoard.CHOSEN,b.choice);
        b.arrow(1,0);
        assertEquals(PresetBoard.FILTER,b.choice);
        b.arrow(0,-1);
        assertEquals(PresetBoard.Zone.HEADER,b.zone);
        assertEquals(PresetBoard.MORE,b.choice);
        b.arrow(-1,0);
        assertEquals(PresetBoard.RENAME,b.choice);
        b.arrow(-1,0);
        assertEquals(PresetBoard.BACK,b.choice);
        b.resize(37,1,false);
        b.arrow(1,0);
        b.arrow(1,0);
        assertEquals(PresetBoard.MORE,b.choice);
        b.resize(37,1,true);
        b.arrow(-1,0);
        assertEquals(PresetBoard.UNDO,b.choice);
        b.resize(37,1,false);
        assertEquals(PresetBoard.MORE,b.choice);
        b.open(true);
        assertFalse(b.pickup());
        b.arrow(0,-1);
        b.arrow(1,0);
        assertEquals(PresetBoard.Zone.TABS,b.zone);
        assertEquals(PresetBoard.CHOSEN,b.choice);
        b.arrow(0,1);
        b.resize(37,0,false);
        assertEquals(PresetBoard.GALLERY,b.choice);
        b.open(false);
        b.resize(0,2,false);
        assertEquals(PresetBoard.Zone.TABS,b.zone);
        assertEquals(PresetBoard.FILTER,b.choice);
    }

    @Test public void twoPressRemovalIsScopedToTheCurrentRowAndCannotStartDuringSorting() {
        PresetBoard b=new PresetBoard();
        b.resize(37,6,false);
        assertFalse(b.removePress());
        b.open(true);
        assertFalse(b.removePress());
        assertTrue(b.confirming());
        assertFalse(b.pickup());
        b.arrow(0,1);
        assertFalse(b.confirming());
        assertFalse(b.removePress());
        b.cancelRemoval();
        assertFalse(b.removePress());
        assertTrue(b.removePress());
        assertFalse(b.confirming());
        assertTrue(b.pickup());
        assertFalse(b.removePress());
        b.drop(false);
        assertFalse(b.removePress());
        b.open(false);
        assertFalse(b.confirming());
    }

    @Test public void confirmedRemovalCompactsTheListAndKeepsTheNearestSurvivingRow() {
        for(int n:new int[]{1,2,3,6,7,12,13,24,25,37,44,81}) {
            for(int hole=0;hole<n;hole++) {
                PresetBoard b=new PresetBoard();
                b.resize(44,n,false);
                b.open(true);
                b.selected.select(hole);
                assertFalse(b.removePress());
                assertTrue(b.removePress());
                b.resize(44,n-1,true);
                assertEquals(n-1,b.grid.size);
                if(n==1) assertEquals(PresetBoard.Zone.TABS,b.zone);
                else {
                    assertEquals(Math.min(hole,n-2),b.grid.index);
                    assertTrue(b.grid.index>=b.grid.first() && b.grid.index<b.grid.end());
                }
                assertFalse(b.confirming());
            }
        }
    }

    @Test public void galleryRemainsAdaptiveButSelectedIsAlwaysOneList() {
        PresetBoard b=new PresetBoard();
        for(int size:new int[]{0,1,2,6,7,12,13,24,25,37,40,41,127}) {
            b.resize(size,size,false);
            int columns=size<=6?2:size<=12?3:4;
            assertEquals(columns,b.gallery.columns);
            assertEquals(1,b.selected.columns);
            assertEquals(6,b.selected.rows);
            for(PresetBoard.Grid g:new PresetBoard.Grid[]{b.gallery,b.selected}) {
                g.select(0);
                assertEquals((size+g.columns-1)/g.columns,g.totalRows());
                assertEquals(Math.min(size,g.columns*g.rows),g.end());
                assertEquals(size>g.columns*g.rows,g.scrolls());
                g.move(0,1);
                assertEquals(size>g.columns?g.columns:0,g.index);
                g.select(size-1);
                assertEquals(size,g.end());
            }
            b.resize(size,size,false);
            assertEquals(1,b.selected.columns);
            assertEquals(Math.max(size-1,0),b.selected.index);
        }
    }

    @Test public void rightOnlyRetractsAnExposedActionAndLeavesTheRowAvailableForSorting() {
        PresetBoard b=new PresetBoard();
        b.resize(41,9,false);
        b.open(true,7);
        int top=b.grid.top;
        assertFalse(b.removePress());
        b.arrow(1,0);
        assertFalse(b.confirming());
        b.arrow(1,0);
        assertEquals(7,b.grid.index);
        assertEquals(top,b.grid.top);
        assertTrue(b.pickup());
        b.arrow(0,1);
        assertEquals(8,b.grid.index);
        b.drop(true);
        assertEquals(7,b.grid.index);
        b.resize(41,1,false);
        assertFalse(b.pickup());
        assertFalse(b.removePress());
        assertTrue(b.removePress());
    }

    @Test public void sameArtFollowsBetweenDifferentPositionsWithoutLosingTheScroll() {
        PresetBoard b=new PresetBoard();
        b.resize(44,34,false);
        b.gallery.select(39);
        int row=b.gallery.top;
        b.open(true,27);
        assertEquals(27,b.grid.index);
        assertTrue(b.grid.first()<=27 && b.grid.end()>27);
        assertTrue(b.pickup());
        b.arrow(0,1);
        b.open(false,39);
        assertTrue(b.ordering());
        assertEquals(28,b.grid.index);
        b.drop(false);
        b.open(false,39);
        assertEquals(39,b.grid.index);
        assertEquals(row,b.grid.top);
        b.open(true,28);
        assertEquals(28,b.grid.index);
    }

    @Test public void unmatchedRoundTripDoesNotStealTheOtherPagesCursor() {
        PresetBoard b=new PresetBoard();
        b.resize(44,17,false);
        b.gallery.select(39);
        b.selected.select(3);
        b.open(true,-1);
        assertEquals(3,b.grid.index);
        b.open(false,5);
        assertEquals(39,b.grid.index);
        b.open(true,-1);
        b.arrow(0,1);
        b.open(false,2);
        assertEquals(2,b.grid.index);
        b.open(true,7);
        b.open(false,-1);
        assertEquals(2,b.grid.index);
        b.open(true,10);
        assertEquals(7,b.grid.index);
        b.resize(2,0,false);
        b.open(false,-1);
        assertTrue(b.grid.index<2);
    }

    @Test public void directionsStayOnAxisAndInBoundsAfterResizing() {
        PresetBoard b=new PresetBoard();
        for(PresetBoard.Grid grid:new PresetBoard.Grid[]{b.gallery,b.selected}) {
            for(int count:new int[]{1,2,6,7,12,13,24,25,37,40,41,127,2}) {
                grid.resize(count);
                assertTrue(grid.end()-grid.first()<=PresetBoard.CAPACITY);
                for(int i=0;i<count;i++) {
                    for(int d:new int[]{-1,1}) {
                        grid.select(i);
                        grid.move(d,0);
                        assertEquals(i/grid.columns,grid.index/grid.columns);
                        grid.select(i);
                        grid.move(0,d);
                        assertEquals(i%grid.columns,grid.index%grid.columns);
                        assertTrue(grid.index>=grid.first() && grid.index<grid.end());
                        grid.page(d);
                        assertEquals(i%grid.columns,grid.index%grid.columns);
                        assertTrue(grid.index>=grid.first() && grid.index<grid.end());
                    }
                }
            }
        }
    }
}
