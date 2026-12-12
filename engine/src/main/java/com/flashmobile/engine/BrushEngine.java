package com.flashmobile.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * Session de dessin d'un tracé de pinceau.
 *
 * Pendant le geste : {@link #add} renvoie en O(1) de la géométrie à ajouter à un calque d'aperçu
 * (capsules rondes le long d'une courbe lissée), plus une petite « queue » provisoire.
 * Au relevé : {@link #end} ajuste des cubiques sur l'ensemble du geste (coins vifs conservés,
 * pointes effilées) et renvoie le tracé vectoriel — comme Flash, qui remplace le trait brut au relevé.
 */
public final class BrushEngine {
    /** Géométrie d'aperçu à dessiner pour un nouvel échantillon. */
    public static final class Live {
        /** Triplets (x, y, rayon) nouvellement validés, à relier par des capsules. Peut être vide. */
        public double[] committed = new double[0];
        /** Position et rayon courants : queue provisoire depuis le dernier point validé (effacée à chaque appel). */
        public double tailX, tailY, tailR;
    }

    /** Rapport de rayon à l'extrême pointe (jamais 0 pour garder une géométrie valide). */
    static final double TIP = 0.06;

    private final BrushParams params;
    private final double viewScale;
    private final OneEuro2D filter;
    private double lastP = 1, lastT;
    private boolean pFirst = true;
    private double cumLen;

    /** x, y, rayon (avec pointe de départ), rayon de base. */
    private final List<double[]> pts = new ArrayList<>();

    /** @param viewScale pixels écran par unité de scène au moment du tracé */
    public BrushEngine(BrushParams params, double viewScale) {
        this.params = params.copy();
        this.viewScale = viewScale;
        this.filter = new OneEuro2D(params.minCutoff, params.beta, params.dCutoff);
    }

    private double ramp(double dist, double length) {
        if (length <= 0) return 1;
        double t = Math.min(1, dist / length);
        return TIP + (1 - TIP) * Math.sin(t * Math.PI / 2);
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
        double baseR = params.radiusFor(lastP);
        double taperLen = params.taperLength();

        Live live = new Live();
        double minD = 0.25 / viewScale;
        if (!pts.isEmpty()) {
            double[] l = pts.get(pts.size() - 1);
            double d = Math.hypot(fx - l[0], fy - l[1]);
            if (d < minD) {
                l[3] = baseR;
                l[2] = baseR * ramp(cumLen, taperLen);
                live.tailX = l[0]; live.tailY = l[1]; live.tailR = l[2];
                return live;
            }
            cumLen += d;
        }
        double r = baseR * ramp(cumLen, taperLen);
        pts.add(new double[]{fx, fy, r, baseR});
        int n = pts.size();
        if (n == 1) {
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
        }
        live.tailX = fx; live.tailY = fy; live.tailR = r;
        return live;
    }

    public int sampleCount() { return pts.size(); }

    /** Points filtrés (x, y, rayon, rayon de base) — utile pour les tests. */
    public List<double[]> filtered() { return pts; }

    /** Termine le geste et renvoie le tracé vectoriel (null si aucun point). */
    public BrushStroke end() {
        int n = pts.size();
        List<Cubic> segs = new ArrayList<>();
        if (n == 0) return null;
        if (n == 1) {                       // simple pression : un point plein, sans pointe
            double[] p = pts.get(0);
            segs.add(new Cubic(p[0], p[1], p[0], p[1], p[0], p[1], p[0], p[1], p[3], p[3]));
            return new BrushStroke(segs, params.color, params.size, params.miterLimit);
        }
        double[] px = new double[n], py = new double[n], pr = new double[n];
        for (int i = 0; i < n; i++) { px[i] = pts.get(i)[0]; py[i] = pts.get(i)[1]; pr[i] = pts.get(i)[2]; }
        applyEndTaper(px, py, pr);
        double tol = params.fitTolerancePx() / viewScale;

        List<Integer> corners = detectCorners(px, py, params, viewScale);
        double[][] q = refineCorners(px, py, pr, corners, params, viewScale);   // {x[], y[], r[], cornerIdx[]}
        double[] qx = q[0], qy = q[1], qr = q[2];
        int a = 0;
        for (double ci : q[3]) { int c = (int) ci; fitRange(qx, qy, qr, a, c, tol, segs); a = c; }
        fitRange(qx, qy, qr, a, qx.length - 1, tol, segs);
        return new BrushStroke(segs, params.color, params.size, params.miterLimit);
    }

    private void applyEndTaper(double[] px, double[] py, double[] pr) {
        double len = params.taperLength();
        if (len <= 0) return;
        int n = px.length;
        double[] cum = cumulative(px, py);
        double total = cum[n - 1];
        double te = Math.min(len, 0.6 * total);
        if (te < 1e-9) return;
        for (int i = 0; i < n; i++) {
            double d = total - cum[i];
            if (d < te) pr[i] *= ramp(d, te);
        }
    }

    private static void fitRange(double[] px, double[] py, double[] pr, int a, int b, double tol, List<Cubic> out) {
        if (b <= a) return;
        BezierFitter.fit(px, py, pr, a, b, tol, out);
    }

    static double[] cumulative(double[] px, double[] py) {
        int n = px.length;
        double[] cum = new double[n];
        for (int i = 1; i < n; i++) cum[i] = cum[i - 1] + Math.hypot(px[i] - px[i - 1], py[i] - py[i - 1]);
        return cum;
    }

    /** Distance d'arc (unités de scène) à laquelle l'angle de virage est mesuré. */
    static double cornerScale(BrushParams prm, double viewScale) {
        return Math.max(3.0, Math.min(14.0, 0.6 * prm.size * viewScale)) / viewScale;
    }

    /**
     * Coins francs : angle entre la direction d'arrivée et de départ, mesuré à une distance d'arc fixe,
     * avec suppression des non-maxima. Distance de mesure en pixels écran pour rester stable au zoom.
     */
    static List<Integer> detectCorners(double[] px, double[] py, BrushParams prm, double viewScale) {
        int n = px.length;
        List<Integer> res = new ArrayList<>();
        if (n < 5) return res;
        double[] cum = cumulative(px, py);
        double L = cornerScale(prm, viewScale);
        double thr = Math.toRadians(prm.cornerThresholdDeg());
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

    // ---------------------------------------------------------------- position des coins

    /**
     * Le filtre arrondit chaque coin et le décale de quelques pixels. On recalcule le sommet comme
     * l'intersection des deux droites ajustées de part et d'autre, puis on retire les points arrondis
     * voisins (sinon l'ajustement de courbe les poursuivrait en ajoutant des segments parasites).
     * Renvoie {x[], y[], r[], indices des coins dans les nouveaux tableaux}.
     */
    static double[][] refineCorners(double[] px, double[] py, double[] pr, List<Integer> corners,
                                    BrushParams prm, double viewScale) {
        int n = px.length, nc = corners.size();
        double[] cum = cumulative(px, py);
        double L = cornerScale(prm, viewScale);
        double spacing = cum[n - 1] / Math.max(1, n - 1);
        boolean[] drop = new boolean[n];
        double[] rx = px.clone(), ry = py.clone();
        for (int k = 0; k < nc; k++) {
            int c = corners.get(k);
            double gapPrev = k == 0 ? cum[c] : cum[c] - cum[corners.get(k - 1)];
            double gapNext = k == nc - 1 ? cum[n - 1] - cum[c] : cum[corners.get(k + 1)] - cum[c];
            // Rayon d'arrondi du filtre ~ plusieurs échantillons : on l'adapte à l'espacement réel des points.
            double D = Math.min(Math.max(L, 1.5 * spacing), 0.3 * Math.min(gapPrev, gapNext));
            double[] left = fitLine(px, py, cum, c, -1, D, D + 3 * L, 0.9 * gapPrev);
            double[] right = fitLine(px, py, cum, c, +1, D, D + 3 * L, 0.9 * gapNext);
            if (left == null || right == null) continue;
            // intersection des droites (point + direction)
            double det = left[2] * right[3] - left[3] * right[2];
            if (Math.abs(det) < 0.2) continue;                       // presque parallèles : mal conditionné
            double bx = right[0] - left[0], by = right[1] - left[1];
            double s = (bx * right[3] - by * right[2]) / det;
            double ix = left[0] + s * left[2], iy = left[1] + s * left[3];
            if (Math.hypot(ix - px[c], iy - py[c]) > D + 3 * L) continue;   // aberrant : on garde le point filtré
            rx[c] = ix; ry[c] = iy;
            for (int i = 0; i < n; i++) if (i != c && Math.abs(cum[i] - cum[c]) < D) drop[i] = true;
        }
        int keep = 0;
        for (int i = 0; i < n; i++) if (!drop[i]) keep++;
        double[] ox = new double[keep], oy = new double[keep], or = new double[keep];
        int[] newIdx = new int[n];
        int j = 0;
        for (int i = 0; i < n; i++) {
            if (drop[i]) { newIdx[i] = -1; continue; }
            ox[j] = rx[i]; oy[j] = ry[i]; or[j] = pr[i]; newIdx[i] = j; j++;
        }
        double[] ci = new double[nc];
        for (int k = 0; k < nc; k++) ci[k] = newIdx[corners.get(k)];
        return new double[][]{ox, oy, or, ci};
    }

    /**
     * Droite ajustée (moindres carrés orthogonaux) sur les points situés, côté {@code dir} du coin c,
     * à une distance d'arc d'au moins dMin. On prend ceux jusqu'à dMax, et au moins 3 (si disponibles
     * avant {@code limit}) : avec un échantillonnage clairsemé, une fenêtre fixe ne contiendrait rien.
     * Renvoie {x0, y0, dx, dy} ou null.
     */
    private static double[] fitLine(double[] px, double[] py, double[] cum, int c, int dir,
                                    double dMin, double dMax, double limit) {
        int n = px.length, cnt = 0;
        int[] idx = new int[n];
        for (int i = c + dir; i >= 0 && i < n; i += dir) {
            double d = dir < 0 ? cum[c] - cum[i] : cum[i] - cum[c];
            if (d < dMin) continue;
            if (d > limit) break;
            if (d > dMax && cnt >= 3) break;
            idx[cnt++] = i;
        }
        if (cnt < 3) return null;
        double mx = 0, my = 0;
        for (int k = 0; k < cnt; k++) { mx += px[idx[k]]; my += py[idx[k]]; }
        mx /= cnt; my /= cnt;
        double sxx = 0, syy = 0, sxy = 0;
        for (int k = 0; k < cnt; k++) {
            double ax = px[idx[k]] - mx, ay = py[idx[k]] - my;
            sxx += ax * ax; syy += ay * ay; sxy += ax * ay;
        }
        double th = 0.5 * Math.atan2(2 * sxy, sxx - syy);
        return new double[]{mx, my, Math.cos(th), Math.sin(th)};
    }
}
