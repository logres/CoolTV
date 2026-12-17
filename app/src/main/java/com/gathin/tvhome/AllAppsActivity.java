package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Full-screen, remote-friendly library for every launchable TV application. */
public final class AllAppsActivity extends Activity {
    private static final String[] TABS = {"常用", "全部", "影音", "游戏", "工具"};
    private final List<AppEntry> apps = new ArrayList<>();
    private static final int COLUMNS = 5;
    private final List<LinearLayout> tabViews = new ArrayList<>();
    private ScrollView scroll;
    private View position;
    private int cursor;
    private final Map<AppEntry, ImageView> visibleIcons = new HashMap<>();
    private final SharedPreferences.OnSharedPreferenceChangeListener iconListener = (settings, key) -> {
        if (CloudIconSubscription.CHANGE.equals(key)) refreshIcons();
    };
    private CloudIconSubscription.Snapshot iconSnapshot;
    private WallpaperSheet actions;
    private PosterPaint pen;
    private GridLayout grid;
    private TextView empty, mostHeading, recentHeading;
    private int shelfSplit;
    private String selectedTab = "全部";
    private int accent = PosterRibbon.SKY;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.rgb(10, 12, 17));
        getWindow().setNavigationBarColor(Color.rgb(10, 12, 17));
        pen = new PosterPaint(this);
        buildUi();
    }

    @Override protected void onResume() {
        super.onResume();
        boolean first = apps.isEmpty();
        loadApps();
        showTab(first ? "常用" : selectedTab,first);
        if (first || getCurrentFocus()==null) toRail();
    }

    @Override protected void onStart() {
        super.onStart();
        CloudIconSubscription.prefs(this).registerOnSharedPreferenceChangeListener(iconListener);
    }

    @Override protected void onStop() {
        CloudIconSubscription.prefs(this).unregisterOnSharedPreferenceChangeListener(iconListener);
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (actions!=null) {
            actions.setOnDismissListener(null);
            actions.dismiss();
            actions=null;
        }
        super.onDestroy();
    }

    private void buildUi() {
        WallpaperFeed.Item picture = WallpaperSubscription.localItem(this, Config.load(this).wallpaper);
        if (picture != null && picture.design != null) accent = new PosterStyle(picture.design,-1).marker;
        FrameLayout page = new FrameLayout(this);
        page.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        TextView heading = text("全部应用",60,Color.WHITE);
        heading.setTypeface(heading.getTypeface(),Typeface.BOLD);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        page.addView(heading,at(100,91,361,96));

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.VERTICAL);
        tabs.setClipChildren(false);
        for (int i=0; i<TABS.length; i++) {
            final int index=i;
            String name = TABS[i];
            LinearLayout tab = new LinearLayout(this);
            tab.setTag(name);
            tab.setFocusable(true);
            tab.setClickable(true);
            tab.setPadding(px(46),0,px(39),0);
            tab.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = text(name,39,Color.WHITE);
            title.setGravity(Gravity.CENTER_VERTICAL);
            TextView count = text("",32,Color.WHITE);
            count.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            tab.addView(title,new LinearLayout.LayoutParams(0,-1,1));
            tab.addView(count,new LinearLayout.LayoutParams(px(98),-1));
            tab.setOnFocusChangeListener((v, focused) -> {
                if (focused && !selectedTab.equals(name)) showTab(name);
                styleTab(tab,focused);
            });
            tab.setOnClickListener(v -> { if (!selectedTab.equals(name)) showTab(name); enterGrid(); });
            tab.setOnKeyListener((v, key, event) -> {
                if (key != KeyEvent.KEYCODE_DPAD_UP && key != KeyEvent.KEYCODE_DPAD_DOWN
                        && key != KeyEvent.KEYCODE_DPAD_RIGHT && key != KeyEvent.KEYCODE_DPAD_LEFT) return false;
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    if (key == KeyEvent.KEYCODE_DPAD_RIGHT) enterGrid();
                    if (key == KeyEvent.KEYCODE_DPAD_UP && index > 0) tabViews.get(index-1).requestFocus();
                    if (key == KeyEvent.KEYCODE_DPAD_DOWN && index+1 < TABS.length) tabViews.get(index+1).requestFocus();
                }
                return true;
            });
            LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(-1,px(94));
            line.bottomMargin=px(13);
            tabs.addView(tab,line);
            tabViews.add(tab);
        }
        page.addView(tabs,at(86,253,338,677));
        View rule=new View(this);
        rule.setBackgroundColor(0x30ffffff);
        page.addView(rule,at(476,110,2,860));

        scroll = new ScrollView(this);
        scroll.setFocusable(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setVerticalFadingEdgeEnabled(false);
        grid = new GridLayout(this);
        grid.setColumnCount(COLUMNS);
        grid.setAlignmentMode(GridLayout.ALIGN_BOUNDS);
        grid.setClipChildren(false);
        scroll.addView(grid, new ScrollView.LayoutParams(-1,-2));
        FrameLayout.LayoutParams aperture=at(525,113,1310,854);
        aperture.width=COLUMNS*px(262);
        aperture.height=3*px(284);
        page.addView(scroll,aperture);
        mostHeading=heading(page,"使用最多");
        recentHeading=heading(page,"最近打开");
        empty=text("",42,0xffc5d3e2);
        empty.setGravity(Gravity.CENTER);
        page.addView(empty,at(525,113,1310,854));
        position=new View(this);
        position.setBackgroundColor(0xafffffff);
        page.addView(position,at(1869,146,5,1));
        scroll.setOnScrollChangeListener((v,x,y,oldX,oldY) -> updatePosition());
        TvStyle.setAppShelf(this,page);
    }

    private TextView heading(FrameLayout page,String label) {
        TextView title=text(label,39,Color.WHITE);
        title.setTypeface(title.getTypeface(),Typeface.BOLD);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setVisibility(View.GONE);
        page.addView(title,at(556,123,740,72));
        return title;
    }

    private void updatePosition() {
        int rows=(grid.getChildCount()+COLUMNS-1)/COLUMNS;
        position.setVisibility(rows<=3 ? View.INVISIBLE : View.VISIBLE);
        if (rows<=3) return;
        int height=px(788)*3/rows;
        if (position.getLayoutParams().height != height) {
            position.getLayoutParams().height=height;
            position.requestLayout();
        }
        position.setTranslationY((px(788)-height)*scroll.getScrollY()/(float)((rows-3)*px(284)));
    }

    private FrameLayout.LayoutParams at(int left, int top, int width, int height) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(px(width),px(height));
        p.leftMargin=px(left);
        p.topMargin=px(top);
        return p;
    }

    private void enterGrid() {
        if (grid.getChildCount()>0) grid.getChildAt(Math.min(cursor,grid.getChildCount()-1)).requestFocus();
    }

    private void toRail() {
        for (LinearLayout tab : tabViews) if (selectedTab.equals(tab.getTag())) { tab.requestFocus(); return; }
    }

    private void loadApps() {
        apps.clear();
        apps.addAll(launchable(this));
    }

    static List<AppEntry> launchable(android.content.Context context) {
        PackageManager pm = context.getPackageManager();
        Set<String> homePackages = new HashSet<>();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo r : pm.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)) {
            if (r.activityInfo != null) homePackages.add(r.activityInfo.packageName);
        }
        homePackages.add(context.getPackageName());

        Map<String, AppEntry> found = new LinkedHashMap<>();
        collect(pm, new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), found, homePackages);
        collect(pm, new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), found, homePackages);
        List<AppEntry> apps=new ArrayList<>(found.values());
        final Collator collator = Collator.getInstance(Locale.CHINA);
        Collections.sort(apps, (a, b) -> collator.compare(a.label, b.label));
        return apps;
    }

    private static void collect(PackageManager pm, Intent query, Map<String, AppEntry> out, Set<String> homes) {
        for (ResolveInfo r : pm.queryIntentActivities(query, 0)) {
            ActivityInfo ai = r.activityInfo;
            if (ai == null || !ai.exported || !ai.enabled || !ai.applicationInfo.enabled) continue;
            if (homes.contains(ai.packageName)) continue;
            if (!out.containsKey(ai.packageName)) {
                CharSequence label = r.loadLabel(pm);
                out.put(ai.packageName, new AppEntry(ai.packageName,
                        new ComponentName(ai.packageName, ai.name),
                        label == null ? ai.packageName : label.toString()));
            }
        }
    }

    private void showTab(String tab) { showTab(tab,false); }

    private void showTab(String tab, boolean opening) {
        boolean restore = grid.getFocusedChild()!=null && selectedTab.equals(tab);
        String previous = restore ? ((AppEntry) grid.getFocusedChild().getTag()).pkg : null;
        if (restore) toRail();
        if (!selectedTab.equals(tab)) cursor = 0;
        grid.removeAllViews();
        visibleIcons.clear();
        scroll.scrollTo(0,0);
        iconSnapshot = CloudIconSubscription.snapshot(this);
        List<String> pins = DockHistory.pins(this);
        Map<String,AppEntry> installed = new LinkedHashMap<>();
        int[] counts = new int[TABS.length];
        for (AppEntry app : apps) {
            installed.put(app.pkg,app);
            app.category = AppCategory.current(this,app.pkg,app.label);
            for (int i=2;i<TABS.length;i++) if (TABS[i].equals(app.category)) counts[i]++;
        }
        DockHistory.Shelf shelf=DockHistory.shelf(this,installed.keySet(),COLUMNS);
        counts[0]=shelf.apps.size();
        counts[1]=apps.size();
        if (opening && shelf.apps.isEmpty()) tab="全部";
        selectedTab=tab;
        boolean common="常用".equals(tab);
        shelfSplit=common ? shelf.frequentCount : -1;
        mostHeading.setVisibility(shelfSplit>0 ? View.VISIBLE : View.GONE);
        recentHeading.setVisibility(common && shelfSplit<shelf.apps.size() ? View.VISIBLE : View.GONE);
        recentHeading.setTranslationY(shelfSplit>0 ? px(410) : 0);
        for (String pkg : common ? shelf.apps : installed.keySet()) {
            AppEntry app=installed.get(pkg);
            if (!common && !"全部".equals(tab) && !tab.equals(app.category)) continue;
            if (app.pkg.equals(previous)) cursor=grid.getChildCount();
            View card = createCard(app,pins.contains(app.pkg));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            int mx=px(6), my=px(17);
            lp.width=px(262)-mx*2;
            lp.height=px(284)-my*2;
            if (common) {
                int index=grid.getChildCount();
                boolean second=shelfSplit>0 && index>=shelfSplit;
                lp.rowSpec=GridLayout.spec(second ? 1 : 0);
                lp.columnSpec=GridLayout.spec(second ? index-shelfSplit : index);
                lp.setMargins(mx,px(111),mx,px(49));
            } else lp.setMargins(mx,my,mx,my);
            grid.addView(card,lp);
        }
        for (int i=0;i<tabViews.size();i++) {
            LinearLayout v=tabViews.get(i);
            ((TextView)v.getChildAt(1)).setText(Integer.toString(counts[i]));
            v.setContentDescription(TABS[i]+" "+counts[i]);
            styleTab(v,v.hasFocus());
        }
        empty.setText(common ? "还没有打开过应用" : "暂无应用");
        empty.setVisibility(grid.getChildCount()==0 ? View.VISIBLE : View.GONE);
        updatePosition();
        if (restore) enterGrid();
    }

    private View createCard(AppEntry app, boolean pinned) {
        LinearLayout card = new LinearLayout(this) {
            @Override protected void dispatchDraw(Canvas canvas) {
                super.dispatchDraw(canvas);
                if (!pinned) return;
                canvas.save();
                float scale=getWidth()/250f;
                canvas.scale(scale,scale);
                pen.icon(canvas,"pin",209,37,36,isFocused() ? PosterStyle.INK : Color.WHITE);
                canvas.restore();
            }
        };
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setPadding(px(14),px(12),px(11),px(5));
        card.setFocusable(true);
        card.setClickable(true);
        card.setTag(app);
        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline outline) {
                outline.setRoundRect(0,0,v.getWidth(),v.getHeight(),px(24));
            }
        });
        bindIcon(icon,app,false);
        visibleIcons.put(app,icon);
        card.addView(icon,new LinearLayout.LayoutParams(px(134),px(134)));

        String name=BuiltinAppIcons.friendlyName(app.pkg,app.label);
        TextView label=text(name,32,Color.WHITE);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setAutoSizeTextTypeUniformWithConfiguration(px(28),px(33),1,android.util.TypedValue.COMPLEX_UNIT_PX);
        card.setContentDescription(name+(pinned ? "，已固定" : ""));
        LinearLayout.LayoutParams textLp=new LinearLayout.LayoutParams(-1,px(71));
        textLp.topMargin=px(8);
        card.addView(label,textLp);
        card.setOnFocusChangeListener((v,focused) -> {
            if (focused) cursor=grid.indexOfChild(v);
            v.setBackground(focused ? new PosterRibbon(PosterRibbon.PAPER,accent) : null);
            label.setTextColor(focused ? PosterStyle.INK : Color.WHITE);
            focusIcon(icon.getDrawable(), focused);
            icon.animate().scaleX(focused ? 1.055f : 1f).scaleY(focused ? 1.055f : 1f).setDuration(130).start();
        });
        card.setOnClickListener(v -> launch(app));
        card.setOnLongClickListener(v -> { showMenu(app,v); return true; });
        card.setOnKeyListener((v,key,event) -> {
            if (key == KeyEvent.KEYCODE_MENU) {
                if (event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled()) showMenu(app,v);
                return true;
            }
            int x = key==KeyEvent.KEYCODE_DPAD_LEFT ? -1 : key==KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
            int y = key==KeyEvent.KEYCODE_DPAD_UP ? -1 : key==KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
            if (x==0 && y==0) return false;
            if (event.getAction()==KeyEvent.ACTION_DOWN) {
                int i=grid.indexOfChild(v);
                int next=shelfSplit>=0 ? GridNavigation.groupedTarget(i,grid.getChildCount(),shelfSplit,x,y)
                        : GridNavigation.appTarget(i,grid.getChildCount(),COLUMNS,x,y);
                if (next<0) toRail();
                else if (next!=i) grid.getChildAt(next).requestFocus();
            }
            return true;
        });
        return card;
    }

    private void bindIcon(ImageView image, AppEntry app, boolean focused) {
        PosterIcon icon = PosterIcon.resolve(this, iconSnapshot, app.pkg, app.label, () -> packageIcon(app.pkg));
        image.setClipToOutline(icon == null || !icon.monochrome);
        Drawable artwork = icon == null ? getDrawable(android.R.drawable.sym_def_app_icon)
                : icon.drawable(Color.WHITE, PosterStyle.INK);
        focusIcon(artwork, focused);
        image.setImageDrawable(artwork);
    }

    private Drawable packageIcon(String pkg) {
        try { return getPackageManager().getApplicationIcon(pkg); }
        catch (PackageManager.NameNotFoundException ignored) { return null; }
    }

    private static void focusIcon(Drawable artwork, boolean focused) {
        if (artwork instanceof PosterIcon.IconDrawable) {
            ((PosterIcon.IconDrawable) artwork).setFocused(focused);
        }
    }

    private void refreshIcons() {
        CloudIconSubscription.Snapshot next = CloudIconSubscription.snapshot(this);
        CloudIconSubscription.Snapshot previous = iconSnapshot;
        if (previous == null || next == previous) return;
        iconSnapshot = next;
        for (Map.Entry<AppEntry, ImageView> entry : visibleIcons.entrySet()) {
            AppEntry app = entry.getKey();
            if (!next.changed(previous,app.pkg)) continue;
            ImageView image = entry.getValue();
            bindIcon(image, app, ((View) image.getParent()).hasFocus());
        }
    }

    private void launch(AppEntry app) {
        Intent intent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(intent);
            DockHistory.record(this, app.pkg);
        }
        catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "无法打开“" + app.label + "”", Toast.LENGTH_SHORT).show();
        }
    }

    private void showMenu(AppEntry app,View card) {
        if (actions!=null || isFinishing() || isDestroyed()) return;
        actions=AppActionMenu.open(this,card,app.pkg,BuiltinAppIcons.friendlyName(app.pkg,app.label),
                accent,()->showTab(selectedTab),()->actions=null);
    }

    private void styleTab(LinearLayout tab, boolean focused) {
        boolean active=tab.getTag().equals(selectedTab);
        ((TextView) tab.getChildAt(0)).setTextColor(focused ? PosterStyle.INK : active ? Color.WHITE : 0xffd1dced);
        ((TextView) tab.getChildAt(1)).setTextColor(focused ? 0xff475670 : 0xffaebed5);
        tab.setBackground(focused ? new PosterRibbon(PosterRibbon.PAPER,accent)
                : active ? new PosterRibbon(0x20ffffff,accent) : null);
    }

    private TextView text(String value, int size, int color) {
        TextView view=new TextView(this);
        view.setText(value);
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,px(size));
        view.setTypeface(getResources().getFont(R.font.outfit_medium));
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        return view;
    }

    private int px(int units) {
        android.util.DisplayMetrics metrics=getResources().getDisplayMetrics();
        return Math.round(units*Math.min(metrics.widthPixels/1920f,metrics.heightPixels/1080f));
    }

    static final class AppEntry {
        final String pkg;
        final ComponentName component;
        final String label;
        String category;
        AppEntry(String pkg, ComponentName component, String label) {
            this.pkg = pkg;
            this.component = component;
            this.label = label;
        }
    }
}
