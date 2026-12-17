package com.gathin.tvhome;

import com.gathin.tvhome.WallpaperBadges.Media;
import org.junit.Test;
import static org.junit.Assert.*;

public class WallpaperBadgesTest {
    @Test public void favoriteIsIndependentOfTheMediaMark() {
        for (Media mark : Media.values()) {
            assertEquals(mark.describe(false, 4) + "，已收藏", mark.describe(true, 4));
        }
        assertEquals("，已收藏", Media.NONE.describe(true, 1));
    }

    @Test public void aSoundTrackAddsASpeakerOnlyToAVideo() {
        assertSame(Media.NONE, Media.of(false, false, 1));
        assertSame(Media.NONE, Media.of(false, true, 1));
        assertSame(Media.PLAY, Media.of(true, false, 1));
        assertSame(Media.PLAY_SOUND, Media.of(true, true, 1));
        assertEquals("，视频，带音轨", Media.PLAY_SOUND.describe(false, 1));
        assertEquals("，视频", Media.PLAY.describe(false, 1));
    }

    @Test public void aGroupDescribesTheWholeWorkBeforeItsIndividualCuts() {
        assertSame(Media.STACK, Media.of(false, false, 4));
        assertSame(Media.STACK, Media.of(true, true, 4));
        assertEquals("，4 个版本，已收藏", Media.STACK.describe(true, 4));
        assertSame(Media.PLAY_SOUND, Media.of(true, true, 1));
    }
}
