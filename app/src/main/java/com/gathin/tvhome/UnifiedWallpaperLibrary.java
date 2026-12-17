package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/** The gallery presents each subscribed work once. Preset membership belongs to its editor. */
final class UnifiedWallpaperLibrary {
    private static final int BG = 0xff0e1829, PANEL = 0xff1d2b41, TEXT = 0xffeef4fc, MUTED = 0xffb9c9df, FOCUS = PosterRibbon.PAPER;
    private static final String PREFS="wallpaper_library";
    static final String ANCHOR="wallpaper_gallery_anchor";
    private WallpaperFeed.Item anchor;
    private final WallpaperLibraryActivity activity;
    private final ThreadPoolExecutor thumbs=(ThreadPoolExecutor)Executors.newFixedThreadPool(2);
    private final List<Entry> visibleEntries=new ArrayList<>();
    private LinearLayout rail;
    private RecyclerView grid;
    private GridLayoutManager layout;
    private CardAdapter adapter;
    private TextView title, status;
    private String cloudFilter, collection="", focusedKey;
    private int scrollY, scrollPosition, generation, focusRequest;
    private GallerySources manager;
    private String sourceKey,sourceName="全部",savedKey,savedFilter,savedCollection;
    private int sourceCategory=-1,savedY,savedPosition;
    private boolean showing, removedOnly;
    private String previousKey;
    private int previousPosition, previousY, afterChange=-1;
    private GalleryPreview preview;

    static final class Entry {
        final WallpaperWorks.Work work;
        final WallpaperFeed.Item spec;
        final String key,title;
        final File file;
        final boolean video;
        Entry(WallpaperWorks.Work work,WallpaperFeed.Item item,File file) {
            this.work=work;
            this.spec=item;
            this.key="cloud:"+work.id;
            this.title=item.label();
            this.file=file;
            this.video=item.video();
        }
    }

    UnifiedWallpaperLibrary(WallpaperLibraryActivity activity) {
        this.activity=activity;
        cloudFilter=WallpaperSubscription.prefs(activity).getString("cloudFilter","all");
        cloudFilter=CLOUD_TYPES[cloudIndex()];
    }

    boolean isShowing() { return showing && !activity.isFinishing() && !activity.isDestroyed(); }
    void pausePreview() {
        if (showing) remember();
        if (preview!=null) preview.hostPaused();
    }
    void resumePreview() { if (preview!=null) preview.hostResumed(); }
    void hide() {
        if(!showing) return;
        showing=false;
        ++generation; ++focusRequest;
        if (manager!=null) { manager.close(); manager=null; }
        if (preview!=null) { preview.dismiss(); preview=null; }
        grid.setAdapter(null);
    }
    void close() { hide(); thumbs.shutdownNow(); }
    void refresh() { if (isShowing()) { remember(); render(); refreshSources(); } }
    void refreshSources() { if (manager!=null) manager.refresh(); }

    void openSubscription() {
        if (showing) { refresh(); return; }
        showing=true;
        scrollY=prefs().getInt("unified_scroll_cloud_all",0);
        scrollPosition=prefs().getInt("unified_position_cloud_all",0);
        focusedKey=prefs().getString("unified_card_cloud_all",null);
        String path=activity.getIntent().getStringExtra(ANCHOR);
        if(path!=null) {
            anchor=WallpaperSubscription.localItem(activity,new File(path));
            if(anchor!=null) {
                focusedKey="cloud:"+anchor.workId();
                // Open the exact edition without modifying the saved gallery filter or preferred edition.
                cloudFilter="all";
            }
        }
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        title=text("",19);
        title.setTypeface(activity.getResources().getFont(R.font.outfit_medium),Typeface.BOLD);
        status=text("",17);
        status.setTextColor(MUTED);
        rail=WallpaperLibraryRail.create(activity,title,status,this::showFilters);
        rail.findViewWithTag("rail-removed").setOnClickListener(v -> showRemoved(!removedOnly));
        for (int i=0;i<rail.getChildCount();i++) {
            View cell=rail.getChildAt(i);
            if (!(cell instanceof Button)) continue;
            cell.setOnKeyListener((v,key,event) -> {
                if (key!=KeyEvent.KEYCODE_DPAD_DOWN) return false;
                if (event.getAction()==KeyEvent.ACTION_DOWN) restoreFocus();
                return true;
            });
        }
        root.addView(rail,new LinearLayout.LayoutParams(-1,dp(60)));
        grid=new RecyclerView(activity);
        layout=new GridLayoutManager(activity,4);
        grid.setLayoutManager(layout);
        grid.setItemAnimator(null);
        grid.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        grid.setItemViewCacheSize(5);
        grid.setClipToPadding(true);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter=new CardAdapter();
        grid.setAdapter(adapter);
        root.addView(grid,new LinearLayout.LayoutParams(-1,0,1));
        activity.setContentView(root);
        render();
        checkCloud();
    }

