package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.*;

public class WallpaperToneTest {
    @Test public void aRecommendationMustBeAWholePercentageWithinTheWallpaperRange() {
        for(Object invalid:new Object[]{null,0,19,-115,"92",90.5,101,4294967382L}) assertEquals(0,WallpaperTone.level(invalid));
        for(int n=20;n<=100;n++) assertEquals(n,WallpaperTone.level(n));
    }

    @Test public void leftSoftensAndRightReturnsToTheOriginalWithoutWrapping() {
        assertEquals(95,WallpaperTone.step(100,-1));
        assertEquals(20,WallpaperTone.step(20,-1));
        assertEquals(73,WallpaperTone.step(68,1));
        assertEquals(100,WallpaperTone.step(98,1));
        assertEquals(100,WallpaperTone.step(100,1));
        assertEquals("原画",WallpaperTone.label(100));
        assertEquals("75%",WallpaperTone.label(75));
        assertEquals(0,WallpaperTone.overlay(100));
        assertEquals(0x80000000,WallpaperTone.overlay(50));
    }

    @Test public void reopeningUsesTheLastChoiceIncludingAnExplicitReturnToOriginal() {
        java.util.Map<String,Object> values=new java.util.HashMap<>();
        android.content.SharedPreferences prefs=memory(values);
        WallpaperTone current=WallpaperTone.load(prefs,"local:/current",null);
        current.set(WallpaperTone.step(current.value(),-1));
        assertEquals(95,WallpaperTone.load(memory(values),"local:/current",null).value());
        current.set(100);
        assertEquals(100,WallpaperTone.load(memory(values),"local:/current",null).value());
    }

    private static WallpaperDesign design(int level) throws Exception {
        return WallpaperDesign.read(WallpaperDesign.read("left","#FFFFFF","#334455",45,"cover","auto")
                .json().put("tone",level));
    }

    @Test public void localOverrideIsPerWorkAndVersionAndCanReturnToTheLatestRecommendation() throws Exception {
        java.util.Map<String,Object> values=new java.util.HashMap<>();
        android.content.SharedPreferences p=memory(values);
        String a="variant:game/print", b="variant:game/video", c="variant:other/print";
        WallpaperTone art=WallpaperTone.load(p,a,design(85));
        assertTrue(art.follows());
        assertEquals(85,art.value());
        assertEquals(100,WallpaperTone.load(p,"local:/images/print.jpg",null).value());
        assertTrue(values.isEmpty());
        art.set(100);
        assertFalse(art.follows());
        assertEquals(100,WallpaperTone.load(memory(values),a,design(80)).value());
        assertEquals(95,WallpaperTone.load(p,b,design(95)).value());
        assertEquals(90,WallpaperTone.load(p,c,design(90)).value());
        WallpaperTone video=WallpaperTone.load(p,b,design(95));
        video.set(75);
        WallpaperTone reloaded=WallpaperTone.load(memory(values),a,design(90));
        reloaded.follow();
        assertEquals(90,reloaded.value());
        assertEquals(85,WallpaperTone.load(p,a,design(85)).value());
        assertEquals(75,WallpaperTone.load(p,b,null).value());
        assertTrue(WallpaperTone.load(p,a,design(100)).follows());
    }

    @Test public void cloudAndLocalVersionsHaveIndependentOverrides() {
        java.util.Map<String,Object> values=new java.util.HashMap<>();
        android.content.SharedPreferences prefs=memory(values);
        WallpaperTone.load(prefs,"variant:oss/remote/coastal-light/screen",null).set(65);
        assertEquals(65,WallpaperTone.load(prefs,"variant:oss/remote/coastal-light/screen",null).value());
        assertTrue(WallpaperTone.load(prefs,"variant:local/coastal-light/screen",null).follows());
    }

    @Test public void changesToAPreviewNeverChangeTheCurrentFileOrSiblingVersions() throws Exception {
        java.util.Map<String,Object> values=new java.util.HashMap<>();
        android.content.SharedPreferences p=memory(values);
        WallpaperTone active=WallpaperTone.load(p,"local:/a.jpg",null);
        WallpaperTone preview=WallpaperTone.load(p,"local:/b.jpg",null);
        preview.set(20);
        assertEquals(100,active.value());
        assertEquals(20,WallpaperTone.load(p,"local:/b.jpg",null).value());
        preview.set(100);
        assertFalse(preview.follows());
        preview.follow();
        assertEquals(0,values.size());
    }

    private static android.content.SharedPreferences memory(java.util.Map<String,Object> values) {
        // In-memory stand-in for Android's preferences at the storage boundary.
        return (android.content.SharedPreferences)java.lang.reflect.Proxy.newProxyInstance(
                WallpaperToneTest.class.getClassLoader(),new Class<?>[]{
                android.content.SharedPreferences.class,android.content.SharedPreferences.Editor.class},
                (p,m,a)->{
                    switch(m.getName()){
                        case "getInt": case "getString": return values.getOrDefault(a[0],a[1]);
                        case "contains": return values.containsKey(a[0]);
                        case "edit": return p;
                        case "putInt": values.put((String)a[0],a[1]); return p;
                        case "remove": values.remove(a[0]); return p;
                        case "apply": return null;
                        default: throw new UnsupportedOperationException(m.getName());
                    }
                });
    }
}
