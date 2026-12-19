package com.gathin.tvhome;

/** Coalesce background package changes. PosterHome restores its own focus independently. */
final class TileRefresh {
    private boolean started;
    private boolean stale=true;

    void onStart() { started=true; }
    void onStop() { started=false; }
    void invalidate() { stale=true; }

    boolean onPackagesChanged() {
        if(!started) stale=true;
        return started;
    }

    boolean onResume(boolean packagesChanged) {
        boolean rebuild=stale || packagesChanged;
        stale=false;
        return rebuild;
    }
}
