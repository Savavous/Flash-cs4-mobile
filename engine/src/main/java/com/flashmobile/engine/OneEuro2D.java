package com.flashmobile.engine;

/**
 * Filtre « 1€ » (Casiez et al.) en 2D : peu de tremblement à basse vitesse, peu de retard à haute vitesse.
 * La vitesse est partagée entre x et y pour ne pas déformer la direction.
 */
public final class OneEuro2D {
    private final double minCutoff, beta, dCutoff;
    private boolean has;
    private double lx, ly, lt, dvx, dvy, fx, fy;

    public OneEuro2D(double minCutoff, double beta, double dCutoff) {
        this.minCutoff = minCutoff; this.beta = beta; this.dCutoff = dCutoff;
    }

    private static double alpha(double cutoff, double dt) {
        double tau = 1.0 / (2 * Math.PI * cutoff);
        return 1.0 / (1.0 + tau / dt);
    }

    public double x() { return fx; }
    public double y() { return fy; }

    public void filter(double x, double y, double t) {
        if (!has) {
            has = true; lx = x; ly = y; lt = t; fx = x; fy = y; dvx = 0; dvy = 0;
            return;
        }
        double dt = Math.max(t - lt, 1e-4);
        double ad = alpha(dCutoff, dt);
        double vx = (x - lx) / dt, vy = (y - ly) / dt;
        dvx = ad * vx + (1 - ad) * dvx;
        dvy = ad * vy + (1 - ad) * dvy;
        double speed = Math.hypot(dvx, dvy);
        double a = alpha(minCutoff + beta * speed, dt);
        fx = a * x + (1 - a) * fx;
        fy = a * y + (1 - a) * fy;
        lx = x; ly = y; lt = t;
    }
}
