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
}
