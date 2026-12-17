package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public final class AppCategoryTest {
    @Test public void televisionPlatformDoesNotMakeUtilitiesIntoVideoApps() {
        assertEquals("工具",AppCategory.guess("com.xiaomi.mitv.tvmanager","电视管家"));
        assertEquals("工具",AppCategory.guess("com.xiaomi.mitv.calendar","日历"));
        assertEquals("工具",AppCategory.guess("com.xiaomi.mitv.settings","设置"));
        assertEquals("工具",AppCategory.guess("org.phlox.tvwebbrowser","TV Bro"));
        assertEquals("工具",AppCategory.guess("org.example.tv","Clock"));
        assertEquals("影音",AppCategory.guess("org.smarttube.stable","SmartTube"));
        assertEquals("影音",AppCategory.guess("me.him188.ani.tv","Ani"));
        assertEquals("影音",AppCategory.guess("org.videolan.vlc","VLC"));
        assertEquals("影音",AppCategory.guess("com.tencent.qqlivektv","云视听极光"));
        assertEquals("影音",AppCategory.guess("com.xiaodianshi.tv.yst","云视听小电视"));
        assertEquals("影音",AppCategory.guess("org.x","Nova Video Player"));
        assertEquals("游戏",AppCategory.guess("com.retrogame.tv","Retro Game"));
        assertEquals("办公",AppCategory.guess("com.example.officetv","视频会议"));
    }
}
