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
import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A non-destructive cursor over local wallpaper groups in front of the current Home. */
final class PosterChannelDialog extends Dialog {
    private enum Focus { BACK, GALLERY, MANAGE, SOUND, TONE, SLIDER, FOLLOW_TONE, TAB, USE, CHANGE, GROUP, FRAME, ORDER, TIMING }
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
    private int directSlot=-1;
    private boolean returnHome,fixedPage,usingFixed,pagesForTab;
    private Entry fixedEntry;
    private String dimensions="";
    private WallpaperSound sound;
    private final PresetPreview movie;
    private Focus focus = Focus.GROUP;
    private String appliedId = "", heroPath;
    private WallpaperSheet options;
    private final PageMotion pages=new PageMotion();
    private Bitmap hero;
    private PosterStyle heroStyle;
    private WallpaperTone selectedTone, heroTone;
    private int group, revision;
    private final RemotePress press=new RemotePress();
    private volatile int picture;
    private boolean disposed, loaded;

    PosterChannelDialog(MainActivity host, PosterStyle style, File visible) {
        super(host,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        this.host=host;
        selectedTone=host.currentTone();
        sound=WallpaperSound.read(PosterSlots.prefs(host));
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
        focus=Focus.GALLERY;
        galleryNumber=number;
        galleryPath=path;
    }

    @Override public void show() {
        super.show();
        getWindow().setLayout(-1,-1);
        panel.requestFocus();
        if (directSlot < 0) host.panelMotion.enter(panel, EdgeMotion.menu(panel.right));
        else host.panelMotion.clear();
        reload(galleryNumber,galleryPath);
    }

    private void closePanel() {
        if (disposed) return;
        if (manager == null && options == null && quickEditor == null && directSlot < 0) {
            // Preserve a visible frame until the strip leaves, even if its small cover was late.
            if (!fixedPage && thumbs[1] == null && current()!=null && !current().empty() && current().path().equals(heroPath))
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
        if(options!=null) { options.setOnDismissListener(null); options.dismiss(); options=null; }
        if (manager!=null) { manager.dispose(); manager=null; }
        panel.removeCallbacks(hold);
        if(quickEditor!=null) { quickEditor.setOnDismissListener(null); quickEditor.dismiss(); quickEditor=null; }
        movie.clear();
        worker.shutdownNow();
        hero=null;
        if (!panel.isAttachedToWindow() || panel.getParent()==content) java.util.Arrays.fill(thumbs,null);
        super.dismiss();
    }

    private Channel current() { return channels.isEmpty()?null:channels.get(group); }

    void enterStudio(int initial,boolean direct) {
        directSlot=initial;
        returnHome=direct;
        if (loaded) openManager();
    }

    void reload() { reload(-1,null); }

    private void reload(int preferredNumber,String preferredPath) {
        if(disposed) return;
        if(manager!=null) { manager.sourceChanged(); return; }
        if(quickEditor!=null || openingEditor || options!=null) return;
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
                if(preferredNumber==FixedWallpaper.PAGE) fixedPage=true;
                else if(preferredNumber>=0) fixedPage=false;
                else if(!loaded) fixedPage=pinned;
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
                group=byNumber>=0?byNumber:preferred>=0?preferred:home>=0?home:match>=0?match:0;
                loaded=true;
                if(!inHeader() && focus!=Focus.TAB) {
                    if(fixedPage) {
                        if(focus!=Focus.CHANGE || usingFixed || fixedEntry==null) focus=fixedAction();
                    } else if(result.isEmpty()) focus=Focus.CHANGE;
                    else if(!inControls() && focus!=Focus.FRAME) focus=Focus.GROUP;
                }
                if(directSlot>=0) {
                    if(returnHome && current()!=null) directSlot=Math.max(0,current().number-1);
                    openManager();
                } else preview();
            });
        });
    }

    private void preview() {
        int tick=++picture;
        request.cancel();
        java.util.Arrays.fill(thumbs,null);
        Channel row=fixedPage?null:current();
        Entry entry=fixedPage?fixedEntry:row==null?null:row.offset(0);
        if(entry==null) {
            movie.clear();
            hero=null; heroPath=null; heroTone=null;
            selectedTone=host.currentTone();
            if(tuning() && selectedTone==null) focus=Focus.TONE;
            content.invalidate();
            describe();
            return;
        }
        File file=new File(entry.path);
        String key=WallpaperThumbnailCache.key(file,null);
        WallpaperFeed.Item item=WallpaperSubscription.localItem(host,file);
        if(fixedPage) {
            dimensions=item!=null && item.width>0 && item.height>0 ? item.width+" × "+item.height : "";
        }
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
        switch(focus) {
            case BACK: return "返回";
            case SOUND: return "壁纸声音，"+sound.label;
            case TONE: case SLIDER: return selectedTone==null ? "壁纸明暗" : "壁纸明暗，"
                    +WallpaperTone.label(selectedTone.value())+(selectedTone.follows()?"，跟随推荐":"");
            case FOLLOW_TONE: return "恢复推荐，"+WallpaperTone.label(selectedTone.recommended);
            case GALLERY: return "图库";
            case MANAGE: return "预设";
            case TAB: return (fixedPage?"固定":"轮换")+(fixedPage==usingFixed?"，使用中":"");
            case USE: return "设为固定，"+(fixedEntry==null?"":fixedEntry.title);
            case CHANGE: return fixedEntry==null?"选择壁纸":"更换壁纸";
            case ORDER: return row!=null && row.random?"随机":"顺序";
            case TIMING: return "切换方式，"+(row==null?"":PlaylistEditor.interval(row.intervalSeconds));
            default: return row==null?"壁纸":(row.number>0?PosterSlots.number(row.number)+"，":"")
                    +row.name+"，"+row.offset(0).title+"，选用";
        }
    }

    private void describe() {
        panel.setContentDescription(spoken());
        panel.invalidate();
    }

    private void openHeldPreset() {
        Channel row=heldRow;
        heldRow=null;
        if(disposed || row==null || current()!=row || focus!=Focus.GROUP || !panel.hasWindowFocus()
                || manager!=null || quickEditor!=null || openingEditor) return;
        press.cancel();
        if (row.number==0) { openManager(); return; }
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
        int slot=directSlot>=0 ? directSlot : current()==null ? 0 : Math.max(0,current().number-1);
        directSlot=-1;
        String path=current()==null || current().empty() ? original : current().path();
        movie.clear();
        manager=new WallpaperStudio(host,this,slot,path);
        content.addView(manager,new FrameLayout.LayoutParams(-1,-1));
        manager.requestFocus();
        setTitle("壁纸预设");
        panel.invalidate();
    }

    void leaveStudio(int slot,String path) {
        if(disposed || manager==null) return;
        manager.dispose();
        PageMotion.returnFrom(returnHome?(android.view.ViewGroup)host.getWindow().getDecorView():content,manager);
        manager=null;
        if(returnHome) { dismiss(); return; }
        press.cancel();
        setTitle("壁纸");
        panel.requestFocus();
        panel.invalidate();
        reload(slot+1,path);
    }

    private Focus fixedAction() { return fixedEntry==null || usingFixed?Focus.CHANGE:Focus.USE; }
    private boolean tuning() { return focus==Focus.SLIDER || focus==Focus.FOLLOW_TONE; }

    private boolean inHeader() {
        return focus==Focus.BACK || focus==Focus.MANAGE || focus==Focus.GALLERY || focus==Focus.SOUND
                || focus==Focus.TONE || tuning();
    }
    private boolean inControls() { return focus==Focus.ORDER || focus==Focus.TIMING; }

    private void focus(Focus target) { focus=target; describe(); }

    private void tab(boolean fixed,boolean enter) {
        boolean changed=fixedPage!=fixed;
        fixedPage=fixed;
        focus=enter?(fixed?fixedAction():current()==null?Focus.GALLERY:Focus.GROUP):Focus.TAB;
        if(changed) { preview(); pagesForTab=true; pages.shift(panel,!fixed); }
        else describe();
    }

    private void row(int index) {
        if(index<0 || index>=channels.size()) return;
        boolean moved=fixedPage || group!=index;
        fixedPage=false;
        group=index;
        focus=Focus.GROUP;
        if(moved) preview(); else describe();
    }

    private void change(Channel row,int seconds,boolean shuffle) {
        if(row==null || row!=current() || fixedPage) return;
        if(row.intervalSeconds==seconds && row.random==shuffle) return;
        if(!host.changePosterOptions(row.id,seconds,shuffle)) { reload(); return; }
        row.intervalSeconds=seconds;
        row.random=shuffle;
        describe();
    }

    private void chooseTiming() {
        Channel row=current();
        if(options!=null || fixedPage || row==null) return;
        choice(PlaylistEditor.choices(row.intervalSeconds),Focus.TIMING,
                which->change(row,PlaylistEditor.seconds(which),row.random));
    }

    private void chooseSound() {
        if(options!=null) return;
        choice(WallpaperMenus.sound(sound),Focus.SOUND,which->{
            WallpaperSound next=WallpaperSound.values()[which];
            if(next==sound) return;
            next.save(PosterSlots.prefs(host));
            sound=next;
        });
    }

    private void choice(WallpaperMenu menu,Focus restore,java.util.function.IntConsumer submit) {
        WallpaperSheet sheet=new WallpaperSheet(host,openingStyle,this);
        options=sheet;
        sheet.page(menu,null,which->{
            sheet.leave();
            submit.accept(which);
        });
        sheet.setOnDismissListener(d->{
            if(disposed || options!=sheet) return;
            options=null;
            pagesForTab=false;
            pages.shift(panel,false);
            panel.requestFocus();
            focus(restore);
            if(restore==Focus.TIMING) reload();
        });
        panel.invalidate();
        sheet.show();
    }

    private void gallery() {
        if(disposed || openingEditor || quickEditor!=null) return;
        Channel row=current();
        int number=fixedPage?FixedWallpaper.PAGE:row==null?-1:row.number;
        String path=fixedPage?(fixedEntry==null?null:fixedEntry.path):row==null?null:row.path();
        dismiss();
        host.openWallpaperGallery(number,path);
    }

    private void frame(int direction) {
        Channel row=current();
        if(fixedPage || row==null) return;
        focus=Focus.FRAME;
        row.index=Math.floorMod(row.index+direction,row.entries.size());
        if(direction!=0) preview(); else describe();
    }

    private void openTone() {
        if(selectedTone==null) { gallery(); return; }
        focus(Focus.SLIDER);
    }

    private void setTone(int next) {
        if(selectedTone==null || selectedTone.value()==next) return;
        selectedTone.set(next);
        toneChanged();
    }

    private void followTone() {
        if(selectedTone==null) return;
        selectedTone.follow();
        toneChanged();
    }

    private void toneChanged() {
        host.toneChanged(selectedTone);
        content.invalidate();
        focus(Focus.SLIDER);
    }

    private void step(int direction) {
        if(tuning()) setTone(WallpaperTone.step(selectedTone.value(),direction));
        else if(inHeader()) {
            if(focus==Focus.GALLERY) focus(direction<0?Focus.BACK:Focus.MANAGE);
            else if(focus==Focus.MANAGE) focus(direction<0?Focus.GALLERY:Focus.SOUND);
            else if(focus==Focus.BACK && direction>0) focus(Focus.GALLERY);
            else if(focus==Focus.SOUND) focus(direction<0?Focus.MANAGE:Focus.TONE);
            else if(focus==Focus.TONE && direction<0) focus(Focus.SOUND);
        } else if(focus==Focus.TAB) tab(direction<0,false);
        else if(fixedPage) focus(direction>0?Focus.CHANGE:fixedAction());
        else if(focus==Focus.FRAME) frame(direction);
        else if(current()!=null) focus(direction<0?Focus.ORDER:Focus.TIMING);
    }

    private void vertical(int direction) {
        if(tuning()) {
            if(focus==Focus.FOLLOW_TONE) { if(direction<0) focus(Focus.SLIDER); }
            else if(direction<0) focus(Focus.TONE);
            else if(!selectedTone.follows()) focus(Focus.FOLLOW_TONE);
            return;
        }
        if(inHeader()) { if(direction>0) focus(Focus.TAB); return; }
        if(focus==Focus.TAB) {
            if(direction<0) focus(fixedPage?Focus.GALLERY:Focus.MANAGE);
            else tab(fixedPage,true);
            return;
        }
        if(fixedPage || current()==null) { if(direction<0) focus(Focus.TAB); return; }
        if(focus==Focus.FRAME) { if(direction<0) focus(Focus.TIMING); return; }
        if(inControls()) { focus(direction<0?Focus.GROUP:Focus.FRAME); return; }
        if(direction<0 && group==0) focus(Focus.TAB);
        else if(direction>0 && group==channels.size()-1) focus(Focus.TIMING);
        else row(group+direction);
    }

    private void confirm() {
        if(focus==Focus.BACK) { closePanel(); return; }
        if(focus==Focus.GALLERY || focus==Focus.CHANGE) { gallery(); return; }
        if(focus==Focus.MANAGE) { openManager(); return; }
        if(focus==Focus.SOUND) { chooseSound(); return; }
        if(focus==Focus.TONE) { openTone(); return; }
        if(focus==Focus.FOLLOW_TONE) { followTone(); return; }
        if(focus==Focus.SLIDER) { focus(Focus.TONE); return; }
        if(focus==Focus.TAB) { tab(fixedPage,true); return; }
        Channel row=current();
        if(focus==Focus.ORDER && row!=null) { change(row,row.intervalSeconds,!row.random); return; }
        if(focus==Focus.TIMING) { chooseTiming(); return; }
        Entry selected=fixedPage?fixedEntry:row==null?null:row.offset(0);
        if(selected==null) { gallery(); return; }
        Bitmap frame=selected.path.equals(heroPath)?hero:null;
        if(host.applyPosterChannel(fixedPage?FixedWallpaper.ID:row.id,selected,frame,
                !fixedPage && row.intervalSeconds>0)) closePanel();
        else reload();
    }

    @Override public void onBackPressed() {
        if(options!=null) { options.onBackPressed(); return; }
        if(quickEditor!=null) { quickEditor.onBackPressed(); return; }
        if(openingEditor) { openingEditor=false; ++revision; reload(); return; }
        if(manager!=null) { manager.goBack(); return; }
        if(tuning()) { focus(Focus.TONE); return; }
        closePanel();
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
        if(manager!=null) return manager.key(e) || super.dispatchKeyEvent(e);
        int k=e.getKeyCode();
        int x=k==KeyEvent.KEYCODE_DPAD_LEFT ? -1 : k==KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
        int y=k==KeyEvent.KEYCODE_DPAD_UP ? -1 : k==KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
        boolean ok=k==KeyEvent.KEYCODE_DPAD_CENTER || k==KeyEvent.KEYCODE_ENTER || k==KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean back=k==KeyEvent.KEYCODE_BACK || k==KeyEvent.KEYCODE_ESCAPE;
        boolean menu=k==KeyEvent.KEYCODE_MENU;
        int number=k-KeyEvent.KEYCODE_0;
        boolean digit=number>=0 && number<=PosterSlots.COUNT;
        if (!ok && !menu && !back && !digit && x==0 && y==0) return super.dispatchKeyEvent(e);
        if(tuning() && (digit || menu)) { press.cancel(); return true; }
        if (e.getAction()==KeyEvent.ACTION_UP || e.isCanceled() || e.getRepeatCount()==0) {
            panel.removeCallbacks(hold);
            heldRow=null;
        }
        if(disposed || e.isCanceled() || quickEditor!=null || openingEditor || options!=null || !loaded && !back) {
            press.cancel();
            if(openingEditor && back && e.getAction()==KeyEvent.ACTION_UP) onBackPressed();
            return true;
        }
        if (e.getAction()==KeyEvent.ACTION_DOWN) {
            if (x!=0 || y!=0 || digit) {
                press.cancel();
                if (e.getRepeatCount()%3!=0) return true;
                if (digit) {
                    for(int i=0;i<channels.size();i++) if(channels.get(i).number==number) { row(i); break; }
                } else {
                    if (x!=0) step(x); else vertical(y);
                    panel.playSoundEffect(x<0?SoundEffectConstants.NAVIGATION_LEFT:x>0?SoundEffectConstants.NAVIGATION_RIGHT:
                            y<0?SoundEffectConstants.NAVIGATION_UP:SoundEffectConstants.NAVIGATION_DOWN);
                }
            } else if (e.getRepeatCount()==0) {
                press.begin(e,focus);
                if(ok && !fixedPage && focus==Focus.GROUP && current()!=null) {
                    heldRow=current();
                    panel.postDelayed(hold,android.view.ViewConfiguration.getLongPressTimeout());
                }
            }
        } else if (press.finish(e,focus)) {
            if (back) onBackPressed();
            else if (menu) openManager();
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

        private static final float ROTATION_Y=667;
        private float rowStep() { return channels.size()>=6?52:channels.size()==5?62:channels.size()==4?76:93; }
        private float rowCenter(int i) { return 313+rowStep()*(i+.5f); }

        private void header(Canvas c) {
            boolean back=focus==Focus.BACK;
            if(back) pen.mark(c,92,69,126,70,paper,PosterRibbon.SKY);
            pen.icon(c,"left",108,105,36,back?ink:light);
            pen.text(c,"壁纸",128,104,43,back?ink:white,2,91,false,false);
            headerButton(c,Focus.GALLERY,240,"gallery","图库");
            headerButton(c,Focus.MANAGE,354,"stack","预设");
            headerButton(c,Focus.SOUND,468,sound.icon,"声音");
            headerButton(c,Focus.TONE,582,"sun","明暗");
            pen.box(c,102,168,674,170,1,0x4acfe1ff);
            if(!loaded) return;
            tabLabel(c,true,106);
            tabLabel(c,false,397);
        }

        private void headerButton(Canvas c,Focus target,float left,String glyph,String label) {
            boolean hot=target==focus;
            if(hot) pen.mark(c,left,69,105,70,paper,PosterRibbon.SKY);
            int shade=hot?ink:light;
            pen.icon(c,glyph,left+22,104,33,shade);
            pen.text(c,label,left+43,104,30,shade,1,63,false,false);
        }

        private void toneSlider(Canvas c) {
            int value=selectedTone.value();
            boolean following=selectedTone.follows(), reset=focus==Focus.FOLLOW_TONE;
            float pixels=414f/(WallpaperTone.ORIGINAL-WallpaperTone.MIN);
            float knob=174+pixels*(value-WallpaperTone.MIN);
            float mark=174+pixels*(selectedTone.recommended-WallpaperTone.MIN);
            pen.mark(c,90,711,576,284,0xf0121e30,PosterRibbon.SKY);
            pen.icon(c,"sun",170,765,42,PosterRibbon.SKY);
            pen.text(c,"壁纸明暗",211,765,38,white,2,260,false,false);
            pen.textEnd(c,WallpaperTone.label(value),624,765,39,white,2,145);
            pen.icon(c,"left",132,837,32,value==WallpaperTone.MIN||reset?0x60ffffff:white);
            pen.icon(c,"right",630,837,32,value==WallpaperTone.ORIGINAL||reset?0x60ffffff:white);
            pen.box(c,174,832,588,842,5,0x50ffffff);
            pen.box(c,174,832,knob,842,5,reset?light:PosterRibbon.SKY);
            if(Math.abs(mark-knob)>12) pen.box(c,mark-2,826,mark+2,848,2,paper);
            pen.fill(paper);
            c.drawCircle(knob,837,reset?10:15,pen.brush);
            if(reset) pen.mark(c,133,893,487,73,paper,PosterRibbon.SKY);
            else pen.box(c,150,878,621,880,1,0x3affffff);
            int color=reset?ink:following?light:white;
            pen.icon(c,"refresh",176,929,32,color);
            pen.text(c,following?"跟随推荐":"恢复推荐",211,929,32,color,1,265,false,false);
            pen.textEnd(c,WallpaperTone.label(selectedTone.recommended),598,929,32,color,1,145);
        }

        private void tabLabel(Canvas c,boolean fixed,float x) {
            boolean here=fixed==fixedPage,hot=here && focus==Focus.TAB;
            int color=hot?ink:here?white:light;
            if(hot) pen.mark(c,x,199,262,75,paper,PosterRibbon.SKY);
            else if(here) pen.mark(c,x+22,276,220,5,PosterRibbon.SKY,0);
            pen.icon(c,fixed?"pin":"cycle",x+86,236,39,color);
            pen.text(c,fixed?"固定":"轮换",x+122,236,37,color,2,87,false,false);
            if(fixed==usingFixed && (fixed || !channels.isEmpty()))
                pen.icon(c,"tick",x+236,237,29,hot?0xff166851:0xff99ead6);
        }

        private void action(Canvas c,Focus target,float x,float w,String glyph,String label,boolean arrow) {
            boolean hot=target==focus;
            int fg=hot?ink:white;
            float y=target==Focus.ORDER || target==Focus.TIMING ? ROTATION_Y:912;
            float h=y==ROTATION_Y?76:88;
            pen.mark(c,x,y-h/2,w,h,hot?paper:0x1dc1dbff,hot?PosterRibbon.SKY:0);
            float size=h==76?33:36;
            float cx=x+w/2+5-(arrow?15:0);
            float textW=Math.min(w-(arrow?96:70),label.length()*size);
            if(label.startsWith("每")) textW=Math.min(textW, label.endsWith("分钟")?(label.contains("30")?156:136):117);
            pen.icon(c,glyph,cx-textW/2-6,y,36,fg);
            pen.text(c,label,cx+24,y,size,fg,hot?2:1,textW+7,true,false);
            if(arrow) pen.icon(c,"right",x+w-22,y,23,fg);
        }

        private String title(String name) {
            return name.startsWith("《") && name.endsWith("》先导视觉图") ?
                    name.substring(1,name.lastIndexOf('》')):name;
        }

        private void fixed(Canvas c) {
            if(fixedEntry==null) {
                action(c,Focus.CHANGE,106,294,"gallery","选择壁纸",false);
                return;
            }
            String name=title(fixedEntry.title);
            if(name.length()>11) {
                pen.letters.setTextSize(54);
                int at=pen.letters.breakText(name,true,551,null);
                if(at>0 && at<name.length()) {
                    if(Character.isLowSurrogate(name.charAt(at))) at--;
                    int word=name.lastIndexOf(' ',at);
                    if(word>at/2) at=word;
                    pen.text(c,name.substring(0,at).trim(),101,646,54,white,2,600,false,false);
                    name=name.substring(at).trim();
                }
            }
            pen.text(c,name,101,713,60,white,2,613,false,false);
            pen.icon(c,fixedEntry.video?"play":"gallery",121,792,fixedEntry.video?53:36,PosterRibbon.SKY);
            pen.text(c,fixedEntry.video?"视频":"图片",153,792,32,light,1,80,false,false);
            pen.text(c,dimensions,254,792,33,light,1,387,false,false);
            if(usingFixed) action(c,Focus.CHANGE,106,294,"swap","更换壁纸",false);
            else {
                action(c,Focus.USE,106,278,"pin","设为固定",false);
                action(c,Focus.CHANGE,416,201,"swap","更换",false);
            }
        }

        private void rotation(Canvas c,Channel row) {
            action(c,Focus.ORDER,106,248,row.random?"shuffle":"forward",row.random?"随机":"顺序",false);
            action(c,Focus.TIMING,382,280,row.intervalSeconds==0?"hand":"clock",
                    PlaylistEditor.interval(row.intervalSeconds),true);
        }

        private void channel(Canvas c,int i) {
            Channel ch=channels.get(i);
            float y=rowCenter(i), h=rowStep()-Math.min(13,rowStep()*.12f);
            boolean selected=i==group,hot=selected && focus==Focus.GROUP;
            boolean applied=!usingFixed && ch.id.equals(appliedId);
            if(selected) pen.mark(c,106,y-h/2,554,h,hot?paper:0x1fffffff,hot?PosterRibbon.SKY:0);
            int accent=hot?0xff265589:0xffa6cbef;
            float size=channels.size()>=5?33:38;
            if(ch.number==0) pen.icon(c,"stack",154,y,size,accent);
            else pen.text(c,PosterSlots.number(ch.number),130,y,size+3,accent,2,66,false,false);
            String name=WallpaperPresets.brief(ch.name);
            pen.text(c,name,211,y,size,hot?ink:white,2,applied?255:300,false,false);
            if(applied) {
                float x=Math.min(491,211+pen.letters.measureText(name)+39);
                pen.icon(c,"tick",x,y,32,hot?0xff166851:0xff99ead6);
            }
            pen.textEnd(c,ch.entries.size()+" 件",641,y,31,hot?ink:light,1,114);
        }

        private void thumbnail(Canvas c, Channel ch, int offset,float cx,float width) {
            Bitmap bitmap=thumbs[offset+1];
            Entry entry=ch.offset(offset);
            if (bitmap==null && entry.path.equals(heroPath)) bitmap=hero;
            float h=width*9f/16f;
            float top=930-h/2,left=cx-width/2;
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
                boolean focused=focus==Focus.FRAME;
                pen.outline(c,left-5,top-5,left+width+5,top+h+5,10,focused?6:2,focused?paper:0xccfff8ef);
            }
        }

        private void film(Canvas c,Channel ch) {
            pen.box(c,102,744,674,746,1,0x4acfe1ff);
            int count=ch.entries.size();
            pen.text(c,title(ch.offset(0).title),102,795,36,white,2,407,false,false);
            pen.textEnd(c,PosterSlots.number(ch.index+1)+" / "+PosterSlots.number(count),671,795,31,light,1,154);
            if(count>1) {
                pen.icon(c,"left",115,930,30,white);
                pen.icon(c,"right",660,930,30,white);
                thumbnail(c,ch,-1,215,140);
                thumbnail(c,ch,1,561,140);
            }
            thumbnail(c,ch,0,388,194);
        }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.scale(getWidth()/1920f,getHeight()/1080f);
            if(manager!=null) { c.restore(); return; }
            if(tuning()) {
                if(right) c.translate(1144,0);
                toneSlider(c);
                c.restore();
                return;
            }
            pen.edge(c,right);
            if(options!=null) { c.restore(); return; }
            if(right) c.translate(1144,0);
            if(!loaded) { header(c); c.restore(); return; }
            if(pagesForTab) header(c);
            pages.content(c);
            if(!pagesForTab) header(c);
            if(fixedPage) fixed(c);
            else if(current()!=null) {
                for(int i=0;i<channels.size();i++) channel(c,i);
                rotation(c,current());
                film(c,current());
            } else action(c,Focus.CHANGE,106,294,"gallery","选择壁纸",false);
            c.restore();
        }

        @Override public boolean performClick() {
            super.performClick();
            confirm();
            return true;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if(e.getAction()!=MotionEvent.ACTION_UP || openingEditor || quickEditor!=null || !loaded) return true;
            float x=e.getX()*1920f/getWidth()-(right?1144:0);
            float y=e.getY()*1080f/getHeight();
            if(tuning()) {
                if(y<800 || y>992 || x<90 || x>674) onBackPressed();
                else if(y>=879) { if(!selectedTone.follows()) followTone(); }
                else if(x<160 || x>604) step(x<160?-1:1);
                else setTone(Math.max(20,Math.min(100,20+5*Math.round((x-174)*16/414))));
            } else if(x<56 || x>715) onBackPressed();
            else if(y<170) {
                if(x>=578) openTone();
                else if(x>=464) chooseSound();
                else if(x>=350) openManager();
                else if(x>=236) gallery();
                else onBackPressed();
            } else if(y>=189 && y<=290) tab(x<385,true);
            else if(fixedPage) {
                if(y>=855 && y<=968) {
                    if(x<405) { focus=fixedAction(); performClick(); }
                    else if(!usingFixed && fixedEntry!=null && x<=649) gallery();
                }
            } else if(current()==null) {
                if(y>=300 && y<=412) gallery();
            } else {
                if(Math.abs(y-ROTATION_Y)<=43) {
                    focus=x<370?Focus.ORDER:Focus.TIMING;
                    performClick();
                } else if(y>=834 && y<=1020) {
                    if(x<281) frame(-1);
                    else if(x>496) frame(1);
                    else { focus=Focus.FRAME; performClick(); }
                } else if(y>=313 && y<625) {
                    int index=Math.round((y-rowCenter(0))/rowStep());
                    if(index<0 || index>=channels.size()) return true;
                    row(index);
                    if(e.getEventTime()-e.getDownTime()>=android.view.ViewConfiguration.getLongPressTimeout()) {
                        heldRow=current();
                        openHeldPreset();
                    } else performClick();
                }
            }
            return true;
        }
    }
}
