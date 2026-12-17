package com.gathin.tvhome;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;
import java.io.File;
import java.util.List;
import com.gathin.tvhome.UnifiedWallpaperLibrary.Entry;

/** One full-screen viewer for stills, movies and alternate editions. Browsing never changes the desktop or its timer. */
final class GalleryPreview extends Dialog {
    private final Activity host;
    private final List<Entry> entries;
    private WallpaperWorks.Work work;
    private int cursor;
    private boolean tools, barShown=true;
    private final LinearLayout actions;
    private final Counter browse;
    private File pendingVideo;
    private String pendingKey;
    private final Runnable startVideo=this::startPendingVideo;
    private final TextureView movie;
    private final ImageView cover;
    private final LinearLayout bar;
    private final TextView heading, metadata;
    private final Button pin, editions, pause, audio, manage, back;
    private final boolean removed;
    private boolean changed;
    private WallpaperSheet confirmation;
    private final PreviewRequest<Bitmap> frames;
    private int index, wakeKey;
    private boolean closed, background, resume, silent=true;
    private ExoPlayer player;
    private WallpaperRecovery recovery;
    private final Runnable fade=()->hideBar();

    GalleryPreview(Activity activity,List<Entry> entries,int position,ImageView tile,boolean removed) {
        super(activity,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        host=activity;
        this.removed=removed;
        this.entries=entries;
        select(position);
        frames=new PreviewRequest<>(activity::runOnUiThread);
        FrameLayout stage=new FrameLayout(activity);
        stage.setBackgroundColor(Color.BLACK);
        movie=new TextureView(activity);
        movie.setOpaque(false);
        movie.setFocusable(false);
        movie.addOnLayoutChangeListener((v,l,t,r,b,oldL,oldT,oldR,oldB)->{
            if(player!=null) fit(player.getVideoSize());
        });
        stage.addView(movie,new FrameLayout.LayoutParams(-1,-1));
        cover=new ImageView(activity);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        inherit(cover,tile);
        stage.addView(cover,new FrameLayout.LayoutParams(-1,-1));
        stage.setOnClickListener(v->{ if(barVisible()) hideBar(); else reveal(); });
        bar=new LinearLayout(activity);
        bar.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bar.setPadding(dp(36),dp(68),dp(36),dp(32));
        bar.setClipChildren(false);
        bar.setClipToPadding(false);
        bar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00070d18,0x9f070d18,0xf0070d18}));
        LinearLayout copy=new LinearLayout(activity);
        copy.setOrientation(LinearLayout.VERTICAL);
        heading=line(24,0xffffffff);
        heading.setTypeface(host.getResources().getFont(R.font.outfit_medium),Typeface.BOLD);
        metadata=line(16,0xffd5e4f6);
        metadata.setAutoSizeTextTypeUniformWithConfiguration(dp(12),dp(16),1,android.util.TypedValue.COMPLEX_UNIT_PX);
        copy.addView(heading,new LinearLayout.LayoutParams(-1,dp(34)));
        copy.addView(metadata,new LinearLayout.LayoutParams(-1,dp(26)));
        bar.addView(copy,new LinearLayout.LayoutParams(0,-2,1));
        browse=new Counter();
        bar.addView(browse,new LinearLayout.LayoutParams(dp(169),dp(52)));
        actions=new LinearLayout(activity);
        actions.setVisibility(View.GONE);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setClipChildren(false);
        actions.setClipToPadding(false);
        bar.addView(actions,new LinearLayout.LayoutParams(-2,dp(56)));
        pin=addAction(actions,"设为固定",108,this::pin);
        pin.setVisibility(removed?View.GONE:View.VISIBLE);
        editions=addAction(actions,"切换版本",145,()->{
            index=(index+1)%work.variants.size();
            present(true);
        });

        pause=addAction(actions,"暂停",74,this::togglePause);
        audio=addAction(actions,"开启声音",96,this::toggleAudio);
        back=addAction(actions,"返回",74,this::dismiss);
        manage=addAction(actions,removed?"恢复":"移除",74,this::manage);
        stage.addView(bar,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        setContentView(stage);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        PageMotion.dialog(getWindow(),true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(5894);
    }

    private static void inherit(ImageView image, ImageView card) {
        Bitmap cover = visible(card);
        if (cover != null && !cover.isRecycled()) image.setImageBitmap(cover);
    }

    private static Bitmap visible(ImageView image) {
        if (image != null && image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable)
            return ((android.graphics.drawable.BitmapDrawable)image.getDrawable()).getBitmap();
        return null;
    }

    private Button addAction(LinearLayout row,String text,int width,Runnable action) {
        Button button=new Button(host);button.setText(text);button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,dp(16));button.setAllCaps(false);
        button.setId(View.generateViewId());button.setStateListAnimator(null);
        button.setFocusable(true);button.setFocusableInTouchMode(true);button.setMinWidth(0);button.setMinimumWidth(0);
        button.setTextColor(new android.content.res.ColorStateList(new int[][]{new int[]{android.R.attr.state_focused},new int[]{}},new int[]{0xff171719,0xfff5f5f7}));
        StateListDrawable bg=new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused},new PosterRibbon(PosterRibbon.PAPER,PosterRibbon.SKY));
        bg.addState(new int[]{},new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        button.setBackground(bg);
        button.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        button.setPadding(dp(4),0,0,0);
        button.setOnFocusChangeListener((v,focused)->{
            if(!EdgeMotion.allowed(v)) return;
            float scale=focused?1.045f:1;
            v.animate().scaleX(scale).scaleY(scale).setDuration(100).start();
        });
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(width),dp(42));lp.leftMargin=dp(12);row.addView(button,lp);
        if(action!=null)button.setOnClickListener(v->action.run());return button;
    }

    private int dp(int n) {
        android.util.DisplayMetrics screen=host.getResources().getDisplayMetrics();
        return Math.round(n*Math.min(screen.widthPixels/960f,screen.heightPixels/540f));
    }

    private TextView line(int size,int color) {
        TextView text=new TextView(host);
        text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,dp(size));
        text.setTextColor(color);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setSingleLine(true);
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return text;
    }

    @Override public void show() {
        super.show();
        getWindow().setLayout(-1,-1);
        present(true);
        browse.requestFocus();
    }

    Entry currentEntry() { return entries.get(cursor); }
    int position() { return cursor; }

    private void select(int position) {
        cursor=position;
        Entry entry=currentEntry();
        work=entry.work;
        index=Math.max(0,work.variants.indexOf(entry.spec));
    }

    @android.annotation.SuppressLint("ViewConstructor")
    private final class Counter extends View {
        final PosterPaint pen=new PosterPaint(host);
        String count="";

        Counter() {
            super(GalleryPreview.this.host);
            setFocusable(true);
            setFocusableInTouchMode(true);
            setOnClickListener(v->showTools());
        }

        void update() {
            count=(cursor+1)+" / "+entries.size();
            setContentDescription(count+"，更多操作");
            invalidate();
        }

        @Override protected void onDraw(android.graphics.Canvas c) {
            c.save();
            c.scale(getWidth()/338f,getHeight()/104f);
            int ink=PosterStyle.INK;
            pen.mark(c,15,10,302,84,PosterRibbon.PAPER,PosterRibbon.SKY);
            if(entries.size()>1) {
                pen.icon(c,"left",57,52,30,ink);
                pen.icon(c,"right",229,52,30,ink);
            }
            pen.text(c,count,143,52,35,ink,2,136,true,false);
            c.rotate(90,278,52);
            pen.icon(c,"right",278,52,29,0xff36618d);
            c.restore();
        }
    }

    private void step(int delta) {
        if(entries.size()<2) { reveal(); return; }
        select(Math.floorMod(cursor+delta,entries.size()));
        // The label carries the direction. The art fills the frame throughout the change.
        View title=(View)heading.getParent();
        title.animate().cancel();
        title.setTranslationX(EdgeMotion.allowed(title)?dp(18)*delta:0);
        if(title.getTranslationX()!=0) title.animate().translationX(0).setDuration(118).start();
        silent=true;
        present(false);
    }

    private void showTools() {
        if(tools || closed || confirmation!=null) return;
        tools=true;
        actions.setVisibility(View.VISIBLE);
        browse.setVisibility(View.GONE);
        (pin.isShown() && pin.isEnabled()?pin:editions.isShown()?editions:
                pause.isShown() && pause.isEnabled()?pause:back).requestFocus();
        reveal();
    }

    private void picture() {
        tools=false;
        browse.setVisibility(View.VISIBLE);
        actions.setVisibility(View.GONE);
        browse.requestFocus();
        reveal();
    }

    private boolean barVisible() { return barShown; }
    private void barVisible(boolean visible) {
        if(visible==barShown) return;
        barShown=visible;
        browse.setClickable(visible);
        bar.animate().cancel();
        float alpha=visible?1:0, y=visible?0:dp(14);
        if(!EdgeMotion.allowed(bar)) {
            bar.setAlpha(alpha);
            bar.setTranslationY(y);
        } else bar.animate().translationY(y).alpha(alpha).setDuration(visible?130:110).start();
    }

    private void hideBar() {
        if(closed || confirmation!=null) return;
        if(tools) picture();
        bar.removeCallbacks(fade);
        barVisible(false);
    }

    private void reveal() {
        if(closed) return;
        barVisible(true);
        bar.removeCallbacks(fade);
        if(!tools && manage.isEnabled() && (player==null || player.getPlayWhenReady())) bar.postDelayed(fade,3600L);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code=e.getKeyCode();
        boolean down=e.getAction()==KeyEvent.ACTION_DOWN;
        boolean ok=code==KeyEvent.KEYCODE_DPAD_CENTER || code==KeyEvent.KEYCODE_ENTER || code==KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean left=code==KeyEvent.KEYCODE_DPAD_LEFT, right=code==KeyEvent.KEYCODE_DPAD_RIGHT;
        if(wakeKey!=0 && code==wakeKey) {
            if(!down || e.isCanceled()) { wakeKey=0; return true; }
            if(e.getRepeatCount()>0) return true;
            wakeKey=0;
        }
        if(!tools && (left || right)) {
            if(down && !e.isCanceled()) step(left?-1:1);
            return true;
        }
        // Swallow the matching release. Opening the controls never also clicks a button.
        if(code==KeyEvent.KEYCODE_MENU || code==KeyEvent.KEYCODE_DPAD_UP || code==KeyEvent.KEYCODE_DPAD_DOWN
                || ok && !tools) {
            if(down && e.getRepeatCount()==0 && !e.isCanceled()) {
                wakeKey=code;
                if(tools) picture();
                else if(code==KeyEvent.KEYCODE_DPAD_UP) { if(barShown) hideBar(); else reveal(); }
                else showTools();
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private void present(boolean sameWork) {
        // Keep this artwork on screen until its next edition has decoded. Never reuse another work's cover.
        if(sameWork && player!=null && movie.getAlpha()>0 && movie.isAvailable() && visible(cover)==null) {
            try { cover.setImageBitmap(movie.getBitmap(480,270)); }
            catch(RuntimeException | OutOfMemoryError ignored) { /* Continue with the incoming frame. */ }
        }
        frames.cancel();
        releasePlayer();
        recovery=new WallpaperRecovery();
        WallpaperFeed.Item item=work.variants.get(index);
        if(!sameWork) cover.setImageDrawable(null);
        browse.update();
        editions.setVisibility(work.variants.size()>1?View.VISIBLE:View.GONE);
        cover.setVisibility(View.VISIBLE);
        cover.setContentDescription(item.label());
        movie.setAlpha(0f);
        movie.setVisibility(item.video()?View.VISIBLE:View.GONE);
        pause.setVisibility(item.video()?View.VISIBLE:View.GONE);
        pause.setEnabled(false);
        pause.setText("暂停");
        audio.setVisibility(View.GONE);
        audio.setText(silent?"开启声音":"静音");
        manage.setEnabled(true);
        pin.setEnabled(!removed);
        heading.setText(item.label());
        String variant = !item.variantLabel.isEmpty() ? item.variantLabel
                : !item.video() ? "原画" : item.audio ? "有声视频" : "视频";
        String dimensions=item.width>0 && item.height>0?"   "+item.width+"×"+item.height:"";
        String fps=item.video() && item.fps>0?"   "+item.fps+" fps":"";
        metadata.setText(variant+dimensions+fps);
        editions.setText("切换版本  "+(index+1)+"/"+work.variants.size());
        try {
            File folder=WallpaperSubscription.directory(host);
            if(folder==null) { unavailable("无法访问本地存储"); return; }
            File file=item.local(folder);
            if(!item.matchesLocal(file)) {
                unavailable(file.isFile()?"本地版本已变更，请刷新图库":"本地文件缺失，请刷新订阅");
                return;
            }
            String key=WallpaperThumbnailCache.key(file,null);
            Bitmap initial=sameWork?visible(cover):null;
            if(item.video()) {
                pendingVideo=file;
                pendingKey=key;
                Bitmap cached=WallpaperFrames.best(host,key);
                if(cached!=null) cover.setImageBitmap(cached);
                // Holding an arrow should not start either a video player or a frame extractor
                // for every title crossed. Prefer the already available grid frame.
                if(sameWork && !tools) startPendingVideo(); else cover.postDelayed(startVideo,155);
            } else WallpaperFrames.show(host,frames,file,key,false,initial,cover::setImageBitmap);
        } catch(Exception error) { unavailable("无法读取本地文件"); }
        reveal();
    }

    private void startPendingVideo() {
        if(pendingVideo==null || closed || background || confirmation!=null) return;
        File file=pendingVideo;
        String key=pendingKey;
        pendingVideo=null;
        pendingKey=null;
        // Avoid launching a frame extractor and a hardware decoder at the same time.
        try { play(file,key); } catch(RuntimeException failure) { previewFailed(file,key,"无法启动视频预览"); }
    }

    private void play(File file,String key) {
        ExoPlayer current=WallpaperVideo.loop(movie,true);
        player=current;
        current.setVolume(silent?0f:.25f);
        current.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)));
        current.addListener(new Player.Listener(){
            @Override public void onVideoSizeChanged(VideoSize size) { if(current==player) fit(size); }
            @Override public void onTracksChanged(Tracks tracks) {
                if(current!=player) return;
                boolean sound=false;
                for(Tracks.Group group:tracks.getGroups())
                    if(group.isSelected() && group.getType()==C.TRACK_TYPE_AUDIO) { sound=true; break; }
                audio.setVisibility(sound?View.VISIBLE:View.GONE);
            }
            @Override public void onRenderedFirstFrame() {
                if(current!=player) return;
                frames.cancel();
                movie.setAlpha(1f);
                cover.setVisibility(View.INVISIBLE);
                // A small cached poster is enough for the next switch; release any full-resolution still.
                cover.setImageBitmap(WallpaperFrames.peek(key));
                pause.setEnabled(true);
            }
            @Override public void onPlayerError(PlaybackException error) {
                if(current!=player || closed) return;
                android.util.Log.w("TvHome.Gallery","Preview error code="+error.errorCode);
                if(recovery.allow(error.errorCode,false,file.isFile())) {
                    releasePlayer();
                    pendingVideo=file;
                    pendingKey=key;
                    cover.postDelayed(startVideo,450);
                    return;
                }
                previewFailed(file,key,WallpaperRecovery.message(error.errorCode));
            }
        });
        current.prepare();
        if(background) resume=true; else current.play();
    }

    private void fit(VideoSize size) {
        int w=movie.getWidth(),h=movie.getHeight();
        if(size.width<=0 || size.height<=0 || w<=0 || h<=0) return;
        float width=size.width*size.pixelWidthHeightRatio;
        float scale=Math.min(w/width,(float)h/size.height);
        Matrix matrix=new Matrix();
        matrix.setScale(scale*width/w,scale*size.height/h,w/2f,h/2f);
        movie.setTransform(matrix);
    }

    private void togglePause() {
        if(player==null) return;
        if(player.getPlayWhenReady()) player.pause(); else player.play();
        pause.setText(player.getPlayWhenReady()?"暂停":"继续");
        reveal();
    }
    private void toggleAudio() {
        if(player==null) return;
        silent=!silent;
        player.setVolume(silent?0:.25f);
        audio.setText(silent?"开启声音":"静音");
        reveal();
    }

    private void previewFailed(File file,String key,String reason) {
        unavailable(reason);
        movie.setAlpha(0f);
        cover.setVisibility(View.VISIBLE);
        if(visible(cover)==null && file.isFile())
            WallpaperFrames.show(host,frames,file,key,true,null,cover::setImageBitmap);
    }

    private void unavailable(String reason) {
        releasePlayer();
        cover.setImageDrawable(null);
        pause.setVisibility(View.GONE);
        audio.setVisibility(View.GONE);
        manage.setEnabled(false);
        pin.setEnabled(false);
        if(tools) (editions.isShown()?editions:back).requestFocus(); else browse.requestFocus();
        metadata.setText(reason);
        reveal();
        bar.removeCallbacks(fade);
    }

    boolean changed() { return changed; }

    private void pin() {
        if(removed || closed || background || confirmation!=null || !tools || !pin.isEnabled()
                || !barVisible() || host.isFinishing() || host.isDestroyed()) return;
        WallpaperFeed.Item target=work.variants.get(index);
        try {
            FixedWallpaper.replace(host,target,host.getIntent().getStringExtra(LocalWallpapers.CURRENT));
            host.setResult(Activity.RESULT_OK,new android.content.Intent().putExtra(FixedWallpaper.RESULT,true));
            dismiss();
            host.finish();
        } catch(java.io.IOException changed) { stale(); }
    }

    private void manage() {
        if(closed || confirmation!=null || !barVisible() || !manage.isEnabled()) { reveal(); return; }
        WallpaperFeed.Item item=work.variants.get(index);
        try {
            LocalWallpapers.Impact plan=new LocalWallpapers.Impact(host,item,
                    host.getIntent().getStringExtra(LocalWallpapers.CURRENT),removed);
            if (removed) { commit(plan); return; }
            bar.removeCallbacks(fade);
            boolean wasPlaying=player!=null && player.getPlayWhenReady();
            if(wasPlaying) player.pause();
            String which=work.variants.size()>1?"移除这个版本？":"从本机图库移除？";
            WallpaperSheet sheet=new WallpaperSheet(host,null,this);
            confirmation=sheet;
            barVisible(false);
            WallpaperMenu menu=new WallpaperMenu(which,0,-1,java.util.Arrays.asList(
                    new WallpaperMenu.Row("left","取消"),
                    new WallpaperMenu.Row("remove",plan.pause?"移除并暂停":"移除")));
            sheet.page(menu.caption(item.label()+"\n"+plan.summary()),null,whichRow->{
                if(whichRow==0) sheet.leave();
                else commit(plan);
            });
            sheet.setOnDismissListener(d->{
                confirmation=null;
                if (closed) return;
                if (wasPlaying && player!=null) {
                    if(background) resume=true; else player.play();
                }
                startPendingVideo();
                manage.requestFocus();
                reveal();
            });
            sheet.show();
        } catch(Exception error) { stale(); }
    }

    private void commit(LocalWallpapers.Impact plan) {
        if(closed || host.isFinishing() || host.isDestroyed()) return;
        try {
            plan.commit(host);
            changed=true;
            dismiss();
        } catch(java.io.IOException error) { stale(); }
    }

    private void stale() {
        Toast.makeText(host,"壁纸已变更，请重新打开",Toast.LENGTH_SHORT).show();
        dismiss();
    }

    void hostPaused() {
        background=true;
        wakeKey=0;
        cover.removeCallbacks(startVideo);
        if(player!=null) { resume=player.getPlayWhenReady(); player.pause(); }
    }
    void hostResumed() {
        background=false;
        startPendingVideo();
        if(resume && player!=null) player.play();
        resume=false;
    }
    private void releasePlayer() {
        cover.removeCallbacks(startVideo);
        pendingVideo=null;
        pendingKey=null;
        resume=false;
        ExoPlayer old=player;
        player=null;
        if(old!=null) { old.clearVideoTextureView(movie); old.release(); }
    }
    @Override public void dismiss() {
        if(closed) return;
        closed=true;
        if (confirmation!=null) {
            confirmation.setOnDismissListener(null);
            confirmation.dismiss();
            confirmation=null;
        }
        bar.removeCallbacks(fade);
        bar.animate().cancel();
        frames.cancel();
        releasePlayer();
        super.dismiss();
    }
}
