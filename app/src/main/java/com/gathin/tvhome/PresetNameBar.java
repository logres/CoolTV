package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import java.util.function.Consumer;

/** The editor's title and preset number stay in place. Only the name and its actions change. */
final class PresetNameBar extends ViewGroup {
    private static final int INK=PosterStyle.INK, WHITE=0xfff5f9ff, SKY=0xff9cd7ff;
    private static final int[] LEFT={229,1180,1450,1644}, RIGHT={1140,1417,1612,1829};
    private static final String[] LABELS={"预设名称","默认名称","取消","确定"};
    private static final String[] ICONS={"rename","refresh","close","tick"};
    private final PosterPaint pen;
    private final EditText input;
    private final GradientDrawable caret=new GradientDrawable();
    private final Consumer<String> finish;

    PresetNameBar(Context context,String name,Consumer<String> finish) {
        super(context);
        this.finish=finish;
        pen=new PosterPaint(context);
        setWillNotDraw(false);
        setOnClickListener(v->finish.accept(null));
        input=new EditText(context);
        input.setBackground(null);
        input.setSingleLine(true);
        input.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        input.setIncludeFontPadding(false);
        input.setTypeface(Typeface.create(getResources().getFont(R.font.outfit_medium),Typeface.BOLD));
        input.setHighlightColor(0xffabd9f8);
        input.setHint("自选壁纸");
        input.setText(name);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        input.setOnEditorActionListener((v,action,event)->{
            if(action!=EditorInfo.IME_ACTION_DONE) return false;
            accept();
            return true;
        });
        for(int i=0;i<LABELS.length;i++) {
            View target=i==0?input:new View(context);
            target.setId(generateViewId());
            target.setFocusable(true);
            target.setContentDescription(LABELS[i]);
            target.setOnFocusChangeListener((v,active)->{
                if(v==input) {
                    input.setTextColor(active?INK:WHITE);
                    input.setHintTextColor(active?0xff56677d:0xffb2c3db);
                }
                invalidate();
            });
            addView(target);
        }
        getChildAt(1).setOnClickListener(v->finish.accept(""));
        getChildAt(2).setOnClickListener(v->finish.accept(null));
        getChildAt(3).setOnClickListener(v->accept());
        for(int i=1;i<getChildCount();i++) {
            View before=getChildAt(i-1),after=getChildAt(i);
            before.setNextFocusRightId(after.getId());
            after.setNextFocusLeftId(before.getId());
        }
    }

    void begin() {
        input.requestFocus();
        input.selectAll();
        input.post(()->{
            if(!input.isAttachedToWindow() || !input.hasFocus()) return;
            InputMethodManager keyboard=getContext().getSystemService(InputMethodManager.class);
            if(keyboard!=null) keyboard.showSoftInput(input,InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void accept() { finish.accept(input.getText().toString()); }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int key=e.getKeyCode();
        // Horizontal keys inside the text field belong to its native caret and IME.
        if(key==KeyEvent.KEYCODE_DPAD_DOWN || key==KeyEvent.KEYCODE_DPAD_UP) {
            if(e.getAction()==KeyEvent.ACTION_DOWN && e.getRepeatCount()==0 && !e.isCanceled()) {
                if(key==KeyEvent.KEYCODE_DPAD_UP) input.requestFocus();
                else getChildAt(3).requestFocus();
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        int w=MeasureSpec.getSize(widthSpec), h=MeasureSpec.getSize(heightSpec);
        setMeasuredDimension(w,h);
        float sx=w/1920f;
        input.setTextSize(TypedValue.COMPLEX_UNIT_PX,38*sx);
        input.setPadding(Math.round(74*sx),0,Math.round(20*sx),0);
        if(Build.VERSION.SDK_INT>=29 && w!=getWidth()) {
            caret.setColor(0xff245f88);
            caret.setSize(Math.max(2,Math.round(3*sx)),Math.round(40*sx));
            input.setTextCursorDrawable(caret);
        }
        for(int i=0;i<getChildCount();i++) {
            int width=Math.round(RIGHT[i]*sx)-Math.round(LEFT[i]*sx);
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(Math.round(78*h/1080f),MeasureSpec.EXACTLY));
        }
    }

    @Override protected void onLayout(boolean change,int l,int t,int r,int b) {
        int top=Math.round(26*getHeight()/1080f);
        for(int i=0;i<getChildCount();i++) {
            View v=getChildAt(i);
            int x=Math.round(LEFT[i]*getWidth()/1920f);
            v.layout(x,top,x+v.getMeasuredWidth(),top+v.getMeasuredHeight());
        }
    }

    @Override protected void onDraw(Canvas c) {
        c.save();
        c.scale(getWidth()/1920f,getHeight()/1080f);
        pen.box(c,0,129,1920,1080,0,0x82060e1b);
        for(int i=0;i<getChildCount();i++) {
            boolean focus=getChildAt(i).hasFocus();
            float x=LEFT[i], width=RIGHT[i]-x;
            if(focus) pen.mark(c,x,26,width,78,PosterRibbon.PAPER,SKY);
            else pen.box(c,x,26,RIGHT[i],104,11,0x14ffffff);
            pen.icon(c,ICONS[i],x+40,65,34,focus?INK:SKY);
            if(i!=0) pen.text(c,LABELS[i],x+70,65,34,focus?INK:WHITE,2,width-86,false,false);
        }
        c.restore();
    }
}
