package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.*;

public class UhdModeTest {
    @Test public void leaveLowerResolutionAndLetterboxedSourcesAlone() {
        assertTrue(UhdMode.fits(3840,2160));
        assertTrue(UhdMode.fits(4000,2251));
        assertTrue(UhdMode.fits(4093,2300));
        assertTrue(UhdMode.fits(5120,2880));
        assertFalse(UhdMode.fits(1920,1080));
        assertFalse(UhdMode.fits(3840,1600));
        assertFalse(UhdMode.fits(3840,2373));
        assertFalse(UhdMode.fits(0,0));
    }
}
