package com.gathin.tvhome;

import java.util.Locale;

/** A fallback only. Explicit category choices and known launch components take precedence. */
final class AppCategory {
    private AppCategory() { }

    static String guess(String pkg, String label) {
        String value = (pkg + " " + label).toLowerCase(Locale.ROOT);
        // "tv" is the platform, including calendars, settings and browsers.
        if (any(value,"电视管家","日历","设置","浏览器","browser","tv bro")) return "工具";
        if (any(value,"office","word","excel","docs","meeting","zoom","teams","办公","会议","文档")) return "办公";
        if (any(value,"game","steam","retro","arcade","游戏")) return "游戏";
        if (any(value,"video","media","movie","music","player","youtube","smarttube","bilibili","iqiyi","youku",
                "qqlive","xiaodianshi","him188.ani","vlc","视听","腾讯视频","芒果","影院","直播","音乐","相册","哔哩")) return "影音";
        return "工具";
    }

    private static boolean any(String value, String... needles) {
        for (String needle : needles) if (value.contains(needle)) return true;
        return false;
    }
}
