package com.gathin.tvhome;

/** Upgrade existing pairings even when the first entry point is ADB or the sidebar, not Home. */
public final class CoolTvApplication extends android.app.Application {
    @Override public void onCreate() {
        super.onCreate();
        WallpaperSubscription.runOnWorker(()->{
            discardLegacyStillCache();
            OssRepositories.hydrate(this);
            WallpaperSyncJob.reconcile(this);
            WallpaperStorage.sweep(this,null);
        });
    }

    // 1.16 stored single-frame AVC derivatives here. Never touch the wallpaper library.
    private void discardLegacyStillCache() {
        java.io.File dir = new java.io.File(getCacheDir(), "uhd-stills");
        if (!dir.isDirectory()) return;
        java.io.File[] old = dir.listFiles((parent,name) ->
                name.equals("pending") || name.matches("[0-9a-fA-F]{64}[.]avc"));
        if (old != null) for (java.io.File file : old) file.delete();
        dir.delete();
    }
}
