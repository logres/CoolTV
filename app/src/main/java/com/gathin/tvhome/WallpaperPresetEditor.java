package com.gathin.tvhome;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import android.os.SystemClock;
import android.widget.FrameLayout;
import com.gathin.tvhome.PresetBoard.Zone;
import java.util.LinkedHashMap;
import java.util.concurrent.ThreadPoolExecutor;

/** The gallery and play order share a preview. Only completed edits enter the serial save queue. */
final class WallpaperPresetEditor extends Dialog {
    private static final String[] KINDS={"全部","图片","视频"};
    private static final int HOLD=android.view.ViewConfiguration.getLongPressTimeout();
    private final MainActivity host;
    private final int slot;
    private final Board panel;
    private final WallpaperPresets library;
    private final WallpaperPresets.Draft draft;
    private final PresetBoard nav=new PresetBoard();
    private final RemotePress press=new RemotePress();
    private final PageMotion turns=new PageMotion();
    private final PresetMotion motion=new PresetMotion(PresetBoard.CAPACITY);
    private final List<Entry> cells=new ArrayList<>();
    private final int[] counts=new int[3];
    private final Map<String,Integer> seriesCounts=new LinkedHashMap<>();
    private final Map<String,String> keys=new HashMap<>();
    private final Map<String,Bitmap> images=new HashMap<>();
    private PresetBoard.Grid loadedGrid;
    private int loadedTop;
    private final ThreadPoolExecutor covers=(ThreadPoolExecutor)Executors.newFixedThreadPool(2);
    private volatile int revision;
    private WallpaperSheet sheet;
    private Dialog naming;
    private final ExecutorService writer=Executors.newSingleThreadExecutor();
    private WallpaperPresets baseline; // writer thread only, after construction
    private int writes;
    private boolean leaving,closed;
    private List<Entry> zoom;
    private int slide;
    private Entry audition;
    private String series="",heldPath;
    private long downTime;
    private final Runnable hold=this::onHold;
    WallpaperPresets result;
    String anchor;

