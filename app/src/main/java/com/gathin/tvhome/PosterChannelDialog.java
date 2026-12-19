package com.gathin.tvhome;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import com.gathin.tvhome.PosterSlots.Channel;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;
import com.gathin.tvhome.WallpaperBar.Focus;
import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A non-destructive cursor over local wallpaper groups in front of the current Home. */
final class PosterChannelDialog extends Dialog {
    private final WallpaperBar bar=new WallpaperBar();
    private final MainActivity host;
    private final PosterStyle openingStyle;
    private final Panel panel;
    private final String original;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final PreviewRequest<Bitmap> request;
    private final Bitmap[] thumbs = new Bitmap[3];
    private List<Channel> channels = Collections.emptyList();
    private WallpaperStudio manager;
    private WallpaperPresetEditor quickEditor;
    private boolean openingEditor;
    private Channel heldRow;
    private final Runnable hold=this::openHeldPreset;
    private final FrameLayout content;
    private boolean usingFixed,pagesForTab;
    private Entry fixedEntry;
    private WallpaperSound sound;
    private boolean uhdEnabled;
    private final PresetPreview movie;
    private String appliedId = "", heroPath;
    private final PageMotion pages=new PageMotion();
    private Bitmap hero;
    private PosterStyle heroStyle;
    private WallpaperTone selectedTone, heroTone;
    private int revision;
    private final RemotePress press=new RemotePress();
    private volatile int picture;
    private boolean disposed, loaded;

