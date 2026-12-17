package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.*;

public class IconPlanTest {
    @Test public void defaultPrecedenceAndWholePackIsolation() {
        assertEquals("local",IconPlan.DEFAULT.resolve("p",true,true,true));
        assertEquals("oss",IconPlan.DEFAULT.resolve("p",false,true,true));
        assertEquals("builtin",IconPlan.DEFAULT.select("builtin").resolve("p",true,true,true));
        assertEquals("original",IconPlan.DEFAULT.select("oss").resolve("p",true,false,true));
    }

    @Test public void picksFollowUpdatesAndSurviveTemporaryPackSwitches() {
        IconPlan mixed=IconPlan.DEFAULT.select("builtin").pick("p","oss").pick("q","original");
        IconPlan pure=mixed.select("local");
        assertEquals("local",pure.resolve("p",true,true,true));
        IconPlan restored=IconPlan.read(pure.mode,pure.base,pure.entries()).select("mix");
        assertEquals("builtin",restored.resolve("p",true,false,true));
        assertEquals("oss",restored.resolve("p",true,true,true));
        assertEquals("original",restored.resolve("q",true,true,true));
        assertEquals("builtin",restored.pick("p","follow").pick("q","follow").mode);
        assertEquals("local",pure.pick("q","original").resolve("p",true,true,true));
    }
}
