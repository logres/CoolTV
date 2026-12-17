package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import java.lang.ref.WeakReference;

/** User-enabled remote shortcut. No window retrieval, event subscription, key log or replay. */
public final class SidebarService extends AccessibilityService {
    static final long IDLE_MS = 45000L;
    private static WeakReference<SidebarService> current = new WeakReference<>(null);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final int timeout = ViewConfiguration.getLongPressTimeout();
    private final SideKeys keys = new SideKeys(timeout);
    private Runnable homeTap;
    private final Runnable deliverTap = () -> {
        Runnable action = homeTap;
        homeTap = null;
        if (action != null && !openForMenu() && !keys.takingSecond()) action.run();
    };
    private final EdgeMotion motion = new EdgeMotion();
    private final Runnable retreat = () -> hide(true);
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { hide(); }
    };
    private boolean registered, atHome;
    private QuickSidebar panel;
    private FrameLayout window;

    static boolean running() { return current.get() != null; }
    static boolean openForMenu() {
        SidebarService active = current.get();
        return active != null && active.panel != null;
    }
    private static WeakReference<MainActivity> resumedHome=new WeakReference<>(null);
    static void homeResumed(MainActivity home) {
        resumedHome=new WeakReference<>(home);
    }
    static void homeLeaving(MainActivity home) {
        if(resumedHome.get()!=home) return;
        resumedHome.clear();
        SidebarService active = current.get();
        if (active == null) return;
        active.cancelTap();
        if (active.atHome || active.panel == null) active.hide();
    }

    static void onHomeTap(Runnable action) {
        SidebarService active = current.get();
        if (active == null) { action.run(); return; }
        active.cancelTap();
        if (active.panel != null || active.keys.takingSecond()) return;
        active.homeTap = action;
        active.main.postDelayed(active.deliverTap, SideKeys.DOUBLE_TAP_MS + 25);
    }

    static void cancelHomeMenuTap() {
        SidebarService active = current.get();
        if (active != null) active.cancelTap();
    }

    private void cancelTap() {
        main.removeCallbacks(deliverTap);
        homeTap = null;
    }
    static void turnOff() {
        SidebarService active = current.get();
        if (active == null) return;
        active.hide();
        active.disableSelf();
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        current = new WeakReference<>(this);
        if (!registered) {
            registerReceiver(screen, new IntentFilter(Intent.ACTION_SCREEN_OFF));
            registered = true;
        }
    }

    @Override protected boolean onKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_MULTIPLE || current.get() != this) return false;
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (down && (code == KeyEvent.KEYCODE_HOME || code == KeyEvent.KEYCODE_POWER
                || code == KeyEvent.KEYCODE_TV_POWER || code == KeyEvent.KEYCODE_APP_SWITCH
                || code == KeyEvent.KEYCODE_VOICE_ASSIST || code == KeyEvent.KEYCODE_ASSIST)) {
            hide();
            return false;
        }
        SideKeys.Reply r = keys.event(code, down, event.getEventTime(), event.getRepeatCount(),
                event.isCanceled(), panel != null);
        if (code == SideKeys.MENU && down && r.consume) cancelTap();
        if(r.op==SideKeys.Op.OPEN) show();
        else if(panel!=null && r.consume) {
            watchIdle();
            panel.handle(r.op,retreat);
        }
        return r.consume;
    }

    private void watchIdle() {
        main.removeCallbacks(retreat);
        main.postDelayed(retreat, IDLE_MS);
    }

    private void show() {
        if (panel != null || current.get() != this) return;
        PowerManager power = getSystemService(PowerManager.class);
        KeyguardManager lock = getSystemService(KeyguardManager.class);
        WindowManager windows = getSystemService(WindowManager.class);
        if (windows == null || power == null || !power.isInteractive() || lock != null && lock.isKeyguardLocked()) return;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.setTitle("HomeQuickSidebar");
        MainActivity home=resumedHome.get();
        if(home!=null && (!home.hasWindowFocus() || !home.allowsQuickPanel() || home.isFinishing())) home=null;
        QuickSidebar view=new QuickSidebar(this,home,this::hide);
        if (view.isEmpty()) {
            QuickSidebar.unavailable(this);
            return;
        }
        FrameLayout surface = new FrameLayout(this);
        surface.addView(view, new FrameLayout.LayoutParams(-1, -1));
        try {
            windows.addView(surface, lp);
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException | SecurityException ignored) {
            view.release();
            return;
        }
        window = surface;
        panel = view;
        motion.enter(view, EdgeMotion.QUICK);
        atHome = home != null;
        watchIdle();
    }

    private void hide() { hide(false); }

    private void hide(boolean animate) {
        if (!animate) motion.clear();
        cancelTap();
        main.removeCallbacks(retreat);
        keys.cancel();
        QuickSidebar view = panel;
        panel = null;
        atHome = false;
        if (view == null) return;
        // Release remote ownership now. Home restores its highlight when the surface detaches.
        view.release();
        FrameLayout surface = window;
        window = null;
        WindowManager windows = getSystemService(WindowManager.class);
        if (windows == null) return;
        Runnable remove = () -> {
            try { windows.removeViewImmediate(surface); }
            catch (IllegalArgumentException ignored) { }
        };
        if (animate) motion.leave(view, EdgeMotion.QUICK, remove);
        else remove.run();
    }

    private void detach() {
        if (current.get() == this) current.clear();
        hide();
        if (registered) { unregisterReceiver(screen); registered = false; }
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { hide(); }
    @Override public boolean onUnbind(Intent intent) { detach(); return super.onUnbind(intent); }
    @Override public void onDestroy() { detach(); super.onDestroy(); }
}