    WallpaperPresetEditor(MainActivity host,WallpaperPresets library,int slot,String path) {
        super(host,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        this.host=host;
        this.slot=slot;
        this.library=baseline=library;
        draft=library.new Draft(slot);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window=getWindow();
        PageMotion.dialog(window,false);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.getDecorView().setSystemUiVisibility(5894);
        setTitle("编辑预设 "+PosterSlots.number(slot+1));
        for(Entry e:library.all) seriesCounts.merge(library.series(e),1,Integer::sum);
        loadGallery(0,"",path);
        nav.selected.select(WallpaperPresets.find(draft.slots,path));
        panel=new Board();
        setContentView(panel);
    }

    @Override public void show() {
        super.show();
        getWindow().setLayout(-1,-1);
        panel.requestFocus();
        refresh();
    }

    @Override public void dismiss() {
        if(closed) return;
        closed=true;
        disarm();
        panel.rail.clear();
        panel.preview.clear();
        turns.stop();
        ++revision;
        if(naming!=null) { naming.setOnDismissListener(null); naming.dismiss(); naming=null; }
        if(sheet!=null) { sheet.setOnDismissListener(null); sheet.dismiss(); sheet=null; }
        covers.shutdownNow();
        writer.shutdown(); // An activity pause must not discard already confirmed edits.
        if(!leaving && writes==0 && result!=null && !host.isDestroyed()) host.onWallpaperPresetsSaved(result);
        images.clear();
        super.dismiss();
    }

    private List<Entry> entries() { return nav.ordering()?draft.slots:cells; }

    private Entry row() {
        return entries().isEmpty()?null:entries().get(nav.grid.index);
    }

    private Entry current() {
        if(zoom!=null) return audition!=null?audition:zoom.get(slide);
        return row();
    }

    private String currentPath() {
        Entry e=current();
        return e==null?null:e.path;
    }

    private String key(Entry e) {
        String key=keys.get(e.path);
        if(key==null) {
            File file=new File(e.path);
            WallpaperFeed.Item art=library.metadata.get(e.path);
            key=art!=null && art.stamp>0 ? WallpaperThumbnailCache.localKey(file,art.size,art.stamp)
                    :WallpaperThumbnailCache.key(file,null);
            keys.put(e.path,key);
        }
        return key;
    }

    private void refresh() {
        if(closed) return;
        Entry focus=current();
        // The same path keeps its frame, texture and decoder across tabs and reorders.
        panel.preview.show(focus,focus==null?null:key(focus));
        if(zoom!=null) {
            WallpaperVersions group=library.versions.get(focus.path);
            if(group!=null) {
                Entry picked=draft.member(focus);
                panel.rail.show(group,group.index(focus.path),picked==null?-1:group.index(picked.path));
            } else panel.rail.clear();
        } else panel.rail.clear();
        panel.syncPlayer();
        panel.setContentDescription(description(focus));
        panel.invalidate();
        // A cursor move or a reorder inside one window does not change its set of covers.
        PresetBoard.Grid grid=nav.grid;
        if(zoom!=null || (loadedGrid==grid && loadedTop==grid.top)) return;
        panel.arrange(grid);
        loadedGrid=grid;
        loadedTop=grid.top;
        Map<String,Entry> page=new LinkedHashMap<>();
        if(focus!=null) page.put(focus.path,focus);
        List<Entry> list=entries();
        for(int i=grid.first();i<grid.end();i++) page.put(list.get(i).path,list.get(i));
        // One row each way covers a scroll without keeping the other page alive.
        for(int i=grid.end();i<Math.min(grid.size,grid.end()+grid.columns);i++)
            page.put(list.get(i).path,list.get(i));
        for(int i=Math.max(0,grid.first()-grid.columns);i<grid.first();i++)
            page.put(list.get(i).path,list.get(i));
        int ticket=++revision;
        covers.getQueue().clear();
        images.keySet().retainAll(page.keySet());
        Context app=host.getApplicationContext();
        for(Entry e:page.values()) {
            if(images.containsKey(e.path)) continue;
            Bitmap cached=WallpaperFrames.peek(key(e));
            if(cached!=null) { images.put(e.path,cached); continue; }
            covers.execute(()->{
                if(ticket!=revision) return;
                Bitmap b=WallpaperFrames.cover(app,new File(e.path),e.video);
                if(b!=null && ticket==revision) host.runOnUiThread(()->{
                    if(closed || ticket!=revision) return;
                    images.put(e.path,b);
                    panel.invalidate();
                });
            });
        }
    }

    private String description(Entry focus) {
        String title=focus==null?"":focus.title;
        if(zoom!=null) return title+"，"+(slide+1)+" / "+zoom.size()
                +(library.versions.containsKey(focus.path)?"，上下试看版本":"")
                +"，确定"+(zoomAction().isEmpty()?"返回":zoomAction());
        if(nav.zone==Zone.HEADER)
            return new String[]{"返回","修改预设名称，"+draft.displayName(),"撤销移出","更多"}[nav.choice];
        if(nav.zone==Zone.TABS) return nav.choice==PresetBoard.GALLERY?"图库":
                nav.choice==PresetBoard.CHOSEN?"已选 "+draft.count():"筛选，"+filterLabel();
        if(nav.ordering()) {
            if(nav.confirming()) return title+"，再按左"+removeLabel()+"，按右或返回取消";
            return title+(nav.held()?"，移动到第 "+(nav.grid.index+1)+" 位，确定放下，返回取消":
                    "，第 "+(nav.grid.index+1)+" 位，按左移出，再按左确认"+(draft.count()>1?"，确定排序，长按确定看大图":"，确定看大图")
                    +(library.versions.containsKey(currentPath())?"，大图内上下选版本":""));
        }
        return title+"，确定"+command(focus)+"，长按全屏";
    }

    private String command(Entry e) {
        return e!=null && draft.member(e)!=null?"移出":"加入";
    }

    private void loadGallery(int type,String name,String path) {
        series=name;
        nav.type=type;
        loadedGrid=null;
        cells.clear();
        java.util.Arrays.fill(counts,0);
        for(Entry base:library.all) {
            if(!name.isEmpty() && !library.series(base).equals(name)) continue;
            Entry selected=draft.member(base);
            Entry e=selected==null?base:selected;
            WallpaperVersions group=library.versions.get(base.path);
            counts[0]++;
            if(group==null) {
                counts[e.video?2:1]++;
                if(type==0 || (type==2)==e.video) cells.add(e);
            } else {
                if(group.matching(e,1)!=null) counts[1]++;
                if(group.matching(e,2)!=null) counts[2]++;
                Entry match=group.matching(e,type);
                if(match!=null) cells.add(match);
            }
        }
        nav.resize(cells.size(),draft.count(),draft.canUndo());
        nav.gallery.top=0;
        nav.gallery.select(library.workIndex(cells,path));
        nav.open(false);
    }

    private void filter(int type,String name) {
        loadGallery(type,name,currentPath());
        shift(true);
    }

    private void shift(boolean forward) {
        motion.reset();
        turns.shift(panel,forward);
        refresh();
    }

    private void openPage(boolean order) {
        if(nav.held()) return;
        if(nav.ordering()==order) { nav.enterGrid(); refresh(); return; }
        String cursor=currentPath();
        nav.open(order,library.workIndex(order?draft.slots:cells,cursor));
        shift(order);
    }

    private String orderCursor() {
        return draft.slots.isEmpty()?null:draft.slots.get(nav.selected.index).path;
    }

    private void syncOrder(String cursor) {
        if(nav.ordering()) loadedGrid=null;
        nav.resize(cells.size(),draft.count(),draft.canUndo());
        if(cursor!=null && draft.contains(cursor))
            nav.selected.select(WallpaperPresets.find(draft.slots,cursor));
    }

    private void changed(String cursor) {
        syncOrder(cursor);
        motion.reset();
        autosave();
        refresh();
    }

    private void toggle(Entry entry) {
        if(entry==null) return;
        // An alternate exposed by a media filter still represents the same selection.
        Entry picked=draft.member(entry);
        if(picked!=null && draft.last(picked.path)) confirmClear(()->toggleGallery(picked));
        else toggleGallery(picked==null?entry:picked);
    }

    private void toggleGallery(Entry entry) {
        draft.toggle(entry);
        changed(draft.contains(entry.path)?entry.path:orderCursor());
    }

    private void move(int old,int top) {
        PresetBoard.Grid g=nav.grid;

        if(nav.held() && old!=g.index) {
            draft.move(old,g.index);
            if(top==g.top) motion.insert(panel,old-g.first(),g.index-g.first(),panel.tiles,g.columns);
        }
        if(top!=g.top) motion.scroll(panel,g.top-top);
        refresh();
    }

    private void direction(int dx,int dy,int page) {
        boolean pending=nav.confirming();
        nav.cancelRemoval();
        if(zoom!=null) {
            if(dx+page!=0) browse(dx+page);
            else if(dy!=0) auditionVersion(dy);
            return;
        }
        if(dx!=0 && nav.ordering() && nav.zone==Zone.GRID) {
            if(pending) refresh();
            return;
        }
        PresetBoard.Grid g=nav.grid;
        int old=g.index,top=g.top;
        if(page!=0) {
            if(g.size==0) return;
            nav.enterGrid();
            g.page(page);
        } else nav.arrow(dx,dy);
        move(old,top);
    }

    private void chooseVersion(WallpaperVersions group,int index) {
        if(!group.available(host,index)) {
            Toast.makeText(host,"这个版本已不可用",Toast.LENGTH_SHORT).show();
            refresh();
            return;
        }
        Entry next=group.entry(index);
        draft.choose(next);
        bindCover(group,next);
        changed(next.path);
    }

    private void bindCover(WallpaperVersions group,Entry next) {
        // A version swap changes the file, but neither grid identity nor the scroll offset.
        if(group.bindGallery(cells,next,nav.type)) loadedGrid=null;
        Bitmap small=WallpaperFrames.peek(key(next));
        if(small!=null) images.put(next.path,small);
    }

    private void expand() {
        if(nav.held() || zoom!=null || entries().isEmpty()) return;
        nav.cancelRemoval();
        zoom=new ArrayList<>(entries());
        slide=nav.grid.index;
        panel.requestLayout();
        browse(0);
    }

    private void auditionVersion(int delta) {
        Entry active=current();
        WallpaperVersions group=library.versions.get(active.path);
        if(group==null) return;
        audition=group.entry(group.step(group.index(active.path),delta));
        refresh();
    }

    private String zoomAction() {
        return WallpaperVersions.action(draft.member(current()),current());
    }

    private void confirmZoom() {
        Entry e=current();
        Entry picked=draft.member(e);
        if(picked!=null && picked.path.equals(e.path)) { shrink(); return; }
        WallpaperVersions group=library.versions.get(e.path);
        if(group==null) toggle(e);
        else {
            chooseVersion(group,group.index(e.path));
            if(!draft.contains(e.path)) return;
        }
        shrink();
    }

    private void browse(int step) {
        audition=null;
        slide=Math.floorMod(slide+step,zoom.size());
        refresh();
    }

    private void shrink() {
        // Browsing full-screen never moves either page's editing cursor.
        audition=null;
        zoom=null;
        panel.requestLayout();
        refresh();
    }

    private void disarm() {
        press.cancel();
        panel.removeCallbacks(hold);
        heldPath=null;
        panel.invalidate();
    }

    private void arm(long when) {
        if(nav.held() || nav.confirming() || zoom!=null ||
                nav.zone!=Zone.GRID || current()==null) return;
        heldPath=currentPath();
        downTime=when;
        panel.postDelayed(hold,Math.max(0,when+HOLD-SystemClock.uptimeMillis()));
        panel.postInvalidateDelayed(85);
    }

    private void onHold() {
        String path=heldPath;
        panel.touched=false;
        disarm();
        if(path==null || closed || leaving || naming!=null || sheet!=null || !panel.hasWindowFocus()
                || !path.equals(currentPath())) return;
        expand();
    }

    private void pickup() {
        if(draft.count()==1) { expand(); return; }
        if(nav.pickup()) motion.lift(panel);
        refresh();
    }

    private String removeLabel() { return draft.count()==1?"清空预设":"移出"; }

    private void removePress() {
        if(!nav.removePress()) {
            if(nav.confirming()) motion.reveal(panel,nav.grid.index);
            refresh();
            return;
        }
        int old=nav.selected.index,top=nav.selected.top;
        panel.rememberRemoved(old,row());
        draft.toggle(row());
        syncOrder(null);
        motion.closeGap(panel,old-top,panel.tiles,nav.selected.top<top);
        autosave();
        refresh();
    }

    private void restoreRemoved() {
        Entry e=draft.restore();
        if(e==null) return;
        WallpaperVersions group=library.versions.get(e.path);
        if(group!=null) bindCover(group,e);
        boolean wasList=nav.ordering();
        int oldTop=nav.selected.top;
        syncOrder(e.path);
        nav.open(true);
        if(wasList) motion.restore(panel,nav.grid.index-nav.grid.first(),nav.grid.index,panel.tiles,nav.grid.top-oldTop);
        else motion.reset();
        autosave();
        refresh();
    }

    private void drop(boolean cancel) {
        if(cancel) draft.move(nav.grid.index,nav.origin);
        else if(nav.grid.index!=nav.origin) autosave();
        nav.drop(cancel);
        if(cancel) motion.reset();
        else motion.drop(panel,nav.grid.index-nav.grid.first());
        refresh();
    }

    private void activate() {
        if(zoom!=null) confirmZoom();
        else if(nav.confirming()) { nav.cancelRemoval(); refresh(); }
        else if(nav.held()) drop(false);
        else switch(nav.zone) {
        case HEADER:
            switch(nav.choice) {
            case PresetBoard.BACK: onBackPressed(); break;
            case PresetBoard.RENAME: rename(); break;
            case PresetBoard.UNDO: restoreRemoved(); break;
            case PresetBoard.MORE: more(); break;
            }
            break;
        case TABS:
            if(nav.choice==PresetBoard.FILTER) filterMenu();
            else openPage(nav.choice==PresetBoard.CHOSEN);
            break;
        case GRID:
            if(nav.ordering()) pickup(); else toggle(current());
            break;
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k=e.getKeyCode();
        boolean ok=k==KeyEvent.KEYCODE_DPAD_CENTER || k==KeyEvent.KEYCODE_ENTER || k==KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean back=k==KeyEvent.KEYCODE_BACK || k==KeyEvent.KEYCODE_ESCAPE;
        int dx=k==KeyEvent.KEYCODE_DPAD_LEFT?-1:k==KeyEvent.KEYCODE_DPAD_RIGHT?1:0;
        int dy=k==KeyEvent.KEYCODE_DPAD_UP?-1:k==KeyEvent.KEYCODE_DPAD_DOWN?1:0;
        int page=k==KeyEvent.KEYCODE_PAGE_UP || k==KeyEvent.KEYCODE_CHANNEL_UP?-1:
                k==KeyEvent.KEYCODE_PAGE_DOWN || k==KeyEvent.KEYCODE_CHANNEL_DOWN?1:0;
        boolean view=k==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k==KeyEvent.KEYCODE_SPACE;
        boolean tab=k==KeyEvent.KEYCODE_TAB || k==KeyEvent.KEYCODE_M;
        if(host.wallpaperMenu(e,this)) { nav.cancelRemoval(); disarm(); return true; }
        if(!ok && !back && !view && !tab && dx==0 && dy==0 && page==0)
            return super.dispatchKeyEvent(e);
        if(e.isCanceled() || closed || leaving || naming!=null || sheet!=null || !panel.hasWindowFocus()) {
            nav.cancelRemoval();
            disarm();
            return true;
        }
        if(dx<0 && zoom==null && nav.ordering() && nav.zone==Zone.GRID && !nav.held()) {
            if(e.getAction()==KeyEvent.ACTION_DOWN && e.getRepeatCount()==0) {
                disarm();
                press.begin(e,nav.zone);
            } else if(press.finish(e,nav.zone)) {
                panel.playSoundEffect(SoundEffectConstants.NAVIGATION_LEFT);
                removePress();
            }
            return true;
        }
        if(dx!=0 || dy!=0 || page!=0) {
            if(dx!=0 && nav.ordering() && zoom==null && e.getRepeatCount()!=0) return true;
            if(e.getAction()==KeyEvent.ACTION_DOWN && e.getRepeatCount()%3==0) {
                disarm();
                direction(dx,dy,page);
                if(e.getRepeatCount()==0)
                    panel.playSoundEffect(dx<0?SoundEffectConstants.NAVIGATION_LEFT:dx>0?SoundEffectConstants.NAVIGATION_RIGHT:
                            dy<0 || page<0?SoundEffectConstants.NAVIGATION_UP:SoundEffectConstants.NAVIGATION_DOWN);
            }
        } else if(e.getAction()==KeyEvent.ACTION_DOWN && e.getRepeatCount()==0) {
            disarm();
            if(press.begin(e,nav.zone) && ok) arm(e.getDownTime());
        } else if(press.finish(e,nav.zone)) {
            if(ok && heldPath!=null && e.getEventTime()-downTime>=HOLD) { onHold(); return true; }
            disarm();
            if(back) onBackPressed();
            else if(ok) activate();
            else if(tab) { if(zoom==null) openPage(!nav.ordering()); }
            else if(zoom!=null) shrink();
            else if(view) expand();
        }
        return true;
    }

    @Override public void onBackPressed() {
        if(closed || leaving) return;
        disarm();
        if(nav.confirming()) { nav.cancelRemoval(); refresh(); }
        else if(naming!=null) naming.cancel();
        else if(sheet!=null) sheet.onBackPressed();
        else if(zoom!=null) shrink();
        else if(nav.held()) drop(true);
        else if(nav.ordering()) openPage(false);
        else finishEditing();
    }

    private String filterLabel() {
        if(series.isEmpty()) return nav.type==0?"筛选":KINDS[nav.type];
        return nav.type==0?series:KINDS[nav.type]+"  "+series;
    }

    private void filterMenu() {
        openSheet();
        List<WallpaperMenu.Row> rows=new ArrayList<>();
        String[] icons={"stack","gallery","play"};
        for(int i=0;i<KINDS.length;i++)
            rows.add(new WallpaperMenu.Row(nav.type==i?"tick":icons[i],KINDS[i],""+counts[i]));
        rows.add(WallpaperMenu.link("folder","系列",series.isEmpty()?"全部":series));
        if(nav.type!=0 || !series.isEmpty()) rows.add(new WallpaperMenu.Row("filters","清除筛选"));
        sheet.page(new WallpaperMenu("筛选",nav.type,3,rows),null,i->{
            if(i==3) { seriesMenu(); return; }
            sheet.leave();
            if(i==4) filter(0,""); else filter(i,series);
        });
        sheet.show();
    }

    private void seriesMenu() {
        List<String> names=new ArrayList<>();
        names.add("");
        names.addAll(seriesCounts.keySet());
        List<WallpaperMenu.Row> rows=new ArrayList<>();
        for(String name:names) {
            int size=name.isEmpty()?library.all.size():seriesCounts.get(name);
            rows.add(new WallpaperMenu.Row(series.equals(name)?"tick":"folder",
                    name.isEmpty()?"全部系列":name,Integer.toString(size)));
        }
        sheet.push(new WallpaperMenu("系列",names.indexOf(series),1,rows),i->{
            String next=names.get(i);
            sheet.leave();
            filter(nav.type,next);
        });
    }

    private void more() {
        openSheet();
        List<WallpaperMenu.Row> rows=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        rows.add(WallpaperMenu.link(draft.shuffle?"shuffle":"clock","轮换设置",PlaylistEditor.interval(draft.seconds)));
        actions.add(this::rotationPage);
        int included=0;
        for(Entry e:cells) if(draft.member(e)!=null) included++;
        if(!nav.ordering() && included<cells.size()) {
            rows.add(new WallpaperMenu.Row("plus","加入筛选结果",""+(cells.size()-included)));
            actions.add(()->batch(cells,true));
        }
        if(!nav.ordering() && included>0 && included<draft.count()) {
            rows.add(new WallpaperMenu.Row("remove","移出筛选结果",""+included));
            actions.add(()->batch(cells,false));
        }
        if(draft.count()>0) {
            rows.add(new WallpaperMenu.Row("remove","清空预设",""+draft.count()));
            actions.add(()->confirmClear(()->batch(draft.slots,false)));
        }
        sheet.page(new WallpaperMenu("更多",0,-1,rows),null,i->actions.get(i).run());
        sheet.show();
    }

    private void batch(List<Entry> entries,boolean add) {
        String cursor=orderCursor();
        draft.batch(entries,add);
        sheet.leave();
        changed(cursor);
    }

    private void confirmClear(Runnable confirm) {
        boolean nested=sheet!=null;
        if(!nested) openSheet();
        WallpaperMenu menu=new WallpaperMenu("清空预设 "+PosterSlots.number(slot+1)+"？",0,-1,
                java.util.Arrays.asList(new WallpaperMenu.Row("back","取消"),
                        new WallpaperMenu.Row("remove","清空预设")));
        java.util.function.IntConsumer select=i->{
            if(i==1) confirm.run();
            if(sheet!=null && sheet.isShowing()) sheet.leave();
        };
        if(nested) sheet.push(menu,select);
        else { sheet.page(menu,null,select); sheet.show(); }
    }

    private void autosave() {
        WallpaperPresets.Change change=draft.snapshot();
        File showing=host.currentWallpaperFile();
        Context app=host.getApplicationContext();
        writes++;
        writer.execute(()->{
            if(baseline==null) return; // A failed or stale commit invalidates its successors.
            WallpaperPresets fresh=null;
            try { fresh=baseline.save(app,showing,change); }
            catch(RuntimeException failure) { android.util.Log.w("TvHome.Presets","Save failed",failure); }
            baseline=fresh;
            if(fresh==null) {
                try { fresh=new WallpaperPresets(app); }
                catch(RuntimeException failure) { android.util.Log.w("TvHome.Presets","Reload failed",failure); }
            }
            boolean failed=baseline==null;
            WallpaperPresets saved=fresh;
            host.runOnUiThread(()->saved(saved,failed));
        });
    }

    private void saved(WallpaperPresets fresh,boolean failed) {
        if(fresh!=null) result=fresh;
        if(failed) {
            writes=0;
            Toast.makeText(host.getApplicationContext(),"未能保存本次更改，请重新打开预设",Toast.LENGTH_LONG).show();
        } else writes--;
        if(closed) {
            if(writes==0 && result!=null && !host.isDestroyed()) host.onWallpaperPresetsSaved(result);
        } else if(failed || (leaving && writes==0)) finishEditing();
    }

    private void finishEditing() {
        leaving=true;
        disarm();
        if(writes>0) return;
        anchor=currentPath();
        if(!draft.contains(anchor) && draft.count()>0) anchor=draft.slots.get(0).path;
        dismiss();
    }

    private void rename() {
        disarm();
        Dialog dialog=new Dialog(host,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        naming=dialog;
        dialog.setTitle("预设名称 "+PosterSlots.number(slot+1));
        Window window=dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        window.setWindowAnimations(0);
        window.getDecorView().setSystemUiVisibility(5894);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        PresetNameBar bar=new PresetNameBar(host,draft.editableName(),value->{
            if(closed || naming!=dialog || !dialog.isShowing()) return;
            if(value!=null) {
                String before=draft.editableName();
                draft.rename(value);
                if(!before.equals(draft.editableName())) autosave();
            }
            dialog.dismiss();
        });
        dialog.setContentView(bar);
        dialog.setOnDismissListener(d->{
            if(closed || naming!=dialog) return;
            naming=null;
            panel.requestFocus();
            refresh();
        });
        panel.invalidate();
        dialog.show();
        window.setLayout(-1,-1);
        bar.begin();
    }

    private void openSheet() {
        disarm();
        sheet=new WallpaperSheet(host,new PosterStyle(null,0),this);
        sheet.setOnDismissListener(d->{
            if(closed) return;
            sheet=null;
            panel.requestFocus();
            refresh();
        });
        panel.invalidate();
    }

    private void rotationPage() {
        PlaylistEditor.page(sheet,slot+1,draft.seconds,draft.shuffle,(seconds,shuffle)->{
            draft.seconds=seconds;
            draft.shuffle=shuffle;
            autosave();
            return true;
        });
    }

    private final class Board extends FrameLayout {
        private static final int INK=PosterStyle.INK,PAPER=PosterRibbon.PAPER,SKY=0xff9cd7ff;
        private static final int WHITE=0xfff5f9ff,MUTED=0xffb2c3db,AQUA=0xff91edec;
        private final PosterPaint pen=new PosterPaint(host);
        private final WallpaperBadges.Painter badges=new WallpaperBadges.Painter();
        private final LinearGradient gradient=new LinearGradient(0,0,1650,1080,
                new int[]{0xff172b43,0xff0e1b30,0xff0a1527},new float[]{0,.55f,1},Shader.TileMode.CLAMP);
        private final android.graphics.RadialGradient glow=new android.graphics.RadialGradient(
                1900,0,1040,0x462e5a80,0x002e5a80,Shader.TileMode.CLAMP);
        private final LinearGradient veil=new LinearGradient(0,744,0,1080,0x00030d1b,0xee030d1b,Shader.TileMode.CLAMP);
        private final PresetViewport viewport=new PresetViewport();
        private final RectF box=new RectF(),screen=new RectF(0,0,1920,1080);
        private final RectF hero=new RectF(PresetViewport.LEFT,PresetViewport.TOP,
                PresetViewport.RIGHT,PresetViewport.BOTTOM);
        private final Path clip=new Path();
        private final RectF[] tiles=new RectF[PresetBoard.CAPACITY];
        private final RectF extra=new RectF();
        private final RectF[] header={new RectF(54,25,123,105),new RectF(229,26,725,104),
                new RectF(1507,26,1735,104),new RectF(1756,26,1836,104)};
        private final RectF[] tabs={new RectF(64,143,177,215),new RectF(195,143,383,215),
                new RectF(753,143,902,215)};
        private final RectF empty=new RectF(830,530,1090,620);
        private final RectF primary=new RectF(1460,880,1608,960),secondary=new RectF(1630,880,1852,960);
        private final RectF removeHint=new RectF(934,880,1224,960);
        private final WallpaperVersionRail rail=new WallpaperVersionRail(this);
        private final RectF thumbnail=new RectF();
        private final PresetPreview preview;
        private boolean touched;
        private float touchX,touchY,step,gridTop,gridBottom;
        private int columns;

        Board() {
            super(host);
            setWillNotDraw(false);
            setFocusable(true);
            setFocusableInTouchMode(true);
            setClickable(true);
            for(int i=0;i<tiles.length;i++) tiles[i]=new RectF();
            preview=new PresetPreview(this);
            addView(preview);
        }

        // Both pages use the same left pane. A short row stays close to the top of the artwork.
        private void arrange(PresetBoard.Grid g) {
            if(columns==g.columns) return;
            columns=g.columns;
            float gap=g.list?12:18,width=(810-gap*(columns-1))/columns,h=g.list?112:width*9/16;
            step=h+gap;
            float height=g.rows*step-gap;
            gridTop=Math.min(PresetViewport.TOP,615-height/2);
            gridBottom=gridTop+height;
            for(int i=0;i<tiles.length;i++) {
                float x=80+i%columns*(width+gap),y=gridTop+i/columns*step;
                tiles[i].set(x,y,x+width,y+h);
            }
        }

        // This board has exactly one child. Its first measure must already match the artwork.
        @Override protected void onMeasure(int widthSpec,int heightSpec) {
            int w=getDefaultSize(getSuggestedMinimumWidth(),widthSpec);
            int h=getDefaultSize(getSuggestedMinimumHeight(),heightSpec);
            setMeasuredDimension(w,h);
            viewport.set(w,h,zoom!=null);
            preview.measure(MeasureSpec.makeMeasureSpec(viewport.width(),MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(viewport.height(),MeasureSpec.EXACTLY));
        }

        @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
            preview.expanded(zoom!=null);
            preview.layout(viewport.left,viewport.top,viewport.right,viewport.bottom);
        }

        void syncPlayer() {
            preview.suspend(!hasWindowFocus() || naming!=null || sheet!=null);
        }

        @Override public void onWindowFocusChanged(boolean focused) {
            super.onWindowFocusChanged(focused);
            if(closed) return;
            syncPlayer();
            if(!focused) { nav.cancelRemoval(); disarm(); touched=false; }
        }

        @Override public boolean performClick() {
            super.performClick();
            if(!leaving && !closed && naming==null && sheet==null) activate();
            return true;
        }

        private boolean target(Zone zone,int index) {
            if(zone!=Zone.GRID || nav.grid.index!=index) nav.cancelRemoval();
            nav.zone=zone;
            if(zone==Zone.GRID) {
                PresetBoard.Grid g=nav.grid;
                int old=g.index,top=g.top;
                g.select(index);
                move(old,top);
            } else {
                nav.choice=index;
                move(nav.grid.index,nav.grid.top);
            }
            return true;
        }

        private boolean hit(float x,float y) {
            if(zoom!=null) return true; // Zoom consumes its own taps.
            if(!nav.held()) {
                for(int i=0;i<header.length;i++) {
                    if(i==PresetBoard.UNDO && !nav.undo) continue;
                    if(header[i].contains(x,y)) return target(Zone.HEADER,i);
                }
                for(int i=0;i<(nav.ordering()?2:tabs.length);i++)
                    if(tabs[i].contains(x,y)) return target(Zone.TABS,i);
                if(nav.grid.size==0 && empty.contains(x,y)) {
                    if(nav.ordering()) openPage(false); else filter(0,"");
                    return false;
                }
                if(hero.contains(x,y) && current()!=null) { expand(); return false; }
            }
            if(hot(Zone.GRID) && nav.grid.size>0) {
                if(nav.ordering() && !nav.held() && removeHint.contains(x,y)
                        && x<(nav.confirming()?(draft.count()==1?1224:1160):1088)) {
                    removePress();
                    return false;
                }
                if(nav.confirming()) {
                    if(secondary.contains(x,y)) direction(1,0,0);
                } else {
                    if(primary.contains(x,y) && (!nav.ordering() || draft.count()>1)) return true;
                    if(secondary.contains(x,y)) {
                        if(nav.held()) drop(true);
                        else expand();
                        return false;
                    }
                }
            }
            PresetBoard.Grid g=nav.grid;
            for(int i=g.first();i<g.end();i++) {
                RectF r=tiles[i-g.first()];
                boolean pulled=nav.confirming() && i==g.index;
                if(y<r.top || y>=r.bottom || x<r.left-(pulled?30:0) || x>=r.right) continue;
                target(Zone.GRID,i);
                if(nav.ordering() && !nav.held() && x<r.left+(pulled?36:64)) {
                    removePress();
                    return false;
                }
                return true;
            }
            return false;
        }

        @Override public boolean onGenericMotionEvent(MotionEvent event) {
            if(event.getActionMasked()!=MotionEvent.ACTION_SCROLL || closed || leaving || naming!=null
                    || sheet!=null || nav.held()) return super.onGenericMotionEvent(event);
            float wheel=event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if(wheel!=0) {
                disarm();
                if(zoom!=null) {
                    if(library.versions.containsKey(currentPath())) auditionVersion(wheel>0?-1:1);
                    else browse(wheel>0?-1:1);
                }
                else {
                    nav.enterGrid();
                    if(nav.zone==Zone.GRID) direction(0,wheel>0?-1:1,0);
                }
            }
            return true;
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if(closed || leaving || naming!=null || sheet!=null) return true;
            float x=event.getX()*1920f/getWidth(),y=event.getY()*1080f/getHeight();
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN) {
                disarm();
                touchX=x; touchY=y;
                touched=hit(x,y);
                if(touched) arm(event.getEventTime());
            } else if(event.getActionMasked()==MotionEvent.ACTION_MOVE && !nav.held() &&
                    zoom==null && Math.abs(touchY-y)>62 && nav.grid.scrolls()) {
                touched=false;
                disarm();
                nav.enterGrid();
                direction(0,touchY>y?1:-1,0);
                touchY=y;
            } else if(event.getActionMasked()==MotionEvent.ACTION_CANCEL ||
                    Math.abs(touchX-x)>34 || Math.abs(touchY-y)>34) {
                touched=false;
                disarm();
            } else if(event.getActionMasked()==MotionEvent.ACTION_UP && touched) {
                touched=false;
                disarm();
                if(zoom==null) performClick();
                else if(rail.contains(x,y)) auditionVersion(rail.delta(y));
                else if(WallpaperVersionRail.backHit(x,y,zoomAction())) shrink();
                else if(WallpaperVersionRail.actionHit(x,y,zoomAction())) performClick();
                else if(x<230 && y<860) browse(-1);
                else if(x>1690 && y<860) browse(1);
            }
            return true;
        }

        private boolean hot(Zone z) { return naming==null && sheet==null && zoom==null && nav.zone==z; }

        private void action(Canvas c,RectF bounds,String icon,String label,boolean selected,int tint) {
            float l=bounds.left,t=bounds.top,r=bounds.right,b=bounds.bottom,y=bounds.centerY();
            int color=selected?INK:tint;
            if(selected) pen.mark(c,l,t,bounds.width()-9,b-t,PAPER,SKY);
            else pen.box(c,l,t,r,b,11,0x14ffffff);
            pen.icon(c,icon,l+32,y,30,color);
            pen.text(c,label,l+53,y,30,color,2,bounds.width()-62,false,false);
        }

        private boolean heading(int i) { return hot(Zone.HEADER) && nav.choice==i; }

        private void bar(Canvas c) {
            pen.box(c,78,127,1842,129,1,0x26ffffff);
            if(heading(PresetBoard.BACK)) pen.box(c,54,25,123,105,12,PAPER);
            pen.icon(c,"left",91,65,40,heading(PresetBoard.BACK)?INK:WHITE);
            pen.mark(c,132,38,78,54,SKY,0);
            pen.text(c,PosterSlots.number(slot+1),177,65,37,INK,2,67,true,false);
            if(naming!=null) return;
            RectF label=header[PresetBoard.RENAME];
            String name=draft.displayName();
            pen.letters.setTextSize(40);
            label.right=label.left+Math.min(495,Math.max(175,94+pen.letters.measureText(name)));
            boolean edit=heading(PresetBoard.RENAME);
            if(edit) pen.mark(c,label.left,label.top,label.width(),label.height(),PAPER,SKY);
            pen.text(c,name,244,65,40,edit?INK:WHITE,2,label.width()-74,false,false);
            pen.icon(c,"rename",label.right-25,64,29,edit?INK:MUTED);

            if(nav.undo) action(c,header[PresetBoard.UNDO],"back","撤销移出",heading(PresetBoard.UNDO),SKY);
            boolean more=heading(PresetBoard.MORE);
            RectF r=header[PresetBoard.MORE];
            pen.box(c,r.left,r.top,r.right,r.bottom,10,more?PAPER:0x14ffffff);
            pen.fill(more?INK:WHITE);
            for(int i=-1;i<=1;i++) c.drawCircle(r.centerX()+i*13,65,3.5f,pen.brush);
        }

        private void tabs(Canvas c) {
            for(int i=PresetBoard.GALLERY;i<=PresetBoard.CHOSEN;i++) {
                boolean chosen=i==PresetBoard.CHOSEN,active=nav.ordering()==chosen;
                boolean on=hot(Zone.TABS) && nav.choice==i;
                RectF r=tabs[i];
                if(on) pen.box(c,r.left,r.top,r.right,r.bottom,10,PAPER);
                int color=on?INK:active?WHITE:MUTED;
                pen.text(c,chosen?"已选":"图库",r.left+16,179,38,color,2,86,false,false);
                if(chosen) {
                    c.save();
                    float scale=motion.countScale();
                    c.scale(scale,scale,r.right-46,179);
                    pen.box(c,r.right-77,157,r.right-15,201,9,on?0x20143150:0x18c7e6ff);
                    pen.text(c,""+draft.count(),r.right-46,179,31,on?INK:SKY,2,57,true,false);
                    c.restore();
                }
                if(active) pen.box(c,r.left+16,219,r.right-16,224,3,SKY);
            }
            if(nav.held()) {
                pen.textEnd(c,PosterSlots.number(nav.origin+1),803,179,34,AQUA,2,76);
                pen.icon(c,"right",826,179,28,AQUA);
                pen.textEnd(c,PosterSlots.number(nav.grid.index+1),890,179,34,AQUA,2,53);
            }
            if(nav.ordering()) return;
            boolean on=hot(Zone.TABS) && nav.choice==PresetBoard.FILTER;
            int color=on?INK:nav.type==0 && series.isEmpty()?MUTED:SKY;
            String name=filterLabel();
            RectF r=tabs[PresetBoard.FILTER];
            pen.letters.setTextSize(32);
            r.left=r.right-Math.min(469,Math.max(143,74+pen.letters.measureText(name)));
            if(on) pen.box(c,r.left,r.top,r.right,r.bottom,10,PAPER);
            pen.icon(c,"filters",r.left+31,179,30,color);
            pen.text(c,name,r.left+57,179,31,color,2,r.width()-68,false,false);
        }

        private Bitmap cover(Entry e) {
            Bitmap small=images.get(e.path);
            if(small==null) {
                small=WallpaperFrames.peek(key(e));
                if(small!=null) images.put(e.path,small);
            }
            return small==null?preview.posterFor(e):small;
        }

        private void image(Canvas c,RectF bounds,Bitmap b,boolean full) {
            if(b==null || b.isRecycled()) {
                pen.icon(c,"gallery",bounds.centerX(),bounds.centerY(),Math.min(48,bounds.height()*.3f),0x668eaccb);
                return;
            }
            float sx=bounds.width()/b.getWidth(),sy=bounds.height()/b.getHeight();
            float scale=full?Math.min(sx,sy):Math.max(sx,sy);
            float w=scale*b.getWidth()/2,h=scale*b.getHeight()/2;
            box.set(bounds.centerX()-w,bounds.centerY()-h,bounds.centerX()+w,bounds.centerY()+h);
            pen.fill(Color.WHITE);
            c.drawBitmap(b,null,box,pen.brush);
        }

        private void rounded(Canvas c,RectF r,float radius) {
            clip.rewind();
            clip.addRoundRect(r,radius,radius,Path.Direction.CW);
            c.clipPath(clip);
        }

        private void artwork(Canvas c,Entry e,boolean wide) {
            RectF bounds=wide?screen:hero;
            c.save();
            if(!wide) rounded(c,bounds,PresetViewport.RADIUS);
            c.drawColor(wide?Color.BLACK:0xff192b40);
            if(e!=null && preview.getAlpha()<1)
                image(c,bounds,preview.poster!=null?preview.poster:cover(e),true);
            c.restore();
        }

        // The white focus ring moves. The filled corner stays on every selected work.
        private void checked(Canvas c,RectF r) {
            float x=r.left,y=r.top;
            pen.mark(c,x-12,y-3,63,50,0xff08182b,0);
            pen.mark(c,x-12,y-3,59,46,0xff69f2dc,0);
            pen.fill(0xff08182b);
            pen.brush.setStyle(android.graphics.Paint.Style.STROKE);
            pen.brush.setStrokeWidth(5.5f);
            c.drawLine(x+11,y+21,x+21,y+31,pen.brush);
            c.drawLine(x+21,y+31,x+40,y+11,pen.brush);
        }

        private final RectF removedBounds=new RectF();
        private Entry departing;
        private int departingIndex;
        private Bitmap departingCover;

        void rememberRemoved(int index,Entry entry) {
            if(!motion.dismissRow(this)) return;
            int slot=index-nav.grid.first();
            removedBounds.set(tiles[slot]);
            removedBounds.offset(motion.horizontal(slot),motion.vertical(slot)+motion.offset*step);
            departing=entry;
            departingIndex=index;
            departingCover=cover(entry);
        }

        private int opacity(int color,float amount) {
            return (color&0xffffff) | Math.round(Color.alpha(color)*Math.max(0,Math.min(1,amount)))<<24;
        }

        // All four edges use the same lean as the rest of the poster UI.
        private void ribbon(Canvas c,RectF r,float pull,float gone,float heat,boolean held) {
            float h=r.height(),w=r.width()-h*.163f-93.5f*pull;
            float warm=Math.max(0,Math.min(1,pull));
            c.save();
            c.translate(r.left+h*.163f-26.5f*pull,r.top);
            c.skew(-.163f,0);
            if(warm>0 && gone<1) {
                float trail=motion.trail(),fade=warm*(1-gone);
                float edge=w+gone*(r.width()*1.11f-206);
                float a=edge+6,b=edge+22+27*trail,d=edge+36+46*trail;
                pen.box(c,a,0,a+9,h,0,opacity(0xf5ffa781,fade));
                pen.box(c,b,0,b+7,h,0,opacity(0x8cffa781,fade));
                pen.box(c,d,0,d+5,h,0,opacity(0x42ffa781,fade));
            }
            pen.box(c,0,0,w,h,0,opacity(held?AQUA:PAPER,heat));
            int stripe=held?WHITE:Color.rgb(156+(int)(99*warm),215-(int)(47*warm),255-(int)(123*warm));
            pen.box(c,0,0,7.5f,h,0,opacity(stripe,heat));
            c.restore();
        }

        private void queueRow(Canvas c,RectF r,Entry e,int position,boolean focus,boolean held) {
            float pull=motion.extent(position);
            float heat=focus?(pull>0?1:motion.focus()):0;
            float alpha=motion.opacity(position-nav.grid.first());
            if(alpha<=0) return;
            if(alpha<1) c.saveLayerAlpha(r.left-34,r.top,r.right+9,r.bottom,Math.round(alpha*255));
            rowFace(c,r,e,cover(e),position,heat,held,pull,0);
            if(alpha<1) c.restore();
        }

        private void rowFace(Canvas c,RectF r,Entry e,Bitmap poster,int position,float heat,boolean held,
                             float pull,float gone) {
            float y=r.centerY(),left=r.left,rest=Math.max(0,1-pull*3.4f);
            boolean light=heat>.32f;
            int tone=light?INK:WHITE,accent=light?0xff355676:SKY;
            if(heat<1) pen.box(c,r.left,r.top,r.right,r.bottom,10,opacity(0x0effffff,1-heat));
            if(heat>0) ribbon(c,r,pull,gone,heat,held);
            if(held) {
                pen.icon(c,"up",left+47,y-18,28,INK);
                pen.icon(c,"down",left+47,y+18,28,INK);
            } else if(heat>0) {
                float warm=Math.max(0,Math.min(1,pull));
                int arrow=Color.rgb(65+(int)(102*warm),98-(int)(28*warm),129-(int)(87*warm));
                pen.icon(c,"left",left+36-26.5f*pull-(pull>0?6.5f*motion.cue():0),y,32,opacity(arrow,heat));
            }
            if(rest>0) {
                int old=gone>0?position+1:motion.previousNumber(position);
                int numberColor=light?INK:MUTED;
                float x=left+89-126*pull,t=motion.progress();
                if(old!=position+1) {
                    if(t<.31f) pen.text(c,PosterSlots.number(old),x,y-8*t/.31f,34,
                            opacity(numberColor,rest*(1-t/.31f)),2,65,true,false);
                    float fade=Math.min(1,Math.max(0,(t-.26f)/.6f));
                    rest*=fade;
                }
                if(rest>0) pen.text(c,PosterSlots.number(position+1),x,y,34,
                        opacity(numberColor,rest),2,65,true,false);
            }
            float photo=left+134-90*pull;
            thumbnail.set(photo,y-45,photo+160,y+45);
            c.save();
            rounded(c,thumbnail,7);
            c.drawColor(0xff1b2b40);
            image(c,thumbnail,poster,false);
            c.restore();
            WallpaperVersions versions=library.versions.get(e.path);
            pen.text(c,title(e),photo+179,y,35,tone,2,versions!=null || e.video?395:429,false,false);
            float badge=1-pull*2.8f;
            if(badge<=0) return;
            accent=opacity(accent,badge);
            float end=r.right-87*pull;
            if(versions!=null) {
                pen.icon(c,"stack",end-66,y,34,accent);
                pen.text(c,Integer.toString(versions.size()),end-36,y,29,accent,2,39,true,false);
            } else if(e.video) pen.icon(c,"play",end-45,y,45,accent);
        }

        private void tile(Canvas c,int position) {
            PresetBoard.Grid g=nav.grid;
            int local=position-g.first(),capacity=g.columns*g.rows;
            boolean inside=local>=0 && local<capacity;
            RectF r;
            if(inside) r=tiles[local];
            else {
                extra.set(tiles[Math.floorMod(local,capacity)]);
                extra.offset(0,local<0?-step*g.rows:step*g.rows);
                r=extra;
            }
            Entry e=entries().get(position);
            boolean focus=hot(Zone.GRID) && position==g.index;
            if(g.list) {
                boolean held=focus && nav.held();
                c.save();
                if(inside) motion.transform(c,local,r,held);
                queueRow(c,r,e,position,focus,held);
                c.restore();
                return;
            }
            c.save();
            rounded(c,r,10);
            c.drawColor(0xff1b2b40);
            image(c,r,cover(e),false);
            if(draft.member(e)!=null) checked(c,r);
            WallpaperVersions group=library.versions.get(e.path);
            if(e.video || group!=null) {
                WallpaperFeed.Item info=library.metadata.get(e.path);
                int count=group==null?1:group.size();
                badges.right(c,r.right-7,r.top+7,1.25f,
                        WallpaperBadges.Media.of(e.video,info!=null && info.audio,count),count);
            }
            c.restore();
            if(focus) {
                pen.outline(c,r.left-2,r.top-2,r.right+2,r.bottom+2,12,4,0xff071527);
                pen.outline(c,r.left-5,r.top-5,r.right+5,r.bottom+5,14,5,PAPER);
            }
        }

        private void progress(Canvas c,float x,float y,float radius) {
            long elapsed=SystemClock.uptimeMillis()-downTime;
            if(elapsed<80) return;
            pen.outline(c,x-radius,y-radius,x+radius,y+radius,radius,4,0x5579a0bc);
            pen.brush.setColor(SKY);
            c.drawArc(x-radius,y-radius,x+radius,y+radius,-90,
                    360*Math.min(1f,elapsed/(float)HOLD),false,pen.brush);
            postInvalidateOnAnimation();
        }

        private void grid(Canvas c) {
            PresetBoard.Grid g=nav.grid;
            if(!motion.exiting()) { departing=null; departingCover=null; }
            if(g.size==0) {
                drawDeparture(c);
                if(nav.ordering()) action(c,empty,"plus","图库",false,SKY);
                else if(nav.type!=0 || !series.isEmpty()) action(c,empty,"filters","清除筛选",false,SKY);
                else pen.text(c,"暂无壁纸",955,575,40,MUTED,1,740,true,false);
                return;
            }
            c.save();
            c.clipRect(44,gridTop-16,909,gridBottom+16);
            turns.content(c);
            c.translate(0,motion.offset*step);
            int start=motion.offset>0?Math.max(0,g.first()-g.columns):g.first();
            int end=motion.offset<0?Math.min(g.size,g.end()+g.columns):g.end();
            for(int i=start;i<end;i++) if(i!=g.index) tile(c,i);
            tile(c,g.index);
            c.restore();
            if(g.list) drawDeparture(c);
            if(g.scrolls()) {
                float x=917,unit=(gridBottom-gridTop)/g.totalRows();
                float y=gridTop+unit*(g.top-motion.offset);
                pen.box(c,x,gridTop,x+5,gridBottom,3,0x20c3e3ff);
                pen.box(c,x,y,x+5,y+unit*g.rows,3,0x9ca3d7fa);
            }
        }

        private void drawDeparture(Canvas c) {
            if(departing==null || !motion.exiting()) return;
            float gone=motion.departure();
            c.save();
            c.translate(-removedBounds.width()*1.11f*gone,0);
            rowFace(c,removedBounds,departing,departingCover,departingIndex,1,false,motion.departingExtent(),gone);
            c.restore();
        }

        private final Map<String,String> titles=new HashMap<>();

        private String title(Entry e) {
            return titles.computeIfAbsent(e.title,s->s.replaceFirst(" #\\d+$","")
                    .replaceFirst("^(《[^》]+》)先导视觉图$","$1"));
        }

        private void keyHint(Canvas c,RectF target,String label,boolean hold) {
            float x=target.right-106,y=target.centerY();
            int color=nav.held()?AQUA:WHITE;
            if(target==secondary && nav.held()) {
                pen.icon(c,"back",x,y,37,color);
            } else {
                if(hold) pen.text(c,"长按",x-98,y,31,WHITE,1,70,false,false);
                pen.outline(c,x-20,y-20,x+20,y+20,20,2,color);
                pen.text(c,"OK",x,y,20,color,2,37,true,false);
                if(hold && heldPath!=null) progress(c,x,y,23);
            }
            pen.text(c,label,x+33,y,31,color,1,70,false,false);
        }

        private void arrowHint(Canvas c,float x,boolean left,String label,int color) {
            float y=removeHint.centerY();
            pen.outline(c,x-20,y-20,x+20,y+20,20,2,color);
            pen.icon(c,left?"left":"right",x,y,30,color);
            pen.text(c,label,x+33,y,31,color,1,140,false,false);
        }

        private void detail(Canvas c) {
            Entry e=current();
            if(e==null) return;
            artwork(c,e,false);
            pen.text(c,title(e),hero.left,844,43,WHITE,2,hero.width(),false,false);
            if(!hot(Zone.GRID)) return;
            if(nav.held()) {
                keyHint(c,primary,"放下",false);
                keyHint(c,secondary,"取消",false);
            } else if(nav.confirming()) {
                int warm=0xffffb59a;
                pen.text(c,"再按",hero.left,removeHint.centerY(),31,warm,1,70,false,false);
                arrowHint(c,hero.left+96,true,removeLabel(),warm);
                arrowHint(c,secondary.right-106,false,"取消",WHITE);
            } else {
                if(nav.ordering()) arrowHint(c,hero.left+21,true,"移出",0xffc5e6ff);
                boolean single=nav.ordering() && draft.count()==1;
                if(!single) keyHint(c,primary,nav.ordering()?"排序":command(e),false);
                keyHint(c,secondary,"大图",!single);
            }
        }

        private void zoomBar(Canvas c) {
            Entry e=current();
            pen.fill(Color.WHITE);
            pen.brush.setShader(veil);
            c.drawRect(0,744,1920,1080,pen.brush);
            rail.draw(c,pen,preview);
            pen.text(c,title(e),95,958,50,WHITE,2,1260,false,true);
            WallpaperVersionRail.actions(c,pen,zoomAction());
        }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.scale(getWidth()/1920f,getHeight()/1080f);
            if(zoom!=null) artwork(c,current(),true);
            else {
                pen.fill(Color.WHITE);
                pen.brush.setShader(gradient);
                c.drawRect(0,0,1920,1080,pen.brush);
                pen.brush.setShader(glow);
                c.drawRect(0,0,1920,1080,pen.brush);
                motion.reveal(this,nav.confirming()?nav.grid.index:-1);
                motion.frame(this);
                bar(c);
                tabs(c);
                grid(c);
                detail(c);
            }
            c.restore();
        }

        @Override protected void dispatchDraw(Canvas c) {
            // Only the TextureView is clipped. The focus ring, zoom control and titles stay outside.
            c.save();
            if(zoom==null) {
                box.set(viewport.left,viewport.top,viewport.right,viewport.bottom);
                c.clipRect(box);
                rounded(c,box,PresetViewport.RADIUS*getWidth()/1920f);
            }
            super.dispatchDraw(c);
            c.restore();
            c.save();
            c.scale(getWidth()/1920f,getHeight()/1080f);
            if(zoom!=null) zoomBar(c);
            if(sheet!=null) c.drawColor(0x82060e1b);
            c.restore();
        }
    }
}
