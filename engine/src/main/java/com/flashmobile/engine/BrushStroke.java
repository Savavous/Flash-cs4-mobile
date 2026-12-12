package com.flashmobile.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * Tracé de pinceau éditable : une chaîne de cubiques avec rayon variable. C'est le modèle
 * conservé dans le projet ; le contour rempli est régénéré à chaque niveau de zoom.
 */
public final class BrushStroke {
    public final List<Cubic> segs;
    public final int color;
    public final double size;
    /** Limite de pointe des coins ; <= 1 : jointures rondes. */
    public final double miterLimit;

    public BrushStroke(List<Cubic> segs, int color, double size, double miterLimit) {
        this.segs = segs; this.color = color; this.size = size; this.miterLimit = miterLimit;
    }

    public boolean isDot() {
        if (segs.size() != 1) return false;
        Cubic c = segs.get(0);
        return c.x0 == c.x3 && c.y0 == c.y3 && c.x1 == c.x0 && c.y1 == c.y0 && c.x2 == c.x0 && c.y2 == c.y0;
    }

    public BrushStroke withColor(int argb) { return new BrushStroke(segs, argb, size, miterLimit); }

    public BrushStroke withSegs(List<Cubic> s) { return new BrushStroke(s, color, size, miterLimit); }

    public BrushStroke translated(double dx, double dy) {
        List<Cubic> o = new ArrayList<>(segs.size());
        for (Cubic c : segs) o.add(c.translated(dx, dy));
        return new BrushStroke(o, color, size, miterLimit);
    }

    /** {minX, minY, maxX, maxY} de la ligne centrale (poignées incluses) élargie du rayon maximal. */
    public double[] bounds() {
        double a = 1e300, b = 1e300, c = -1e300, d = -1e300, r = 0;
        for (Cubic q : segs) {
            double[] xs = {q.x0, q.x1, q.x2, q.x3}, ys = {q.y0, q.y1, q.y2, q.y3};
            for (int i = 0; i < 4; i++) { a = Math.min(a, xs[i]); c = Math.max(c, xs[i]); b = Math.min(b, ys[i]); d = Math.max(d, ys[i]); }
            r = Math.max(r, Math.max(q.r0, q.r3));
        }
        return new double[]{a - r, b - r, c + r, d + r};
    }

    // ---------------------------------------------------------------- aplatissement

    private static final class Sample {
        final double x, y, r, tx, ty;
        Sample(double x, double y, double r, double tx, double ty) {
            this.x = x; this.y = y; this.r = r; this.tx = tx; this.ty = ty;
        }
    }

    /** Points de la ligne centrale (x, y, rayon), espacés d'au plus {@code step}. */
    public double[] centerline(double step) {
        List<double[]> pts = new ArrayList<>();
        for (Cubic c : segs) {
            double len = Math.hypot(c.x1 - c.x0, c.y1 - c.y0) + Math.hypot(c.x2 - c.x1, c.y2 - c.y1)
                    + Math.hypot(c.x3 - c.x2, c.y3 - c.y2);
            int n = Math.max(2, (int) Math.ceil(len / step));
            for (int i = 0; i <= n; i++) {
                double t = (double) i / n;
                pts.add(new double[]{c.x(t), c.y(t), c.r(t)});
            }
        }
        double[] o = new double[pts.size() * 3];
        for (int i = 0; i < pts.size(); i++) {
            o[3 * i] = pts.get(i)[0]; o[3 * i + 1] = pts.get(i)[1]; o[3 * i + 2] = pts.get(i)[2];
        }
        return o;
    }

    private void flatten(Cubic c, double tolStage, List<Sample> out) {
        double rmax = Math.max(Math.max(c.r0, c.r3), 1e-6);
        // Angle maximal par pas : l'erreur du contour décalé vaut ~ r·θ²/8.
        double thetaMax = Math.min(0.6, Math.sqrt(8 * tolStage / rmax));
        double[] tg = new double[2];
        c.tangent(0, tg);
        out.add(new Sample(c.x(0), c.y(0), c.r(0), tg[0], tg[1]));
        subdivide(c, 0, 1, tolStage, thetaMax, 0, out);
    }

    private void subdivide(Cubic c, double t0, double t1, double tol, double thetaMax, int depth,
                           List<Sample> out) {
        double[] a = new double[2], b = new double[2];
        c.tangent(t0, a);
        c.tangent(t1, b);
        double ang = Math.abs(Math.atan2(a[0] * b[1] - a[1] * b[0], a[0] * b[0] + a[1] * b[1]));
        boolean ok = ang <= thetaMax;
        if (ok) {
            double x0 = c.x(t0), y0 = c.y(t0), x1 = c.x(t1), y1 = c.y(t1);
            double cl = Math.hypot(x1 - x0, y1 - y0);
            for (int k = 1; k <= 3 && ok; k++) {
                double t = t0 + (t1 - t0) * k / 4.0;
                double mx = c.x(t), my = c.y(t);
                double d;
                if (cl < 1e-12) d = Math.hypot(mx - x0, my - y0);
                else d = Math.abs((x1 - x0) * (y0 - my) - (x0 - mx) * (y1 - y0)) / cl;
                if (d > tol) ok = false;
            }
        }
        if (!ok && depth < 14) {
            double tm = 0.5 * (t0 + t1);
            subdivide(c, t0, tm, tol, thetaMax, depth + 1, out);
            subdivide(c, tm, t1, tol, thetaMax, depth + 1, out);
            return;
        }
        out.add(new Sample(c.x(t1), c.y(t1), c.r(t1), b[0], b[1]));
    }

