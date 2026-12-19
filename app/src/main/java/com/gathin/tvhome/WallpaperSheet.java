package com.gathin.tvhome;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import java.util.function.IntConsumer;

/** Keep the original wall in the window behind this one. Only the menu edge needs contrast. */
final class WallpaperSheet extends Dialog {
    private final Panel panel;
    private final MainActivity home;
    private final android.view.ViewGroup beneath;
    private final EdgeMotion motion;
    private final boolean insideChannel;
    private final PageMotion pages = new PageMotion();
    private WallpaperMenu menu;
    private IntConsumer select;
    private Runnable back;
    private final RemotePress press=new RemotePress();

    WallpaperSheet(Activity activity, PosterStyle style) { this(activity,style,null); }

    WallpaperSheet(Activity activity, PosterStyle style, Dialog parent) {
        this(activity,style,parent,style!=null && style.right,style==null ? PosterRibbon.SKY : style.marker);
    }

    WallpaperSheet(Activity activity, boolean right, int accent) {
        this(activity,null,null,right,accent);
    }

    private WallpaperSheet(Activity activity, PosterStyle style, Dialog parent, boolean right, int accent) {
        super(activity,android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        home=activity instanceof MainActivity?(MainActivity)activity:null;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = getWindow();
        w.setBackgroundDrawable(new ColorDrawable(style == null ? 0x69060c19 : Color.TRANSPARENT));
        w.setWindowAnimations(0);
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setLayout(-1,-1);
        w.getDecorView().setSystemUiVisibility(5894);
        // Return to the window which opened this menu, including a visible editor dialog.
        insideChannel=parent instanceof PosterChannelDialog;
        beneath = (android.view.ViewGroup) (parent == null ? activity.getWindow() : parent.getWindow()).getDecorView();
        motion = parent == null && activity instanceof MainActivity ? ((MainActivity) activity).panelMotion
                : activity instanceof WallpaperLibraryActivity ? ((WallpaperLibraryActivity) activity).panelMotion
                : new EdgeMotion();
        panel = new Panel(activity,right,accent);
        setContentView(panel);
    }

    static WallpaperSheet open(Activity activity, WallpaperMenu page, IntConsumer action) {
        WallpaperSheet dialog = new WallpaperSheet(activity,null);
        dialog.page(page,null,i -> { dialog.dismiss(); action.accept(i); });
        dialog.show();
        return dialog;
    }

    void page(WallpaperMenu page, Runnable up, IntConsumer handler) {
        if (back != null && up == null && isShowing()) pages.shift(panel,false);
        menu = page;
        back = up;
        select = handler;
        press.cancel();
        setTitle(page.title);
        panel.update();
    }

    void push(WallpaperMenu next, IntConsumer action) { push(next,action,null); }

    void push(WallpaperMenu next, IntConsumer action, Runnable returned) {
        WallpaperMenu previous = menu;
        Runnable up = back;
        IntConsumer handler = select;
        page(next,() -> {
            page(previous,up,handler);
            if (returned!=null) returned.run();
            if (up != null) pages.shift(panel,false);
        },action);
        pages.shift(panel,true);
    }

    void replacePage(WallpaperMenu next, IntConsumer action) {
        next.move(menu.focus - next.focus);
        page(next,back,action);
    }

    boolean displays(WallpaperMenu page) { return isShowing() && menu == page; }
    boolean nested() { return back != null; }
    int focus() { return menu.focus; }

    @Override public void show() {
        super.show();
        getWindow().setLayout(-1,-1);
        panel.update();
        if(insideChannel) androidx.core.view.OneShotPreDrawListener.add(panel,()->{
            if(isShowing()) pages.shift(panel,true);
        });
        else motion.enter(panel, EdgeMotion.menu(panel.right));
    }

    @Override public void onBackPressed() {
        if (back != null) { back.run(); return; }
        leave();
    }

    void leave() {
        if (!isShowing()) return;
        pages.stop();
        if(!insideChannel) motion.leave(beneath, panel, EdgeMotion.menu(panel.right));
        dismiss();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if(!focused) press.cancel();
    }

    @Override public void dismiss() {
        pages.stop();
        super.dismiss();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if(home!=null && home.wallpaperMenu(event,this)) { press.cancel(); return true; }
        int key = event.getKeyCode();
        boolean activate = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean exit = key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_ESCAPE
                || key == KeyEvent.KEYCODE_DPAD_LEFT;
        // A right arrow is a way in. A direction alone never changes a setting.
        boolean forward = key == KeyEvent.KEYCODE_DPAD_RIGHT;
        int step = key == KeyEvent.KEYCODE_DPAD_UP ? -1 : key == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
        if (!activate && !exit && !forward && step == 0) return super.dispatchKeyEvent(event);
        if (event.isCanceled()) { press.cancel(); return true; }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (step != 0) {
                press.cancel();
                int old = menu.focus;
                menu.move(step);
                if (menu.focus != old) {
                    panel.playSoundEffect(step > 0 ? SoundEffectConstants.NAVIGATION_DOWN : SoundEffectConstants.NAVIGATION_UP);
                    panel.update();
                }
            } else if (event.getRepeatCount()==0) {
                WallpaperMenu.Row current = menu.current();
                press.cancel();
                if (!forward || current.opens && !"remove".equals(current.icon)) press.begin(event,current);
            }
        } else if (press.finish(event,menu.current())) {
            if (exit) onBackPressed();
            else panel.targets[menu.focus-menu.first].performClick();
        }
        return true;
    }

