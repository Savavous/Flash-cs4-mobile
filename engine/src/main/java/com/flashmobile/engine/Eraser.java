package com.flashmobile.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * Gomme vectorielle : coupe un tracé là où passe le disque de la gomme. Les morceaux restants sont des
 * sous-courbes exactes (de Casteljau) : coins, courbure et épaisseur sont conservés, rien n'est rastérisé.
 */
public final class Eraser {
    private Eraser() {}

    private static double distToSeg(double x, double y, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
        double t = l2 < 1e-18 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / l2));
        return Math.hypot(x - ax - t * dx, y - ay - t * dy);
    }

    /**
     * @return null si le trait n'est pas touché ; sinon la liste (éventuellement vide) des morceaux restants.
     *         On retire la partie de la ligne centrale à moins de R + rayon du trait : le bout rond du reste
     *         s'arrête alors exactement au bord du disque de la gomme.
     */
    public static List<BrushStroke> cut(BrushStroke s, double ax, double ay, double bx, double by, double R) {
        double[] bb = s.bounds();
        if (Math.max(ax, bx) + R < bb[0] || Math.min(ax, bx) - R > bb[2]
                || Math.max(ay, by) + R < bb[1] || Math.min(ay, by) - R > bb[3]) return null;
        List<BrushStroke> out = new ArrayList<>();
        if (s.isDot()) {
            Cubic c = s.segs.get(0);
            return distToSeg(c.x0, c.y0, ax, ay, bx, by) <= R + c.r0 ? out : null;
        }
        double step = Math.max(0.05, Math.min(R * 0.3, 1.0));
        boolean touched = false;
        List<Cubic> run = new ArrayList<>();
        boolean prevOpen = false;
        for (Cubic c : s.segs) {
            int K = Math.max(8, Math.min(2000, (int) Math.ceil(c.controlLength() / step)));
            boolean[] out_ = new boolean[K + 1];                 // true = conservé
            for (int i = 0; i <= K; i++) {
                double t = (double) i / K;
                boolean inside = distToSeg(c.x(t), c.y(t), ax, ay, bx, by) <= R + c.r(t);
                out_[i] = !inside;
                if (inside) touched = true;
            }
            List<double[]> keep = new ArrayList<>();
            double start = -1;
            for (int i = 0; i <= K; i++) {
                if (out_[i] && start < 0) {
                    start = i == 0 ? 0 : boundary(c, (double) (i - 1) / K, (double) i / K, ax, ay, bx, by, R, true);
                }
                boolean last = i == K;
                if (start >= 0 && (!out_[i] || last)) {
                    double end;
                    if (out_[i]) end = 1;     // dernier échantillon conservé
                    else end = boundary(c, (double) (i - 1) / K, (double) i / K, ax, ay, bx, by, R, false);
                    if (end - start > 1e-6) keep.add(new double[]{start, end});
                    start = -1;
                }
            }
            if (keep.isEmpty()) { flush(run, s, out); prevOpen = false; continue; }
            for (int k = 0; k < keep.size(); k++) {
                double[] iv = keep.get(k);
                if (k == 0 && iv[0] <= 1e-9 && prevOpen) { /* continue le morceau en cours */ }
                else flush(run, s, out);
                run.add(c.sub(iv[0], iv[1]));
                if (iv[1] < 1 - 1e-9) flush(run, s, out);
            }
            prevOpen = keep.get(keep.size() - 1)[1] >= 1 - 1e-9;
        }
        flush(run, s, out);
        return touched ? out : null;
    }

    /** Bissection entre deux échantillons : paramètre où l'on passe de dehors à dedans (ou l'inverse). */
    private static double boundary(Cubic c, double tOut, double tIn, double ax, double ay, double bx, double by,
                                   double R, boolean enteringKeep) {
        // enteringKeep : (t_i-1 dedans, t_i dehors) ; sinon (t_i-1 dehors, t_i dedans)
        double lo = tOut, hi = tIn;            // lo : état de l'échantillon précédent, hi : suivant
        for (int it = 0; it < 30; it++) {
            double m = 0.5 * (lo + hi);
            boolean inside = distToSeg(c.x(m), c.y(m), ax, ay, bx, by) <= R + c.r(m);
            boolean loState = enteringKeep;    // le précédent est « dedans » quand on entre dans le conservé
            if (inside == loState) lo = m; else hi = m;
        }
        return enteringKeep ? hi : lo;
    }

    private static void flush(List<Cubic> run, BrushStroke s, List<BrushStroke> out) {
        if (run.isEmpty()) return;
        double len = 0;
        for (Cubic c : run) len += c.controlLength();
        if (len > 0.1 * s.size) out.add(new BrushStroke(new ArrayList<>(run), s.color, s.size, s.miterLimit));
        run.clear();
    }
}
