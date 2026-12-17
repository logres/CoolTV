package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/** Shared tvOS-like surfaces for launcher-owned screens and dialogs. */
final class TvStyle {
    static final int TEXT = 0xfff5f5f7;
    static final int TEXT_MUTED = 0xffaeb0b6;
    static final int FOCUS = 0xfff5f5f7;
    static final int PANEL = 0xee1c1d22;

    private TvStyle() { }

    static AlertDialog.Builder dialog(Context context) {
        return new TvSheet.Builder(context);
    }

    /** Places an activity's content over the current launcher wallpaper and a quiet cinematic scrim. */
    static FrameLayout wallpaperStage(Activity activity, boolean soft) {
        FrameLayout stage = new FrameLayout(activity);
        stage.setBackgroundColor(0xff171719);
        Config config = Config.load(activity);
        if (config.wallpaper != null && config.wallpaper.isFile()) {
            ImageView wallpaper = new ImageView(activity);
            wallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(config.wallpaper.getPath(), bounds);
            bounds.inSampleSize = 1;
            int targetWidth = Math.max(1280, activity.getResources().getDisplayMetrics().widthPixels);
            int targetHeight = Math.max(720, activity.getResources().getDisplayMetrics().heightPixels);
            if (soft) { targetWidth = 448; targetHeight = 252; }
            while (bounds.outWidth / bounds.inSampleSize > targetWidth * 2
                    || bounds.outHeight / bounds.inSampleSize > targetHeight * 2) bounds.inSampleSize *= 2;
            bounds.inJustDecodeBounds = false;
            Bitmap bitmap = BitmapFactory.decodeFile(config.wallpaper.getPath(), bounds);
            if (bitmap != null) wallpaper.setImageBitmap(bitmap);
            stage.addView(wallpaper, new FrameLayout.LayoutParams(-1, -1));
        }
        return stage;
    }

    static void setAppShelf(Activity activity, View content) {
        FrameLayout stage = wallpaperStage(activity,true);
        View shade = new View(activity);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xf0081221,0xd5091529,0xbf081125}));
        stage.addView(shade, new FrameLayout.LayoutParams(-1,-1));
        stage.addView(content, new FrameLayout.LayoutParams(-1,-1));
        activity.setContentView(stage);
    }

    static void setWallpaperContent(Activity activity, View content) {
        FrameLayout stage = wallpaperStage(activity,false);
        View scrim = new View(activity);
        scrim.setBackgroundColor(0x8809090b);
        stage.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams panel = new FrameLayout.LayoutParams(-1, -1);
        int margin = dp(activity, 18);
        panel.setMargins(margin, margin, margin, margin);
        content.setBackground(rounded(PANEL, 28, activity));
        stage.addView(content, panel);
        activity.setContentView(stage);
    }

    static StateListDrawable focusBackground(Context context, int radiusDp) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, rounded(0x08ffffff, radiusDp, context));
        states.addState(new int[]{android.R.attr.state_pressed}, rounded(0xffd8d8dc, radiusDp, context));
        states.addState(new int[]{android.R.attr.state_focused}, rounded(0xfff5f5f7, radiusDp, context));
        states.addState(new int[]{android.R.attr.state_selected}, rounded(0xfff5f5f7, radiusDp, context));
        states.addState(new int[]{}, rounded(0x12ffffff, radiusDp, context));
        return states;
    }

    static void styleFocusable(View view) {
        view.setOnFocusChangeListener((v, focused) -> {
            v.animate().scaleX(focused ? 1.045f : 1f).scaleY(focused ? 1.045f : 1f)
                    .setDuration(focused ? 140 : 100).start();
            if (v instanceof TextView) ((TextView) v).setTextColor(focused ? 0xff171719 : TEXT);
            v.setElevation(focused ? dp(v.getContext(), 12) : 0);
        });
    }

    /** Call after show(); gives native AlertDialogs the same glass surface and remote focus treatment. */
    static void styleDialog(AlertDialog dialog) {
        if (dialog instanceof TvSheet) return;
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(0.58f);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        View decor = window.getDecorView();
        int parentPanelId = dialog.getContext().getResources().getIdentifier("parentPanel", "id", "android");
        View panel = parentPanelId == 0 ? null : decor.findViewById(parentPanelId);
        if (panel == null) panel = decor.findViewById(android.R.id.content);
        if (panel != null) {
            panel.setBackground(rounded(0xf0111a27, 24, dialog.getContext()));
            panel.setPadding(dp(dialog.getContext(), 12), dp(dialog.getContext(), 8),
                    dp(dialog.getContext(), 12), dp(dialog.getContext(), 8));
        }
        int[] buttons = {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE};
        for (int which : buttons) {
            Button button = dialog.getButton(which);
            if (button == null) continue;
            button.setTextColor(TEXT);
            button.setAllCaps(false);
            button.setBackground(focusBackground(dialog.getContext(), 18));
            button.setPadding(dp(dialog.getContext(), 18), 0, dp(dialog.getContext(), 18), 0);
            styleFocusable(button);
        }
    }

    static GradientDrawable rounded(int color, int radiusDp, Context context) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radiusDp));
        // Quiet surfaces; focus is expressed by fill, not nested outlines.
        return shape;
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
