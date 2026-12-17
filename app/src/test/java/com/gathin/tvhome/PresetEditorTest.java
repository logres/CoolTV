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
        b.resize(37,10,10);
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
        b.pickup(true);
        assertFalse(b.held());
        b.open(true);
        b.selected.select(2);
        b.pickup(true);
        b.arrow(0,1);
        assertEquals(5,b.grid.index);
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

    @Test public void tabsBelongToTheGridAndHeaderSkipsEmptyTrial() {
        PresetBoard b=new PresetBoard();
        b.resize(37,0,0);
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
        b.resize(37,1,1);
        b.arrow(1,0);
        b.arrow(1,0);
        assertEquals(PresetBoard.PLAY,b.choice);
        b.open(true);
        assertFalse(b.pickup(true));
        b.arrow(0,-1);
        b.arrow(1,0);
        assertEquals(PresetBoard.Zone.TABS,b.zone);
        assertEquals(PresetBoard.CHOSEN,b.choice);
        b.arrow(0,1);
        b.resize(37,0,0);
        assertEquals(PresetBoard.GALLERY,b.choice);
        b.open(false);
        b.resize(0,2,2);
        assertEquals(PresetBoard.Zone.TABS,b.zone);
        assertEquals(PresetBoard.FILTER,b.choice);
    }

    @Test public void aBlockedKeyKeepsUndoUntilFocusActuallyMoves() {
        PresetBoard b=new PresetBoard();
        b.resize(37,13,12);
        b.open(true);
        assertFalse(b.pickup(false));
        b.arrow(-1,0);
        assertFalse(b.leaveSlot(0));
        assertEquals(13,b.grid.size);
        assertEquals(4,b.grid.columns);
        b.arrow(1,0);
        assertTrue(b.leaveSlot(0));
        assertEquals(0,b.grid.index);
        assertEquals(12,b.grid.size);
        assertEquals(3,b.grid.columns);
        assertTrue(b.pickup(true));
        b.arrow(1,0);
        b.drop(true);
        assertEquals(0,b.grid.index);
        b.resize(37,1,0);
        b.arrow(0,-1);
        assertTrue(b.leaveSlot(0));
        assertEquals(0,b.grid.size);
        assertEquals(PresetBoard.Zone.TABS,b.zone);
        assertEquals(PresetBoard.GALLERY,b.choice);
    }

    @Test public void movingOffARemovalFollowsTheOldNeighborAcrossRowsAndDensityChanges() {
        for(int n:new int[]{2,3,6,7,12,13,24,25,37,44,81}) {
            for(int hole=0;hole<n;hole++) for(int d:new int[]{-1,1,-2,2,-3,3}) {
                PresetBoard b=new PresetBoard();
                b.resize(44,n,n-1);
                b.open(true);
                b.selected.select(hole);
                if(Math.abs(d)==3) b.grid.page(d/3);
                else if(Math.abs(d)==2) b.arrow(0,d/2);
                else b.arrow(d,0);
                int target=b.selected.index;
                boolean left=b.zone!=PresetBoard.Zone.GRID || target!=hole;
                assertEquals(left,b.leaveSlot(hole));
                assertEquals(left?n-1:n,b.grid.size);
                if(target!=hole) assertEquals(target-(target>hole?1:0),b.grid.index);
                assertTrue(b.grid.index>=b.grid.first() && b.grid.index<b.grid.end());
            }
        }
    }

    @Test public void bothPagesShareTheSameDensityAndKeepTheirSlotsDuringRemoval() {
        PresetBoard b=new PresetBoard();
        for(int size:new int[]{0,1,2,6,7,12,13,24,25,37,40,41,127}) {
            b.resize(size,size,size);
            int columns=size<=6?2:size<=12?3:4;
            for(PresetBoard.Grid g:new PresetBoard.Grid[]{b.gallery,b.selected}) {
                g.select(0);
                assertEquals(columns,g.columns);
                assertEquals((size+columns-1)/columns,g.totalRows());
                assertEquals(Math.min(size,24),g.end());
                assertEquals(size>24,g.scrolls());
                g.move(0,1);
                assertEquals(size>columns?columns:0,g.index);
                g.select(size-1);
                assertEquals(size,g.end());
            }
            b.resize(size,size,0);
            assertEquals(columns,b.selected.columns);
            assertEquals(Math.max(size-1,0),b.selected.index);
        }
    }

    @Test public void sameArtFollowsBetweenDifferentPositionsWithoutLosingTheScroll() {
        PresetBoard b=new PresetBoard();
        b.resize(44,34,34);
        b.gallery.select(39);
        int row=b.gallery.top;
        b.open(true,27);
        assertEquals(27,b.grid.index);
        assertTrue(b.grid.first()<=27 && b.grid.end()>27);
        assertTrue(b.pickup(true));
        b.arrow(0,1);
        b.open(false,39);
        assertTrue(b.ordering());
        assertEquals(31,b.grid.index);
        b.drop(false);
        b.open(false,39);
        assertEquals(39,b.grid.index);
        assertEquals(row,b.grid.top);
        b.open(true,31);
        assertEquals(31,b.grid.index);
    }

    @Test public void unmatchedRoundTripDoesNotStealTheOtherPagesCursor() {
        PresetBoard b=new PresetBoard();
        b.resize(44,17,17);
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
        b.resize(2,0,0);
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
