package com.gathin.tvhome;

import android.view.TextureView;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;

/** Previews and Home start on a composited texture. Fullscreen can reuse this player on a SurfaceView. A silent thumbnail doesn't need an audio decoder. */
final class WallpaperVideo {
    private WallpaperVideo() {}

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    static ExoPlayer loop(TextureView surface, boolean allowAudio) {
        DefaultTrackSelector tracks = new DefaultTrackSelector(surface.getContext());
        tracks.setParameters(tracks.buildUponParameters().setTunnelingEnabled(false)
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !allowAudio));
        ExoPlayer player = new ExoPlayer.Builder(surface.getContext()).setTrackSelector(tracks).build();
        try {
            player.setVolume(0);
            player.setRepeatMode(Player.REPEAT_MODE_ONE);
            player.setVideoTextureView(surface);
            return player;
        } catch (RuntimeException failure) {
            player.release();
            throw failure;
        }
    }
}
