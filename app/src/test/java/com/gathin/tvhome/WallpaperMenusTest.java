package com.gathin.tvhome;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class WallpaperMenusTest {
    private static List<String> names(WallpaperMenu page) {
        List<String> labels=new ArrayList<>();
        for(WallpaperMenu.Row row:page.rows) labels.add(row.label);
        return labels;
    }

    @Test public void aLocalGalleryHasNoDeadSyncControls() {
        WallpaperMenu menu=WallpaperMenus.sources(false,false);
        assertEquals(Arrays.asList("本地导入","HTTPS 订阅","OSS 仓库"),names(menu));
        assertEquals("未连接",menu.rows.get(2).value);
        assertEquals("已连接",WallpaperMenus.sources(true,false).rows.get(2).value);
        assertEquals(Arrays.asList("图片和视频","壁纸包","图库文件夹","扫描导入目录"),names(WallpaperMenus.imports()));
    }

    @Test public void filterMarksTheSavedValueSeparatelyFromTheCursor() {
        WallpaperMenu p=WallpaperMenus.filter(2,"山海风景");
        assertEquals(Arrays.asList("全部类型","静态图","视频","带音轨","作品集"),names(p));
        assertTrue(p.current().checked);
        assertEquals("视频",p.current().label);
        p.move(2);
        assertTrue(p.current().opens);
        assertFalse(p.current().checked);
        assertTrue(p.rows.get(2).checked);
        assertEquals("山海风景",p.current().value);
    }

    @Test public void pairedGallerySurfacesManualAndAutomaticSync() {
        WallpaperMenu on=WallpaperMenus.repository(true,"15:38");
        assertEquals(Arrays.asList("立即同步","持续同步","解除配对"),names(on));
        assertEquals("15:38",on.rows.get(0).value);
        assertTrue(on.rows.get(1).toggle);
        assertEquals("开",on.rows.get(1).value);
        assertEquals("关",WallpaperMenus.repository(false,"").rows.get(1).value);
        assertEquals("导入一次",WallpaperMenus.repository(false,"").rows.get(0).label);
    }

    @Test public void gearKeepsInputsFirstAndOneDesktop() {
        WallpaperMenu menu=WallpaperMenus.gear();
        assertEquals(Arrays.asList("输入源","壁纸预设","桌面设置","网络","电视设置"),names(menu));
        assertTrue(menu.current().opens);
        WallpaperMenu home=WallpaperMenus.desktop("壁纸预设",true);
        assertEquals(Arrays.asList("菜单键","快捷侧栏","高级"),names(home));
        assertEquals("壁纸预设",home.rows.get(0).value);
        assertEquals("跨应用",home.rows.get(1).value);
        assertEquals(Arrays.asList("菜单键","快捷侧栏","高级"),names(WallpaperMenus.desktop("默认",false)));
        WallpaperMenu extra=WallpaperMenus.advanced(true,false);
        assertEquals(Arrays.asList("动画","增强效果","默认桌面","电视设置","恢复主题"),names(extra));
        assertEquals("开",extra.rows.get(0).value);
        assertEquals("关",extra.rows.get(1).value);
        assertTrue(extra.rows.get(1).toggle);
        assertEquals(2,extra.separator);
        assertEquals(1,WallpaperMenus.advanced(false,false).separator);
    }

    @Test public void longCollectionSelectionCanScroll() {
        WallpaperMenu longList=WallpaperMenus.choose("作品集","folder",
                new String[]{"全部","a","b","c","d","e","f","g"},7);
        assertEquals("g",longList.current().label);
        assertTrue(longList.current().checked);
        assertEquals(8,longList.end());
    }
}
