package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/** The desktop stays visible beneath the layout editor. Only confirmation saves a change. */
final class PosterLayoutView extends View {
    private static final int INK = PosterStyle.INK, WHITE = PosterStyle.WHITE;
    private final MainActivity home;
    private final PosterHome stage;
    private final PosterPaint pen;
    private final RectF[] tiles = new RectF[7];
    private final Bitmap frame;
    private final PosterLayoutEditor editor;
    private final PageMotion pages = new PageMotion();
    private boolean released, committed, advancedPage;
    private WallpaperSheet icons;
    private final boolean followed;
    private final int savedPosition, suggested;

    PosterLayoutView(MainActivity home, PosterHome stage, Bitmap frame) {
        super(home);
        this.home = home;
        this.stage = stage;
        this.frame = frame;
        pen = new PosterPaint(home);
        followed = stage.follows();
        savedPosition = stage.savedPosition();
        editor = stage.editor();
        suggested = stage.suggested();
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClickable(true);
        for (int i = 0; i < 4; i++) {
            int x = 1342 + (i % 2)*250, y = 324 + (i / 2)*222;
            tiles[i] = new RectF(x, y, x+225, y+190);
        }
        tiles[4] = new RectF(1342, 778, 1618, 851);
        tiles[5] = new RectF(1637, 778, 1817, 851);
        tiles[6] = new RectF(1342, 882, 1817, 958);
        preview();
    }

    void dispose() {
        pages.stop();
        released = true;
        if (icons!=null) icons.dismiss();
        stage.finishPreview(committed, editor.draft());
    }

    private void preview() {
        if (editor.advanced()!=advancedPage) {
            advancedPage=editor.advanced();
            pages.shift(this,advancedPage);
        }
        stage.preview(editor.draft());
        int choice = editor.focus();
        String current;
        if (choice < 4) current=PosterStyle.TITLES[choice];
        else if (choice == PosterLayoutEditor.FOLLOW) current=stage.followLabel();
        else if (choice == PosterLayoutEditor.ADVANCED) current="高级";
        else if (choice == PosterLayoutEditor.ICONS) current="应用图标，全局";
        else if (choice == PosterLayoutEditor.FIT) current="填充，"+PosterLayoutEditor.LABELS[editor.fitIndex()];
        else if (choice == PosterLayoutEditor.SCALE) current="桌面缩放，"+editor.style().scale+"%";
        else current=choice==PosterLayoutEditor.SAVE?"保存":"恢复推荐";
        if (choice == suggested) current += "，" + stage.recommendationLabel();
        if (choice == savedPosition) current += "，本机已保存";
        setContentDescription(current);
        invalidate();
    }

    boolean handle(KeyEvent event) {
        int key = event.getKeyCode();
        int x = key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
        int y = key == KeyEvent.KEYCODE_DPAD_UP ? -1 : key == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
        boolean ok = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean back = key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_ESCAPE;
        boolean menu = key == KeyEvent.KEYCODE_MENU;
        if (x == 0 && y == 0 && !ok && !back && !menu) return false;
        if (event.isCanceled()) return true;
        if (event.getAction() == KeyEvent.ACTION_UP) {
            if (back) {
                if (editor.back()) home.closePosterPicker(true); else preview();
            } else if (menu) home.posterLibrary();
            else if (ok) confirm();
            return true;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN || x == 0 && y == 0) return true;
        if (event.getRepeatCount() > 0 && (editor.focus()!=PosterLayoutEditor.SCALE ||
                x==0 || event.getRepeatCount()%2!=0)) return true;
        editor.move(x,y);
        preview();
        return true;
    }

    private void confirm() {
        if (editor.focus()==PosterLayoutEditor.ICONS) {
            openIcons(null);
            return;
        }
        if (!editor.confirm()) { preview(); return; }
        committed = true;
        home.closePosterPicker(true);
    }

    void openIcons(AppIconMenu.Pending pending) {
        if (released || icons!=null) return;
        editor.select(PosterLayoutEditor.ICONS);
        preview();
        setVisibility(INVISIBLE);
        icons=AppIconMenu.open(home,pending,()->{
            icons=null;
            if (!released) {
                setVisibility(VISIBLE);
                requestFocus();
                preview();
            }
        });
    }

