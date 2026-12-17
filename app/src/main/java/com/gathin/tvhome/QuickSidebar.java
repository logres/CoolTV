package com.gathin.tvhome;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.ColorDrawable;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;
import androidx.core.graphics.PathParser;

/** A non-focusable surface for the service, also usable locally from the Home gear. */
@android.annotation.SuppressLint("ViewConstructor") // Created only by code with its host and close action.
final class QuickSidebar extends View {
    private static final int INK = PosterStyle.INK, WHITE = 0xfff8faff;
    private static final int GLYPH = 0xffbbe1ff, INFO = 0xffc5d9f3, RULE = 0x4acfe1ff;
    private static final Path[] ICONS = {
        path("M9 4h11a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2v-2m0-8V6a2 2 0 0 1 2-2M2 12h14m-5-5 5 5-5 5"),
        path("M3 6h4m4 0h10M3 12h10m4 0h4M3 18h6m4 0h8M11 6a2 2 0 1 0-4 0 2 2 0 1 0 4 0m6 6a2 2 0 1 0-4 0 2 2 0 1 0 4 0m-4 6a2 2 0 1 0-4 0 2 2 0 1 0 4 0"),
        path("M8 6c-3 0-4.5 1-5.4 5.2L1.5 17c-.6 3 2.4 4 4 2.1l3-3.6h7l3 3.6c1.6 1.9 4.6.9 4-2.1l-1.1-5.8C20.5 7 19 6 16 6H8ZM5 11h4m-2-2v4m8-1h.3m2.4-2h.3"),
        path("M2 8q10-9 20 0M5.5 12q6.5-6 13 0M9 16q3-3 6 0M12 20h.01"),
        path("M17 12a5 5 0 1 0-10 0 5 5 0 1 0 10 0M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.4 1.4m11.2 11.2L19 19M5 19l1.4-1.4M17.6 6.4L19 5"),
        path("M6 6l12 11-6 5V2l6 5L6 18"),
        path("M4 4h16a1 1 0 0 1 1 1v5H3V5a1 1 0 0 1 1-1ZM6.5 14l-2 4M12 14v6m5.5-6 2 4"),
        path("M10 2h4l.6 3 2.2 1.3 2.9-1 2 3.4-2.3 2v2.6l2.3 2-2 3.4-2.9-1-2.2 1.3-.6 3h-4l-.6-3-2.2-1.3-2.9 1-2-3.4 2.3-2v-2.6l-2.3-2 2-3.4 2.9 1 2.2-1.3zM15 12a3 3 0 1 0-6 0 3 3 0 1 0 6 0")
    };
    private static Path path(String value) { return PathParser.createPathFromPathData(value); }
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final MainActivity home;
    private final SidebarDestinations destinations;
    private final SideTools[] tools;
    private final Runnable close;
    private final java.text.DateFormat clockFormat;
    private final java.util.Date clockTime = new java.util.Date();
    private int index;
    private int folder = -1;
    private SideTools[] items;
    private boolean released;
    private final PosterPaint pen;
    private final PageMotion pages = new PageMotion();
    private final Runnable tick = this::invalidate;

