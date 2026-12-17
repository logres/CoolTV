package com.gathin.tvhome;

/** Physical left/right boundaries for a grid whose first column follows its reading direction. */
final class GridNavigation {
    private GridNavigation() { }

    static boolean atHorizontalEdge(int position, int count, int columns, boolean rtl, boolean left) {
        boolean towardStart = left != rtl;
        if (towardStart) return position % columns == 0;
        return position % columns == columns - 1 || position == count - 1;
    }
    /** The app shelf has a category rail to its left. A partial last row is still reachable. */
    static int appTarget(int index, int count, int columns, int x, int y) {
        if (x < 0) return index % columns == 0 ? -1 : index-1;
        if (x > 0) return atHorizontalEdge(index,count,columns,false,false) ? index : index+1;
        if (y < 0 && index >= columns) return index-columns;
        if (y > 0 && (index/columns+1)*columns < count) return Math.min(count-1,index+columns);
        return index;
    }
}
