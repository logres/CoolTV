package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.*;

public class IconPlanTest {
    @Test public void onePackOnlyFallsBackToTheApplication() {
        assertEquals("original",IconPlan.DEFAULT.resolve(false,true));
        assertEquals("original",IconPlan.read("oss","builtin").resolve(false,true));
        assertEquals("local:墨线",IconPlan.read("local:墨线",null).resolve(true,true));
        assertEquals("builtin",IconPlan.read("builtin",null).resolve(false,true));
        assertEquals("original",IconPlan.read("builtin",null).resolve(false,false));
    }

    @Test public void migrateMixedChoicesUsingOnlyTheExplicitBase() {
        assertEquals("oss",IconPlan.read("mix","oss").mode);
        assertEquals("original",IconPlan.read("mix","auto").mode);
        assertEquals("original",IconPlan.read("auto","local").mode);
        assertFalse(IconPlan.whole("mix"));
        assertFalse(IconPlan.whole("local:../外部"));
        assertFalse(IconPlan.whole("oss:"));
        assertTrue(IconPlan.whole("oss@"+"b".repeat(64)+":星空"));
    }
}
