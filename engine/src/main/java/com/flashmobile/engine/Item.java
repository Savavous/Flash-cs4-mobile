package com.flashmobile.engine;

import java.util.List;

/**
 * Objet de la scène : un tracé vectoriel (trait de pinceau, ligne, rectangle, ovale…) et, s'il est fermé,
 * un remplissage optionnel. Immuable : toute modification crée un nouvel Item (l'annuler/rétablir
 * conserve simplement des listes d'Item).
 */
public final class Item {
    public static final int HIT_NONE = 0, HIT_STROKE = 1, HIT_FILL = 2;

    public final BrushStroke stroke;
    /** Couleur ARGB du remplissage ; 0 = aucun. */
    public final int fill;
    public final boolean closed;
    /** Cache réservé à la vue (chemins Android) ; jamais partagé entre objets. */
    public Object viewCache;

    private double[] center;   // x, y, r (ligne centrale, pas de 0,5), paresseux

    public Item(BrushStroke stroke, int fill, boolean closed) {
        this.stroke = stroke; this.fill = fill; this.closed = closed;
    }

    /** Crée un objet ; fermé si les extrémités sont à moins de closeTol (closeTol < 0 : jamais fermé). */
    public static Item of(BrushStroke s, double closeTol) {
        boolean closed = false;
        if (closeTol >= 0 && !s.isDot() && !s.segs.isEmpty()) {
            Cubic a = s.segs.get(0), b = s.segs.get(s.segs.size() - 1);
            double len = 0;
            for (Cubic c : s.segs) len += c.controlLength();
            closed = Math.hypot(a.x0 - b.x3, a.y0 - b.y3) <= closeTol && len > 4 * Math.max(closeTol, 1e-9);
        }
        return new Item(s, 0, closed);
    }

    public Item withFill(int argb) { return new Item(stroke, argb, closed); }
    public Item withStroke(BrushStroke s) { return new Item(s, fill, closed); }
    public Item translated(double dx, double dy) { return new Item(stroke.translated(dx, dy), fill, closed); }

    private double[] center() {
        if (center == null) center = stroke.centerline(0.5);
        return center;
    }

    /** Polygone (x, y) de la ligne centrale, utilisé pour le remplissage des objets fermés. */
    public double[] fillPolygon() {
        double[] c = center();
        double[] o = new double[c.length / 3 * 2];
        for (int i = 0; i < c.length / 3; i++) { o[2 * i] = c[3 * i]; o[2 * i + 1] = c[3 * i + 1]; }
        return o;
    }

    /** Distance de (x,y) au bord du trait (négative à l'intérieur de l'épaisseur). */
    public double strokeDistance(double x, double y) {
        double[] c = center();
        int n = c.length / 3;
        if (n == 1) return Math.hypot(x - c[0], y - c[1]) - c[2];
        double best = 1e300;
        for (int i = 0; i + 1 < n; i++) {
            double ax = c[3 * i], ay = c[3 * i + 1], bx = c[3 * i + 3], by = c[3 * i + 4];
            double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
            double t = l2 < 1e-18 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / l2));
            double d = Math.hypot(x - ax - t * dx, y - ay - t * dy) - (c[3 * i + 2] + (c[3 * i + 5] - c[3 * i + 2]) * t);
            if (d < best) best = d;
        }
        return best;
    }

    public boolean insideFill(double x, double y) {
        if (!closed) return false;
        double[] p = fillPolygon();
        int n = p.length / 2;
        boolean in = false;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            double xi = p[2 * i], yi = p[2 * i + 1], xj = p[2 * j], yj = p[2 * j + 1];
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) in = !in;
        }
        return in;
    }

    public int hit(double x, double y, double tol) {
        double[] b = stroke.bounds();
        if (x < b[0] - tol || x > b[2] + tol || y < b[1] - tol || y > b[3] + tol) return HIT_NONE;
        if (strokeDistance(x, y) <= tol) return HIT_STROKE;
        if (fill != 0 && insideFill(x, y)) return HIT_FILL;
        return HIT_NONE;
    }

    /** Le disque de rayon R balayé de (ax,ay) à (bx,by) touche-t-il ce trait ou son remplissage ? */
    public boolean touches(double ax, double ay, double bx, double by, double R) {
        double[] bb = stroke.bounds();
        if (Math.max(ax, bx) + R < bb[0] || Math.min(ax, bx) - R > bb[2]
                || Math.max(ay, by) + R < bb[1] || Math.min(ay, by) - R > bb[3]) return false;
        double len = Math.hypot(bx - ax, by - ay);
        int steps = Math.max(1, (int) Math.ceil(len / Math.max(R * 0.5, 0.05)));
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps, x = ax + (bx - ax) * t, y = ay + (by - ay) * t;
            if (strokeDistance(x, y) <= R) return true;
            if (fill != 0 && insideFill(x, y)) return true;
        }
        return false;
    }

    public static boolean isEmpty(List<Item> l) { return l == null || l.isEmpty(); }
}