    @Override public boolean performClick() {
        super.performClick();
        if (!released) confirm();
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() != MotionEvent.ACTION_UP) return true;
        float x = event.getX() * 1920 / getWidth(), y = event.getY() * 1080 / getHeight();
        if (editor.advanced()) { touchAdvanced(x,y); return true; }
        for (int i = 0; i < tiles.length; i++) if (tiles[i].contains(x, y)) {
            boolean apply = editor.focus() == i || i >= 4;
            editor.select(i);
            if (apply) performClick(); else preview();
            return true;
        }
        if (x < 1300 || y < 304) home.closePosterPicker(true);
        return true;
    }

    private void picture(Canvas c, Bitmap b, RectF destination) {
        if (b == null || b.isRecycled()) { pen.box(c, destination.left, destination.top, destination.right, destination.bottom, 5, 0xff252d3c); return; }
        float sx = destination.width()/b.getWidth(), sy = destination.height()/b.getHeight();
        float factor = Math.max(sx,sy);
        float w = b.getWidth()*factor*.5f, h = b.getHeight()*factor*.5f;
        float x = destination.centerX(), y = destination.centerY();
        c.save();
        c.clipRect(destination);
        pen.fill(WHITE);
        c.drawBitmap(b, null, new RectF(x-w,y-h,x+w,y+h), pen.brush);
        c.restore();
    }

    @Override protected void onDraw(Canvas c) {
        c.save();
        c.scale(getWidth()/1920f, getHeight()/1080f);
        drawPositions(c);
        c.restore();
    }

    private void drawPositions(Canvas c) {
        c.clipRect(1276,0,1920,1080);
        pen.edge(c,true);
        pages.content(c);
        if (editor.advanced()) { drawAdvanced(c); return; }
        int choice=editor.focus();
        pen.text(c, "布局", 1342, 262, 46, WHITE, 2, 145, false, false);
        pen.box(c,1478,235,1718,289,26,followed ? 0xff2b4058 : 0xff214b47);
        pen.text(c, followed ? "跟随推荐" : "本机已保存",1598,262,30,
                followed ? 0xffcae3ff : 0xffa9f1d9,1,218,true,false);
        pen.box(c,1760,232,1820,292,30,0x22ffffff);
        pen.icon(c,"close",1790,262,31,WHITE);
        for (int i = 0; i < 4; i++) {
            RectF t = tiles[i];
            boolean selected = choice == i;
            if (selected) pen.outline(c,t.left-7,t.top-7,t.right+7,t.bottom+7,19,4,WHITE);
            pen.box(c,t.left,t.top,t.right,t.bottom,12,selected ? WHITE : 0x1affffff);
            picture(c, frame, new RectF(t.left,t.top,t.right,t.top+126));
            boolean row = i > 1;
            float x = (i & 1) == 0 ? t.left+8 : t.right-(row ? 117 : 55);
            float y = t.top+(row ? 91 : 15);
            pen.box(c,x,y,x+(row ? 109 : 47),y+(row ? 28 : 96),6,0xec101522);
            for (int k=0;k<5;k++) {
                float left = x+5+(row ? 20*k : 0), top = y+5+(row ? 0 : 18*k);
                pen.box(c,left,top,left+(row ? 17 : 37),top+(row ? 18 : 14),2,WHITE);
            }
            if (suggested == i) {
                float badge = (i & 1) == 0 ? t.right - 85 : t.left + 8;
                pen.box(c,badge,t.top+8,badge+77,t.top+51,11,0xeb0b1e38);
                pen.text(c,stage.recommendationLabel(),badge+38.5f,t.top+29.5f,26,WHITE,2,69,true,false);
            }
            boolean pinned = i == savedPosition;
            if (pinned) pen.icon(c,"tick",t.centerX()-46,t.top+158,28,selected ? 0xff08735d : 0xffa9f1d9);
            pen.text(c,PosterStyle.TITLES[i],t.centerX()+(pinned?15:0),t.top+158,31,selected ? INK : WHITE,1,130,true,false);
        }
        boolean follow = choice == PosterLayoutEditor.FOLLOW;
        RectF button = tiles[4];
        if(follow) pen.mark(c,button.left+8,button.top,button.width()-18,button.height(),PosterRibbon.PAPER,PosterRibbon.SKY);
        int color = follow ? INK : WHITE;
        if (followed) pen.icon(c,"tick",1391,815,33,color);
        pen.text(c,stage.followLabel(),followed ? 1501 : 1480,815,33,color,1,197,true,false);
        boolean advanced = choice == PosterLayoutEditor.ADVANCED;
        RectF more = tiles[5];
        if(advanced) pen.mark(c,more.left+8,more.top,more.width()-18,more.height(),PosterRibbon.PAPER,PosterRibbon.SKY);
        color = advanced ? INK : WHITE;
        pen.text(c,"高级",1712,815,33,color,1,96,true,false);
        pen.icon(c,"right",1775,815,29,color);
        boolean appIcons=choice==PosterLayoutEditor.ICONS;
        RectF item=tiles[6];
        pen.box(c,item.left,864,item.right,866,1,0x36ffffff);
        if(appIcons) pen.mark(c,item.left+8,item.top,item.width()-18,item.height(),PosterRibbon.PAPER,PosterRibbon.SKY);
        color=appIcons ? INK : WHITE;
        pen.icon(c,"apps",1382,920,34,color);
        pen.text(c,"应用图标",1423,920,33,color,1,195,false,false);
        pen.text(c,"全局",1700,920,28,appIcons?INK:0xffc3d0df,1,86,true,false);
        pen.icon(c,"right",1775,920,29,color);
    }

    private void touchAdvanced(float x, float y) {
        if (y < 311 || x < 1304) { editor.back(); preview(); return; }
        if (x < 1330 || x > 1830) return;
        if (y >= 367 && y < 520) {
            editor.select(PosterLayoutEditor.FIT);
            editor.setFit(Math.max(0,Math.min(editor.fitCount()-1,(int)((x-1342)*editor.fitCount()/475))));
        } else if (y >= 533 && y < 718) {
            editor.select(PosterLayoutEditor.SCALE);
            editor.setScale(70+Math.round(30*(x-1382)/395f));
        } else if (y >= 752 && y <= 862) {
            editor.select(x < 1575 ? PosterLayoutEditor.RESET : PosterLayoutEditor.SAVE);
            performClick();
            return;
        }
        preview();
    }

    private void drawAdvanced(Canvas c) {
        int focus=editor.focus();
        PosterStyle style=editor.style();
        int mint=0xffa9f1d9, muted=0xffc9d8eb;
        pen.icon(c,"left",1354,262,39,WHITE);
        pen.text(c,"高级布局",1394,262,45,WHITE,2,345,false,false);
        pen.text(c,"填充",1342,356,32,muted,1,180,false,false);
        int n=editor.fitCount();
        float step=490f/n;
        for (int i=0;i<n;i++) {
            float x=1342+step*i, w=step-15, cx=x+w/2;
            boolean chosen=editor.fitIndex()==i, selected=chosen && focus==PosterLayoutEditor.FIT;
            int fg=selected ? INK : chosen ? mint : WHITE;
            pen.box(c,x,396,x+w,511,15,selected ? WHITE : chosen ? 0xff214b47 : 0x14ffffff);
            if (chosen && !selected) pen.outline(c,x,396,x+w,511,15,2,mint);
            pen.outline(c,cx-34,415,cx+34,453,4,2.5f,fg);
            if (i==0) pen.box(c,cx-28,421,cx+28,447,1,fg);
            else if (i==1) pen.box(c,cx-17,420,cx+17,448,1,fg);
            else {
                pen.box(c,cx-26,421,cx-18,447,2,fg);
                pen.box(c,cx-10,423,cx+27,445,2,fg);
            }
            pen.text(c,PosterLayoutEditor.LABELS[i],cx,480,31,fg,chosen?2:1,117,true,false);
        }
        boolean slider=focus==PosterLayoutEditor.SCALE;
        int ink=slider ? INK : WHITE;
        pen.box(c,1342,548,1817,708,17,slider ? WHITE : 0x14ffffff);
        pen.text(c,"桌面缩放",1376,596,34,ink,1,209,false,false);
        pen.text(c,style.scale+"%",1718,595,44,ink,2,132,true,false);
        int track=slider ? 0xffc8d3dd : 0xff49586d;
        int active=slider ? 0xff176553 : mint;
        float start=1382,end=1777,thumb=start+(end-start)*(style.scale-70)/30;
        float recommended=start+(end-start)*(editor.automaticScale()-70)/30;
        pen.box(c,start,655,end,663,4,track);
        pen.box(c,start,655,thumb,663,4,active);
        pen.box(c,recommended-2,647,recommended+2,671,2,ink);
        pen.fill(active);
        c.drawCircle(thumb,659,slider ? 16 : 12,pen.brush);
        pen.fill(slider ? WHITE : INK);
        c.drawCircle(thumb,659,5,pen.brush);
        boolean reset=focus==PosterLayoutEditor.RESET, save=focus==PosterLayoutEditor.SAVE;
        if(reset) pen.mark(c,1342,765,208,85,PosterRibbon.PAPER,PosterRibbon.SKY);
        pen.text(c,"恢复推荐",1446,807,32,reset?INK:WHITE,1,177,true,false);
        if(save) pen.mark(c,1591,765,214,85,PosterRibbon.PAPER,PosterRibbon.SKY);
        pen.icon(c,"tick",1650,807,37,save?INK:mint);
        pen.text(c,"保存",1730,807,35,save?INK:WHITE,2,114,true,false);
    }
}
