package com.gathin.tvhome;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static com.gathin.tvhome.WallpaperMenu.*;

/** The first row contains actions for the current view. Management stays on a separate page. */
final class WallpaperMenus {
    private WallpaperMenus() {}

    static WallpaperMenu imports() {
        return new WallpaperMenu("本地导入",0,3,Arrays.asList(
                link("gallery","图片和视频"),link("stack","壁纸包"),link("folder","图库文件夹"),
                new Row("refresh","扫描导入目录")));
    }

    static final String[] MEDIA={"全部类型","静态图","视频","带音轨"};

    static WallpaperMenu filter(int type,String group,String source) {
        List<Row> rows=new ArrayList<>();
        String[] icons={"stack","gallery","play","sound"};
        for (int i=0;i<MEDIA.length;i++) rows.add(choice(icons[i],MEDIA[i],type==i));
        rows.add(link("folder","系列",group.isEmpty()?"全部":group));
        rows.add(link("network","来源",source));
        return new WallpaperMenu("筛选",type,4,rows);
    }

    static WallpaperMenu choose(String title, String icon, String[] values, int selected) {
        List<Row> rows=new ArrayList<>();
        for (int i=0;i<values.length;i++) rows.add(choice(icon,values[i],i==selected));
        return new WallpaperMenu(title,Math.max(0,selected),-1,rows);
    }

    enum Setting { INPUTS, SYSTEM, DESKTOP, SIDEBAR, MOTION, HOME, STORAGE, RESET }

    static final class Gear {
        private final List<Row> rows=new ArrayList<>();
        private final List<Setting> actions=new ArrayList<>();
        final WallpaperMenu page;

        Gear(boolean inputs,String system) {
            if(inputs) add(Setting.INPUTS,new Row("input","输入源"));
            if(system!=null) add(Setting.SYSTEM,new Row("gear",system));
            int boundary=rows.size();
            add(Setting.DESKTOP,link("layout","桌面设置"));
            page=new WallpaperMenu("设置",0,boundary,rows);
        }

        Gear(boolean motion,String home,String reset,String extension) {
            add(Setting.MOTION,toggle("cycle","界面动效",motion));
            if(home!=null) add(Setting.HOME,new Row("screen","默认桌面",home));
            add(Setting.STORAGE,link("folder","存储空间"));
            int boundary=rows.size();
            if(reset!=null) add(Setting.RESET,link("back","恢复"+reset));
            if(extension==null) {
                page=new WallpaperMenu("桌面设置",0,boundary,rows);
            } else {
                int split=rows.size();
                add(Setting.SIDEBAR,link("remote","跨应用侧栏",extension));
                page=new WallpaperMenu("桌面设置",0,split,rows,"常规","扩展");
            }
        }

        private void add(Setting action,Row row) { actions.add(action); rows.add(row); }
        Setting action(int index) { return actions.get(index); }
    }

    static WallpaperMenu sidebar(boolean running) {
        return new WallpaperMenu("跨应用侧栏",0,-1,Arrays.asList(
                new Row("back","返回"),
                running ? new Row("remote","停用扩展") : new Row("gear","前往无障碍设置")
        )).caption("在其他应用中双击菜单键");
    }

    static WallpaperMenu confirm(String title,String action) {
        return new WallpaperMenu(title,0,-1,Arrays.asList(new Row("back","取消"),new Row("tick",action)));
    }
}
