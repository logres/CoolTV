package com.gathin.tvhome;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.PathInterpolator;
import androidx.core.view.OneShotPreDrawListener;

/** A short horizontal step within a menu. A deeper screen rises above its parent.
 * Input belongs to the destination immediately, including when motion is disabled. */
final class PageMotion {
    private static final PathInterpolator EASE = new PathInterpolator(.2f, .76f, .25f, 1f);
    private ValueAnimator turn;
    private float offset;

    void shift(View view, boolean forward) {
        stop();
        if (!view.isAttachedToWindow() || !EdgeMotion.allowed(view)) return;
        offset = forward ? 62 : -48;
        turn = ValueAnimator.ofFloat(offset, 0);
        turn.setDuration(forward ? 156 : 124);
        turn.setInterpolator(EASE);
        turn.addUpdateListener(value -> {
            offset = (float) value.getAnimatedValue();
            view.invalidate();
        });
        turn.start();
    }

    // The canvas already uses the launcher's 1920 by 1080 coordinates.
    void content(Canvas canvas) { if (offset != 0) canvas.translate(offset, 0); }
    void stop() {
        if (turn != null) { turn.cancel(); turn = null; }
        offset = 0;
    }

    static void dialog(Window window, boolean preview) {
        window.setWindowAnimations(!EdgeMotion.allowed(window.getDecorView()) ? 0
                : preview ? R.style.TVPreviewMotion : R.style.TVPageMotion);
    }

    @SuppressWarnings("deprecation")
    static void gallery(Activity host, boolean opening) {
        if (!EdgeMotion.allowed(host.getWindow().getDecorView())) host.overridePendingTransition(0,0);
        else host.overridePendingTransition(opening ? R.anim.tv_page_in : R.anim.tv_hold,
                opening ? R.anim.tv_hold : R.anim.tv_page_out);
    }

    static void layoutPreview(View home, boolean open, boolean animate) {
        float scale=open?.626f:1f;
        float x=open?home.getWidth()*.032f:0;
        float y=open?home.getHeight()*.187f:0;
        home.animate().cancel();
        home.setPivotX(0);
        home.setPivotY(0);
        if(animate && home.isAttachedToWindow() && EdgeMotion.allowed(home)) {
            home.animate().scaleX(scale).scaleY(scale).translationX(x).translationY(y)
                    .setDuration(open?205:145).setInterpolator(EASE).start();
        } else {
            home.setScaleX(scale);
            home.setScaleY(scale);
            home.setTranslationX(x);
            home.setTranslationY(y);
        }
    }

    static void arrive(View view) {
        if (!EdgeMotion.allowed(view)) return;
        OneShotPreDrawListener.add(view, () -> {
            view.setTranslationY(view.getHeight() * .045f);
            view.setAlpha(.40f);
            view.animate().alpha(1).translationY(0).setInterpolator(EASE).setDuration(180).start();
        });
    }

    /** The parent takes keys again before the last visual frame of the studio exits. */
    static void returnFrom(ViewGroup parent, View layer) {
        layer.animate().cancel();
        boolean visible = layer.isLaidOut() && parent.isAttachedToWindow() && EdgeMotion.allowed(layer);
        if (!(layer.getParent() instanceof ViewGroup)) return;
        ((ViewGroup) layer.getParent()).removeView(layer);
        if (!visible) return;
        android.view.ViewGroupOverlay overlay = parent.getOverlay();
        overlay.add(layer);
        layer.animate().translationY(layer.getHeight() * .04f).alpha(0).setDuration(130)
                .setInterpolator(new android.view.animation.AccelerateInterpolator())
                .withEndAction(() -> overlay.remove(layer)).start();
    }
}
