package com.gathin.tvhome;

/** One cursor for the two tabs, the scrolling list and its footer. No preference writes here. */
final class WallpaperBar {
    enum Focus { TAB, GROUP, GALLERY, MANAGE, TUNE, ORDER, TIMING, SOUND, UHD, TONE }
    enum Effect { NONE, PAINT, PREVIEW, MODE, FRAME, APPLY, GALLERY, MANAGE_PRESETS, ADJUST, VALUE, TOGGLE, RESET, RETURN, CLOSE }

    static final int WINDOW=3;
    Focus focus=Focus.GROUP;
    boolean fixed;
    int group;
    private int count;
    private boolean hasFixed;

    void bind(int size,int selected,boolean pinned,boolean saved) {
        fixed=pinned;
        hasFixed=saved;
        count=size;
        group=Math.max(0,Math.min(count-1,selected));
        if(!rotation() && (focus==Focus.ORDER || focus==Focus.TIMING)) focus=Focus.SOUND;
        if(fixed && focus==Focus.MANAGE) focus=Focus.GROUP;
        if(!available() && focus==Focus.TONE) focus=Focus.SOUND;
    }

    int first() { return Math.max(0,Math.min(group-1,count-WINDOW)); }
    int end() { return Math.min(first()+WINDOW,count); }
    boolean rotation() { return !fixed && count>0; }
    boolean available() { return fixed?hasFixed:count>0; }
    boolean tuning() {
        return focus==Focus.ORDER || focus==Focus.TIMING || focus==Focus.SOUND || focus==Focus.UHD || focus==Focus.TONE;
    }

    Effect tab(boolean pin,boolean enter) {
        boolean changed=pin!=fixed;
        fixed=pin;
        focus=enter?Focus.GROUP:Focus.TAB;
        return changed?Effect.MODE:Effect.PAINT;
    }

    Effect row(int target) {
        if(target<0 || target>=count || tuning()) return Effect.NONE;
        boolean changed=fixed || group!=target;
        group=target;
        fixed=false;
        focus=Focus.GROUP;
        return changed?Effect.PREVIEW:Effect.PAINT;
    }

    Effect back() {
        if(!tuning()) return Effect.CLOSE;
        focus=Focus.TUNE;
        return Effect.RETURN;
    }

    Effect activate() {
        switch(focus) {
            case TAB: focus=Focus.GROUP; return Effect.PAINT;
            case GROUP: return available()?Effect.APPLY:Effect.GALLERY;
            case GALLERY: return Effect.GALLERY;
            case MANAGE: return Effect.MANAGE_PRESETS;
            case TUNE: focus=rotation()?Focus.ORDER:Focus.SOUND; return Effect.ADJUST;
            case UHD: return Effect.TOGGLE;
            case TONE: return Effect.RESET;
            default: return Effect.VALUE;
        }
    }

    Effect move(int dx,int dy) {
        if(dx!=0) {
            switch(focus) {
                case TAB: return tab(dx<0,false);
                case GROUP: return rotation()?Effect.FRAME:Effect.NONE;
                case GALLERY: if(dx>0) focus=fixed?Focus.TUNE:Focus.MANAGE; break;
                case MANAGE: focus=dx<0?Focus.GALLERY:Focus.TUNE; break;
                case TUNE: if(dx<0) focus=fixed?Focus.GALLERY:Focus.MANAGE; break;
                default: return Effect.VALUE;
            }
        } else if(dy!=0) {
            switch(focus) {
                case TAB: if(dy>0) focus=Focus.GROUP; break;
                case GROUP:
                    if(rotation() && group+dy>=0 && group+dy<count) return row(group+dy);
                    focus=dy<0?Focus.TAB:Focus.GALLERY;
                    break;
                case ORDER: if(dy>0) focus=Focus.TIMING; break;
                case TIMING: focus=dy<0?Focus.ORDER:Focus.SOUND; break;
                case SOUND:
                    if(dy<0 && rotation()) focus=Focus.TIMING;
                    if(dy>0) focus=Focus.UHD;
                    break;
                case UHD:
                    if(dy<0) focus=Focus.SOUND;
                    else if(available()) focus=Focus.TONE;
                    break;
                case TONE: if(dy<0) focus=Focus.UHD; break;
                default: if(dy<0) focus=Focus.GROUP;
            }
        }
        return Effect.PAINT;
    }
}