    // ---------------------------------------------------------------- contour rempli

    /**
     * Contour du tracé sous forme d'un ensemble de polygones fermés, TOUS orientés dans le même sens.
     * À remplir ensemble avec la règle NON-ZERO : le résultat est l'union des disques balayés par le
     * pinceau, plus, aux coins, la pointe (miter) ou le biseau selon {@link #miterLimit}.
     *
     * @param scale pixels écran par unité de scène (zoom)
     * @param tolPx erreur de flèche tolérée en pixels écran
     */
    public double[][] outline(double scale, double tolPx) {
        double tol = tolPx / scale;
        List<double[]> polys = new ArrayList<>();
        if (isDot()) {
            Cubic c = segs.get(0);
            polys.add(ccw(circle(c.x0, c.y0, c.r0, tol)));
            return polys.toArray(new double[0][]);
        }
        List<Sample> s = new ArrayList<>();
        for (int i = 0; i < segs.size(); i++) {
            List<Sample> part = new ArrayList<>();
            flatten(segs.get(i), tol, part);
            if (i > 0 && !s.isEmpty()) {
                Sample last = s.get(s.size() - 1), first = part.get(0);
                boolean samePos = Math.hypot(first.x - last.x, first.y - last.y) < 1e-9;
                boolean sameTan = first.tx * last.tx + first.ty * last.ty > 0.999999;
                if (samePos && sameTan) part.remove(0);   // jonction lisse : fusion
                // sinon : coin. Les deux échantillons restent (arête de longueur nulle).
            }
            s.addAll(part);
        }
        boolean miter = miterLimit > 1.0;
        int m = s.size();
        int runStart = -1;
        boolean startRound = true;
        for (int i = 0; i + 1 < m; i++) {
            Sample p = s.get(i), q = s.get(i + 1);
            double dx = q.x - p.x, dy = q.y - p.y, dl = Math.hypot(dx, dy);
            if (dl < 1e-9) {                          // coin
                if (runStart >= 0) { polys.add(runPoly(s, runStart, i, tol, startRound, !miter)); runStart = -1; }
                if (miter) { double[] w = joinWedge(p, q, tol); if (w != null) polys.add(w); }
                startRound = !miter;                  // le tronçon suivant commence à plat sur le coin
            } else if (foldedEdge(p, q, dx, dy, dl)) {   // courbure plus serrée que le rayon : capsule
                if (runStart >= 0) { polys.add(runPoly(s, runStart, i, tol, startRound, true)); runStart = -1; }
                polys.add(capsule(p, q, tol));
                startRound = true;
            } else if (runStart < 0) {
                runStart = i;
            }
        }
        if (runStart >= 0) polys.add(runPoly(s, runStart, m - 1, tol, startRound, true));
        if (polys.isEmpty()) {
            Sample p = s.get(0);
            polys.add(ccw(circle(p.x, p.y, p.r, tol)));
        }
        return polys.toArray(new double[0][]);
    }

    /** Le décalage latéral d'au moins un côté se replie-t-il sur cette arête ? */
    private static boolean foldedEdge(Sample p, Sample q, double dx, double dy, double dl) {
        for (int side = -1; side <= 1; side += 2) {
            double ax = p.x + side * (-p.ty) * p.r, ay = p.y + side * p.tx * p.r;
            double bx = q.x + side * (-q.ty) * q.r, by = q.y + side * q.tx * q.r;
            double ox = bx - ax, oy = by - ay, ol = Math.hypot(ox, oy);
            if (ox * dx + oy * dy <= 0.1 * ol * dl) return true;
        }
        return false;
    }

    /** Polygone d'un tronçon lisse [a..b] ; bouts ronds ou plats (plats : un coin les complète). */
    private static double[] runPoly(List<Sample> s, int a, int b, double tol, boolean startRound, boolean endRound) {
        DList left = new DList(), right = new DList();
        for (int i = a; i <= b; i++) {
            Sample p = s.get(i);
            double nx = -p.ty, ny = p.tx;
            left.add(p.x + nx * p.r, p.y + ny * p.r);
            right.add(p.x - nx * p.r, p.y - ny * p.r);
        }
        Sample f = s.get(a), l = s.get(b);
        DList poly = new DList();
        poly.addAll(left);
        if (endRound) arc(poly, l.x, l.y, l.r, Math.atan2(l.ty, l.tx) + Math.PI / 2, -Math.PI, tol);
        for (int i = right.size() - 1; i >= 0; i--) poly.add(right.x(i), right.y(i));
        if (startRound) arc(poly, f.x, f.y, f.r, Math.atan2(f.ty, f.tx) - Math.PI / 2, -Math.PI, tol);
        return ccw(poly.toArray());
    }