    private final class Panel extends FrameLayout {
        final PosterPaint pen;
        final View[] targets = new View[6];
        final View returnKey;
        final int accent;
        final boolean right;
        String[] notes = new String[0];

        Panel(Activity activity, boolean alignRight, int color) {
            super(activity);
            setWillNotDraw(false);
            setOnClickListener(v -> onBackPressed());
            pen = new PosterPaint(activity);
            right = alignRight;
            accent = Color.rgb(102+Color.red(color)*3/5,116+Color.green(color)/2,127+Color.blue(color)/2);
            returnKey = new View(activity);
            returnKey.setContentDescription("返回");
            returnKey.setOnClickListener(v -> onBackPressed());
            addView(returnKey);
            for (int i=0;i<targets.length;i++) {
                int slot = i;
                View target = new View(activity);
                target.setFocusable(true);
                target.setFocusableInTouchMode(true);
                target.setOnClickListener(v -> {
                    int index = slot+menu.first;
                    if (isShowing() && index < menu.end()) select.accept(index);
                });
                targets[i] = target;
                addView(target);
            }
        }

        void update() {
            notes=menu.caption.isEmpty()?new String[0]:menu.caption.split("\\n");
            for (int i=0;i<targets.length;i++) {
                int index = menu.first+i;
                boolean show = index < menu.end();
                targets[i].setVisibility(show ? VISIBLE : GONE);
                if (!show) continue;
                WallpaperMenu.Row row = menu.rows.get(index);
                targets[i].setContentDescription(row.label + (row.value.isEmpty() ? "" : "，"+row.value) + (row.checked ? "，已选" : ""));
                targets[i].setSelected(index==menu.focus);
            }
            targets[menu.focus-menu.first].requestFocus();
            requestLayout();
            invalidate();
        }

