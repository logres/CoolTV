package com.gathin.tvhome;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewGroupOverlay;
import android.view.animation.PathInterpolator;

import androidx.core.view.OneShotPreDrawListener;

/** One moving edge per host. Neither wallpaper frames nor input listeners wait for a slide. */
final class EdgeMotion {
    // Include the transparent tail of the menu gradient and the widest brightness panel.
    static float menu(boolean right) { return right ? .61f : -.61f; }
    static final float QUICK = menu(true);
    private static final PathInterpolator IN = new PathInterpolator(.18f, .8f, .22f, 1f);
    private static final PathInterpolator OUT = new PathInterpolator(.4f, 0f, .78f, .36f);
    private static final int ENTER = 210, EXIT = 145;

    // Main and the key service share the same process. No Activity in static state and
    // no theme or media scans on the service's double tap.
    private static Boolean enabled;
    static void configure(Config config) { setEnabled(config.animations); }
    static void setEnabled(boolean value) { enabled=value; }

    static boolean allowed(View view) {
        if (!ValueAnimator.areAnimatorsEnabled()) return false;
        if (enabled != null) return enabled;
        android.content.Context c = view.getContext();
        return c.getSharedPreferences(Config.SETTINGS_NAME, 0)
                .getBoolean("animations", c.getResources().getBoolean(R.bool.animations));
    }

    static void focus(View view,float target,int ms) {
        view.animate().cancel();
        if(allowed(view)) view.animate().scaleX(target).scaleY(target).setDuration(ms).start();
        else {
            view.setScaleX(target);
            view.setScaleY(target);
        }
    }

    private View outgoing;
    private Runnable cleanup;
    private float edge;
    private long exitMs;
    private ObjectAnimator returning;

    // Capture the target alpha, never the middle of a previous reveal on rapid reopen.
    float homeAlpha(View home) {
        finishReveal();
        return home == null ? 1f : home.getAlpha();
    }

    void reveal(View home, float alpha) {
        finishReveal();
        if (outgoing == null || !allowed(home) || alpha == 0f) { home.setAlpha(alpha); return; }
        // The labels clear the app column about three quarters through the accelerating exit.
        // Focus returns now; the last few frames reveal Home without two sets of letters.
        returning = ObjectAnimator.ofFloat(home, View.ALPHA, alpha);
        returning.setStartDelay(Math.round(exitMs * .78f));
        returning.setDuration(56);
        returning.start();
    }

    private void finishReveal() {
        if (returning != null) { returning.end(); returning = null; }
    }

    void enter(View view, float from) {
        // Reopening the same edge during dismissal starts at its current position.
        float fraction = outgoing != null && from == edge && outgoing.getClass() == view.getClass()
                ? outgoing.getTranslationX() / outgoing.getWidth() : from;
        clear();
        if (!allowed(view)) return;
        OneShotPreDrawListener.add(view, () -> {
            if (view == outgoing || view.getWidth() == 0) return;
            float start = view.getWidth() * fraction;
            if (Math.abs(start) < 1) return;
            view.setTranslationX(start);
            view.animate().translationX(0).setStartDelay(0).setDuration(duration(ENTER, fraction / from))
                    .setInterpolator(IN).start();
        });
    }

    // The Dialog is dismissed in the original key event. Only the menu drawing survives
    // briefly in Home's non-interactive overlay. No screenshot or full-screen alpha layer.
    void leave(MainActivity host, View view, float to) {
        if (host.isFinishing() || host.isDestroyed()) return;
        leave((ViewGroup) host.getWindow().getDecorView(),view,to);
    }

    void leave(ViewGroup decor, View view, float to) {
        if (!canLeave(view)) return;
        if (!decor.isAttachedToWindow() || !(view.getParent() instanceof ViewGroup)) return;
        ViewGroupOverlay overlay = decor.getOverlay();
        view.animate().cancel();
        ((ViewGroup) view.getParent()).removeView(view);
        overlay.add(view);
        leave(view, to, () -> overlay.remove(view));
    }

    // A service window is already non-focusable and non-touchable. Detach it on completion.
    void leave(View view, float to, Runnable remove) {
        clear();
        view.animate().cancel();
        if (!canLeave(view)) { remove.run(); return; }
        float target = view.getWidth() * to;
        float distance = target - view.getTranslationX();
        if (Math.abs(distance) < 1) { remove.run(); return; }
        outgoing = view;
        cleanup = remove;
        edge = to;
        exitMs = duration(EXIT, distance / target);
        view.animate().translationX(target).setStartDelay(0)
                .setDuration(exitMs).setInterpolator(OUT)
                .withEndAction(() -> { if (outgoing == view) detach(); }).start();
    }

    private static boolean canLeave(View v) {
        return v.getWidth() > 0 && v.isAttachedToWindow() && v.getVisibility() == View.VISIBLE && allowed(v);
    }

    private static long duration(int base, float distance) {
        return Math.max(48, Math.round(base * Math.min(1f, Math.abs(distance))));
    }

    void clear() {
        finishReveal();
        detach();
    }

    private void detach() {
        if (outgoing == null) return;
        View old = outgoing;
        Runnable done = cleanup;
        outgoing = null;
        cleanup = null;
        old.animate().cancel();
        done.run();
    }
}
