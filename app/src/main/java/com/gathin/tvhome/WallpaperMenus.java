package com.gathin.tvhome;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static com.gathin.tvhome.WallpaperMenu.*;

/** The first row contains actions for the current view. Management stays on a separate page. */
final class WallpaperMenus {
    private WallpaperMenus() {}

    static WallpaperMenu sources(boolean paired,boolean web) {
        return new WallpaperMenu("壁纸来源",0,-1,Arrays.asList(
                link("folder","本地导入"),link("network","HTTPS 订阅",web?"已订阅":"添加"),
                link("cloud","OSS 订阅",paired?"已连接":"未连接")));
    }

    static WallpaperMenu cloud(boolean automatic,String status) {
        return new WallpaperMenu("OSS 订阅",0,2,Arrays.asList(
                new Row("refresh","立即刷新",status),toggle("refresh","自动刷新",automatic),
                new Row("remove","解除配对")));
    }

    static WallpaperMenu imports() {
        return new WallpaperMenu("本地导入",0,3,Arrays.asList(
                link("gallery","图片和视频"),link("stack","壁纸包"),link("folder","图库文件夹"),
                new Row("refresh","扫描导入目录")));
    }

    static final String[] MEDIA={"全部类型","静态图","视频","带音轨"};

    static WallpaperMenu filter(int type,String group) {
        List<Row> rows=new ArrayList<>();
        String[] icons={"stack","gallery","play","sound"};
        for (int i=0;i<MEDIA.length;i++) rows.add(choice(icons[i],MEDIA[i],type==i));
        rows.add(link("folder","作品集",group.isEmpty()?"全部":group));
        return new WallpaperMenu("筛选",type,4,rows);
    }

    static WallpaperMenu choose(String title, String icon, String[] values, int selected) {
        List<Row> rows=new ArrayList<>();
        for (int i=0;i<values.length;i++) rows.add(choice(icon,values[i],i==selected));
        return new WallpaperMenu(title,Math.max(0,selected),-1,rows);
    }

    static WallpaperMenu gear() {
        return new WallpaperMenu("设置",0,3,Arrays.asList(
                link("input","输入源"),link("stack","壁纸预设"),link("layout","桌面设置"),
                link("network","网络"),link("gear","电视设置")));
    }

    static WallpaperMenu desktop(boolean reorder,String remote,boolean sidebar) {
        List<Row> rows=new ArrayList<>();
        if(reorder)rows.add(link("order","应用排序"));
        rows.add(link("remote","菜单键",remote));
        rows.add(link("layout","快捷侧栏",sidebar?"跨应用":"仅桌面"));
        rows.add(link("filters","高级"));
        return new WallpaperMenu("桌面设置",0,rows.size()-1,rows);
    }

    static WallpaperMenu advanced(boolean animations,boolean effects) {
        List<Row> rows=new ArrayList<>();
        rows.add(toggle("cycle","动画",animations));
        if(animations)rows.add(toggle("sun","增强效果",effects));
        int separator=rows.size();
        rows.add(link("screen","默认桌面"));
        rows.add(link("gear","电视设置"));
        rows.add(link("back","恢复主题"));
        return new WallpaperMenu("高级",0,separator,rows);
    }

    static WallpaperMenu sound(WallpaperSound current) {
        List<Row> rows=new ArrayList<>();
        for(WallpaperSound mode:WallpaperSound.values())
            rows.add(choice(mode.icon,mode.label,mode==current));
        return new WallpaperMenu("壁纸声音",current.ordinal(),-1,rows);
    }
}
