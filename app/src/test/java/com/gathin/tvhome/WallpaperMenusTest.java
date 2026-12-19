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
        assertEquals(Arrays.asList("图片和视频","壁纸包","图库文件夹","扫描导入目录"),names(WallpaperMenus.imports()));
    }

    @Test public void filterMarksTheSavedValueSeparatelyFromTheCursor() {
        WallpaperMenu p=WallpaperMenus.filter(2,"山海风景","海报");
        assertEquals(Arrays.asList("全部类型","静态图","视频","带音轨","系列","来源"),names(p));
        assertTrue(p.current().checked);
        assertEquals("视频",p.current().label);
        p.move(2);
        assertTrue(p.current().opens);
        assertFalse(p.current().checked);
        assertTrue(p.rows.get(2).checked);
        assertEquals("山海风景",p.current().value);
    }

    @Test public void allSourcesDefaultToOneGridAndASeparateFilter() {
        WallpaperMenu all=WallpaperMenus.filter(0,"","全部");
        assertEquals("全部",all.rows.get(5).value);
        assertTrue(all.rows.get(5).opens);
        WallpaperFeed.Item kit=new WallpaperFeed.Item("image.jpg","",10,true,"kit");
        WallpaperFeed.Item web=new WallpaperFeed.Item("image.jpg","",10,false,"https:kit");
        WallpaperFeed.Item oss=new WallpaperFeed.Item("image.jpg","",10,false,"kit");
        assertNotEquals(GallerySources.key(kit),GallerySources.key(web));
        assertNotEquals(GallerySources.key(kit),GallerySources.key(oss));
    }

    @Test public void gearSeparatesDesktopAndSystem() {
        WallpaperMenus.Gear gear=new WallpaperMenus.Gear(true,"小米电视设置");
        assertEquals(Arrays.asList("输入源","小米电视设置","桌面设置"),names(gear.page));
        assertEquals(WallpaperMenus.Setting.DESKTOP,gear.action(2));
        assertEquals(WallpaperMenus.Setting.DESKTOP,new WallpaperMenus.Gear(false,null).action(0));
        WallpaperMenus.Gear desktop=new WallpaperMenus.Gear(true,"CoolTV","主题壁纸","已开启");
        assertTrue(desktop.page.rows.get(0).toggle);
        assertFalse(desktop.page.rows.get(0).opens);
        assertEquals("开",desktop.page.rows.get(0).value);
        assertEquals(Arrays.asList("界面动效","默认桌面","存储空间","恢复主题壁纸","跨应用侧栏"),names(desktop.page));
        assertEquals("扩展",desktop.page.lower);
        assertEquals(WallpaperMenus.Setting.SIDEBAR,desktop.action(desktop.page.separator));
        assertEquals("已开启",desktop.page.rows.get(desktop.page.separator).value);
        assertTrue(desktop.page.center(4)+55<1020);
        WallpaperMenu minimal=new WallpaperMenus.Gear(false,null,null,null).page;
        assertEquals("关",minimal.rows.get(0).value);
        assertEquals(Arrays.asList("界面动效","存储空间"),names(minimal));
    }

    @Test public void extensionRequiresAnExplicitChoice() {
        WallpaperMenu local=WallpaperMenus.sidebar(false);
        assertEquals("返回",local.current().label);
        assertEquals("前往无障碍设置",local.rows.get(1).label);
        assertFalse(local.rows.get(1).opens);
        assertEquals(Arrays.asList("返回","停用扩展"),names(WallpaperMenus.sidebar(true)));
    }
}
