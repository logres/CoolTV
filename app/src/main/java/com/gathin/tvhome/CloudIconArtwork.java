package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import java.util.List;

/** Geometry compiled off the UI thread and reused for every redraw. */
final class CloudIconArtwork {
    private static final int VIEWPORT = 24;
    private final Layer[] layers;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    CloudIconArtwork(List<CloudIconCatalog.VectorPath> vector) {
        layers = new Layer[vector.size()];
        for (int i = 0; i < layers.length; i++) layers[i] = new Layer(vector.get(i));
    }

    void draw(Canvas canvas, float x, float y, float size, int color) {
        draw(canvas, x, y, size, color, null);
    }

    private void draw(Canvas canvas, float x, float y, float size, int color, ColorFilter filter) {
        int save = canvas.save();
        canvas.translate(x - size / 2, y - size / 2);
        canvas.scale(size / VIEWPORT, size / VIEWPORT);
        canvas.clipRect(0, 0, VIEWPORT, VIEWPORT);
        paint.setColor(color);
        paint.setColorFilter(filter);
        for (Layer layer : layers) {
            if (layer.filled) {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawPath(layer.path, paint);
            }
            if (layer.stroke > 0) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(layer.stroke);
                paint.setStrokeCap(layer.cap);
                paint.setStrokeJoin(layer.join);
                canvas.drawPath(layer.path, paint);
            }
        }
        canvas.restoreToCount(save);
    }

    IconDrawable drawable(int normal, int focused) {
        return new IconDrawable(normal, focused);
    }

    final class IconDrawable extends Drawable {
        private final int normal, focused;
        private int ink, alpha = 255;
        private ColorFilter filter;

        IconDrawable(int normal, int focused) {
            this.normal = normal;
            this.focused = focused;
            ink = normal;
        }

        void setFocused(boolean value) {
            int next = value ? focused : normal;
            if (ink == next) return;
            ink = next;
            invalidateSelf();
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            int color = (ink & 0xffffff) | (((ink >>> 24) * alpha + 127) / 255 << 24);
            CloudIconArtwork.this.draw(canvas, bounds.exactCenterX(), bounds.exactCenterY(),
                    Math.min(bounds.width(), bounds.height()), color, filter);
        }

        @Override public int getIntrinsicWidth() { return VIEWPORT; }
        @Override public int getIntrinsicHeight() { return VIEWPORT; }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

        @Override public void setAlpha(int value) {
            alpha = value;
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter value) {
            filter = value;
            invalidateSelf();
        }
    }

    private static final class Layer {
        final Path path = new Path();
        final boolean filled;
        final float stroke;
        final Paint.Cap cap;
        final Paint.Join join;

        Layer(CloudIconCatalog.VectorPath vector) {
            filled = vector.fill != CloudIconCatalog.Fill.NONE;
            path.setFillType(vector.fill == CloudIconCatalog.Fill.EVENODD ? Path.FillType.EVEN_ODD : Path.FillType.WINDING);
            stroke = vector.stroke;
            switch (vector.cap) {
                case ROUND: cap = Paint.Cap.ROUND; break;
                case SQUARE: cap = Paint.Cap.SQUARE; break;
                default: cap = Paint.Cap.BUTT; break;
            }
            switch (vector.join) {
                case ROUND: join = Paint.Join.ROUND; break;
                case BEVEL: join = Paint.Join.BEVEL; break;
                default: join = Paint.Join.MITER; break;
            }
            for (CloudIconCatalog.Segment segment : vector.segments) {
                float[] p = segment.coordinates;
                switch (segment.command) {
                    case 'M': path.moveTo(p[0], p[1]); break;
                    case 'L': path.lineTo(p[0], p[1]); break;
                    case 'Q': path.quadTo(p[0], p[1], p[2], p[3]); break;
                    case 'C': path.cubicTo(p[0], p[1], p[2], p[3], p[4], p[5]); break;
                    case 'Z': path.close(); break;
                    default: throw new IllegalArgumentException("path command");
                }
            }
        }
    }
}
