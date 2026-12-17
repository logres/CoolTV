package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import androidx.core.graphics.PathParser;
import java.util.HashMap;
import java.util.Map;

/** Vector icons and type shared by the launcher, the position picker and the film strip. */
final class PosterPaint {
    static final int WHITE = PosterStyle.WHITE, INK = PosterStyle.INK;
    final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    final TextPaint letters = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Typeface regular, medium, bold;
    private final Map<String, Path> paths = new HashMap<>();
    private final Path ribbon = new Path();
    private LinearGradient edgeShade;

    /** Same 1920 × 1080 edge in the wallpaper chooser and both quick-settings hosts. */
    void edge(Canvas c, boolean right) {
        if (edgeShade == null) edgeShade = new LinearGradient(0,0,1150,108,
                new int[]{0xfc081224,0xf50a172b,0xe30b192e,0xb00b182b,0x420e1a2e,0x000e1a2e},
                new float[]{0,.28f,.52f,.625f,.8f,1}, Shader.TileMode.CLAMP);
        c.save();
        if (right) { c.translate(1920,0); c.scale(-1,1); }
        fill(WHITE);
        brush.setShader(edgeShade);
        c.drawRect(0,0,1280,1080,brush);
        brush.setShader(null);
        c.restore();
    }

    PosterPaint(Context context) {
        regular = context.getResources().getFont(R.font.outfit_regular);
        medium = context.getResources().getFont(R.font.outfit_medium);
        bold = Typeface.create(medium, Typeface.BOLD);
        brush.setStrokeJoin(Paint.Join.ROUND);
        brush.setStrokeCap(Paint.Cap.ROUND);
        add("screen", "M3,9V3H9 M15,3H21V9 M21,15V21H15 M9,21H3V15");
        add("layout", "M8,2.5H5Q2,2.5 2,5.5V18.5Q2,21.5 5,21.5H19Q22,21.5 22,18.5V5.5Q22,2.5 19,2.5Z M10,3V21 M2,12H10");
        add("gallery", "M5,3H19Q22,3 22,6V18Q22,21 19,21H5Q2,21 2,18V6Q2,3 5,3Z M2,17L7,12L11,16L17,10L22,15 M10,8A2,2 0,1 1,6 8A2,2 0,1 1,10 8");
        add("live", "M3,4 H21 Q22,4 22,6 V16 Q22,18 20,18 H4 Q2,18 2,16 V6 Q2,4 3,4 Z M7,21 H17 M10,8 L15,11 L10,14 Z");
        add("gamepad", "M7,5 H17 Q20,5 21,10 L22,16 C23,21 20,22 17,18 L15,16 H9 L7,18 C4,22 1,21 2,16 L3,10 Q4,5 7,5 Z M5.5,11 H10 M7.75,8.75 V13.25 M15,12 H15.3 M17.3,9.5 H17.6");
        add("bag", "M4,7 H20 L21,19 Q21,21 19,21 H5 Q3,21 3,19 Z M8,9 V6 A4,4 0,0 1,16 6 V9 M9,14 Q12,17 15,14");
        add("music", "M21,12 A9,9 0,1 1,3 12 A9,9 0,1 1,21 12 M13,14 V7 L17,8 M13,14 A2.5,2 0,1 1,8 14 A2.5,2 0,1 1,13 14");
        add("bili", "M8,2L11,5 M16,2L13,5 M6,5H18Q22,5 22,9V17Q22,21 18,21H6Q2,21 2,17V9Q2,5 6,5Z M8,11V13 M16,11V13 M10,16Q12,17.4 14,16");
        add("ani", "M10,4Q12,0 14,4L21,17Q23,23 17,21L5.5,11 M18.5,11L7,21Q1,23 3,17L10,4 M9,8L12,11L15,8");
        add("tube", "M7,4H17Q23,4 23,10V14Q23,20 17,20H7Q1,20 1,14V10Q1,4 7,4Z");
        add("play", "M9.5,7.5L17,12L9.5,16.5Z");
        add("left", "M15,4L7,12L15,20");
        add("right", "M9,4L17,12L9,20");
        add("close", "M5,5L19,19 M5,19L19,5");
        add("tick", "M3,12L9,18L21,5");
        add("swap","M3,7H20L16,3 M21,17H4L8,21");
        add("forward","M4,6H20 M16,2L20,6L16,10 M4,17H20 M16,13L20,17L16,21");
        add("shuffle","M3,6H5C11,6 12,18 18,18H21 M18,15L21,18L18,21 M3,18H5Q7,18 10,14 M14,9Q16,6 18,6H21 M18,3L21,6L18,9");
        add("hand","M7,13V6Q7,4 8.5,4Q10,4 10,6V10V4Q10,2 11.6,2Q13.2,2 13.2,4V10V5Q13.2,3 14.8,3Q16.4,3 16.4,5V11V8Q16.4,6 18,6Q19.6,6 19.6,8V14Q19.6,22 13,22Q9,22 6,18L3,13Q2,10 5,11Z");
        add("pin","M8,3H16L15,5V10L19,14V16H5V14L9,10V5Z M12,16V22");
        add("stack", "M2,8L12,2L22,8L12,14Z M2,12L12,18L22,12 M2,16L12,22L22,16");
        add("back", "M10,5L3,12L10,19 M3,12H13Q21,12 21,20");
        add("soundScreen","M2,8 V3 H7 M17,3 H22 V8 M2,16 V21 H7 M17,21 H22 V16 M5,10 H8 L12,7 V17 L8,14 H5 Z M15,10 Q18,12 15,14 M17.5,8 Q22,12 17.5,16");
        add("sound", "M2,9H6L11,4V20L6,15H2Z M15,8Q19,12 15,16 M18,4Q25,12 18,20");
        add("sun", "M17,12A5,5 0,1 0,7 12A5,5 0,1 0,17 12 M12,2V4 M12,20V22 M2,12H4 M20,12H22 M5,5L6.4,6.4 M17.6,17.6L19,19 M5,19L6.4,17.6 M17.6,6.4L19,5");
        add("moonlight", "M21,14A9.5,9.5 0,1 1,10 3A9.5,9.5 0,0 0,21 14Z");
        add("gear", "M9,4L10,2H14L15,4L17,5L20,5L22,9L20,11V13L22,15L20,19H17L15,20L14,22H10L9,20L7,19H4L2,15L4,13V11L2,9L4,5H7Z M15.5,12A3.5,3.5 0,1 1,8.5 12A3.5,3.5 0,1 1,15.5 12");
        add("cloud", "M7,19H17Q22,19 22,14Q22,9.5 17.8,9.2A6.4,6.4 0,0 0,5.6 8.6Q1.8,9.7 1.8,14Q1.8,19 7,19Z M9,13L11,15L15.5,10.5");
        add("compass", "M22,12A10,10 0,1 1,2 12A10,10 0,1 1,22 12 M16.5,7.5L13.6,13.6L7.5,16.5L10.4,10.4Z");
        add("star", "M12,2L15.2,8.4L22.2,9.5L17.1,14.4L18.3,21.5L12,18.2L5.7,21.5L6.9,14.4L1.8,9.5L8.8,8.4Z");
        add("cycle", "M2.5,10V9Q2.5,5.5 6,5.5H20 M16.5,2L20,5.5L16.5,9 M21.5,14V15Q21.5,18.5 18,18.5H4 M7.5,15L4,18.5L7.5,22");
        add("muted", "M2,9H6L11,4V20L6,15H2Z M15.5,9L21.5,15 M21.5,9L15.5,15");
        add("clock", "M22,12A10,10 0,1 1,2 12A10,10 0,1 1,22 12 M12,6V12L16,14.5");
        add("start", "M22,12A10,10 0,1 1,2 12A10,10 0,1 1,22 12 M10,7.5L17,12L10,16.5Z");
        add("stop", "M22,12A10,10 0,1 1,2 12A10,10 0,1 1,22 12 M9,9H15V15H9Z");
        add("rename", "M4,15L16,3L21,8L9,20L3,21Z M13,6L18,11 M14,21H21");
        add("plus", "M3,12H21 M12,3V21");
        add("remove", "M3,6H21 M9,6V3H15V6 M5,6L6.5,21H17.5L19,6 M10,10V17 M14,10V17");
        add("filters", "M3,6H8 M13,6H21 M8,6A2.5,2.5 0,1 1,13 6A2.5,2.5 0,1 1,8 6 M3,17H12 M17,17H21 M12,17A2.5,2.5 0,1 1,17 17A2.5,2.5 0,1 1,12 17");
        add("folder","M3,6 Q3,4 5,4 H10 L12,7 H19 Q21,7 21,9 V18 Q21,20 19,20 H5 Q3,20 3,18 Z");
        add("refresh","M21,5 V10 H16 M3,19 V14 H8 M20.5,10 A8.7,8.7 0,0 0,4 8 M3.5,14 A8.7,8.7 0,0 0,20 16");
        add("input","M3,7 V5 Q3,3 5,3 H19 Q21,3 21,5 V19 Q21,21 19,21 H5 Q3,21 3,19 V17 M2,12 H15 M10,7 L15,12 10,17");
        add("network","M2,8 Q12,0 22,8 M5.3,11.6 Q12,6 18.7,11.6 M8.5,15.1 Q12,12.1 15.5,15.1 M11,19 A1,1 0,1 0,13 19 A1,1 0,1 0,11 19");
        add("remote","M9,2 H15 Q17,2 17,4 V20 Q17,22 15,22 H9 Q7,22 7,20 V4 Q7,2 9,2 Z M10,8 A2,2 0,1 0,14 8 A2,2 0,1 0,10 8 M10,14 H14 M10,17 H14");
        add("order","M4,5 H20 M4,12 H16 M4,19 H13 M17,15 L20,18 17,21");
        add("up","M5,11 L12,4 19,11 M12,4 V21");
        add("down","M5,13 L12,20 19,13 M12,20 V3");
        add("search","M3,10 A7,7 0,1 1,17 10 A7,7 0,1 1,3 10 M15,15 L21,21");
    }