    private void remember() {
        if (layout==null || visibleEntries.isEmpty() || removedOnly) return;
        scrollPosition=Math.max(0,layout.findFirstVisibleItemPosition());
        View first=layout.findViewByPosition(scrollPosition);
        scrollY=first==null?0:first.getTop()-grid.getPaddingTop();
        if (sourceKey!=null) return;
        prefs().edit().putInt("unified_scroll_cloud_all",scrollY)
                .putInt("unified_position_cloud_all",scrollPosition)
                .putString("unified_card_cloud_all",focusedKey).apply();
    }

    boolean backFromRemoved() {
        if (!removedOnly || preview!=null || !isShowing()) return false;
        showRemoved(false);
        return true;
    }

    private void showRemoved(boolean removed) {
        if (removed==removedOnly) return;
        if (removed) {
            remember();
            previousKey=focusedKey;
            previousPosition=scrollPosition; previousY=scrollY;
            focusedKey=null; scrollY=scrollPosition=0;
        } else {
            focusedKey=previousKey;
            scrollPosition=previousPosition; scrollY=previousY;
        }
        removedOnly=removed;
        afterChange=-1;
        render();
    }

    private void render() {
        if (!isShowing()) return;
        int inset=Math.max(0,(activity.getResources().getDisplayMetrics().widthPixels-4*(cardWidth()+dp(8)))/2);
        grid.setPadding(inset,dp(7),inset,dp(7));
        ++generation; ++focusRequest;
        visibleEntries.clear();
        File folder=WallpaperSubscription.directory(activity);
        java.util.Set<String> hidden=LocalWallpapers.removed(activity);
        List<WallpaperWorks.Work> works=WallpaperSubscription.visibleWorks(activity,hidden,removedOnly);
        if (removedOnly && works.isEmpty()) { showRemoved(false); return; }
        if (folder!=null) for (WallpaperWorks.Work work:works) {
            if (!removedOnly && sourceKey!=null && !sourceKey.equals(GallerySources.key(work.selected))) continue;
            WallpaperFeed.Item item=removedOnly?work.selected:work.matching(cloudFilter);
            if(!removedOnly && anchor!=null && work.id.equals(anchor.workId()) && "all".equals(cloudFilter)) {
                for(WallpaperFeed.Item version:work.variants) if(anchor.same(version)) { item=version; break; }
            }
            if(item==null || !removedOnly && !collection.isEmpty() && !collection.equals(item.collection)) continue;
            try {
                File file=item.local(folder);
                visibleEntries.add(new Entry(work,item,file));
            } catch (Exception ignored) { }
        }
        Button filter=rail.findViewWithTag("rail-filter");
        Button removed=rail.findViewWithTag("rail-removed");
        removed.setVisibility(removedOnly || !hidden.isEmpty() &&
                !WallpaperSubscription.visibleWorks(activity,hidden,true).isEmpty() ? View.VISIBLE : View.GONE);
        removed.setText(removedOnly?"图库":"已移除");
        updateSourceRail();
        filter.setVisibility(removedOnly?View.GONE:View.VISIBLE);
        if (afterChange>=0 && !visibleEntries.isEmpty())
            focusedKey=visibleEntries.get(Math.min(afterChange,visibleEntries.size()-1)).key;
        afterChange=-1;
        boolean scoped=sourceKey!=null || !collection.isEmpty() || cloudIndex()!=0;
        filter.setSelected(scoped);
        filter.setText(cloudIndex()==0 ? scoped?"已筛选":"筛选" : WallpaperMenus.MEDIA[cloudIndex()]);
        title.setText(visibleEntries.isEmpty()?scoped?"没有匹配的壁纸":"暂无壁纸":"");
        updateCloudSummary();
        adapter.notifyDataSetChanged();
        if(visibleEntries.isEmpty()) rail.findViewWithTag(scoped?"rail-filter":"rail-sources").requestFocus();
        else if(preview==null) restoreFocus();
    }

