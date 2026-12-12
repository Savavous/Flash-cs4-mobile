package com.flashmobile.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Contenu de la scène avec annuler/rétablir. Les listes d'Item sont des instantanés immuables qui
 * partagent leurs objets : conserver 100 niveaux d'historique coûte quelques pointeurs, pas des bitmaps.
 */
public final class Scene {
    public final double width, height;
    public int background = 0xFFFFFFFF;
    private List<Item> items = Collections.emptyList();
    private final ArrayList<List<Item>> undo = new ArrayList<>(), redo = new ArrayList<>();
    private static final int MAX_UNDO = 100;

    public Scene(double width, double height) { this.width = width; this.height = height; }

    public List<Item> items() { return items; }

    /** Remplace le contenu par une nouvelle liste ; crée un niveau d'annulation et vide « rétablir ». */
    public void commit(List<Item> next) {
        undo.add(items);
        if (undo.size() > MAX_UNDO) undo.remove(0);
        items = Collections.unmodifiableList(new ArrayList<>(next));
        redo.clear();
    }

    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }

    public boolean undo() {
        if (undo.isEmpty()) return false;
        redo.add(items);
        items = undo.remove(undo.size() - 1);
        return true;
    }

    public boolean redo() {
        if (redo.isEmpty()) return false;
        undo.add(items);
        items = redo.remove(redo.size() - 1);
        return true;
    }

    public void clear() { if (!items.isEmpty()) commit(Collections.<Item>emptyList()); }
}
