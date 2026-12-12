package com.flashmobile.engine;

import java.util.List;

/**
 * Ajustement de courbes de Bézier cubiques (Schneider, Graphics Gems 1990), étendu avec un
 * terme d'erreur sur le rayon : un segment est aussi scindé quand l'épaisseur interpolée
 * s'écarte trop de la pression réellement saisie.
 */
public final class BezierFitter {
    private final double[] px, py, pr;
    private final List<Cubic> out;
    private final double err;
    private double rScale = 1;

    private BezierFitter(double[] px, double[] py, double[] pr, double err, List<Cubic> out) {
        this.px = px; this.py = py; this.pr = pr; this.err = err; this.out = out;
    }

    /**
     * Ajuste les points [first..last] (inclus). Les tangentes de bout sont estimées ici, côté intérieur.
     * @param err erreur maximale tolérée (unités de scène)
     */
    public static void fit(double[] px, double[] py, double[] pr, int first, int last,
                           double err, List<Cubic> out) {
        if (last <= first) return;
        BezierFitter f = new BezierFitter(px, py, pr, err, out);
        // Erreur d'épaisseur relative au rayon : sans cela, une pointe fine passerait sous la tolérance
        // géométrique et s'étalerait sur tout le segment au lieu de rester courte.
        double rmax = 0;
        for (int i = first; i <= last; i++) rmax = Math.max(rmax, pr[i]);
        f.rScale = Math.max(1.0, err / Math.max(0.02, 0.08 * rmax));
        double[] t1 = f.leftTangent(first, last);
        double[] t2 = f.rightTangent(first, last);
        f.fitCubic(first, last, t1, t2);
    }

    /** Tangente de départ : direction vers un point suffisamment éloigné pour ne pas dépendre du bruit. */
    private double[] leftTangent(int first, int last) {
        double minD = Math.max(err * 1.5, 0.5);
        int k = first + 1;
        while (k < last && Math.hypot(px[k] - px[first], py[k] - py[first]) < minD && k - first < 6) k++;
        return norm(px[k] - px[first], py[k] - py[first]);
    }

    private double[] rightTangent(int first, int last) {
        double minD = Math.max(err * 1.5, 0.5);
        int k = last - 1;
        while (k > first && Math.hypot(px[k] - px[last], py[k] - py[last]) < minD && last - k < 6) k--;
        return norm(px[k] - px[last], py[k] - py[last]);
    }

    private static double[] norm(double x, double y) {
        double l = Math.hypot(x, y);
        if (l < 1e-12) return new double[]{1, 0};
        return new double[]{x / l, y / l};
    }

    private void fitCubic(int first, int last, double[] t1, double[] t2) {
        int n = last - first + 1;
        if (n == 2) {
            double d = Math.hypot(px[last] - px[first], py[last] - py[first]) / 3.0;
            out.add(new Cubic(px[first], py[first],
                    px[first] + t1[0] * d, py[first] + t1[1] * d,
                    px[last] + t2[0] * d, py[last] + t2[1] * d,
                    px[last], py[last], pr[first], pr[last]));
            return;
        }
        double[] u = chordLength(first, last);
        double[] b = generate(first, last, u, t1, t2);
        int[] split = {0};
        double maxErr = maxError(first, last, b, u, split);
        if (maxErr < err) { emit(first, last, b); return; }

        if (maxErr < err * 4) {
            for (int i = 0; i < 6; i++) {
                double[] up = reparameterize(first, last, u, b);
                b = generate(first, last, up, t1, t2);
                maxErr = maxError(first, last, b, up, split);
                if (maxErr < err) { emit(first, last, b); return; }
                u = up;
            }
        }
        int c = split[0];
        if (c <= first) c = first + 1;
        if (c >= last) c = last - 1;
        double[] tc = centerTangent(c);
        fitCubic(first, c, t1, tc);
        fitCubic(c, last, new double[]{-tc[0], -tc[1]}, t2);
    }