    private void openPreview(Entry entry,ImageView cover) {
        if(preview!=null || !isShowing()) return;
        remember();
        int start=visibleEntries.indexOf(entry);
        if(start<0) return;
        // Keep the filtered order stable while a subscription refresh can rebuild the grid.
        GalleryPreview viewer=new GalleryPreview(activity,new ArrayList<>(visibleEntries),start,cover,removedOnly);
        preview=viewer;
        viewer.setOnDismissListener(d -> {
            if(preview!=viewer) return;
            preview=null;
            if(!isShowing()) return;
            focusedKey=viewer.currentEntry().key;
            int target=findFocused();
            if(target<0) {
                target=viewer.position();
                if(!visibleEntries.isEmpty()) focusedKey=visibleEntries.get(Math.min(target,visibleEntries.size()-1)).key;
            }
            if (viewer.changed()) {
                afterChange=target;
                activity.galleryChanged();
                render();
            } else restoreFocus();
        });
        viewer.show();
    }

    private static final String[] CLOUD_TYPES = {"all", "image", "video", "sound"};
    private int cloudIndex() {
        for (int i = 0; i < CLOUD_TYPES.length; i++) if (CLOUD_TYPES[i].equals(cloudFilter)) return i;
        return 0;
    }
    private void setCloudFilter(String value) {
        cloudFilter = value;
        if(sourceKey==null) WallpaperSubscription.prefs(activity).edit().putString("cloudFilter", value).apply();

    }
    static String formatBytes(long n) {
        if (n >= 1073741824L) return String.format(java.util.Locale.ROOT,"%.2f GiB",n / 1073741824d);
        if (n >= 1048576L) return String.format(java.util.Locale.ROOT,"%.1f MiB",n / 1048576d);
        return Math.round(n / 1024d) + " KiB";
    }

    private void pickCollection(WallpaperSheet sheet) {
        List<String> options = new ArrayList<>();
        options.add("全部作品集");
        for (WallpaperWorks.Work work : WallpaperSubscription.works(activity)) {
            if (sourceKey!=null && !sourceKey.equals(GallerySources.key(work.selected))) continue;
            String group = work.selected.collection;
            if (!group.isEmpty() && !options.contains(group)) options.add(group);
        }
        int active = Math.max(0,options.indexOf(collection));
        sheet.push(WallpaperMenus.choose("作品集","folder",options.toArray(new String[0]),active),which -> {
            sheet.leave();
            String next = which == 0 ? "" : options.get(which);
            if (!next.equals(collection)) {
                collection = next;

                render();
            } else restoreFocus();
        });
    }
    private void updateCloudSummary() {
        String position=String.valueOf(visibleEntries.size());
        for(int i=0;i<visibleEntries.size();i++) if(visibleEntries.get(i).key.equals(focusedKey)) {
            position=(i+1)+" / "+visibleEntries.size();
            break;
        }
        status.setText(position);
        status.setContentDescription(collection.isEmpty()?position:collection+"，"+position);
    }

    private void checkCloud() {
        if (!WallpaperSubscription.connected(activity)) return;
        String index = WallpaperSubscription.prefs(activity).getString("index","[]");
        Runnable changed = () -> {
            if (!isShowing()) return;
            // A no-change sync must not clear twelve visible covers or steal focus from the current tab.
            if (index.equals(WallpaperSubscription.prefs(activity).getString("index","[]"))) {
                updateCloudSummary();
                return;
            }
            View onRail = rail.findFocus();
            refresh();
            if (onRail != null && onRail.isShown()) {
                ++focusRequest;
                onRail.requestFocus();
            }
        };
        WallpaperSubscription.requestAll(activity,false,ok -> changed.run());
        if (WallpaperSubscription.busy()) updateCloudSummary();
    }

