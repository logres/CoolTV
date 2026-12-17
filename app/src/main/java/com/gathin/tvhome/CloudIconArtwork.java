package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Compiled icon geometry reused for every redraw. */
final class CloudIconArtwork {
    private static final int VIEWPORT = 24;
    private final Layer[] layers;
    final String label;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private CloudIconArtwork(String name,List<CloudIconCatalog.VectorPath> vector) {
        label=name;
        layers = new Layer[vector.size()];
        for (int i = 0; i < layers.length; i++) layers[i] = new Layer(vector.get(i));
    }

    CloudIconArtwork(Path path, float stroke) {
        label="";
        layers = new Layer[]{new Layer(path, false, stroke, Paint.Cap.ROUND, Paint.Join.ROUND)};
    }

    static Map<String, CloudIconArtwork> compile(CloudIconCatalog catalog) {
        Map<String, CloudIconArtwork> icons = new LinkedHashMap<>();
        for (Map.Entry<String, List<CloudIconCatalog.VectorPath>> icon : catalog.enabled.entrySet()) {
            icons.put(icon.getKey(), new CloudIconArtwork(catalog.labels.get(icon.getKey()),icon.getValue()));
        }
        return Collections.unmodifiableMap(icons);
    }

    void draw(Canvas canvas, float x, float y, float size, int color, ColorFilter filter) {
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

    private static final class Layer {
        final Path path;
        final boolean filled;
        final float stroke;
        final Paint.Cap cap;
        final Paint.Join join;

        Layer(Path path, boolean filled, float stroke, Paint.Cap cap, Paint.Join join) {
            this.path = path;
            this.filled = filled;
            this.stroke = stroke;
            this.cap = cap;
            this.join = join;
        }

        Layer(CloudIconCatalog.VectorPath vector) {
            path = new Path();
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
