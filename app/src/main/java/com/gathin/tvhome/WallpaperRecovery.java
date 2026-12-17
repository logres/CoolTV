package com.gathin.tvhome;

import androidx.media3.common.PlaybackException;

/** A bounded retry per item. A missing file cannot be repaired by starting the codec again. */
final class WallpaperRecovery {
    private boolean attempted;

    static String message(int error) {
        if(error==PlaybackException.ERROR_CODE_DECODER_INIT_FAILED) return "视频解码器启动失败";
        if(error==PlaybackException.ERROR_CODE_DECODING_FAILED) return "视频解码失败";
        if(error==PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) return "本地文件缺失，请刷新订阅";
        if(error==PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                error==PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES)
            return "电视不支持此视频格式";
        return "视频预览失败";
    }

    boolean allow(int error, boolean playlist, boolean filePresent) {
        if (playlist || !filePresent || attempted) return false;
        if (error != PlaybackException.ERROR_CODE_DECODING_FAILED
                && error != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED) return false;
        attempted = true;
        return true;
    }
}