    void renameSource(String key,String name) {
        if (!key.equals(sourceKey)) return;
        sourceName=name;
        updateSourceRail();
    }

    private void updateSourceRail() {
        boolean scoped=!removedOnly && sourceKey!=null;
        TextView brand=rail.findViewWithTag("rail-title");
        brand.setText(removedOnly?"已移除":scoped?"图库  ›  "+sourceName:"图库");
        Button source=rail.findViewWithTag("rail-sources");
        source.setText(scoped?"全部壁纸":"来源");
        source.getLayoutParams().width=dp(scoped?98:76);
        source.setOnClickListener(v->{
            if (!scoped) { activity.showSources(); return; }
            sourceCategory=-1;
            savedFilter="all"; savedCollection="";
            backFromSource();
        });
    }

    void sources() { sources(-1,null); }

    private void sources(int category,String preferred) {
        if (manager!=null && manager.showing()) return;
        manager=new GallerySources(activity,this);
        manager.open(category,preferred);
    }

    void viewSource(GallerySources.Group group,int category) {
        if (removedOnly) showRemoved(false);
        if (group==null) {
            sourceCategory=-1;
            if (!backFromSource()) restoreFocus();
            return;
        }
        if (sourceKey==null) {
            remember();
            savedKey=focusedKey; savedY=scrollY; savedPosition=scrollPosition;
            savedFilter=cloudFilter; savedCollection=collection;
        }
        sourceCategory=category;
        sourceKey=group.id; sourceName=group.title;
        if (category>=0) { cloudFilter="all"; collection=""; }
        focusedKey=null; scrollY=scrollPosition=0; afterChange=-1;
        render();
    }

    boolean backFromSource() {
        if (sourceKey==null || preview!=null || !isShowing()) return false;
        int category=sourceCategory;
        String key=sourceKey;
        sourceKey=null; sourceName="全部"; sourceCategory=-1;
        focusedKey=savedKey; scrollY=savedY; scrollPosition=savedPosition;
        cloudFilter=savedFilter; collection=savedCollection; afterChange=-1;
        render();
        if (category>=0) sources(category,key);
        return true;
    }

    private void pickSource(WallpaperSheet sheet) {
        List<GallerySources.Group> items=new ArrayList<>();
        List<String> titles=new ArrayList<>();
        titles.add("全部来源");
        int selected=0;
        for (GallerySources.Group group:GallerySources.groups(activity)) if (group.count>0) {
            items.add(group);
            titles.add(group.title+"    "+group.count+" 件");
            if (group.id.equals(sourceKey)) selected=items.size();
        }
        sheet.push(WallpaperMenus.choose("来源","folder",titles.toArray(new String[0]),selected),which->{
            sheet.leave();
            viewSource(which==0?null:items.get(which-1),-1);
        });
    }

    void importing(boolean running) {
        Button add=rail.findViewWithTag("rail-sources");
        add.setText(running?"导入中":"来源");
        if (running || !isShowing()) return;
        cloudFilter="all"; collection=""; removedOnly=false; anchor=null; sourceKey=null; sourceName="全部"; sourceCategory=-1;
        render();
    }