    private void add(String id, String data) { paths.put(id, PathParser.createPathFromPathData(data)); }

    void text(Canvas canvas, String value, float x, float cy, float size, int color, int weight,
              float maxWidth, boolean center, boolean shadow) {
        drawText(canvas,value,x,cy,size,color,weight,maxWidth,
                center ? Paint.Align.CENTER : Paint.Align.LEFT,shadow);
    }

    void textEnd(Canvas c, String value, float x, float cy, float size, int color, int weight, float maxWidth) {
        drawText(c,value,x,cy,size,color,weight,maxWidth,Paint.Align.RIGHT,false);
    }

    private void drawText(Canvas canvas, String value, float x, float cy, float size, int color, int weight,
                          float maxWidth, Paint.Align alignment, boolean shadow) {
        letters.setColor(color);
        letters.setTypeface(weight >= 2 ? bold : weight == 1 ? medium : regular);
        letters.setTextAlign(alignment);
        letters.setTextSize(size);
        if (shadow) letters.setShadowLayer(8, 0, 2, (color | 0xff000000) == WHITE ? 0x9a060b20 : 0x88ffffff);
        else letters.clearShadowLayer();
        if (letters.measureText(value) > maxWidth) {
            letters.setTextSize(Math.max(.81f * size, size * maxWidth / letters.measureText(value)));
            value = TextUtils.ellipsize(value, letters, maxWidth, TextUtils.TruncateAt.END).toString();
        }
        canvas.drawText(value, x, cy - (letters.ascent() + letters.descent()) / 2f, letters);
    }