    /**
     * Jointure d'un coin : pointe (miter) si le rapport 1/cos(α/2) ne dépasse pas la limite, sinon biseau.
     * Quasi-demi-tour : disque (un biseau ferait un bout plat).
     */
    private double[] joinWedge(Sample p, Sample q, double tol) {
        double cross = p.tx * q.ty - p.ty * q.tx, dot = p.tx * q.tx + p.ty * q.ty;
        if (Math.abs(cross) < 1e-9 && dot > 0) return null;
        if (dot < -0.98) return ccw(circle(p.x, p.y, p.r, tol));
        double side = cross > 0 ? -1 : 1;          // côté extérieur du virage
        double r = p.r;
        double n0x = -p.ty, n0y = p.tx, n1x = -q.ty, n1y = q.tx;
        double cosHalf = Math.sqrt(Math.max(0, (1 + dot) / 2));
        double ratio = cosHalf < 1e-9 ? Double.MAX_VALUE : 1.0 / cosHalf;
        DList w = new DList();
        w.add(p.x, p.y);
        w.add(p.x + side * n0x * r, p.y + side * n0y * r);
        if (ratio <= miterLimit) {
            double k = side * r / (1 + dot);
            w.add(p.x + (n0x + n1x) * k, p.y + (n0y + n1y) * k);
        }
        w.add(p.x + side * n1x * r, p.y + side * n1y * r);
        return ccw(w.toArray());
    }

    /** Enveloppe convexe de deux disques (capsule à rayons variables). */
    private static double[] capsule(Sample p, Sample q, double tol) {
        double dx = q.x - p.x, dy = q.y - p.y, d = Math.hypot(dx, dy);
        if (d <= Math.abs(p.r - q.r) + 1e-12) {
            Sample big = p.r >= q.r ? p : q;
            return ccw(circle(big.x, big.y, big.r, tol));
        }
        double al = Math.atan2(dy, dx), be = Math.acos((p.r - q.r) / d);
        DList poly = new DList();
        poly.add(p.x + p.r * Math.cos(al + be), p.y + p.r * Math.sin(al + be));
        arc(poly, p.x, p.y, p.r, al + be, 2 * Math.PI - 2 * be, tol);
        poly.add(p.x + p.r * Math.cos(al - be), p.y + p.r * Math.sin(al - be));
        poly.add(q.x + q.r * Math.cos(al - be), q.y + q.r * Math.sin(al - be));
        arc(poly, q.x, q.y, q.r, al - be, 2 * be, tol);
        poly.add(q.x + q.r * Math.cos(al + be), q.y + q.r * Math.sin(al + be));
        return ccw(poly.toArray());
    }

    /** Renvoie le polygone orienté positivement (aire signée > 0). */
    private static double[] ccw(double[] xy) {
        int n = xy.length / 2;
        double a = 0;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            a += xy[2 * i] * xy[2 * j + 1] - xy[2 * j] * xy[2 * i + 1];
        }
        if (a >= 0) return xy;
        double[] r = new double[xy.length];
        for (int i = 0; i < n; i++) { r[2 * i] = xy[2 * (n - 1 - i)]; r[2 * i + 1] = xy[2 * (n - 1 - i) + 1]; }
        return r;
    }

    private static double[] circle(double cx, double cy, double r, double tol) {
        DList d = new DList();
        arc(d, cx, cy, r, 0, 2 * Math.PI, tol);
        return d.toArray();
    }

    /** Ajoute les points d'un arc de rayon r, de l'angle a0, balayant sweep (signé). Extrémités exclues. */
    private static void arc(DList out, double cx, double cy, double r, double a0, double sweep, double tol) {
        if (r <= 1e-12) return;
        double step = 2 * Math.acos(Math.max(0, 1 - Math.min(tol, r) / r));
        if (step < 0.02) step = 0.02;
        if (step > 0.8) step = 0.8;
        int n = (int) Math.ceil(Math.abs(sweep) / step);
        for (int i = 1; i < n; i++) {
            double a = a0 + sweep * i / n;
            out.add(cx + r * Math.cos(a), cy + r * Math.sin(a));
        }
        if (Math.abs(Math.abs(sweep) - 2 * Math.PI) < 1e-9) {
            out.add(cx + r * Math.cos(a0), cy + r * Math.sin(a0));
        }
    }

    /** Petite liste de doubles croissante. */
    static final class DList {
        double[] a = new double[64];
        int n;

        void add(double x, double y) {
            if (2 * n + 2 > a.length) a = java.util.Arrays.copyOf(a, a.length * 2);
            a[2 * n] = x; a[2 * n + 1] = y; n++;
        }

        void addAll(DList o) { for (int i = 0; i < o.n; i++) add(o.x(i), o.y(i)); }
        int size() { return n; }
        double x(int i) { return a[2 * i]; }
        double y(int i) { return a[2 * i + 1]; }
        double[] toArray() { return java.util.Arrays.copyOf(a, 2 * n); }
    }
}
