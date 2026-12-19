package com.gathin.tvhome;

import java.util.List;

/** Logical rows are stable while remote focus moves. Labels never encode actions or state. */
final class WallpaperMenu {
    static final class Row {
        final String icon, label, value;
        final boolean opens, toggle, checked;
        Row(String icon, String label) { this(icon,label,""); }
        Row(String icon, String label, String value) {
            this(icon,label,value,false,false,false);
        }
        private Row(String icon,String label,String value,boolean opens,boolean toggle,boolean checked) {
            this.opens=opens;
            this.toggle=toggle;
            this.checked=checked;
            this.icon = icon;
            this.label = label;
            this.value = value;
        }
    }

    static Row link(String icon,String label) { return link(icon,label,""); }
    static Row link(String icon,String label,String value) {
        return new Row(icon,label,value,true,false,false);
    }
    static Row toggle(String icon,String label,boolean on) {
        return new Row(icon,label,on?"开":"关",false,true,false);
    }
    static Row choice(String icon,String label,boolean selected) {
        return new Row(icon,label,"",false,false,selected);
    }

    final String title;
    final List<Row> rows;
    final int separator;
    final boolean grouped;
    final String upper, lower;
    int focus, first;
    String caption="";
    WallpaperStorage storage;
    WallpaperMenu caption(String value) { caption=value; return this; }

    WallpaperMenu(String title, int focus, int separator, List<Row> rows) {
        this(title,focus,separator,rows,"","");
    }

    WallpaperMenu(String title,int focus,int separator,List<Row> rows,String upper,String lower) {
        this.upper=upper;
        this.lower=lower;
        this.grouped=!upper.isEmpty();
        if (rows.isEmpty()) throw new IllegalArgumentException("Missing menu actions");
        this.title = title;
        this.rows = rows;
        this.separator = separator;
        move(focus);
    }

    Row current() { return rows.get(focus); }

    int capacity() { return 6; }
    int end() { return Math.min(rows.size(),first+capacity()); }

    int center(int index) {
        if(storage!=null) return 772;
        if (grouped) return 306+(index-first)*110+(separator>first && index>=separator ? 88 : 0);
        return 294+(index-first)*114+(separator>first && index>=separator ? 48 : 0);
    }

    void move(int delta) {
        focus = Math.max(0,Math.min(rows.size()-1,focus+delta));
        first = Math.max(focus-capacity()+1,Math.min(first,focus));
    }
}