    void fill(int color) {
        brush.setShader(null);
        brush.setStyle(Paint.Style.FILL);
        brush.setColor(color);
    }

    void box(Canvas c, float l, float t, float r, float b, float radius, int color) {
        fill(color);
        c.drawRoundRect(l, t, r, b, radius, radius, brush);
    }

    void outline(Canvas c, float l, float t, float r, float b, float rad, float w, int color) {
        fill(color);
        brush.setStyle(Paint.Style.STROKE);
        brush.setStrokeWidth(w);
        c.drawRoundRect(l, t, r, b, rad, rad, brush);
    }

    void mark(Canvas c, float x, float y, float w, float h, int color, int stripe) {
        float offset = h * .163f;
        ribbon.rewind();
        for (int i = 0; i < 2; i++) {
            float left = x + (i == 0 ? -12 : 2), right = i == 0 ? x - 5 : x + w;
            ribbon.moveTo(left + offset, y);
            ribbon.lineTo(right + offset, y);
            ribbon.lineTo(right, y + h);
            ribbon.lineTo(left, y + h);
            ribbon.close();
            fill(i == 0 ? stripe : color);
            c.drawPath(ribbon, brush);
            ribbon.rewind();
        }
    }

    void icon(Canvas c, String key, float x, float y, float size, int color) {
        Path path = paths.get(key);
        if (path == null) return;
        c.save();
        c.translate(x - size / 2, y - size / 2);
        c.scale(size / 24f, size / 24f);
        fill(color);
        if (!key.equals("play")) {
            brush.setStyle(Paint.Style.STROKE);
            brush.setStrokeWidth(size < 35 ? 1.65f : 1.72f);
        }
        c.drawPath(path, brush);
        c.restore();
    }

