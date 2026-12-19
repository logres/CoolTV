package com.gathin.tvhome;

import android.view.KeyEvent;

/** Only two taps on MENU open the panel. Never steal the up event for a delivered down. */
final class SideKeys {
    static final int MENU = KeyEvent.KEYCODE_MENU;
    enum Op { NONE, OPEN, PREVIOUS, NEXT, CHOOSE, BACK }
    enum Reply {
        PASS(false, Op.NONE), OPEN(true, Op.OPEN), EAT(true, Op.NONE),
        PREVIOUS(true, Op.PREVIOUS), NEXT(true, Op.NEXT), CHOOSE(true, Op.CHOOSE), BACK(true, Op.BACK);
        final boolean consume;
        final Op op;
        Reply(boolean consume, Op op) { this.consume = consume; this.op = op; }
    }

    static final long DOUBLE_TAP_MS = 320;
    private final long timeout;
    private long pressed = -1, released = -1;
    private boolean second,menuFlagAtDown;
    private final java.util.Set<Integer> owned = new java.util.HashSet<>();

    SideKeys(long timeout) { this.timeout = timeout; }

    void cancel() { pressed = released = -1; }

    boolean pendingTap() { return released>=0; }

    // Home handles its own gestures. Only finish a key the overlay already swallowed.
    boolean finishOwnedPress(int code, boolean down, int repeats) {
        cancel();
        if (down && repeats == 0) {
            owned.remove(code);
            if (code == MENU) second = false;
            return false;
        }
        if (code == MENU && second) {
            if (!down) second = false;
            return true;
        }
        return down ? owned.contains(code) : owned.remove(code);
    }

    Reply event(int code, boolean down, long when, int repeats, boolean canceled, boolean visible) {
        boolean first = down && repeats == 0;
        // Some remotes set the same vendor flag on both halves of a MENU press.
        // A cancellation introduced only at release still aborts the gesture.
        if(code==MENU) {
            if(first) menuFlagAtDown=canceled;
            if(menuFlagAtDown) canceled=false;
            if(!down) menuFlagAtDown=false;
        }
        if (first) {
            owned.remove(code);
            if (code != MENU) cancel();
            else second = false;
        }
        if (code == MENU && second) {
            boolean open = !down && !visible && !canceled && pressed >= 0 && when >= pressed && when - pressed < timeout;
            if (!down) { second = false; cancel(); }
            return open ? Reply.OPEN : Reply.EAT;
        }
        if (owned.contains(code)) {
            if (!down) owned.remove(code);
            if (!visible || canceled) return Reply.EAT;
            if (!down && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    || code == KeyEvent.KEYCODE_DPAD_RIGHT)) return Reply.CHOOSE;
            if (!down && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_DPAD_LEFT
                    || code == KeyEvent.KEYCODE_ESCAPE || code == MENU)) return Reply.BACK;
            if (down && repeats % 3 == 0 && code == KeyEvent.KEYCODE_DPAD_UP) return Reply.PREVIOUS;
            if (down && repeats % 3 == 0 && code == KeyEvent.KEYCODE_DPAD_DOWN) return Reply.NEXT;
            return Reply.EAT;
        }
        if (visible && first && !canceled) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_ESCAPE:
                case KeyEvent.KEYCODE_BACK:
                case MENU:
                    owned.add(code);
                    if (code == KeyEvent.KEYCODE_DPAD_UP) return Reply.PREVIOUS;
                    if (code == KeyEvent.KEYCODE_DPAD_DOWN) return Reply.NEXT;
                    return Reply.EAT;
                default: return Reply.PASS;
            }
        }
        if (code != MENU) return Reply.PASS;
        if (canceled || visible || repeats > 0) {
            cancel();
        } else if (first) {
            second = released >= 0 && when >= released && when - released <= DOUBLE_TAP_MS;
            pressed = when;
            released = -1;
            if (second) return Reply.EAT;
        } else if (!down) {
            released = pressed >= 0 && when >= pressed && when - pressed < timeout ? when : -1;
            pressed = -1;
        }
        return Reply.PASS;
    }
}