    private final class CardHolder extends RecyclerView.ViewHolder {
        final FrameLayout card;
        final ImageView image;
        final WallpaperBadges flags;
        Entry entry;
        Object token;
        Future<?> pending;
        CardHolder(FrameLayout root) {
            super(root); card = root;
            card.setPadding(dp(3), dp(3), dp(3), dp(3)); card.setId(View.generateViewId());
            card.setFocusable(true); card.setClickable(true); card.setBackground(focusBackground());
            card.setClipToOutline(true);
            image = new ImageView(activity); image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackground(TvStyle.rounded(PANEL, 8, activity)); image.setClipToOutline(true);
            card.addView(image, new FrameLayout.LayoutParams(-1, -1));
            flags = WallpaperBadges.attach(card);
            card.setOnFocusChangeListener((v, focused) -> {
                float scale=focused?1.014f:1f;
                v.animate().cancel();
                if(EdgeMotion.allowed(v))
                    v.animate().scaleX(scale).scaleY(scale).setDuration(focused?104:82).start();
                else { v.setScaleX(scale); v.setScaleY(scale); }
                updateLabel();
            });
            card.setOnClickListener(v -> {
                Entry e = entry; if (e == null) return; focusedKey = e.key;
                openPreview(e,image);
            });
            card.setOnKeyListener((v, key, event) -> {
                int index = getBindingAdapterPosition();
                if (index == RecyclerView.NO_POSITION || entry == null) return false;
                boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
                if (key==KeyEvent.KEYCODE_DPAD_LEFT && index%4==0) return true;
                if (key==KeyEvent.KEYCODE_DPAD_UP && index<4) {
                    if (down) {
                        remember(); ++focusRequest;
                        rail.findViewWithTag(index<2 ? "rail-sources" : (removedOnly?"rail-removed":"rail-filter")).requestFocus();
                    }
                    return true;
                }
                int target;
                if (key == KeyEvent.KEYCODE_DPAD_LEFT) target = index - 1;
                else if (key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (index % 4 == 3 || index + 1 >= visibleEntries.size()) return true;
                    target = index + 1;
                } else if (key == KeyEvent.KEYCODE_DPAD_UP) target = index - 4;
                else if (key == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if ((index/4+1)*4 >= visibleEntries.size()) return true;
                    target = Math.min(index+4,visibleEntries.size()-1);
                } else return false;
                if (down) {
                    int request = ++focusRequest;
                    View card = layout.findViewByPosition(target);
                    if (card != null) card.requestFocus();
                    else { layout.scrollToPosition(target); focusCard(target, generation, request, 0); }
                }
                return true;
            });
        }
        void clear() {
            token = null;
            card.animate().cancel();
            float scale=card.hasFocus()?1.014f:1;
            card.setScaleX(scale); card.setScaleY(scale);
            if (pending != null) { pending.cancel(true); pending = null; }
            thumbs.purge(); image.setTag(null); image.setImageDrawable(null);
            entry = null; card.setTag(null);
        }
        void updateLabel() {
            if (entry == null) return;
            if (card.hasFocus() && preview==null) {
                focusedKey=entry.key;
                updateCloudSummary();
                String caption = entry.title;
                if (entry.spec.width > 0 && entry.spec.height > 0) {
                    String dimensions = entry.spec.width + " × " + entry.spec.height;
                    if (entry.video && entry.spec.fps > 0) dimensions += "    " + entry.spec.fps + " fps";
                    android.text.SpannableStringBuilder line = new android.text.SpannableStringBuilder(caption);
                    line.append("    ").append(dimensions,new android.text.style.ForegroundColorSpan(MUTED),
                            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    line.setSpan(new android.text.style.RelativeSizeSpan(.85f),caption.length(),line.length(),
                            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    title.setText(line);
                } else title.setText(caption);
            }
            card.setContentDescription(entry.title+flags.description());
        }
    }
    private final class CardAdapter extends RecyclerView.Adapter<CardHolder> {
        private final Map<String, Long> ids = new LinkedHashMap<>();
        private long nextId;
        CardAdapter() { setHasStableIds(true); }
        @Override public long getItemId(int position) {
            String key = visibleEntries.get(position).key; Long id = ids.get(key);
            if (id == null) { id = nextId++; ids.put(key, id); } return id;
        }
        @Override public int getItemCount() { return visibleEntries.size(); }
        @Override public CardHolder onCreateViewHolder(ViewGroup parent, int type) { return new CardHolder(new FrameLayout(activity)); }
        @Override public void onBindViewHolder(CardHolder holder, int position) {
            holder.clear(); Entry entry = visibleEntries.get(position); holder.entry = entry;
            holder.token = new Object(); holder.card.setTag(entry.key);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(cardWidth(), cardHeight());
            lp.setMargins(dp(4), dp(4), dp(4), dp(4)); holder.card.setLayoutParams(lp);
            holder.flags.bind(false,entry.video,false,entry.work.variants.size());
            holder.updateLabel(); loadThumb(entry, holder, generation);
        }
        @Override public void onViewRecycled(CardHolder holder) { holder.clear(); }
    }

    private void loadThumb(Entry entry, CardHolder holder, int request) {
        if (thumbs.isShutdown()) return;
        String version = entry.file == null ? null : WallpaperThumbnailCache.key(entry.file,null);
        if (version==null || !version.startsWith("local-v1:")) return;
        Bitmap cached = WallpaperFrames.peek(version);
        if (cached != null) { holder.image.setImageBitmap(cached); return; }
        Object token = holder.token; String key = entry.key;
        holder.pending = thumbs.submit(() -> {
            Bitmap ready = WallpaperFrames.cover(activity, entry.file, entry.video);
            activity.runOnUiThread(() -> {
                if (request == generation && holder.token == token && holder.entry != null && key.equals(holder.entry.key) && isShowing()) {
                    if (ready != null) holder.image.setImageBitmap(ready);
                }
            });
        });
    }
    private int findFocused() {
        for(int i=0;i<visibleEntries.size();i++) if(visibleEntries.get(i).key.equals(focusedKey)) return i;
        return -1;
    }

    private void restoreFocus() {
        if (!isShowing() || grid == null || visibleEntries.isEmpty()) return;
        int target=Math.max(0,findFocused());
        int first=Math.min(scrollPosition,visibleEntries.size()-1);
        int rows=Math.max(1,(grid.getHeight()-grid.getPaddingTop()-grid.getPaddingBottom())/
                Math.max(1,cardHeight()+dp(8)));
        // Preserve the viewport for the same row. Jump once for a distant full-screen selection.
        if (target/4<first/4 || target/4>=first/4+rows && layout.findViewByPosition(target)==null) {
            first=Math.max(0,(target/4-rows/2)*4);
            scrollY=0;
        }
        layout.scrollToPositionWithOffset(first,scrollY);
        focusCard(target,generation,++focusRequest,0);
    }

    private void focusCard(int target, int request, int focus, int attempt) {
        grid.postOnAnimation(() -> {
            if (request != generation || focus != focusRequest || !isShowing() || preview!=null) return;
            // The previous holder can still occupy this position during a collection
            // change. Requesting focus on it would send D-pad navigation back to the rail.
            if (target < 0 || target >= visibleEntries.size()) return;
            View card = layout.findViewByPosition(target);
            boolean settled = !grid.isComputingLayout() && !grid.hasPendingAdapterUpdates()
                    && !grid.isLayoutRequested() && card != null
                    && visibleEntries.get(target).key.equals(card.getTag());
            if (settled && card.requestFocus()) return;
            if (attempt == 2) layout.scrollToPosition(target);
            if (attempt < 10) focusCard(target, request, focus, attempt + 1);
        });
    }
    private int cardWidth() { return (activity.getResources().getDisplayMetrics().widthPixels-dp(76))/4; }
    private int cardHeight() { return Math.round(cardWidth()*9f/16f); }
    void showFilters() {
        int current=cloudIndex();
        WallpaperSheet sheet=new WallpaperSheet(activity,null);
        sheet.page(WallpaperMenus.filter(current,collection,sourceName),null,which -> {
            if (which==4) { pickCollection(sheet); return; }
            if (which==5) { pickSource(sheet); return; }
            sheet.leave();
            if(which==current) { restoreFocus(); return; }
            setCloudFilter(CLOUD_TYPES[which]);
            render();
        });
        sheet.show();
    }
    private android.content.SharedPreferences prefs() { return activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
    private TextView text(String value, int size) { TextView t = new TextView(activity); t.setText(value); t.setTextSize(size); t.setTextColor(TEXT); t.setGravity(Gravity.CENTER_VERTICAL); return t; }
    private StateListDrawable focusBackground() {
        StateListDrawable states = new StateListDrawable(); states.addState(new int[]{android.R.attr.state_window_focused,android.R.attr.state_focused}, panel(FOCUS, FOCUS));
        states.addState(new int[]{android.R.attr.state_selected}, panel(0xff306692, 0xff7abbf0)); states.addState(new int[]{}, panel(Color.TRANSPARENT, Color.TRANSPARENT)); return states;
    }
    private GradientDrawable panel(int color, int border) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(9)); d.setStroke(dp(2), border); return d;
    }
}
