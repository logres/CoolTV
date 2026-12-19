package com.gathin.tvhome;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A single gallery header. The title follows the focused work. */
final class WallpaperLibraryRail {
    static LinearLayout create(WallpaperLibraryActivity activity,TextView title,TextView position,Runnable filter) {
        LinearLayout bar = new LinearLayout(activity);
        bar.setGravity(Gravity.CENTER_VERTICAL); bar.setPadding(dp(activity,26),dp(activity,4),dp(activity,26),dp(activity,4));
        bar.setBackgroundColor(0xff0b1322);
        View mark = new View(activity);
        mark.setBackgroundColor(PosterRibbon.SKY);
        mark.setRotation(9);
        LinearLayout.LayoutParams accent = new LinearLayout.LayoutParams(dp(activity, 4), dp(activity, 20));
        accent.rightMargin = dp(activity, 9);
        bar.addView(mark, accent);
        TextView brand = new TextView(activity); brand.setText("图库"); brand.setTextSize(23); brand.setTextColor(0xfff2f3f4);
        brand.setTag("rail-title");
        brand.setTypeface(activity.getResources().getFont(R.font.outfit_medium),Typeface.BOLD);
        brand.setSingleLine(true);
        brand.setEllipsize(android.text.TextUtils.TruncateAt.END);
        brand.setMaxWidth(Math.round(activity.getResources().getDisplayMetrics().widthPixels*.32f));
        brand.setPadding(0,0,dp(activity,21),0);
        bar.addView(brand,new LinearLayout.LayoutParams(-2,-2));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(title,new LinearLayout.LayoutParams(0,-1,1));
        position.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        position.setSingleLine(true);
        position.setPadding(dp(activity,8),0,dp(activity,18),0);
        bar.addView(position,new LinearLayout.LayoutParams(-2,-1));
        add(activity,bar,"管理来源","sources",activity::showSources);
        add(activity,bar,"已移除","removed",()->{});
        bar.findViewWithTag("rail-removed").setVisibility(View.GONE);
        add(activity,bar,"筛选","filter",filter);
        return bar;
    }

    private static void add(WallpaperLibraryActivity a,LinearLayout bar,String label,String key,Runnable action) {
        Button b=new Button(a); b.setText(label); b.setTextSize(17); b.setAllCaps(false); b.setTextColor(0xfff2f3f4);
        b.setTypeface(Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)); b.setFocusable(true); b.setId(View.generateViewId());
        b.setTag("rail-"+key); b.setStateListAnimator(null);
        b.setBackground(states(false));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(a,4),0,0,0);
        TvStyle.styleFocusable(b);
        b.setOnClickListener(v->action.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(a,label.length()>=4?104:76),dp(a,42)); lp.rightMargin=dp(a,6); bar.addView(b,lp);
    }
    static StateListDrawable states(boolean tool) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},new PosterRibbon(PosterRibbon.PAPER,PosterRibbon.SKY));
        states.addState(new int[]{android.R.attr.state_selected},new PosterRibbon(0x20ffffff,PosterRibbon.SKY));
        states.addState(new int[]{},new android.graphics.drawable.ColorDrawable(tool ? 0x0cffffff : Color.TRANSPARENT));
        return states;
    }
    private static int dp(WallpaperLibraryActivity a,int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
}