    PosterChannelDialog(MainActivity host, PosterStyle style, File visible) {
        super(host,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        this.host=host;
        selectedTone=host.currentTone();
        sound=WallpaperSound.read(PosterSlots.prefs(host));
        uhdEnabled=PosterSlots.prefs(host).getBoolean(UhdMode.KEY,true);
        this.openingStyle=style;
        this.original=visible==null ? null : visible.getAbsolutePath();
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window=getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setWindowAnimations(0);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.getDecorView().setSystemUiVisibility(5894);
        panel=new Panel();
        request=new PreviewRequest<>(panel::post);
        // Keep the preview in the stationary window. A slide moves only the controls,
        // and moving focus does not need to redraw the full-size preview.
        content=new FrameLayout(host) {
            @Override protected void onDraw(Canvas c) {
                c.save();
                c.scale(getWidth()/1920f,getHeight()/1080f);
                panel.background(c);
                c.restore();
            }
            @Override protected boolean drawChild(Canvas c,View child,long time) {
                // Keep the tint under the controls and stationary while the drawer slides.
                if(child==panel && manager==null) {
                    WallpaperTone visible=movie.getAlpha()>0 ? selectedTone : hero==null ? null : heroTone;
                    if(visible!=null && visible.value()!=WallpaperTone.ORIGINAL)
                        c.drawColor(WallpaperTone.overlay(visible.value()));
                }
                return super.drawChild(c,child,time);
            }
        };
        content.setWillNotDraw(false);
        movie=new PresetPreview(content);
        content.addView(movie,new FrameLayout.LayoutParams(-1,-1));
        content.addView(panel,new FrameLayout.LayoutParams(-1,-1));
        setContentView(content);
        setTitle("壁纸");
    }

    private int galleryNumber=-1;
    private String galleryPath;

    void returnToGallery(int number,String path) {
        bar.focus=Focus.GALLERY;
        galleryNumber=number;
        galleryPath=path;
    }

    @Override public void show() {
        super.show();
        getWindow().setLayout(-1,-1);
        panel.requestFocus();
        host.panelMotion.enter(panel, EdgeMotion.menu(panel.right));
        reload(galleryNumber,galleryPath);
    }

    private void closePanel() {
        if (disposed) return;
        if(manager==null && quickEditor==null) {
            // Preserve a visible frame until the strip leaves, even if its small cover was late.
            if(thumbs[1]==null && (bar.fixed?fixedEntry!=null && fixedEntry.path.equals(heroPath):current()!=null && !current().empty() && current().path().equals(heroPath)))
                thumbs[1] = hero;
            host.panelMotion.leave(host, panel, EdgeMotion.menu(panel.right));
        }
        dismiss();
    }

    @Override public void dismiss() {
        if (disposed) return;
        disposed=true;
        pages.stop();
        ++revision;
        ++picture;
        request.cancel();
        if (manager!=null) { manager.dispose(); manager=null; }
        panel.removeCallbacks(hold);
        if(quickEditor!=null) { quickEditor.setOnDismissListener(null); quickEditor.dismiss(); quickEditor=null; }
        movie.clear();
        worker.shutdownNow();
        hero=null;
        if (!panel.isAttachedToWindow() || panel.getParent()==content) java.util.Arrays.fill(thumbs,null);
        super.dismiss();
    }

    private Channel current() { return channels.isEmpty()?null:channels.get(bar.group); }

    void reload() { reload(-1,null); }

    private void reload(int preferredNumber,String preferredPath) {
        if(disposed) return;
        if(manager!=null) { manager.sourceChanged(); return; }
        if(quickEditor!=null || openingEditor) return;
        heldRow=null;
        press.cancel();
        panel.removeCallbacks(hold);
        int generation=++revision;
        Channel before=current();
        String requested=before==null?null:before.id;
        String saved=preferredPath!=null?preferredPath:before==null?null:before.path();
        android.content.Context app=host.getApplicationContext();
        worker.execute(()->{
            List<Channel> result=PosterSlots.channels(app);
            Entry fixed=FixedWallpaper.saved(app);
            boolean pinned=fixed!=null && FixedWallpaper.active(app);
            String source=PlaylistStart.source(PosterSlots.prefs(app));
            String previous=pinned?FixedWallpaper.previous(app):original;
            host.runOnUiThread(()->{
                if(disposed || revision!=generation) return;
                fixedEntry=fixed;
                usingFixed=pinned;
                appliedId=source;
                boolean fixedMode=preferredNumber==FixedWallpaper.PAGE ||
                        preferredNumber<0 && (loaded?bar.fixed:pinned);
                channels=result;
                int match=-1, preferred=-1, home=-1, anchor=-1, byNumber=-1;
                for(int i=0;i<result.size();i++) {
                    Channel row=result.get(i);
                    if(row.locate(previous) && anchor<0) anchor=i;
                    if(row.id.equals(source)) home=i;
                    if(row.id.equals(requested)) preferred=i;
                    if(row.number==preferredNumber) byNumber=i;
                    if((preferredNumber<0 || preferredNumber==row.number) && row.locate(saved) && match<0) match=i;
                }
                if(home<0 && anchor>=0) { home=anchor; appliedId=result.get(home).id; }
                int selected=byNumber>=0?byNumber:preferred>=0?preferred:home>=0?home:match>=0?match:0;
                bar.bind(result.size(),selected,fixedMode,fixed!=null);
                loaded=true;
                preview();
            });
        });
    }

    private void preview() {
        int tick=++picture;
        request.cancel();
        java.util.Arrays.fill(thumbs,null);
        Channel row=bar.fixed?null:current();
        Entry entry=bar.fixed?fixedEntry:row==null?null:row.offset(0);
        if(entry==null) {
            movie.clear();
            hero=null; heroPath=null; heroTone=null;
            selectedTone=host.currentTone();
            content.invalidate();
            describe();
            return;
        }
        File file=new File(entry.path);
        String key=WallpaperThumbnailCache.key(file,null);
        WallpaperFeed.Item item=WallpaperSubscription.localItem(host,file);
        String variantKey=PosterStyle.layoutKey(item,file);
        WallpaperDesign design=item==null?null:item.design;
        selectedTone=host.previewTone(variantKey,design);
        if(entry.path.equals(heroPath)) { heroTone=selectedTone; content.invalidate(); }
        PosterLayout local=PosterLayout.read(host.getSharedPreferences("poster_layout",0)
                .getString(variantKey,""));
        PosterStyle style=new PosterStyle(design,local,entry.video);
        movie.backdrop(style);
        movie.show(entry.video?entry:null,key);
        if(row==null) thumbs[1]=WallpaperFrames.peek(key);
        else for(int i=0;i<3;i++) {
            Entry part=row.offset(i-1);
            thumbs[i]=WallpaperFrames.peek(WallpaperThumbnailCache.key(new File(part.path),null));
        }
        java.util.function.Consumer<Bitmap> ready=image->{
            if(disposed || tick!=picture) return;
            hero=image;
            heroPath=entry.path;
            heroStyle=style;
            heroTone=selectedTone;
            content.invalidate();
            panel.invalidate();
        };
        // A cached cover bridges the short hover delay. Do not spin up a 4K frame extractor
        // just as the preview player requests the same hardware.
        Bitmap poster=entry.video?WallpaperFrames.best(host,key):null;
        if(poster!=null) ready.accept(poster);
        else WallpaperFrames.show(host,request,file,key,entry.video,thumbs[1],ready);
        // The fixed page has no film strip. It never decodes adjacent media.
        if(row!=null) for(int slot:new int[]{1,0,2}) {
            if(thumbs[slot]!=null || slot!=1 && row.entries.size()==1) continue;
            Entry part=row.offset(slot-1);
            worker.execute(()->{
                if(tick!=picture) return;
                Bitmap image=WallpaperFrames.cover(host.getApplicationContext(),new File(part.path),part.video);
                if(image==null || tick!=picture) return;
                panel.post(()->{
                    if(disposed || tick!=picture) return;
                    thumbs[slot]=image;
                    if(slot==1 && !entry.path.equals(heroPath)) {
                        hero=image; heroStyle=style; heroPath=entry.path; heroTone=selectedTone;
                        content.invalidate();
                    }
                    panel.invalidate();
                });
            });
        }
        describe();
    }

    private String spoken() {
        Channel row=current();
        switch(bar.focus) {
            case SOUND: return "视频声音，"+sound.label;
            case UHD: return "视频全屏 4K，"+(uhdEnabled?"开":"关");
            case TONE: return selectedTone==null ? "本张明暗" : "本张明暗，"
                    +WallpaperTone.label(selectedTone.value())+(selectedTone.follows()?"，跟随推荐":"，确定恢复推荐");
            case GALLERY: return bar.fixed?"更换壁纸":"图库";
            case MANAGE: return "管理预设";
            case TUNE: return "调节";
            case TAB: return (bar.fixed?"固定":"轮换")+(bar.fixed==usingFixed?"，使用中":"");
            case ORDER: return "播放顺序，"+(row!=null && row.random?"随机":"顺序");
            case TIMING: return "切换间隔，"+(row==null?"":PlaylistEditor.interval(row.intervalSeconds));
            default:
                if(bar.fixed) return fixedEntry==null?"选择壁纸":fixedEntry.title+(usingFixed?"，已固定":"，设为固定");
                return row==null?"选择壁纸":(row.number>0?PosterSlots.number(row.number)+"，":"")
                        +row.name+"，"+row.offset(0).title+"，左右预览，确定选用";
        }
    }

    private void describe() {
        panel.setContentDescription(spoken());
        panel.invalidate();
    }

    private void openHeldPreset() {
        Channel row=heldRow;
        heldRow=null;
        if(disposed || row==null || current()!=row || bar.focus!=Focus.GROUP || !panel.hasWindowFocus()
                || manager!=null || quickEditor!=null || openingEditor) return;
        press.cancel();
        editSelected();
    }

    private void editSelected() {
        if(disposed || manager!=null || quickEditor!=null || openingEditor || bar.fixed) return;
        Channel row=current();
        if(row==null || row.number==0) { openManager(); return; }
        openingEditor=true;
        movie.clear();
        int token=++revision;
        ++picture;
        request.cancel();
        String path=row.offset(0).path;
        android.content.Context app=host.getApplicationContext();
        worker.execute(()->{
            WallpaperPresets data=new WallpaperPresets(app);
            host.runOnUiThread(()->{
                if(disposed || token!=revision) return;
                openingEditor=false;
                if(host.isFinishing() || host.isDestroyed() || !panel.hasWindowFocus()) return;
                if(!row.id.equals(data.at(row.number-1).id)) { reload(); return; }
                WallpaperPresetEditor dialog=new WallpaperPresetEditor(host,data,row.number-1,path);
                quickEditor=dialog;
                dialog.setOnDismissListener(d->{
                    if(disposed || quickEditor!=dialog) return;
                    quickEditor=null;
                    press.cancel();
                    if(dialog.result!=null) host.onWallpaperPresetsSaved(dialog.result);
                    panel.requestFocus();
                    reload(row.number,dialog.result==null?path:dialog.anchor);
                });
                dialog.show();
            });
        });
    }

    private void openManager() {
        if(manager!=null || disposed || quickEditor!=null || openingEditor) return;
        ++revision;
        ++picture;
        request.cancel();
        press.cancel();
        int slot=current()==null ? 0 : Math.max(0,current().number-1);
        String path=current()==null || current().empty() ? original : current().path();
        movie.clear();
        manager=new WallpaperStudio(host,this,slot,path);
        content.addView(manager,new FrameLayout.LayoutParams(-1,-1));
        manager.requestFocus();
        setTitle("管理预设");
        panel.invalidate();
    }

    void leaveStudio(int slot,String path) {
        if(disposed || manager==null) return;
        manager.dispose();
        PageMotion.returnFrom(content,manager);
        manager=null;
        press.cancel();
        setTitle("壁纸");
        panel.requestFocus();
        panel.invalidate();
        reload(slot+1,path);
    }

    private void run(WallpaperBar.Effect effect,int direction) {
        switch(effect) {
            case NONE: return;
            case PREVIEW: preview(); return;
            case MODE:
                preview();
                pagesForTab=true;
                pages.shift(panel,!bar.fixed);
                return;
            case FRAME:
                Channel row=current();
                if(row==null || row.entries.size()<2 || bar.fixed) return;
                row.index=Math.floorMod(row.index+direction,row.entries.size());
                panel.roll(direction);
                preview();
                return;
            case MANAGE_PRESETS: openManager(); return;
            case GALLERY: gallery(); return;
            case APPLY: applySelection(); return;
            case ADJUST: case RETURN:
                pagesForTab=false;
                pages.shift(panel,effect==WallpaperBar.Effect.ADJUST);
                setTitle(bar.tuning()?"调节":"壁纸");
                break;
            case TOGGLE: setUhd(!uhdEnabled); break;
            case VALUE: adjust(direction); break;
            case RESET:
                if(selectedTone!=null && !selectedTone.follows()) {
                    selectedTone.follow();
                    toneChanged();
                }
                break;
            case CLOSE: closePanel(); return;
            default: break;
        }
        describe();
    }

    private void confirm() { run(bar.activate(),1); }

    private void selectRow(int i) {
        int first=bar.first();
        WallpaperBar.Effect effect=bar.row(i);
        panel.scroll(first);
        run(effect,0);
    }

    private void direction(int dx,int dy) {
        int first=bar.first();
        WallpaperBar.Effect effect=bar.move(dx,dy);
        panel.scroll(first);
        run(effect,dx);
    }

    private void setUhd(boolean enabled) {
        if(enabled==uhdEnabled) return;
        uhdEnabled=enabled;
        PosterSlots.prefs(host).edit().putBoolean(UhdMode.KEY,enabled).apply();
    }

    private void adjust(int direction) {
        Channel row=current();
        switch(bar.focus) {
            case ORDER:
                if(row!=null) change(row,row.intervalSeconds,!row.random);
                break;
            case TIMING:
                if(row!=null) change(row,PlaylistEditor.step(row.intervalSeconds,direction),row.random);
                break;
            case UHD: setUhd(direction>0); break;
            case SOUND:
                sound=sound.step(direction);
                sound.save(PosterSlots.prefs(host));
                break;
            case TONE:
                if(selectedTone==null) return;
                int next=WallpaperTone.step(selectedTone.value(),direction);
                if(next!=selectedTone.value()) {
                    selectedTone.set(next);
                    toneChanged();
                }
                break;
            default: break;
        }
    }

    private void toneChanged() {
        host.toneChanged(selectedTone);
        content.invalidate();
    }

    private void applySelection() {
        Channel row=current();
        Entry selected=bar.fixed?fixedEntry:row==null?null:row.offset(0);
        if(selected==null) { gallery(); return; }
        Bitmap frame=selected.path.equals(heroPath)?hero:null;
        if(host.applyPosterChannel(bar.fixed?FixedWallpaper.ID:row.id,selected,frame,
                !bar.fixed && row.intervalSeconds>0)) closePanel();
        else reload();
    }

    boolean canDismissFromMenu() {
        return isShowing() && !disposed && manager==null && !openingEditor && quickEditor==null
                && panel.hasWindowFocus() && !bar.tuning();
    }

    void dismissFromMenu() {
        if(canDismissFromMenu()) closePanel();
    }

    private void change(Channel row,int seconds,boolean shuffle) {
        if(row==null || row!=current() || bar.fixed) return;
        if(row.intervalSeconds==seconds && row.random==shuffle) return;
        if(!host.changePosterOptions(row.id,seconds,shuffle)) { reload(); return; }
        row.intervalSeconds=seconds;
        row.random=shuffle;
    }

    private void gallery() {
        if(disposed || openingEditor || quickEditor!=null) return;
        Channel row=current();
        int number=bar.fixed?FixedWallpaper.PAGE:row==null?-1:row.number;
        String path=bar.fixed?(fixedEntry==null?null:fixedEntry.path):row==null?null:row.path();
        dismiss();
        host.openWallpaperGallery(number,path);
    }

    @Override public void onBackPressed() {
        if(quickEditor!=null) { quickEditor.onBackPressed(); return; }
        if(openingEditor) { openingEditor=false; ++revision; reload(); return; }
        if(manager!=null) { manager.goBack(); return; }
        run(bar.back(),0);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if(movie!=null && !disposed) movie.suspend(!focused);
        if(!focused) {
            press.cancel();
            panel.removeCallbacks(hold);
            heldRow=null;
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if(host.wallpaperMenu(e,this)) {
            press.cancel();
            panel.removeCallbacks(hold);
            heldRow=null;
            return true;
        }
        if(manager!=null) return manager.key(e) || super.dispatchKeyEvent(e);
        int k=e.getKeyCode();
        int x=k==KeyEvent.KEYCODE_DPAD_LEFT ? -1 : k==KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
        int y=k==KeyEvent.KEYCODE_DPAD_UP ? -1 : k==KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
        boolean ok=k==KeyEvent.KEYCODE_DPAD_CENTER || k==KeyEvent.KEYCODE_ENTER || k==KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean back=k==KeyEvent.KEYCODE_BACK || k==KeyEvent.KEYCODE_ESCAPE;
        int number=k-KeyEvent.KEYCODE_0;
        boolean digit=number>=0 && number<=PosterSlots.COUNT;
        if (!ok && !back && !digit && x==0 && y==0) return super.dispatchKeyEvent(e);
        if(bar.tuning() && digit) { press.cancel(); return true; }
        if (e.getAction()==KeyEvent.ACTION_UP || e.isCanceled() || e.getRepeatCount()==0) {
            panel.removeCallbacks(hold);
            heldRow=null;
        }
        if(disposed || e.isCanceled() || quickEditor!=null || openingEditor || !loaded && !back) {
            press.cancel();
            if(openingEditor && back && e.getAction()==KeyEvent.ACTION_UP) onBackPressed();
            return true;
        }
        if (e.getAction()==KeyEvent.ACTION_DOWN) {
            if (x!=0 || y!=0 || digit) {
                press.cancel();
                if (e.getRepeatCount()%3!=0) return true;
                if (e.getRepeatCount()>0 && x!=0 && bar.tuning() && bar.focus!=Focus.TONE) return true;
                if (digit) {
                    for(int i=0;i<channels.size();i++) if(channels.get(i).number==number) { selectRow(i); break; }
                } else {
                    direction(x,y);
                    panel.playSoundEffect(x<0?SoundEffectConstants.NAVIGATION_LEFT:x>0?SoundEffectConstants.NAVIGATION_RIGHT:
                            y<0?SoundEffectConstants.NAVIGATION_UP:SoundEffectConstants.NAVIGATION_DOWN);
                }
            } else if (e.getRepeatCount()==0) {
                press.begin(e,bar.focus);
                if(ok && bar.rotation() && bar.focus==Focus.GROUP) {
                    heldRow=current();
                    panel.postDelayed(hold,android.view.ViewConfiguration.getLongPressTimeout());
                }
            }
        } else if (press.finish(e,bar.focus)) {
            if (back) onBackPressed();
            else if (ok) confirm();
        }
        return true;
    }

    @android.annotation.SuppressLint("ViewConstructor")
    private final class Panel extends View {
        private final PosterPaint pen;
        private final int paper=PosterRibbon.PAPER, ink=PosterStyle.INK, white=0xfff8faff, light=0xffc4d3e7;
        private final boolean right;
        private final RectF dst=new RectF();
        private final Path crop=new Path();
        private final WallpaperBadges.Painter badges=new WallpaperBadges.Painter();

        Panel() {
            super(host);
            right=openingStyle!=null && openingStyle.right;
            pen=new PosterPaint(host);
            setFocusable(true);
            setFocusableInTouchMode(true);
            setClickable(true);
        }

        private void bitmap(Canvas c, Bitmap b, float l,float t,float w,float h,boolean contain) {
            if (b==null || b.isRecycled()) return;
            float z=contain?Math.min(w/b.getWidth(),h/b.getHeight()):Math.max(w/b.getWidth(),h/b.getHeight());
            float x=l+w/2,y=t+h/2,rx=z*b.getWidth()/2,ry=z*b.getHeight()/2;
            dst.set(x-rx,y-ry,x+rx,y+ry);
            pen.fill(Color.WHITE);
            c.drawBitmap(b,null,dst,pen.brush);
        }

        private void background(Canvas c) {
            if (hero==null || hero.isRecycled()) return;
            if ("paper".equals(heroStyle.fit)) {
                c.drawColor(Color.WHITE);
                float[] area=heroStyle.paperBounds((float)hero.getWidth()/hero.getHeight());
                bitmap(c,hero,area[0],area[1],area[2],area[3],true);
                return;
            }
            boolean full="cover".equals(heroStyle.fit);
            float scale=heroStyle.surfaceScale(false);
            if (!full || scale<1f) {
                bitmap(c,hero,0,0,1920,1080,false);
                c.drawColor(0x99070e1b);
            }
            c.save();
            c.translate(1920f*heroStyle.offsetX(false),1080f*heroStyle.offsetY(false));
            c.scale(scale,scale,960,540);
            c.clipRect(0,0,1920,1080);
            bitmap(c,hero,0,0,1920,1080,!full);
            c.restore();
        }

        private static final float TOP=283, STEP=92, FOOT=970, REEL=792;
        private static final int SKY=PosterRibbon.SKY, GREEN=0xff9debd5;
        private long scrollAt,rollAt;
        private int scrollDir,rollDir;

        void scroll(int previous) {
            int d=bar.first()-previous;
            if(d!=0) {
                scrollDir=Math.abs(d)==1 && EdgeMotion.allowed(this)?d:0;
                scrollAt=android.os.SystemClock.uptimeMillis();
            }
        }

        void roll(int direction) {
            rollDir=EdgeMotion.allowed(this)?direction:0;
            rollAt=android.os.SystemClock.uptimeMillis();
        }

        private float shift(long start) {
            float rest=Math.max(0,1-(android.os.SystemClock.uptimeMillis()-start)/158f);
            if(rest>0) postInvalidateOnAnimation();
            return rest*rest*rest;
        }

        private void tabLabel(Canvas c,boolean fixed,float x) {
            boolean here=fixed==bar.fixed, hot=here && bar.focus==Focus.TAB;
            if(hot) pen.mark(c,x-8,116,128,75,paper,SKY);
            pen.text(c,fixed?"固定":"轮换",x+48,151,47,hot?ink:here?white:0xffadc1da,2,108,true,false);
            if(here && !hot) pen.box(c,x,197,x+95,202,3,SKY);
        }

        private void tool(Canvas c,Focus target,float x,float width,String icon,String label) {
            boolean hot=bar.focus==target;
            if(hot) pen.mark(c,x-7,FOOT-34,width+15,68,paper,SKY);
            pen.icon(c,icon,x+22,FOOT,38,hot?ink:light);
            pen.text(c,label,x+52,FOOT,34,hot?ink:white,hot?2:1,width-46,false,false);
        }

        private void footer(Canvas c) {
            pen.box(c,102,907,670,909,1,0x49cfe1ff);
            tool(c,Focus.GALLERY,102,bar.fixed?198:127,"gallery",bar.fixed?"更换壁纸":"图库");
            if(!bar.fixed) tool(c,Focus.MANAGE,299,194,"rename","管理预设");
            tool(c,Focus.TUNE,551,126,"filters","调节");
        }

        private String title(String name) {
            return name.startsWith("《") && name.endsWith("》先导视觉图") ?
                    name.substring(1,name.lastIndexOf('》')):name;
        }

        private void command(Canvas c,float y,String icon,String label) {
            boolean hot=bar.focus==Focus.GROUP;
            if(hot) pen.mark(c,111,y-41,242,82,paper,SKY);
            pen.icon(c,icon,158,y,38,hot?ink:SKY);
            pen.text(c,label,195,y,36,hot?ink:white,2,161,false,false);
        }

        private void fixed(Canvas c) {
            if(fixedEntry==null) { command(c,353,"gallery","选择壁纸"); return; }
            Bitmap b=thumbs[1];
            if(b==null && fixedEntry.path.equals(heroPath)) b=hero;
            c.save();
            crop.rewind();
            crop.addRoundRect(102,297,670,617,12,12,Path.Direction.CW);
            c.clipPath(crop);
            c.drawColor(0xff17283f);
            bitmap(c,b,102,297,568,320,false);
            if(fixedEntry.video) badges.right(c,658,309,1.4f,WallpaperBadges.Media.PLAY,1);
            c.restore();
            pen.text(c,title(fixedEntry.title),102,658,36,white,2,572,false,false);
            command(c,751,"pin",usingFixed?"已固定":"设为固定");
        }

        private void channel(Canvas c,int index,float y) {
            Channel ch=channels.get(index);
            boolean selected=index==bar.group,hot=selected && bar.focus==Focus.GROUP;
            boolean applied=!usingFixed && ch.id.equals(appliedId);
            if(hot) pen.mark(c,111,y-45,552,90,paper,SKY);
            else if(selected) pen.box(c,108,y-44,669,y+44,10,0x19b4dfff);
            int accent=hot?0xff265589:SKY;
            if(ch.number==0) pen.icon(c,"stack",164,y,40,accent);
            else pen.text(c,PosterSlots.number(ch.number),164,y,39,accent,2,68,true,false);
            pen.text(c,WallpaperPresets.brief(ch.name),212,y,39,hot?ink:white,2,applied?364:415,false,false);
            if(applied) pen.icon(c,"tick",625,y,36,hot?0xff166851:GREEN);
        }

        private void channels(Canvas c) {
            int first=bar.first(),end=bar.end();
            float offset=scrollDir==0?0:scrollDir*shift(scrollAt);
            if(offset==0) scrollDir=0;
            c.save();
            c.clipRect(80,TOP,689,TOP+STEP*WallpaperBar.WINDOW);
            for(int i=Math.max(0,first-(offset>0?1:0));i<Math.min(channels.size(),end+(offset<0?1:0));i++)
                channel(c,i,TOP+STEP*(i-first+.5f+offset));
            c.restore();
            if(channels.size()>WallpaperBar.WINDOW) {
                float h=STEP*WallpaperBar.WINDOW-24,unit=h/channels.size(),start=TOP+12;
                float top=start+(first-offset)*unit;
                pen.box(c,691,start,694,start+h,2,0x45c2e5ff);
                pen.box(c,690,top,695,top+unit*WallpaperBar.WINDOW,3,0xc5c8e7ff);
            }
        }

        private void thumbnail(Canvas c, Channel ch, int offset,float cx,float width) {
            Bitmap bitmap=thumbs[offset+1];
            Entry entry=ch.offset(offset);
            if (bitmap==null && entry.path.equals(heroPath)) bitmap=hero;
            float h=width*9f/16f;
            float top=REEL-h/2,left=cx-width/2;
            c.save();
            crop.rewind();
            crop.addRoundRect(left,top,left+width,top+h,7,7,Path.Direction.CW);
            c.clipPath(crop);
            pen.box(c,left,top,left+width,top+h,0,0xff23334a);
            bitmap(c,bitmap,left,top,width,h,false);
            if (entry.video) badges.right(c,left+width-6,top+6,1.16f,WallpaperBadges.Media.PLAY,1);
            if (offset!=0) c.drawColor(0x52040a16);
            c.restore();
            if (offset==0) {
                pen.outline(c,left-5,top-5,left+width+5,top+h+5,11,3,0xeef5faff);
            }
        }

        private void film(Canvas c,Channel ch) {
            int count=ch.entries.size();
            pen.text(c,title(ch.offset(0).title),102,686,35,white,2,count>1?411:566,false,false);
            if(count>1) {
                pen.textEnd(c,PosterSlots.number(ch.index+1)+" / "+PosterSlots.number(count),670,686,28,light,1,148);
                pen.icon(c,"left",115,REEL,30,white);
                pen.icon(c,"right",656,REEL,30,white);
            }
            float offset=rollDir==0?0:shift(rollAt)*rollDir;
            if(offset==0) rollDir=0;
            c.save();
            c.translate(offset*23,0);
            if(count>1) {
                thumbnail(c,ch,-1,214,129);
                thumbnail(c,ch,1,559,129);
            }
            thumbnail(c,ch,0,387,188);
            c.restore();
        }

        private float controlY(Focus target) {
            switch(target) {
                case ORDER: return 290;
                case TIMING: return 392;
                case SOUND: return bar.rotation()?566:290;
                case UHD: return bar.rotation()?668:392;
                default: return bar.rotation()?842:566;
            }
        }

        private void control(Canvas c,Focus target,String icon,String label,String value) {
            float y=controlY(target);
            boolean hot=target==bar.focus;
            if(hot) pen.mark(c,111,y-47,552,94,paper,SKY);
            pen.icon(c,icon,157,y,39,hot?ink:light);
            pen.text(c,label,201,y,38,hot?ink:white,hot?2:1,181,false,false);
            if(hot) {
                pen.icon(c,"left",419,y,27,ink);
                pen.icon(c,"right",631,y,27,ink);
                pen.text(c,value,525,y,32,0xff264562,2,176,true,false);
            } else pen.textEnd(c,value,641,y,33,light,1,235);
        }

        private void scope(Canvas c,Focus first,String label) {
            float y=controlY(first)-88;
            pen.text(c,label,114,y,31,SKY,2,223,false,false);
            pen.box(c,346,y-1,665,y+1,1,0x45cfe1ff);
        }

        private void videoOutput(Canvas c) {
            float y=controlY(Focus.UHD);
            boolean hot=bar.focus==Focus.UHD;
            if(hot) pen.mark(c,111,y-47,552,94,paper,SKY);
            pen.icon(c,"screen",157,y,39,hot?ink:light);
            pen.text(c,"全屏 4K",201,y,38,hot?ink:white,hot?2:1,331,false,false);
            pen.box(c,550,y-23,640,y+23,23,uhdEnabled?(hot?0xff2364ad:SKY):(hot?0xff8593a4:0x69798596));
            pen.fill(uhdEnabled && !hot?ink:white);
            c.drawCircle(uhdEnabled?617:573,y,17,pen.brush);
        }

        private void adjustments(Canvas c) {
            pen.icon(c,"left",122,141,39,SKY);
            pen.text(c,"调节",168,139,53,white,2,479,false,false);
            if(bar.rotation()) {
                Channel row=current();
                scope(c,Focus.ORDER,row.number==0?"全部壁纸":"预设 "+PosterSlots.number(row.number));
                control(c,Focus.ORDER,row.random?"shuffle":"cycle","播放顺序",row.random?"随机":"顺序");
                control(c,Focus.TIMING,row.intervalSeconds==0?"hand":"clock","切换间隔",PlaylistEditor.interval(row.intervalSeconds));
            }
            scope(c,Focus.SOUND,"视频");
            control(c,Focus.SOUND,sound.icon,"声音",sound.label);
            videoOutput(c);
            if(!bar.available() || selectedTone==null) return;
            scope(c,Focus.TONE,"当前版本");
            control(c,Focus.TONE,"sun","本张明暗",WallpaperTone.label(selectedTone.value()));
            if(bar.focus!=Focus.TONE) return;
            float y=controlY(Focus.TONE)+94;
            float step=548f/(WallpaperTone.ORIGINAL-WallpaperTone.MIN);
            float x=112+step*(selectedTone.value()-WallpaperTone.MIN);
            float mark=112+step*(selectedTone.recommended-WallpaperTone.MIN);
            pen.box(c,112,y-4,660,y+4,4,0x60c3d8ef);
            pen.box(c,112,y-4,x,y+4,4,SKY);
            if(Math.abs(mark-x)>12) pen.box(c,mark-2,y-10,mark+2,y+10,2,white);
            pen.fill(white);
            c.drawCircle(x,y,11,pen.brush);
            if(!selectedTone.follows()) {
                pen.outline(c,111,y+43,160,y+92,25,3,light);
                pen.text(c,"OK",136,y+67,22,white,2,43,true,false);
                pen.text(c,"恢复推荐",183,y+67,32,white,1,240,false,false);
                pen.textEnd(c,WallpaperTone.label(selectedTone.recommended),661,y+67,32,light,1,166);
            }
        }

        @Override protected void onDraw(Canvas c) {
            if(manager!=null) return;
            c.save();
            c.scale(getWidth()/1920f,getHeight()/1080f);
            pen.edge(c,right);
            if(right) c.translate(1144,0);
            if(!pagesForTab) pages.content(c);
            if(bar.tuning()) adjustments(c);
            else {
                tabLabel(c,true,102);
                tabLabel(c,false,243);
                if(loaded) {
                    if(pagesForTab) pages.content(c);
                    if(bar.fixed) fixed(c);
                    else if(current()!=null) {
                        channels(c);
                        film(c,current());
                    } else command(c,353,"gallery","选择壁纸");
                    footer(c);
                }
            }
            c.restore();
        }

        @Override public boolean performClick() {
            super.performClick();
            confirm();
            return true;
        }

        private void tap(Focus target) {
            bar.focus=target;
            performClick();
        }

        private void tapAdjustment(float x,float y) {
            if(y<188) { onBackPressed(); return; }
            if(bar.focus==Focus.TONE && selectedTone!=null) {
                float sliderY=controlY(Focus.TONE)+94;
                if(Math.abs(y-sliderY)<35) {
                    int next=Math.max(20,Math.min(100,20+5*Math.round((x-112)*16/548)));
                    if(next!=selectedTone.value()) { selectedTone.set(next); toneChanged(); describe(); }
                    return;
                }
                if(y>sliderY+35 && y<sliderY+108) { performClick(); return; }
            }
            Focus target=null;
            if(bar.rotation() && Math.abs(y-controlY(Focus.ORDER))<=50) target=Focus.ORDER;
            else if(bar.rotation() && Math.abs(y-controlY(Focus.TIMING))<=50) target=Focus.TIMING;
            else if(Math.abs(y-controlY(Focus.SOUND))<=50) target=Focus.SOUND;
            else if(Math.abs(y-controlY(Focus.UHD))<=50) { bar.focus=Focus.UHD; confirm(); return; }
            else if(bar.available() && Math.abs(y-controlY(Focus.TONE))<=50) target=Focus.TONE;
            if(target==null) return;
            boolean hot=bar.focus==target;
            bar.focus=target;
            if(hot && x>382) direction(x<509?-1:1,0);
            else describe();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if(e.getActionMasked()!=MotionEvent.ACTION_UP || openingEditor || quickEditor!=null || !loaded) return true;
            float x=e.getX()*1920f/getWidth()-(right?1144:0),y=e.getY()*1080f/getHeight();
            if(x<56 || x>715) onBackPressed();
            else if(bar.tuning()) tapAdjustment(x,y);
            else if(y>=86 && y<=224 && x<379) run(bar.tab(x<221,true),0);
            else if(Math.abs(y-FOOT)<56) {
                if(x<269 || bar.fixed && x<332) tap(Focus.GALLERY);
                else if(!bar.fixed && x<522) tap(Focus.MANAGE);
                else if(x>=522) tap(Focus.TUNE);
            } else if(!bar.rotation()) {
                if(y>=263 && y<832) tap(Focus.GROUP);
            } else if(y>=TOP && y<TOP+STEP*(bar.end()-bar.first())) {
                int index=bar.first()+(int)((y-TOP)/STEP);
                boolean hot=bar.focus==Focus.GROUP && bar.group==index;
                selectRow(index);
                if(e.getEventTime()-e.getDownTime()>=android.view.ViewConfiguration.getLongPressTimeout()) editSelected();
                else if(hot) performClick();
            } else if(Math.abs(y-REEL)<78) {
                bar.focus=Focus.GROUP;
                if(x<283 || x>491) direction(x<283?-1:1,0);
                else performClick();
            }
            return true;
        }
    }
}
