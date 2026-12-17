package com.gathin.tvhome;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Validates the complete v1 catalog before any part of it can replace the current icons. */
final class CloudIconCatalog {
    static final int MAX_BYTES = 512 * 1024;
    private static final int MAX_ICONS = 256, MAX_PATHS = 48, MAX_D = 16_384, MAX_ICON_D = 24_576;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static final Pattern COORDINATE = Pattern.compile("-?[0-9]+(?:\\.[0-9]{1,4})?");

    enum Fill { NONZERO, EVENODD, NONE }
    enum Cap { ROUND, BUTT, SQUARE }
    enum Join { ROUND, BEVEL, MITER }

    static final class VectorPath {
        final Fill fill;
        final float stroke;
        final Cap cap;
        final Join join;
        final int length;
        final List<Segment> segments;

        VectorPath(Fill fill, float stroke, Cap cap, Join join, int length, List<Segment> segments) {
            this.fill = fill;
            this.stroke = stroke;
            this.cap = cap;
            this.join = join;
            this.length = length;
            this.segments = segments;
        }
    }

    static final class Segment {
        final char command;
        final float[] coordinates;

        Segment(char command, float[] coordinates) {
            this.command = command;
            this.coordinates = coordinates;
        }
    }

    final int count;
    final Map<String, List<VectorPath>> enabled;
    final Map<String, String> labels;

    private CloudIconCatalog(int count, Map<String, List<VectorPath>> enabled, Map<String,String> labels) {
        this.labels=Collections.unmodifiableMap(labels);
        this.count = count;
        this.enabled = Collections.unmodifiableMap(enabled);
    }

    static CloudIconCatalog parse(byte[] bytes) {
        require(bytes.length > 0 && bytes.length <= MAX_BYTES, "size");
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException error) {
            throw new IllegalArgumentException("UTF-8");
        }
        JsonTokens in = new JsonTokens(text);
        in.take('{');
        Set<String> fields = new HashSet<>();
        Set<String> packages = new HashSet<>();
        Map<String, List<VectorPath>> enabled = new LinkedHashMap<>();
        Map<String,String> labels = new LinkedHashMap<>();
        do {
            switch (in.field(fields)) {
                case "version":
                    require(in.number().equals("1"), "version");
                    break;
                case "icons":
                    in.take('[');
                    if (!in.maybe(']')) {
                        do {
                            require(packages.size() < MAX_ICONS, "icon count");
                            readIcon(in, packages, enabled, labels);
                        } while (in.maybe(','));
                        in.take(']');
                    }
                    break;
                default: throw new IllegalArgumentException("catalog field");
            }
        } while (in.maybe(','));
        in.take('}');
        require(fields.size() == 2 && in.finished(), "catalog");
        return new CloudIconCatalog(packages.size(), enabled, labels);
    }

    private static void readIcon(JsonTokens in, Set<String> packages, Map<String, List<VectorPath>> enabled,
                                 Map<String,String> labels) {
        in.take('{');
        Set<String> fields = new HashSet<>();
        String pkg = null, label = null;
        boolean active = false;
        List<VectorPath> paths = null;
        do {
            switch (in.field(fields)) {
                case "packageName":
                    pkg = in.string();
                    require(pkg.length() <= 200 && PACKAGE.matcher(pkg).matches(), "package name");
                    break;
                case "label":
                    label = in.string();
                    validateLabel(label);
                    break;
                case "enabled":
                    active = in.bool();
                    break;
                case "paths":
                    paths = readPaths(in);
                    break;
                default: throw new IllegalArgumentException("icon field");
            }
        } while (in.maybe(','));
        in.take('}');
        require(fields.size() == 4 && packages.add(pkg), "icon fields or duplicate package");
        if (active) {
            enabled.put(pkg, paths);
            labels.put(pkg, label);
        }
    }

    private static List<VectorPath> readPaths(JsonTokens in) {
        in.take('[');
        List<VectorPath> paths = new ArrayList<>();
        int remaining = MAX_ICON_D;
        do {
            require(paths.size() < MAX_PATHS, "path count");
            VectorPath path = readPath(in, remaining);
            paths.add(path);
            remaining -= path.length;
        } while (in.maybe(','));
        in.take(']');
        return Collections.unmodifiableList(paths);
    }

    private static VectorPath readPath(JsonTokens in, int remaining) {
        in.take('{');
        Set<String> fields = new HashSet<>();
        String d = null;
        Fill fill = null;
        float stroke = 0;
        Cap cap = null;
        Join join = null;
        do {
            switch (in.field(fields)) {
                case "d": d = in.string(); break;
                case "fill": fill = readFill(in.string()); break;
                case "stroke": stroke = readStroke(in.number()); break;
                case "cap": cap = readCap(in.string()); break;
                case "join": join = readJoin(in.string()); break;
                default: throw new IllegalArgumentException("path field");
            }
        } while (in.maybe(','));
        in.take('}');
        require(fields.size() == 5 && d != null && d.length() <= MAX_D, "path");
        require(d.length() <= remaining, "icon path length");
        require(fill != Fill.NONE || stroke > 0, "invisible style");
        return new VectorPath(fill, stroke, cap, join, d.length(), readSegments(d));
    }

    private static float readStroke(String number) {
        double width = Double.parseDouble(number);
        float stroke = (float) width;
        require(width >= 0 && width <= 24 && (width == 0 || stroke > 0), "stroke");
        return stroke;
    }

    private static void validateLabel(String label) {
        int count = label.codePointCount(0, label.length());
        require(count >= 1 && count <= 60, "label length");
        for (int i = 0; i < label.length();) {
            int point = label.codePointAt(i);
            require(!Character.isISOControl(point) && !(point >= 0xd800 && point <= 0xdfff), "label character");
            i += Character.charCount(point);
        }
    }

    private static List<Segment> readSegments(String data) {
        require(data.startsWith("M "), "path must start with move");
        String[] tokens = data.split(" ", -1);
        List<Segment> segments = new ArrayList<>();
        for (int i = 0; i < tokens.length;) {
            String token = tokens[i++];
            int arity;
            switch (token) {
                case "M": case "L": arity = 2; break;
                case "Q": arity = 4; break;
                case "C": arity = 6; break;
                case "Z": arity = 0; break;
                default: throw new IllegalArgumentException("path command");
            }
            require(tokens.length - i >= arity, "path coordinates");
            float[] coordinates = new float[arity];
            for (int j = 0; j < arity; j++) {
                String number = tokens[i++];
                require(COORDINATE.matcher(number).matches(), "coordinate format");
                double coordinate = Double.parseDouble(number);
                require(Math.abs(coordinate) <= 256, "coordinate range");
                coordinates[j] = (float) coordinate;
            }
            segments.add(new Segment(token.charAt(0), coordinates));
        }
        return Collections.unmodifiableList(segments);
    }

    private static Fill readFill(String value) {
        switch (value) {
            case "nonzero": return Fill.NONZERO;
            case "evenodd": return Fill.EVENODD;
            case "none": return Fill.NONE;
            default: throw new IllegalArgumentException("fill");
        }
    }

    private static Cap readCap(String value) {
        switch (value) {
            case "round": return Cap.ROUND;
            case "butt": return Cap.BUTT;
            case "square": return Cap.SQUARE;
            default: throw new IllegalArgumentException("cap");
        }
    }

    private static Join readJoin(String value) {
        switch (value) {
            case "round": return Join.ROUND;
            case "bevel": return Join.BEVEL;
            case "miter": return Join.MITER;
            default: throw new IllegalArgumentException("join");
        }
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalArgumentException(reason);
    }

}
