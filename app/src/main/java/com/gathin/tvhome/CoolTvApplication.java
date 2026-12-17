package com.gathin.tvhome;

/** Upgrade existing pairings even when the first entry point is ADB or the sidebar, not Home. */
public final class CoolTvApplication extends android.app.Application {
    @Override public void onCreate() {
        super.onCreate();
        WallpaperSubscription.runOnWorker(()->{
            OssRepositories.hydrate(this);
            WallpaperSyncJob.reconcile(this);
        });
    }
}
