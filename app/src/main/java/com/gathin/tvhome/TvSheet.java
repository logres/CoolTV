package com.gathin.tvhome;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.*;
import java.util.HashMap;

/** One remote-first sheet for launcher menus, choices and confirmations. */
final class TvSheet extends AlertDialog {
    private final Builder spec;
    private ListView list;
    private final HashMap<Integer, Button> buttons = new HashMap<>();
    TvSheet(Builder spec) { super(spec.ctx, R.style.Theme_TvHome_Dialog); this.spec=spec; }
    private int dp(int n) { return TvStyle.dp(getContext(),n); }
    private TextView text(CharSequence value,int size) {
        TextView v=new TextView(getContext()); v.setText(value); v.setTextSize(size); v.setTextColor(TvStyle.TEXT); return v;
    }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout panel=new LinearLayout(getContext()); panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24),dp(22),dp(24),dp(18)); panel.setBackground(TvStyle.rounded(0xfc101d32,14,getContext()));
        if(spec.title!=null) { TextView title=text(spec.title,26);title.setTypeface(Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)); title.setPadding(dp(6),0,dp(6),dp(16));panel.addView(title); }
        if(spec.message!=null) { TextView msg=text(spec.message,16);msg.setTextColor(TvStyle.TEXT_MUTED);msg.setPadding(dp(6),0,dp(6),dp(16));panel.addView(msg); }
        if(spec.items!=null) {
            list=new ListView(getContext());list.setDivider(new ColorDrawable(Color.TRANSPARENT));list.setDividerHeight(dp(4));list.setSelector(new ColorDrawable(Color.TRANSPARENT));list.setCacheColorHint(Color.TRANSPARENT);
            BaseAdapter adapter=new BaseAdapter(){
                public int getCount(){return spec.items.length;} public Object getItem(int p){return spec.items[p];}public long getItemId(int p){return p;}
                public View getView(int p,View recycled,ViewGroup parent){
                    TextView row=text(spec.items[p],18);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(16),0,dp(16),0);
                    boolean checked=spec.multi!=null ? spec.multi[p] : spec.single==p;
                    row.setText((checked?"✓   ":"")+spec.items[p]);
                    row.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_selected},{android.R.attr.state_pressed},{}},new int[]{0xff171719,0xff171719,TvStyle.TEXT}));
                    row.setBackground(choices());row.setLayoutParams(new AbsListView.LayoutParams(-1,dp(48)));return row;
                }
            };list.setAdapter(adapter);
            list.setOnItemClickListener((p,v,pos,id)->{
                if(spec.multi!=null){spec.multi[pos]=!spec.multi[pos];if(spec.multiClick!=null)spec.multiClick.onClick(this,pos,spec.multi[pos]);adapter.notifyDataSetChanged();}
                else {if(spec.choice)spec.single=pos;if(spec.itemClick!=null)spec.itemClick.onClick(this,pos);if(!spec.choice)dismiss();else adapter.notifyDataSetChanged();}
            });
            int max=getContext().getResources().getDisplayMetrics().heightPixels-dp(180);
            panel.addView(list,new LinearLayout.LayoutParams(-1,Math.min(dp(52)*spec.items.length-dp(4),Math.max(dp(96),max))));
        }
        if(spec.custom!=null){if(spec.custom.getParent() instanceof ViewGroup)((ViewGroup)spec.custom.getParent()).removeView(spec.custom);panel.addView(spec.custom,new LinearLayout.LayoutParams(-1,-2));}
        boolean onlyList=spec.items!=null && spec.positive==null && spec.neutral==null;
        if(!onlyList) {
            LinearLayout actions=new LinearLayout(getContext());actions.setGravity(Gravity.END);actions.setPadding(0,dp(18),0,0);
            addButton(actions,BUTTON_NEGATIVE,spec.negative,spec.negativeClick);addButton(actions,BUTTON_NEUTRAL,spec.neutral,spec.neutralClick);addButton(actions,BUTTON_POSITIVE,spec.positive,spec.positiveClick);panel.addView(actions);
        }
        setContentView(panel);Window window=getWindow();if(window!=null){window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));window.setDimAmount(.64f);window.setLayout(Math.min(dp(460),getContext().getResources().getDisplayMetrics().widthPixels-dp(80)),-2);}
        // AlertDialog installs its default content before our custom form is attached.
        if (window!=null && spec.custom!=null) {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
        }
        if(list!=null){list.requestFocus();list.setSelection(Math.max(0,spec.single));}
        else if(spec.custom!=null)spec.custom.requestFocus();else if(buttons.get(BUTTON_NEGATIVE)!=null && spec.negativeClick==null)buttons.get(BUTTON_NEGATIVE).requestFocus();else if(buttons.get(BUTTON_POSITIVE)!=null)buttons.get(BUTTON_POSITIVE).requestFocus();
    }
    private android.graphics.drawable.StateListDrawable choices() {
        android.graphics.drawable.StateListDrawable bg=new android.graphics.drawable.StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_selected},new PosterRibbon(PosterRibbon.PAPER,PosterRibbon.SKY));
        bg.addState(new int[]{android.R.attr.state_pressed},new PosterRibbon(PosterRibbon.PAPER,PosterRibbon.SKY));
        bg.addState(new int[]{},new ColorDrawable(Color.TRANSPARENT));
        return bg;
    }
    private void addButton(LinearLayout row,int which,CharSequence label,DialogInterface.OnClickListener callback){
        if(label==null)return;Button b=new Button(getContext());b.setText(label);b.setTextSize(17);b.setTextColor(TvStyle.TEXT);b.setAllCaps(false);b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(16),0,dp(16),0);b.setBackground(WallpaperLibraryRail.states(true));TvStyle.styleFocusable(b);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(44));lp.leftMargin=dp(8);row.addView(b,lp);buttons.put(which,b);b.setOnClickListener(v->{if(callback!=null)callback.onClick(this,which);dismiss();});
    }
    @Override public Button getButton(int which){return buttons.get(which);}
    @Override public ListView getListView(){return list;}
    @Override public void onBackPressed(){if(!spec.cancelable)return;if(spec.negativeClick!=null)spec.negativeClick.onClick(this,BUTTON_NEGATIVE);cancel();}
    static final class Builder extends AlertDialog.Builder {
        final Context ctx;CharSequence title,message,positive,negative,neutral;CharSequence[] items;View custom;
        boolean choice,cancelable=true;int single=-1;boolean[] multi;
        DialogInterface.OnClickListener itemClick,positiveClick,negativeClick,neutralClick;
        DialogInterface.OnMultiChoiceClickListener multiClick;DialogInterface.OnCancelListener cancelListener;
        DialogInterface.OnDismissListener dismissListener;
        Builder(Context ctx){super(ctx,R.style.Theme_TvHome_Dialog);this.ctx=ctx;}
        @Override public Builder setTitle(CharSequence x){title=x;return this;}@Override public Builder setTitle(int x){return setTitle(ctx.getText(x));}
        @Override public Builder setMessage(CharSequence x){message=x;return this;}@Override public Builder setMessage(int x){return setMessage(ctx.getText(x));}
        @Override public Builder setItems(CharSequence[] x,DialogInterface.OnClickListener l){items=x;itemClick=l;return this;}
        @Override public Builder setItems(int x,DialogInterface.OnClickListener l){return setItems(ctx.getResources().getTextArray(x),l);}
        @Override public Builder setSingleChoiceItems(CharSequence[] x,int checked,DialogInterface.OnClickListener l){setItems(x,l);choice=true;single=checked;return this;}
        @Override public Builder setSingleChoiceItems(int x,int checked,DialogInterface.OnClickListener l){return setSingleChoiceItems(ctx.getResources().getTextArray(x),checked,l);}
        @Override public Builder setMultiChoiceItems(CharSequence[] x,boolean[] checked,DialogInterface.OnMultiChoiceClickListener l){items=x;multi=checked==null?new boolean[x.length]:checked;multiClick=l;return this;}
        @Override public Builder setPositiveButton(CharSequence x,DialogInterface.OnClickListener l){positive=x;positiveClick=l;return this;}@Override public Builder setPositiveButton(int x,DialogInterface.OnClickListener l){return setPositiveButton(ctx.getText(x),l);}
        @Override public Builder setNegativeButton(CharSequence x,DialogInterface.OnClickListener l){negative=x;negativeClick=l;return this;}@Override public Builder setNegativeButton(int x,DialogInterface.OnClickListener l){return setNegativeButton(ctx.getText(x),l);}
        @Override public Builder setNeutralButton(CharSequence x,DialogInterface.OnClickListener l){neutral=x;neutralClick=l;return this;}@Override public Builder setNeutralButton(int x,DialogInterface.OnClickListener l){return setNeutralButton(ctx.getText(x),l);}
        @Override public Builder setView(View x){custom=x;return this;}@Override public Builder setView(int x){custom=android.view.LayoutInflater.from(ctx).inflate(x,null);return this;}
        @Override public Builder setCancelable(boolean x){cancelable=x;return this;}
        @Override public Builder setOnCancelListener(DialogInterface.OnCancelListener x){cancelListener=x;return this;}
        @Override public Builder setOnDismissListener(DialogInterface.OnDismissListener x){dismissListener=x;return this;}
        @Override public AlertDialog create(){TvSheet d=new TvSheet(this);d.setCancelable(cancelable);d.setOnCancelListener(cancelListener);d.setOnDismissListener(dismissListener);return d;}
        @Override public AlertDialog show(){AlertDialog d=create();d.show();return d;}
    }
}
