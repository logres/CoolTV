package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.*;
import androidx.media3.common.PlaybackException;

public class WallpaperRecoveryTest {
    @Test public void previewRetryIsBoundedAndFileErrorsAreDistinct() {
        WallpaperRecovery item=new WallpaperRecovery();
        int init=PlaybackException.ERROR_CODE_DECODER_INIT_FAILED;
        int gone=PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND;
        assertTrue(item.allow(init,false,true));
        assertFalse(item.allow(init,false,true));
        assertFalse(new WallpaperRecovery().allow(init,false,false));
        assertTrue(new WallpaperRecovery().allow(init,false,true));
        assertTrue(WallpaperRecovery.message(init).contains("解码器"));
        assertTrue(WallpaperRecovery.message(gone).contains("文件缺失"));
    }

    @Test public void retryAnInterruptedDesktopDecoderOnceWithoutChangingRotationOrFileFailures() {
        WallpaperRecovery retry = new WallpaperRecovery();
        int codec = PlaybackException.ERROR_CODE_DECODING_FAILED;
        assertFalse(retry.allow(codec,true,true));
        assertFalse(retry.allow(codec,false,false));
        assertFalse(retry.allow(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,false,true));
        assertTrue(retry.allow(codec,false,true));
        assertFalse(retry.allow(codec,false,true));
        assertFalse(retry.allow(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,false,true));
    }
}
