package com.gathin.tvhome;
import org.junit.Test;
import static org.junit.Assert.*;

public class SideKeysTest {
    @Test public void onlyASecondQuickTapOpensAndIsConsumedAsOnePair() {
        SideKeys k = new SideKeys(400);
        assertFalse(k.event(SideKeys.MENU,true,1000,0,false,false).consume);
        assertFalse(k.event(SideKeys.MENU,false,1090,0,false,false).consume);
        assertEquals(SideKeys.Reply.EAT,k.event(SideKeys.MENU,true,1250,0,false,false));
        assertEquals(SideKeys.Reply.OPEN,k.event(SideKeys.MENU,false,1320,0,false,false));
        assertTrue(SideKeys.Reply.OPEN.consume);
        assertTrue(k.event(SideKeys.MENU,true,1390,0,false,true).consume);
        assertEquals(SideKeys.Reply.BACK,k.event(SideKeys.MENU,false,1480,0,false,true));
        assertFalse(k.event(SideKeys.MENU,true,1570,0,false,false).consume);
        assertFalse(k.event(SideKeys.MENU,false,1620,0,false,false).consume);
    }

    @Test public void onlyAnUninterruptedFirstReleaseCanOpenWallpapers() {
        SideKeys k=new SideKeys(450);
        k.event(SideKeys.MENU,true,50,0,true,false);
        k.event(SideKeys.MENU,false,100,0,true,false);
        assertTrue(k.pendingTap());
        k.event(SideKeys.MENU,true,420,0,false,false);
        assertFalse(k.pendingTap());
        assertEquals(SideKeys.Reply.OPEN,k.event(SideKeys.MENU,false,480,0,false,false));
        assertFalse(k.pendingTap());
        k.event(SideKeys.MENU,true,800,0,false,false);
        k.event(SideKeys.MENU,true,850,1,false,false);
        k.event(SideKeys.MENU,false,900,0,false,false);
        assertFalse(k.pendingTap());
        k.event(SideKeys.MENU,true,980,0,false,false);
        k.event(SideKeys.MENU,false,1020,0,false,false);
        k.event(android.view.KeyEvent.KEYCODE_DPAD_DOWN,true,1100,0,false,false);
        assertFalse(k.pendingTap());
    }

    @Test public void symmetricMenuFlagsAreRecognizedWhileAnInterruptedPressStillCancels() {
        SideKeys k=new SideKeys(450);
        k.event(SideKeys.MENU,true,100,0,true,false);
        k.event(SideKeys.MENU,false,170,0,true,false);
        assertTrue(k.event(SideKeys.MENU,true,290,0,true,false).consume);
        assertEquals(SideKeys.Reply.OPEN,k.event(SideKeys.MENU,false,345,0,true,false));
        k.event(SideKeys.MENU,true,1000,0,false,false);
        k.event(SideKeys.MENU,false,1080,0,true,false);
        assertEquals(SideKeys.Reply.PASS,k.event(SideKeys.MENU,true,1210,0,false,false));
    }

    @Test public void singlePressLongPressAndChordsKeepTheirOriginalBehavior() {
        SideKeys k = new SideKeys(400);
        assertFalse(k.event(SideKeys.MENU,true,100,0,false,false).consume);
        assertFalse(k.event(SideKeys.MENU,true,600,1,false,false).consume);
        assertFalse(k.event(SideKeys.MENU,false,790,0,false,false).consume);
        assertFalse(k.event(SideKeys.MENU,true,900,0,false,false).consume);
        assertFalse(k.event(SideKeys.MENU,false,930,0,false,false).consume);
        assertFalse(k.event(android.view.KeyEvent.KEYCODE_VOLUME_UP,true,1000,0,false,false).consume);
        assertFalse(k.event(SideKeys.MENU,true,1100,0,false,false).consume);
        assertFalse(k.event(SideKeys.MENU,false,1210,0,false,false).consume);
        assertFalse(k.event(SideKeys.MENU,true,1910,0,false,false).consume);
        assertFalse(k.event(SideKeys.MENU,false,2020,0,false,false).consume);
        assertTrue(k.event(SideKeys.MENU,true,2120,0,false,false).consume);
        assertEquals(SideKeys.Reply.EAT,k.event(SideKeys.MENU,false,2190,0,true,false));
        assertFalse(k.event(SideKeys.MENU,true,2310,0,false,false).consume);
    }


    @Test public void navigationStaysInThePanelButHomePowerVolumeAndOtherAppsAreFree() {
        SideKeys k = new SideKeys(500);
        int back = android.view.KeyEvent.KEYCODE_BACK;
        int ok = android.view.KeyEvent.KEYCODE_DPAD_CENTER;
        int down = android.view.KeyEvent.KEYCODE_DPAD_DOWN;
        assertFalse(k.event(down,true,0,0,false,false).consume);
        assertFalse(k.event(down,false,18,0,false,true).consume);
        assertEquals(SideKeys.Op.NEXT,k.event(down,true,0,0,false,true).op);
        assertTrue(k.event(down,false,31,0,false,true).consume);
        assertTrue(k.event(ok,true,0,0,false,true).consume);
        assertEquals(SideKeys.Op.CHOOSE,k.event(ok,false,32,0,false,true).op);
        assertTrue(k.event(back,true,0,0,false,true).consume);
        assertEquals(SideKeys.Op.BACK,k.event(back,false,71,0,false,true).op);
        for (int code : new int[]{3,24,25,26,85,219}) assertFalse(k.event(code,true,0,0,false,true).consume);
    }

    @Test public void cancellationAndTimeoutCannotForwardHalfAPressOrRunTheNextAction() {
        SideKeys k = new SideKeys(500);
        int ok = android.view.KeyEvent.KEYCODE_DPAD_CENTER;
        k.event(SideKeys.MENU,true,0,0,false,false);
        k.event(SideKeys.MENU,false,45,0,true,false);
        assertFalse(k.event(SideKeys.MENU,true,110,0,false,false).consume);
        k.event(ok,true,0,0,false,true);
        assertEquals(SideKeys.Reply.EAT,k.event(ok,false,35,0,false,false));
        k.event(ok,true,0,0,false,true);
        assertEquals(SideKeys.Reply.EAT,k.event(ok,false,35,0,true,true));
        assertFalse(k.event(ok,false,74,0,false,false).consume);
    }


    @Test public void extensionLeavesHomeGesturesAloneAndFinishesAnOwnedRelease() {
        SideKeys service=new SideKeys(400);
        SideKeys home=new SideKeys(400);
        for(int i=0;i<4;i++) {
            boolean down=i%2==0;
            assertFalse(service.finishOwnedPress(SideKeys.MENU,down,0));
            SideKeys.Reply result=home.event(SideKeys.MENU,down,100+i*60,0,false,false);
            assertEquals(i==3,result==SideKeys.Reply.OPEN);
        }
        assertFalse(service.event(SideKeys.MENU,true,400,0,false,false).consume);
        assertFalse(service.event(SideKeys.MENU,false,470,0,false,false).consume);
        assertTrue(service.event(SideKeys.MENU,true,510,0,false,false).consume);
        assertTrue(service.finishOwnedPress(SideKeys.MENU,false,0));
        assertFalse(service.finishOwnedPress(SideKeys.MENU,true,0));
        assertFalse(service.finishOwnedPress(SideKeys.MENU,false,0));
    }
}
