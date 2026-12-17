package com.gathin.tvhome;

/** One reversible edit. Moving across the basic page never changes the advanced draft. */
final class PosterLayoutEditor {
    static final int FOLLOW=4, ADVANCED=5, ICONS=6, FIT=7, SCALE=8, RESET=9, SAVE=10;
    private static final String[] FITS={"cover","contain","paper"};
    static final String[] LABELS={"铺满","完整","纸面"};
    private int lastColumn;
    private final WallpaperDesign design;
    private final PosterLayout saved;
    private final boolean video;
    private final PosterStyle base;
    private int focus;
    private PosterLayout draft;
    private PosterStyle style;

    PosterLayoutEditor(WallpaperDesign design, PosterLayout saved, boolean video) {
        this.design=design;
        this.saved=saved;
        this.video=video;
        base=new PosterStyle(design,PosterLayout.FOLLOW,video);
        show(saved);
        focus=style.anchor;
    }

    int focus() { return focus; }
    boolean advanced() { return focus>=FIT; }
    PosterLayout draft() { return draft; }
    PosterStyle style() { return style; }
    int fitCount() { return video ? 2 : 3; }
    int fitIndex() { return "cover".equals(style.fit) ? 0 : "contain".equals(style.fit) ? 1 : 2; }
    int automaticScale() { return new PosterStyle(design,draft.withScale(0),video).scale; }

    private void show(PosterLayout next) {
        draft=next;
        style=new PosterStyle(design,next,video);
    }

    void select(int item) {
        if (item==ICONS && focus!=ICONS) lastColumn=focus&1;
        focus=item;
        if (item<4) show(saved.withPosition(item));
        else if (item==FOLLOW) show(PosterLayout.FOLLOW);
        else if (item==ADVANCED) show(saved);
    }

    void setFit(int index) {
        if (index<0 || index>=fitCount()) return;
        String value=FITS[index];
        show(draft.withFit(value.equals(base.fit) ? null : value));
    }

    void setScale(int percent) {
        int chosen=Math.max(WallpaperDesign.MIN_SCALE,Math.min(WallpaperDesign.MAX_SCALE,percent));
        show(draft.withScale(chosen==automaticScale() ? 0 : chosen));
    }

    void move(int dx, int dy) {
        if (!advanced()) {
            if (focus==ICONS) {
                if (dy!=0) select((dy<0 ? FOLLOW : 0)+lastColumn);
            } else if (dx!=0) select(focus^1);
            else if (dy!=0) {
                int row=Math.floorMod(focus/2+dy,4);
                select(row==3 ? ICONS : 2*row+(focus&1));
            }
        } else if (dy!=0) {
            int row=focus==FIT ? 0 : focus==SCALE ? 1 : 2;
            int next=Math.floorMod(row+dy,3);
            focus=next==0 ? FIT : next==1 ? SCALE : SAVE;
        } else if (dx!=0) {
            if (focus==FIT) setFit(Math.floorMod(fitIndex()+dx,fitCount()));
            else if (focus==SCALE) setScale(style.scale+dx);
            else focus=focus==RESET ? SAVE : RESET;
        }
    }

    /** True only when OK commits a change and closes the panel. */
    boolean confirm() {
        switch (focus) {
            case ICONS: return false;
            case ADVANCED: focus=FIT; break;
            case FIT: focus=SCALE; break;
            case SCALE: focus=SAVE; break;
            case RESET: show(PosterLayout.FOLLOW.withPosition(saved.position)); focus=SAVE; break;
            default: return true;
        }
        return false;
    }

    /** Back drops the advanced draft before returning to the basic choices. */
    boolean back() {
        if (!advanced()) return true;
        select(ADVANCED);
        return false;
    }
}
