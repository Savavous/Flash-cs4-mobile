package com.flashmobile.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * Session de dessin d'un tracé de pinceau.
 *
 * Pendant le geste : {@link #add} renvoie en O(1) de la géométrie à ajouter à un calque d'aperçu
 * (capsules rondes le long d'une courbe lissée), plus une petite « queue » provisoire.
 * Au relevé : {@link #end} ajuste des cubiques sur l'ensemble du geste et renvoie le tracé vectoriel.
 */
public final class BrushEngine {
    /** Géométrie d'aperçu à dessiner pour un nouvel échantillon. */
    public static final class Live {
        /** Triplets (x, y, rayon) nouvellement validés, à relier par des capsules. Peut être vide. */
        public double[] committed = new double[0];
        /** Position et rayon courants : queue provisoire depuis le dernier point validé (effacée à chaque appel). */
        public double tailX, tailY, tailR;
    }

    private final BrushParams params;
    private final double viewScale;
    private final OneEuro2D filter;
    private double lastP = 1, lastT;
    private boolean pFirst = true;

    private final List<double[]> pts = new ArrayList<>();   // x, y, rayon (échantillons filtrés, unités de scène)
    private double lastCommitX, lastCommitY, lastCommitR;
    private boolean started;

    /** @param viewScale pixels écran par unité de scène au moment du tracé */
    public BrushEngine(BrushParams params, double viewScale) {
        this.params = params.copy();
        this.viewScale = viewScale;
        this.filter = new OneEuro2D(params.minCutoff, params.beta, params.dCutoff);
    }

    /** Ajoute un échantillon brut (coordonnées de scène, temps en secondes) et renvoie l'aperçu. */
    public Live add(double x, double y, double pressure, double tSec) {
        filter.filter(x * viewScale, y * viewScale, tSec);
        double fx = filter.x() / viewScale, fy = filter.y() / viewScale;
        // Pression lissée (passe-bas simple) pour éviter les à-coups d'épaisseur.
        double p = pressure;
        if (pFirst) { pFirst = false; lastP = p; }
        else {
            double dt = Math.max(tSec - lastT, 1e-4);
            double a = 1.0 / (1.0 + (1.0 / (2 * Math.PI * 6.0)) / dt);
            lastP = a * p + (1 - a) * lastP;
        }
        lastT = tSec;
        double r = params.radiusFor(lastP);

        Live live = new Live();
        double minD = 0.25 / viewScale;
        if (!pts.isEmpty()) {
            double[] l = pts.get(pts.size() - 1);
            if (Math.hypot(fx - l[0], fy - l[1]) < minD) {
                // Même position : on met seulement à jour le rayon du dernier point.
                l[2] = r;
                live.tailX = l[0]; live.tailY = l[1]; live.tailR = r;
                return live;
            }
        }
        pts.add(new double[]{fx, fy, r});
        int n = pts.size();
        if (n == 1) {
            lastCommitX = fx; lastCommitY = fy; lastCommitR = r; started = true;
            live.committed = new double[]{fx, fy, r};
            live.tailX = fx; live.tailY = fy; live.tailR = r;
            return live;
        }
        if (n >= 3) {
            // Segment lissé par points milieux : de S(n-3) à S(n-2) avec P(n-2) comme contrôle.
            double[] p0 = pts.get(n - 3), p1 = pts.get(n - 2), p2 = pts.get(n - 1);
            double sx = n == 3 ? p0[0] : 0.5 * (p0[0] + p1[0]);
            double sy = n == 3 ? p0[1] : 0.5 * (p0[1] + p1[1]);
            double sr = n == 3 ? p0[2] : 0.5 * (p0[2] + p1[2]);
            double ex = 0.5 * (p1[0] + p2[0]), ey = 0.5 * (p1[1] + p2[1]), er = 0.5 * (p1[2] + p2[2]);
            double chord = Math.hypot(p1[0] - sx, p1[1] - sy) + Math.hypot(ex - p1[0], ey - p1[1]);
            int steps = Math.max(1, (int) Math.ceil(chord * viewScale / 1.5));
            double[] o = new double[steps * 3];
            for (int i = 1; i <= steps; i++) {
                double t = (double) i / steps, m = 1 - t;
                o[3 * (i - 1)] = m * m * sx + 2 * m * t * p1[0] + t * t * ex;
                o[3 * (i - 1) + 1] = m * m * sy + 2 * m * t * p1[1] + t * t * ey;
                o[3 * (i - 1) + 2] = m * sr + t * er;
            }
            live.committed = o;
            lastCommitX = ex; lastCommitY = ey; lastCommitR = er;
        }
        live.tailX = fx; live.tailY = fy; live.tailR = r;
        return live;
    }

    public int sampleCount() { return pts.size(); }

    /** Points filtrés (x, y, rayon) — utile pour les tests. */
    public List<double[]> filtered() { return pts; }

    /** Termine le geste et renvoie le tracé vectoriel (jamais null si au moins un point a été ajouté). */
    public BrushStroke end() {
        int n = pts.size();
        List<Cubic> segs = new ArrayList<>();
        if (n == 0) return null;
        if (n == 1) {
            double[] p = pts.get(0);
            segs.add(new Cubic(p[0], p[1], p[0], p[1], p[0], p[1], p[0], p[1], p[2], p[2]));
            return new BrushStroke(segs, params.color, params.size);
        }
        double[] px = new double[n], py = new double[n], pr = new double[n];
        for (int i = 0; i < n; i++) { px[i] = pts.get(i)[0]; py[i] = pts.get(i)[1]; pr[i] = pts.get(i)[2]; }
        double tol = params.fitTolerancePx() / viewScale;

        List<Integer> corners = detectCorners(px, py, params, viewScale);
        int a = 0;
        for (int c : corners) { fitRange(px, py, pr, a, c, tol, segs); a = c; }
        fitRange(px, py, pr, a, n - 1, tol, segs);
        return new BrushStroke(segs, params.color, params.size);
    }

    private static void fitRange(double[] px, double[] py, double[] pr, int a, int b, double tol, List<Cubic> out) {
        if (b <= a) return;
        BezierFitter.fit(px, py, pr, a, b, tol, out);
    }

    /**
     * Coins francs : angle entre la direction d'arrivée et de départ, mesuré à une distance d'arc fixe,
     * avec suppression des non-maxima. Distance de mesure en pixels écran pour rester stable au zoom.
     */
    static List<Integer> detectCorners(double[] px, double[] py, BrushParams prm, double viewScale) {
        int n = px.length;
        List<Integer> res = new ArrayList<>();
        if (n < 5) return res;
        double[] cum = new double[n];
        for (int i = 1; i < n; i++) cum[i] = cum[i - 1] + Math.hypot(px[i] - px[i - 1], py[i] - py[i - 1]);
        double L = Math.max(3.0, Math.min(14.0, 0.6 * prm.size * viewScale)) / viewScale;
        double thr = Math.toRadians(prm.cornerAngleDeg);
        double[] ang = new double[n];
        for (int k = 1; k < n - 1; k++) {
            double full = angleAt(px, py, cum, k, L);
            if (full <= thr) continue;
            // Un vrai coin tourne autant à mi-distance ; une courbe serrée mais lisse tourne deux fois moins.
            double half = angleAt(px, py, cum, k, L * 0.5);
            if (half >= 0.75 * full) ang[k] = full;
        }
        int i = 1;
        while (i < n - 1) {
            if (ang[i] > thr) {
                int best = i, j = i;
                while (j < n - 1 && (cum[j] - cum[i] < L || ang[j] > thr)) {
                    if (ang[j] > ang[best]) best = j;
                    j++;
                }
                res.add(best);
                i = j;
            } else i++;
        }
        return res;
    }

    private static double angleAt(double[] px, double[] py, double[] cum, int i, double L) {
        int n = px.length, a = i, b = i;
        while (a > 0 && cum[i] - cum[a] < L) a--;
        while (b < n - 1 && cum[b] - cum[i] < L) b++;
        if (cum[i] - cum[a] < L * 0.9 || cum[b] - cum[i] < L * 0.9) return 0;
        double ux = px[i] - px[a], uy = py[i] - py[a], vx = px[b] - px[i], vy = py[b] - py[i];
        double lu = Math.hypot(ux, uy), lv = Math.hypot(vx, vy);
        if (lu < 1e-9 || lv < 1e-9) return 0;
        return Math.acos(Math.max(-1, Math.min(1, (ux * vx + uy * vy) / (lu * lv))));
    }
}
