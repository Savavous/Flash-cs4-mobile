package com.flashmobile.engine;

/** Segment de Bézier cubique avec rayon (demi-épaisseur) interpolé linéairement entre r0 et r3. */
public final class Cubic {
    public double x0, y0, x1, y1, x2, y2, x3, y3;
    public double r0, r3;

    public Cubic(double x0, double y0, double x1, double y1, double x2, double y2,
                 double x3, double y3, double r0, double r3) {
        this.x0 = x0; this.y0 = y0; this.x1 = x1; this.y1 = y1;
        this.x2 = x2; this.y2 = y2; this.x3 = x3; this.y3 = y3;
        this.r0 = r0; this.r3 = r3;
    }

    public double x(double t) {
        double m = 1 - t;
        return m * m * m * x0 + 3 * m * m * t * x1 + 3 * m * t * t * x2 + t * t * t * x3;
    }

    public double y(double t) {
        double m = 1 - t;
        return m * m * m * y0 + 3 * m * m * t * y1 + 3 * m * t * t * y2 + t * t * t * y3;
    }

    public double r(double t) { return r0 + (r3 - r0) * t; }

    /** Tangente unitaire en t ; tolère les points de contrôle confondus. */
    public void tangent(double t, double[] out) {
        double m = 1 - t;
        double dx = 3 * (m * m * (x1 - x0) + 2 * m * t * (x2 - x1) + t * t * (x3 - x2));
        double dy = 3 * (m * m * (y1 - y0) + 2 * m * t * (y2 - y1) + t * t * (y3 - y2));
        double l = Math.hypot(dx, dy);
        if (l < 1e-9) {
            // Dérivée nulle (poignée nulle) : repli sur des directions voisines.
            double[][] tries = {
                {x2 - x0, y2 - y0}, {x3 - x1, y3 - y1}, {x3 - x0, y3 - y0}
            };
            for (double[] v : tries) {
                double ll = Math.hypot(v[0], v[1]);
                if (ll > 1e-9) { out[0] = v[0] / ll; out[1] = v[1] / ll; return; }
            }
            out[0] = 1; out[1] = 0; return;
        }
        out[0] = dx / l; out[1] = dy / l;
    }

    public Cubic translated(double dx, double dy) {
        return new Cubic(x0 + dx, y0 + dy, x1 + dx, y1 + dy, x2 + dx, y2 + dy, x3 + dx, y3 + dy, r0, r3);
    }

    /** Sépare en t (de Casteljau) ; le rayon est linéaire, donc exact des deux côtés. */
    public Cubic[] split(double t) {
        double x01 = x0 + (x1 - x0) * t, y01 = y0 + (y1 - y0) * t;
        double x12 = x1 + (x2 - x1) * t, y12 = y1 + (y2 - y1) * t;
        double x23 = x2 + (x3 - x2) * t, y23 = y2 + (y3 - y2) * t;
        double xa = x01 + (x12 - x01) * t, ya = y01 + (y12 - y01) * t;
        double xb = x12 + (x23 - x12) * t, yb = y12 + (y23 - y12) * t;
        double xm = xa + (xb - xa) * t, ym = ya + (yb - ya) * t;
        double rm = r(t);
        return new Cubic[]{
            new Cubic(x0, y0, x01, y01, xa, ya, xm, ym, r0, rm),
            new Cubic(xm, ym, xb, yb, x23, y23, x3, y3, rm, r3)};
    }

    /** Portion [t0, t1] de la courbe. */
    public Cubic sub(double t0, double t1) {
        if (t0 <= 0 && t1 >= 1) return this;
        Cubic c = this;
        double b = t1;
        if (t0 > 0) { c = split(t0)[1]; b = (t1 - t0) / (1 - t0); }
        return b >= 1 ? c : c.split(b)[0];
    }

    public double controlLength() {
        return Math.hypot(x1 - x0, y1 - y0) + Math.hypot(x2 - x1, y2 - y1) + Math.hypot(x3 - x2, y3 - y2);
    }
}
