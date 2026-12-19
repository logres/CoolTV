package com.gathin.tvhome;

/** Two pages, one focus. Each page remembers its cursor and first visible row. */
final class PresetBoard {
    static final int BACK=0, RENAME=1, UNDO=2, MORE=3;
    static final int GALLERY=0, CHOSEN=1, FILTER=2;
    static final int CAPACITY=4*6;
    enum Zone { HEADER, TABS, GRID }

    static final class Grid {
        final boolean list;
        int size,columns,rows,index,top;

        Grid(boolean list) { this.list=list; }

        void resize(int count) {
            size=count;
            columns=list?1:count<=6?2:count<=12?3:4;
            rows=columns==2?3:columns==3?4:6;
            select(index);
        }

        int totalRows() { return (size+columns-1)/columns; }
        int first() { return top*columns; }
        int end() { return Math.min(size,first()+columns*rows); }
        boolean scrolls() { return totalRows()>rows; }

        void select(int next) {
            index=clamp(next,size);
            reveal(0);
        }

        private void reveal(int direction) {
            int row=index/columns;
            // Keep the next row visible even if the final row has only one item.
            int above=direction<0?1:0,below=direction>0?1:0;
            if(row<top+above) top=row-above;
            if(row>=top+rows-below) top=row-rows+below+1;
            top=clamp(top,totalRows()-rows+1);
        }

        void move(int dx,int dy) {
            int next=index+dx+dy*columns;
            if(next>=0 && next<size && (dx==0 || next/columns==index/columns)) index=next;
            reveal(dy);
        }

        void page(int delta) {
            int last=(size-1-index%columns)/columns;
            int row=clamp(index/columns+delta*rows,last+1);
            select(row*columns+index%columns);
        }
    }

    final Grid gallery=new Grid(false), selected=new Grid(true);
    Grid grid=gallery;
    Zone zone=Zone.GRID;
    int choice,type;
    boolean undo;
    private int removing=-1;
    boolean confirming() { return removing>=0 && ordering() && zone==Zone.GRID && removing==grid.index; }
    void cancelRemoval() { removing=-1; }

    // Called only for a complete press and release. Holding a remote key cannot confirm.
    boolean removePress() {
        if(!ordering() || zone!=Zone.GRID || grid.size==0 || held()) return false;
        boolean confirmed=confirming();
        removing=confirmed?-1:grid.index;
        return confirmed;
    }
    private int fallback=-1;
    int origin=-1;
    private static int clamp(int i,int count) { return Math.max(0,Math.min(count-1,i)); }
    boolean ordering() { return grid==selected; }
    boolean held() { return origin>=0; }

    void resize(int available,int chosen,boolean canUndo) {
        cancelRemoval();
        undo=canUndo;
        gallery.resize(available);
        selected.resize(chosen);
        if(zone==Zone.HEADER && choice==UNDO && !undo) choice=MORE;
        if(zone==Zone.GRID && grid.size==0) enterGrid();
    }

    private void tabs() {
        zone=Zone.TABS;
        choice=ordering() ? (grid.size==0?GALLERY:CHOSEN) : (grid.size==0?FILTER:GALLERY);
    }

    void enterGrid() {
        if(grid.size>0) zone=Zone.GRID;
        else tabs();
    }


    void open(boolean order) {
        if(held()) return;
        cancelRemoval();
        fallback=-1;
        grid=order?selected:gallery;
        enterGrid();
    }

    // A direct round trip through an unrelated selection must not move the original cursor.
    void open(boolean order,int match) {
        if(held()) return;
        cancelRemoval();
        if(order!=ordering()) {
            boolean returning=grid.index==fallback;
            grid=order?selected:gallery;
            if(!returning && match>=0) grid.select(match);
            fallback=match<0 && !returning && grid.size>0 ? grid.index : -1;
        }
        enterGrid();
    }

    boolean pickup() {
        if(!ordering() || zone!=Zone.GRID || confirming() || grid.size<2 || held()) return false;
        origin=grid.index;
        return true;
    }

    void drop(boolean cancel) {
        if(!held()) return;
        if(cancel) selected.select(origin);
        origin=-1;
    }

    void arrow(int dx,int dy) {
        cancelRemoval();
        switch(zone) {
        case HEADER:
            if(dx!=0) {
                int next=clamp(choice+dx,MORE+1);
                choice=next==UNDO && !undo?next+dx:next;
            }
            if(dy>0) tabs();
            break;
        case TABS:
            if(dy<0) {
                zone=Zone.HEADER;
                choice=choice==FILTER?MORE:RENAME;
            } else if(dy>0) {
                if(grid.size>0) zone=Zone.GRID;
            } else choice=clamp(choice+dx,ordering()?CHOSEN+1:FILTER+1);
            break;
        case GRID:
            if(dy<0 && grid.index<grid.columns && !held()) {
                tabs();
            } else grid.move(dx,dy);
            break;
        }
    }
}