        private void place(View v,int l,int t,int r,int b) {
            int offset = right ? 1140 : 0;
            v.layout((offset+l)*getWidth()/1920,t*getHeight()/1080,
                    (offset+r)*getWidth()/1920,b*getHeight()/1080);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            place(returnKey,64,72,178,198);
            for (int i=menu.first;i<menu.end();i++) {
                int center = menu.center(i);
                int radius=55;
                place(targets[i-menu.first],80,center-radius,683,center+radius);
            }
        }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.scale(getWidth()/1920f,getHeight()/1080f);
            if(!insideChannel) pen.edge(c,right);
            pages.content(c);
            if (right) c.translate(1140,0);
            pen.icon(c,"left",113,143,42,accent);
            pen.text(c,menu.title,166,140,62,Color.WHITE,2,495,false,false);
            if (!menu.grouped) pen.box(c,106,221,652,223,1,0x42eff7ff);
            if (menu.storage!=null) storage(c,menu.storage);
            for (int i=menu.first;i<menu.end();i++) {
                if (menu.grouped && (i==0 || i==menu.separator)) {
                    float baseline=menu.center(i)-85;
                    pen.text(c,i==menu.separator?menu.lower:menu.upper,120,baseline,31,accent,2,98,false,false);
                    pen.box(c,230,baseline-1,638,baseline+1,1,0x38eff7ff);
                } else if (i == menu.separator && i>menu.first) {
                    float y=menu.center(i)-81;
                    pen.box(c,116,y,626,y+2,1,0x38eff7ff);
                }
                row(c,i);
            }
            float y0=menu.center(menu.end()-1)+114;
            for(int i=0;i<notes.length && y0+i*56<=1010;i++)
                pen.text(c,notes[i],124,y0+i*56,34,0xffd5e2f6,1,541,false,false);
            if (menu.rows.size()>menu.capacity()) {
                float travel=menu.rows.size()-menu.capacity();
                float y=273+(menu.first/travel)*532;
                pen.box(c,694,273,698,929,2,0x39ffffff);
                pen.box(c,693,y,699,y+124,3,accent);
            }
            c.restore();
        }

        private void storage(Canvas c,WallpaperStorage s) {
            long used=s.total+s.covers;
            pen.text(c,"壁纸占用",120,293,34,0xffd5e2f6,1,420,false,false);
            pen.text(c,WallpaperStorage.format(used),115,383,78,Color.WHITE,2,515,false,false);
            pen.box(c,120,461,630,474,6,0x46ffffff);
            if(used>0) pen.box(c,120,461,120+510f*(used-s.plan.bytes)/used,474,6,accent);
            storageLine(c,538,"壁纸文件",s.total);
            storageLine(c,607,"缩略图",s.covers);
            storageLine(c,676,"退订可清理",s.plan.bytes);
        }

        private void storageLine(Canvas c,float y,String label,long bytes) {
            pen.text(c,label,120,y,35,0xffd5e2f6,1,280,false,false);
            pen.textEnd(c,WallpaperStorage.format(bytes),628,y,37,Color.WHITE,2,250);
        }

        private void row(Canvas c, int i) {
            WallpaperMenu.Row row = menu.rows.get(i);
            boolean focused = i==menu.focus;
            float cy = menu.center(i);
            int ink = focused ? PosterStyle.INK : 0xfff3f6fe;
            int hint = focused ? 0xff364763 : 0xffc2d2e6;
            boolean danger = "remove".equals(row.icon);
            int glyph = danger ? focused ? 0xffad383c : 0xffffaaa3 : focused ? PosterStyle.INK : accent;
            if (focused) pen.mark(c,93,cy-49,551,98,PosterRibbon.PAPER,danger ? 0xffff9388 : accent);
            if (!row.icon.isEmpty()) pen.icon(c,row.icon,164,cy,46,glyph);
            String value = row.value;
            boolean toggle = row.toggle;
            boolean arrow = row.opens;
            pen.text(c,row.label,row.icon.isEmpty() ? 136 : 220,cy,focused ? 43 : 41,danger ? glyph : ink,focused ? 2 : 1,
                    (row.icon.isEmpty() ? 84 : 0)+(value.isEmpty() ? (arrow || row.checked ? 346 : 390) : 228),false,false);
            if (toggle) {
                boolean enabled = "开".equals(value);
                int track = enabled ? focused ? 0xff29588e : 0xff8cd9ff : focused ? 0xff939ca9 : 0xff526076;
                pen.box(c,514,cy-23,600,cy+23,24,track);
                pen.fill(enabled && !focused ? PosterStyle.INK : Color.WHITE);
                c.drawCircle(enabled ? 577 : 537,cy,16,pen.brush);
            } else {
                if (!value.isEmpty())
                    pen.text(c,value,arrow ? 508 : 531,cy,33,hint,1,arrow ? 141 : 161,true,false);
                if (row.checked) pen.icon(c,"tick",597,cy,43,focused ? 0xff245f88 : accent);
                if (arrow) pen.icon(c,"right",604,cy,31,focused ? ink : 0x9ed7e9ff);
            }
        }
    }
}
