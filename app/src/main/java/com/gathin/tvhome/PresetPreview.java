package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.net.Uri;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;
import com.gathin.tvhome.WallpaperPlaylistStore.Entry;
import java.io.File;

/** One silent preview for both the right pane and its expanded view. */
final class PresetPreview extends TextureView {
    private final View board;
    private final PreviewRequest<Bitmap> frames;
    private final Runnable load=this::detail;
    private ExoPlayer player;
    private WallpaperRecovery recovery;
    private Entry item;
    private String key;
    private boolean expanded, paused=true;
    private PosterStyle backdrop;

    void backdrop(PosterStyle style) {
        backdrop=style;
        expanded=true;
        invalidateOutline();
        if(player!=null) fit(player.getVideoSize());
    }
    Bitmap poster;

    PresetPreview(View board) {
        super(board.getContext());
        this.board=board;
        frames=new PreviewRequest<>(board::post);
        setOpaque(false);
        setAlpha(0);
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view,Outline outline) {
                outline.setRoundRect(0,0,getWidth(),getHeight(),expanded?0:getWidth()*PresetViewport.RADIUS/(float)(PresetViewport.RIGHT-PresetViewport.LEFT));
            }
        });
    }

    void expanded(boolean wide) {
        if(expanded==wide) return;
        expanded=wide;
        invalidateOutline();
        if(player!=null) fit(player.getVideoSize());
    }

    void show(Entry next,String cacheKey) {
        if(item==next || (item!=null && next!=null && item.path.equals(next.path))) return;
        clear();
        if(next==null) return;
        item=next;
        recovery=new WallpaperRecovery();
        key=cacheKey;
        poster=WallpaperFrames.best(getContext(),key);
        if(!paused) board.postDelayed(load,delay());
    }

    private long delay() {
        if(!item.video) return 85L;
        return backdrop!=null?230L:expanded?0L:285L;
    }

    private void detail() {
        if(item==null || paused || !board.isAttachedToWindow() || !board.hasWindowFocus()) return;
        File file=new File(item.path);
        if(!item.video) { still(file); return; }
        try {
            ExoPlayer current=WallpaperVideo.loop(this,false);
            player=current;
            current.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)));
            current.addListener(new Player.Listener(){
                @Override public void onVideoSizeChanged(VideoSize size) {
                    if(player==current) fit(size);
                }
                @Override public void onRenderedFirstFrame() {
                    if(player!=current) return;
                    setAlpha(1f);
                    board.invalidate();
                    if(expanded && backdrop==null && WallpaperFrames.peek(key)==null)
                        postOnAnimation(()->captureCover(current));
                }
                @Override public void onPlayerError(PlaybackException error) {
                    if(player!=current) return;
                    stop();
                    if(recovery.allow(error.errorCode,false,file.isFile())) {
                        if(!paused) board.postDelayed(load,450);
                    } else still(file);
                }
            });
            current.prepare();
            current.setPlayWhenReady(true);
        } catch(RuntimeException e) { stop(); still(file); }
    }

    // One small snapshot only when a newly previewed movie has no cached cover.
    private void captureCover(ExoPlayer current) {
        if(player!=current || paused || !isAvailable() || getAlpha()==0 || WallpaperFrames.peek(key)!=null) return;
        try {
            Bitmap b=getBitmap(480,270);
            if(b==null) return;
            poster=b;
            WallpaperFrames.rememberFrame(getContext(),key,b);
            board.invalidate();
        } catch(IllegalStateException | OutOfMemoryError unavailable) { /* Surface retired during a switch. */ }
    }

    Bitmap posterFor(Entry e) {
        return item!=null && item.path.equals(e.path)?poster:null;
    }

    private void still(File file) {
        WallpaperFrames.show(getContext(),frames,file,key,item.video,poster,b->{
            if(b!=null) { poster=b; board.invalidate(); }
        });
    }

    @Override protected void onSizeChanged(int w,int h,int oldWidth,int oldHeight) {
        super.onSizeChanged(w,h,oldWidth,oldHeight);
        if(player!=null) fit(player.getVideoSize());
    }

    private void fit(VideoSize size) {
        int w=getWidth(), h=getHeight();
        if(size.width<=0 || size.height<=0 || w<=0 || h<=0) return;
        float width=size.width*size.pixelWidthHeightRatio;
        boolean cover=backdrop!=null && "cover".equals(backdrop.fit);
        float scale=cover?Math.max(w/width,(float)h/size.height):Math.min(w/width,(float)h/size.height);
        float x=0,y=0;
        if(backdrop!=null) {
            if("paper".equals(backdrop.fit)) {
                float[] area=backdrop.paperBounds(width/size.height);
                scale=Math.min(w*area[2]/1920f/width,h*area[3]/1080f/size.height);
                x=w*((area[0]+area[2]*.5f)/1920f-.5f);
                y=h*((area[1]+area[3]*.5f)/1080f-.5f);
            } else {
                scale*=backdrop.surfaceScale(false);
                x=w*backdrop.offsetX(false);
                y=h*backdrop.offsetY(false);
            }
        }
        Matrix matrix=new Matrix();
        matrix.setScale(scale*width/w,scale*size.height/h,w/2f,h/2f);
        matrix.postTranslate(x,y);
        setTransform(matrix);
    }


    void suspend(boolean value) {
        if(value==paused) return;
        paused=value;
        board.removeCallbacks(load);
        if(value) {
            if(backdrop==null) stop();
            else if(player!=null) player.pause();
        } else if(player!=null) player.setPlayWhenReady(true);
        else if(item!=null) board.postDelayed(load,backdrop!=null?120L:delay());
    }

    private void stop() {
        setAlpha(0);
        ExoPlayer old=player;
        player=null;
        if(old!=null) { old.clearVideoTextureView(this); old.release(); }
    }

    void clear() {
        board.removeCallbacks(load);
        frames.cancel();
        stop();
        item=null;
        poster=null;
    }
}