    private void emit(int first, int last, double[] b) {
        out.add(new Cubic(b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7], pr[first], pr[last]));
    }

    private double[] centerTangent(int c) {
        double v1x = px[c - 1] - px[c], v1y = py[c - 1] - py[c];
        double v2x = px[c] - px[c + 1], v2y = py[c] - py[c + 1];
        return norm((v1x + v2x) / 2, (v1y + v2y) / 2);
    }

    private double[] chordLength(int first, int last) {
        double[] u = new double[last - first + 1];
        for (int i = first + 1; i <= last; i++)
            u[i - first] = u[i - first - 1] + Math.hypot(px[i] - px[i - 1], py[i] - py[i - 1]);
        double tot = u[last - first];
        if (tot < 1e-12) tot = 1;
        for (int i = 1; i < u.length; i++) u[i] /= tot;
        u[u.length - 1] = 1;
        return u;
    }

    private double[] generate(int first, int last, double[] u, double[] t1, double[] t2) {
        int n = last - first + 1;
        double x0 = px[first], y0 = py[first], x3 = px[last], y3 = py[last];
        double c00 = 0, c01 = 0, c11 = 0, xx0 = 0, xx1 = 0;
        for (int i = 0; i < n; i++) {
            double t = u[i], m = 1 - t;
            double b0 = m * m * m, b1 = 3 * m * m * t, b2 = 3 * m * t * t, b3 = t * t * t;
            double a0x = t1[0] * b1, a0y = t1[1] * b1;
            double a1x = t2[0] * b2, a1y = t2[1] * b2;
            c00 += a0x * a0x + a0y * a0y;
            c01 += a0x * a1x + a0y * a1y;
            c11 += a1x * a1x + a1y * a1y;
            double tx = px[first + i] - ((b0 + b1) * x0 + (b2 + b3) * x3);
            double ty = py[first + i] - ((b0 + b1) * y0 + (b2 + b3) * y3);
            xx0 += a0x * tx + a0y * ty;
            xx1 += a1x * tx + a1y * ty;
        }
        double det = c00 * c11 - c01 * c01;
        double al = det == 0 ? 0 : (xx0 * c11 - xx1 * c01) / det;
        double ar = det == 0 ? 0 : (c00 * xx1 - c01 * xx0) / det;
        double seg = Math.hypot(x3 - x0, y3 - y0);
        double eps = 1e-6 * seg;
        if (al < eps || ar < eps) { al = ar = seg / 3.0; }
        // Poignées bornées : sur des données bruitées, les moindres carrés peuvent diverger.
        double cap = seg * 1.2;
        if (al > cap) al = cap;
        if (ar > cap) ar = cap;
        return new double[]{x0, y0, x0 + t1[0] * al, y0 + t1[1] * al,
                x3 + t2[0] * ar, y3 + t2[1] * ar, x3, y3};
    }

    private static double bx(double[] b, double t) {
        double m = 1 - t;
        return m * m * m * b[0] + 3 * m * m * t * b[2] + 3 * m * t * t * b[4] + t * t * t * b[6];
    }

    private static double by(double[] b, double t) {
        double m = 1 - t;
        return m * m * m * b[1] + 3 * m * m * t * b[3] + 3 * m * t * t * b[5] + t * t * t * b[7];
    }

    private double[] reparameterize(int first, int last, double[] u, double[] b) {
        double[] up = new double[u.length];
        for (int i = 0; i < u.length; i++) {
            double t = u[i], m = 1 - t;
            double qx = bx(b, t), qy = by(b, t);
            double d1x = 3 * (m * m * (b[2] - b[0]) + 2 * m * t * (b[4] - b[2]) + t * t * (b[6] - b[4]));
            double d1y = 3 * (m * m * (b[3] - b[1]) + 2 * m * t * (b[5] - b[3]) + t * t * (b[7] - b[5]));
            double d2x = 6 * (m * (b[4] - 2 * b[2] + b[0]) + t * (b[6] - 2 * b[4] + b[2]));
            double d2y = 6 * (m * (b[5] - 2 * b[3] + b[1]) + t * (b[7] - 2 * b[5] + b[3]));
            double dx = qx - px[first + i], dy = qy - py[first + i];
            double num = dx * d1x + dy * d1y;
            double den = d1x * d1x + d1y * d1y + dx * d2x + dy * d2y;
            double v = den == 0 ? t : t - num / den;
            up[i] = Math.max(0, Math.min(1, v));
        }
        // Les paramètres doivent rester croissants.
        for (int i = 1; i < up.length; i++) if (up[i] < up[i - 1]) up[i] = up[i - 1];
        up[0] = 0; up[up.length - 1] = 1;
        return up;
    }

    /** Erreur max = max(distance géométrique, écart de rayon). Renvoie aussi le point de coupure. */
    private double maxError(int first, int last, double[] b, double[] u, int[] split) {
        double worst = 0;
        int sp = (last - first + 1) / 2 + first;
        double r0 = pr[first], r3 = pr[last];
        for (int i = first + 1; i < last; i++) {
            double t = u[i - first];
            double dg = Math.hypot(bx(b, t) - px[i], by(b, t) - py[i]);
            double dr = Math.abs(r0 + (r3 - r0) * t - pr[i]) * rScale;
            double e = Math.max(dg, dr);
            if (e >= worst) { worst = e; sp = i; }
        }
        split[0] = sp;
        return worst;
    }
}
