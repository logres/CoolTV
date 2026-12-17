package com.gathin.tvhome;

import android.view.KeyEvent;

/** Each window owns its own press. Consuming a hold invalidates the subsequent release. */
final class RemotePress {
    private int key=KeyEvent.KEYCODE_UNKNOWN;
    private long start=-1;
    private Object owner;

    boolean begin(KeyEvent event,Object surface) {
        if(event.getAction()!=KeyEvent.ACTION_DOWN || event.getRepeatCount()!=0 || event.isCanceled()) return false;
        key=event.getKeyCode();
        start=event.getDownTime();
        owner=surface;
        return true;
    }

    boolean finish(KeyEvent event,Object surface) {
        if(event.getAction()!=KeyEvent.ACTION_UP || !pending() || key!=event.getKeyCode()
                || start!=event.getDownTime()) return false;
        boolean accepted=owner==surface && !event.isCanceled();
        cancel();
        return accepted;
    }

    boolean pending() { return start>=0; }

    void cancel() {
        key=KeyEvent.KEYCODE_UNKNOWN;
        start=-1;
        owner=null;
    }
}
