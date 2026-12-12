package com.flashmobile.engine;

import java.util.ArrayList;
import java.util.List;

/** Édition des points d'ancrage et des poignées d'un tracé (outil Sous-sélection). */
public final class Anchors {
    private Anchors() {}

    public static int count(BrushStroke s) { return s.segs.size() + 1; }

    /** Position de l'ancre k : début de la cubique k, ou fin de la dernière. */
    public static double[] anchor(BrushStroke s, int k) {
        if (k < s.segs.size()) { Cubic c = s.segs.get(k); return new double[]{c.x0, c.y0}; }
        Cubic c = s.segs.get(s.segs.size() - 1);
        return new double[]{c.x3, c.y3};
    }

    /** Vrai si les tangentes entrante et sortante de l'ancre intérieure k diffèrent (coin). */
    public static boolean isCorner(BrushStroke s, int k) {
        if (k <= 0 || k >= s.segs.size()) return false;
        double[] a = new double[2], b = new double[2];
        s.segs.get(k - 1).tangent(1, a);
        s.segs.get(k).tangent(0, b);
        return a[0] * b[0] + a[1] * b[1] < 0.999;
    }

    public static BrushStroke moveAnchor(BrushStroke s, int k, double dx, double dy) {
        List<Cubic> l = new ArrayList<>(s.segs);
        if (k > 0) {
            Cubic c = l.get(k - 1);
            l.set(k - 1, new Cubic(c.x0, c.y0, c.x1, c.y1, c.x2 + dx, c.y2 + dy, c.x3 + dx, c.y3 + dy, c.r0, c.r3));
        }
        if (k < l.size()) {
            Cubic c = l.get(k);
            l.set(k, new Cubic(c.x0 + dx, c.y0 + dy, c.x1 + dx, c.y1 + dy, c.x2, c.y2, c.x3, c.y3, c.r0, c.r3));
        }
        return s.withSegs(l);
    }

    /**
     * Déplace une poignée. which = 1 : poignée sortante de l'ancre `cubic` ; which = 2 : poignée entrante de
     * l'ancre `cubic + 1`. Si smooth et que l'ancre n'est pas un coin, la poignée opposée tourne pour garder
     * la tangente continue (sa longueur est conservée).
     */
    public static BrushStroke moveHandle(BrushStroke s, int cubic, int which, double nx, double ny, boolean smooth) {
        List<Cubic> l = new ArrayList<>(s.segs);
        Cubic c = l.get(cubic);
        int anchorIdx = which == 1 ? cubic : cubic + 1;
        double[] an = anchor(s, anchorIdx);
        if (which == 1) c = new Cubic(c.x0, c.y0, nx, ny, c.x2, c.y2, c.x3, c.y3, c.r0, c.r3);
        else c = new Cubic(c.x0, c.y0, c.x1, c.y1, nx, ny, c.x3, c.y3, c.r0, c.r3);
        l.set(cubic, c);
        if (smooth && !isCorner(s, anchorIdx) && anchorIdx > 0 && anchorIdx < s.segs.size()) {
            double vx = an[0] - nx, vy = an[1] - ny, vl = Math.hypot(vx, vy);
            if (vl > 1e-9) {
                if (which == 1) {           // opposée : poignée entrante de la cubique précédente
                    Cubic p = l.get(cubic - 1);
                    double len = Math.hypot(p.x2 - an[0], p.y2 - an[1]);
                    l.set(cubic - 1, new Cubic(p.x0, p.y0, p.x1, p.y1, an[0] + vx / vl * len, an[1] + vy / vl * len, p.x3, p.y3, p.r0, p.r3));
                } else {                    // opposée : poignée sortante de la cubique suivante
                    Cubic q = l.get(cubic + 1);
                    double len = Math.hypot(q.x1 - an[0], q.y1 - an[1]);
                    l.set(cubic + 1, new Cubic(q.x0, q.y0, an[0] + vx / vl * len, an[1] + vy / vl * len, q.x2, q.y2, q.x3, q.y3, q.r0, q.r3));
                }
            }
        }
        return s.withSegs(l);
    }
}