    QuickSidebar(Context context, MainActivity home, Runnable close) {
        super(context);
        this.home=home;
        this.close=close;
        pen=new PosterPaint(context);
        destinations = new SidebarDestinations(context);
        tools = SideTools.main(destinations::available);
        items = tools;
        clockFormat=android.text.format.DateFormat.getTimeFormat(context);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    static Dialog showOnHome(MainActivity host,Runnable closed) {
        Dialog d=new Dialog(host,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        QuickSidebar view=new QuickSidebar(host,host,d::dismiss);
        if (view.isEmpty()) {
            unavailable(host);
            return null;
        }
        Runnable dismiss=()->{
            if(!d.isShowing()) return;
            host.panelMotion.leave(host,view,EdgeMotion.QUICK);
            d.dismiss();
        };
        d.setContentView(view);
        d.getWindow().setWindowAnimations(0);
        d.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        d.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        SideKeys keys=new SideKeys(android.view.ViewConfiguration.getLongPressTimeout());
        d.setOnKeyListener((dialog,key,event)->{
            if(event.getAction()==KeyEvent.ACTION_MULTIPLE) return false;
            SideKeys.Reply action=keys.event(key,event.getAction()==KeyEvent.ACTION_DOWN,event.getEventTime(),
                    event.getRepeatCount(),event.isCanceled(),true);
            if(action.consume) {
                view.removeCallbacks(dismiss);
                view.postDelayed(dismiss,SidebarService.IDLE_MS);
                view.handle(action.op,dismiss);
            }
            return action.consume;
        });
        d.setOnDismissListener(ignored->{
            view.removeCallbacks(dismiss);
            view.release();
            closed.run();
        });
        d.show();
        host.panelMotion.enter(view,EdgeMotion.QUICK);
        view.postDelayed(dismiss,SidebarService.IDLE_MS);
        return d;
    }

    void handle(SideKeys.Op op,Runnable leave) {
        if(released || isEmpty()) return;
        switch(op) {
            case PREVIOUS: index=Math.floorMod(index-1,items.length); break;
            case NEXT: index=(index+1)%items.length; break;
            case CHOOSE:
                SideTools item=items[index];
                SideTools[] sub=item.children(destinations::available);
                if(sub.length==0) { launch(item); return; }
                folder=index;
                items=sub;
                index=0;
                pages.shift(this,true);
                break;
            case BACK:
                if(folder<0) { leave.run(); return; }
                items=tools;
                index=folder;
                folder=-1;
                pages.shift(this,false);
                break;
            default: return;
        }
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if(home!=null) home.showQuickPanel(this,true);
    }

    @Override protected void onDetachedFromWindow() {
        pages.stop();
        removeCallbacks(tick);
        if(home!=null) home.showQuickPanel(this,false);
        super.onDetachedFromWindow();
    }

    void release() {
        removeCallbacks(tick);
        released=true;
    }

    boolean isEmpty() {
        return tools.length == 0;
    }

    static void unavailable(Context context) {
        Toast.makeText(context, R.string.not_available, Toast.LENGTH_SHORT).show();
    }

    private void launch(SideTools item) {
        close.run();
        if (!destinations.open(item)) unavailable(getContext());
    }

    private void icon(Canvas c,int glyph,float x,float y,float size,int color) {
        c.save();
        c.translate(x-size/2,y-size/2);
        c.scale(size/24,size/24);
        ink.setColor(color);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(1.8f);
        c.drawPath(ICONS[glyph],ink);
        c.restore();
    }

    @Override protected void onDraw(Canvas c) {
        c.save();
        c.scale(getWidth()/1920f,getHeight()/1080f);
        pen.edge(c,true);
        pages.content(c);
        pen.icon(c,"left",1262,140,42,0xffadcbef);
        int title = folder < 0 ? R.string.quick_sidebar : tools[folder].title;
        pen.text(c,getContext().getString(title),1304,138,49,WHITE,2,316,false,false);
        pen.box(c,1246,215,1818,217,1,RULE);
        if(home==null) {
            clockTime.setTime(System.currentTimeMillis());
            pen.textEnd(c,clockFormat.format(clockTime),1818,140,32,INFO,1,186);
            removeCallbacks(tick);
            if(!released) postDelayed(tick,60000-clockTime.getTime()%60000);
        }
        for(int pos=0;pos<items.length;pos++) {
            boolean focused=pos==index;
            SideTools item=items[pos];
            float y=293+pos*106;
            boolean arrow=item==SideTools.BRIGHTNESS || item==SideTools.BLUETOOTH || item==SideTools.LAMP;
            if(focused) pen.mark(c,1250,y-48,550,96,PosterRibbon.PAPER,PosterRibbon.SKY);
            icon(c,item.icon,1316,y,44,focused?INK:GLYPH);
            pen.text(c,getContext().getString(item.title),1370,y,41,focused?INK:WHITE,focused?2:1,arrow?350:396,false,false);
            if(arrow) pen.icon(c,"right",1756,y,32,focused?INK:0xffa9c6e8);
        }
        c.restore();
    }
}
