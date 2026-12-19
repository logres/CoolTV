package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class GridNavigationTest {
    @Test public void partialCommonRowsClampVerticalAndReturnLeftToRail() {
        assertEquals(1,GridNavigation.groupedTarget(1,7,2,1,0));
        assertEquals(3,GridNavigation.groupedTarget(1,7,2,0,1));
        assertEquals(1,GridNavigation.groupedTarget(6,7,2,0,-1));
        assertEquals(-1,GridNavigation.groupedTarget(2,7,2,-1,0));
        assertEquals(0,GridNavigation.groupedTarget(0,3,0,0,-1));
    }
    @Test public void shelfEdgesNeverWrapOrLeaveTheLastRow() {
        for(int columns=1;columns<=8;columns++) {
            for(int count=1;count<=32;count++) {
                for(int start=0;start<count;start+=columns) {
                    int last=Math.min(count,start+columns)-1;
                    assertEquals(-1,GridNavigation.appTarget(start,count,columns,-1,0));
                    assertEquals(last,GridNavigation.appTarget(last,count,columns,1,0));
                }
            }
        }
    }

    @Test public void appShelfHasALeftRailAndDoesNotWrapAtRowBoundaries() {
        assertEquals(-1, GridNavigation.appTarget(5,18,5,-1,0));
        assertEquals(4, GridNavigation.appTarget(4,18,5,1,0));
        assertEquals(17, GridNavigation.appTarget(14,18,5,0,1));
        assertEquals(17, GridNavigation.appTarget(17,18,5,1,0));
        assertEquals(12, GridNavigation.appTarget(17,18,5,0,-1));
        assertEquals(17, GridNavigation.appTarget(17,18,5,0,1));
        assertEquals(0, GridNavigation.appTarget(0,1,5,0,-1));
        assertEquals(1, GridNavigation.appTarget(2,5,5,-1,0));
    }

}