    static String appSymbol(String pkg, String label) {
        if ("com.android.tv".equals(pkg) || "com.google.android.tv".equals(pkg)) return "live";
        if ("com.google.android.play.games".equals(pkg)) return "gamepad";
        if ("com.android.vending".equals(pkg)) return "bag";
        if ("com.android.tv.settings".equals(pkg) || "com.android.settings".equals(pkg)) return "gear";
        if ("com.google.android.youtube.tv".equals(pkg)) return "live";
        if ("com.google.android.youtube.tvmusic".equals(pkg)) return "music";
        if ("com.limelight".equals(pkg) || label.startsWith("Moonlight")) return "moon";
        if ("com.xiaodianshi.tv.yst".equals(pkg) || label.contains("哔哩") || label.contains("云视听小电视")) return "bili";
        if (pkg != null && pkg.startsWith("org.smarttube") || label.startsWith("SmartTube")) return "tube";
        if ("me.him188.ani.tv".equals(pkg) || "Ani".equalsIgnoreCase(label)) return "ani";
        if (label.equals("全部应用")) return "apps";
        return "";
    }

    static String friendlyName(String key, String label) {
        switch (key) {
            case "bili": return "哔哩哔哩";
            case "moon": return "Moonlight";
            case "tube": return "SmartTube";
            case "ani": return "Ani";
            default: return label;
        }
    }

    void app(Canvas c, String symbol, String label, PosterIcon drawable, float x, float y, float size, int color) {
        float step = size * .29f;
        if ("apps".equals(symbol)) {
            for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
                float left = x + step * i - step * .365f, top = y + step * j - step * .365f;
                box(c, left, top, left + step * .73f, top + step * .73f, 1.7f, color);
            }
        } else if ("moon".equals(symbol)) {
            float r = size * .427f;
            fill(color);
            brush.setStyle(Paint.Style.STROKE);
            brush.setStrokeWidth(size * .062f);
            c.drawCircle(x, y, r, brush);
            fill(color);
            for (int i = 0; i < 4; i++)
                c.drawArc(x-r, y-r, x+r, y+r, 90*i-19, 45, true, brush);
            c.drawCircle(x, y, size * .075f, brush);
        } else if (!symbol.isEmpty()) {
            icon(c, symbol, x, y, size, color);
            if ("tube".equals(symbol)) icon(c, "play", x, y, size, color);
        } else if (drawable != null) {
            drawable.draw(c,x,y,size,color);
        } else if (!label.isEmpty()) {
            text(c, label.substring(0, label.offsetByCodePoints(0, 1)), x, y, size*.92f, color, 2, size, true, false);
        }
    }
}
