package com.flashmobile.engine;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.List;
import java.util.function.DoubleFunction;
import java.util.function.DoubleUnaryOperator;
import javax.imageio.ImageIO;

/** Banc de test du moteur de pinceau : entrées synthétiques avec vérité terrain, mesures, rendus. */
public class BrushTest {
    static File outDir;
    static final Random rnd = new Random(42);
    static PrintWriter report;

    // ------------------------------------------------------------------ vérité terrain
    static final class Truth {
        final double[] x, y, cum;
        Truth(DoubleFunction<double[]> f, int n) {
            x = new double[n + 1]; y = new double[n + 1]; cum = new double[n + 1];
            for (int i = 0; i <= n; i++) {
                double[] p = f.apply((double) i / n);
                x[i] = p[0]; y[i] = p[1];
                if (i > 0) cum[i] = cum[i - 1] + Math.hypot(x[i] - x[i - 1], y[i] - y[i - 1]);
            }
        }
        double length() { return cum[cum.length - 1]; }
        double[] at(double s) {
            s = Math.max(0, Math.min(length(), s));
            int lo = 0, hi = cum.length - 1;
            while (hi - lo > 1) { int m = (lo + hi) >>> 1; if (cum[m] <= s) lo = m; else hi = m; }
            double seg = cum[hi] - cum[lo];
            double t = seg < 1e-12 ? 0 : (s - cum[lo]) / seg;
            return new double[]{x[lo] + (x[hi] - x[lo]) * t, y[lo] + (y[hi] - y[lo]) * t};
        }
    }

    static final class Input { double[] x, y, p, t; double sEnd = Double.MAX_VALUE; int n() { return x.length; } }

    static Input sample(Truth tr, double speed, double hz, double sigma, DoubleUnaryOperator pressureOfS) {
        double dur = tr.length() / speed;
        int n = (int) Math.floor(dur * hz) + 1;
        Input in = new Input();
        in.x = new double[n]; in.y = new double[n]; in.p = new double[n]; in.t = new double[n];
        for (int i = 0; i < n; i++) {
            double t = i / hz, s = Math.min(tr.length(), speed * t);
            double[] q = tr.at(s);
            in.x[i] = q[0] + rnd.nextGaussian() * sigma;
            in.y[i] = q[1] + rnd.nextGaussian() * sigma;
            in.p[i] = pressureOfS == null ? 1.0 : pressureOfS.applyAsDouble(s);
            in.t[i] = t;
            in.sEnd = s;
        }
        return in;
    }

    // ------------------------------------------------------------------ géométrie de mesure
    static double distToPolyline(double px, double py, double[] xs, double[] ys) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 1 < xs.length; i++) {
            double ax = xs[i], ay = ys[i], bx = xs[i + 1], by = ys[i + 1];
            double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
            double t = l2 < 1e-18 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / l2));
            double d = Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
            if (d < best) best = d;
        }
        return best;
    }

    /** Vérité terrain tronquée à l'abscisse curviligne du dernier échantillon saisi. */
    static double[][] clip(Truth tr, double sEnd) {
        int k = 0; while (k < tr.cum.length && tr.cum[k] <= sEnd) k++;
        double[] x = new double[k + 1], y = new double[k + 1];
        for (int i = 0; i < k; i++) { x[i] = tr.x[i]; y[i] = tr.y[i]; }
        double[] e = tr.at(Math.min(sEnd, tr.length()));
        x[k] = e[0]; y[k] = e[1];
        return new double[][]{x, y};
    }

    static double[] devStats(double[] ax, double[] ay, double[] bx, double[] by) {
        double mx = 0, sum2 = 0;
        for (int i = 0; i < ax.length; i++) {
            double d = distToPolyline(ax[i], ay[i], bx, by);
            mx = Math.max(mx, d); sum2 += d * d;
        }
        return new double[]{mx, Math.sqrt(sum2 / ax.length)};
    }

    // ------------------------------------------------------------------ exécution d'un test
    static final class Run {
        BrushStroke stroke; BrushEngine eng; double[] liveXY; double msTotal; double[] perAddNs;
        int nCorners;
    }

    static Run run(Input in, BrushParams prm, double viewScale) {
        Run r = new Run();
        r.eng = new BrushEngine(prm, viewScale);
        List<double[]> live = new ArrayList<>();
        r.perAddNs = new double[in.n()];
        long t0 = System.nanoTime();
        BrushEngine.Live lv = null;
        for (int i = 0; i < in.n(); i++) {
            long a = System.nanoTime();
            lv = r.eng.add(in.x[i], in.y[i], in.p[i], in.t[i]);
            r.perAddNs[i] = System.nanoTime() - a;
            for (int k = 0; k + 2 < lv.committed.length; k += 3) live.add(new double[]{lv.committed[k], lv.committed[k + 1]});
        }
        if (lv != null) live.add(new double[]{lv.tailX, lv.tailY});
        r.stroke = r.eng.end();
        r.msTotal = (System.nanoTime() - t0) / 1e6;
        r.liveXY = new double[live.size() * 2];
        for (int i = 0; i < live.size(); i++) { r.liveXY[2 * i] = live.get(i)[0]; r.liveXY[2 * i + 1] = live.get(i)[1]; }
        // coins = jonctions non G1
        double[] ta = new double[2], tb = new double[2];
        for (int i = 1; i < r.stroke.segs.size(); i++) {
            r.stroke.segs.get(i - 1).tangent(1, ta);
            r.stroke.segs.get(i).tangent(0, tb);
            if (ta[0] * tb[0] + ta[1] * tb[1] < 0.999) r.nCorners++;
        }
        return r;
    }

    static double[][] splitXY(double[] xy) {
        int n = xy.length / 2; double[] x = new double[n], y = new double[n];
        for (int i = 0; i < n; i++) { x[i] = xy[2 * i]; y[i] = xy[2 * i + 1]; }
        return new double[][]{x, y};
    }

    static double[][] centerXY(BrushStroke s, double step) {
        double[] c = s.centerline(step);
        int n = c.length / 3; double[] x = new double[n], y = new double[n];
        for (int i = 0; i < n; i++) { x[i] = c[3 * i]; y[i] = c[3 * i + 1]; }
        return new double[][]{x, y};
    }

    static void log(String s) { System.out.println(s); report.println(s); }

    static void metrics(String name, Input in, Run r, Truth tr, double viewScale) {
        double[][] f = centerXY(r.stroke, 1.0 / viewScale);
        double[][] tru = clip(tr, in.sEnd);
        // Densifier la vérité si trop grossière
        double[] fl = devStats(f[0], f[1], tru[0], tru[1]);
        double[] fr = devStats(tru[0], tru[1], f[0], f[1]);
        double[][] rawXY = {in.x, in.y};
        double[] rawD = devStats(rawXY[0], rawXY[1], tru[0], tru[1]);
        List<double[]> fp = r.eng.filtered();
        double[] fx = new double[fp.size()], fy = new double[fp.size()];
        for (int i = 0; i < fx.length; i++) { fx[i] = fp.get(i)[0]; fy[i] = fp.get(i)[1]; }
        double[] filD = devStats(fx, fy, tru[0], tru[1]);
        double[][] lv = splitXY(r.liveXY);
        double[] jump = devStats(lv[0], lv[1], f[0], f[1]);
        log(String.format("[%s] points=%d  cubiques=%d  coins=%d  temps total=%.1f ms", name, in.n(), r.stroke.segs.size(), r.nCorners, r.msTotal));
        log(String.format("    bruit brut vs vérité : max=%.2f rms=%.2f | après filtre : max=%.2f rms=%.2f", rawD[0], rawD[1], filD[0], filD[1]));
        log(String.format("    tracé final vs vérité : max=%.2f rms=%.2f (final→vérité)  max=%.2f rms=%.2f (vérité→final)", fl[0], fl[1], fr[0], fr[1]));
        log(String.format("    saut aperçu→final au relevé (écart max ligne centrale) : %.2f px", jump[0]));
    }

    // ------------------------------------------------------------------ rendus
    static Path2D path(double[][] polys, double scale, double ox, double oy) {
        Path2D.Double p = new Path2D.Double(Path2D.WIND_NON_ZERO);
        for (double[] xy : polys) {
            for (int i = 0; i < xy.length / 2; i++) {
                double x = (xy[2 * i] - ox) * scale, y = (xy[2 * i + 1] - oy) * scale;
                if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
            }
            p.closePath();
        }
        return p;
    }
    static int vcount(double[][] polys) { int n = 0; for (double[] q : polys) n += q.length / 2; return n; }

    static BufferedImage renderMask(BrushStroke s, double scale, double ox, double oy, int w, int h, double tolPx) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.BLACK); g.fillRect(0, 0, w, h);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
        g.setColor(Color.WHITE);
        g.fill(path(s.outline(scale, tolPx), scale, ox, oy));
        g.dispose();
        return img;
    }

    static void visual(String name, BrushStroke s, Input in, int w, int h, double scale) throws IOException {
        int W = (int) (w * scale), H = (int) (h * scale);
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE); g.fillRect(0, 0, W, H);
        g.setColor(new Color(0, 0, 0, 200));
        g.fill(path(s.outline(scale, 0.1), scale, 0, 0));
        g.setStroke(new BasicStroke(1f));
        double[] c = s.centerline(1.0 / scale);
        g.setColor(new Color(0, 170, 255));
        Path2D.Double cl = new Path2D.Double();
        for (int i = 0; i < c.length / 3; i++) { if (i == 0) cl.moveTo(c[3 * i] * scale, c[3 * i + 1] * scale); else cl.lineTo(c[3 * i] * scale, c[3 * i + 1] * scale); }
        g.draw(cl);
        g.setColor(new Color(255, 0, 0, 160));
        int step = Math.max(1, in.n() / 400);
        for (int i = 0; i < in.n(); i += step) g.fillOval((int) (in.x[i] * scale) - 1, (int) (in.y[i] * scale) - 1, 3, 3);
        g.setColor(new Color(0, 200, 0));
        for (Cubic cu : s.segs) g.fillRect((int) (cu.x0 * scale) - 2, (int) (cu.y0 * scale) - 2, 5, 5);
        g.dispose();
        ImageIO.write(img, "png", new File(outDir, name + ".png"));
    }

    static void dumpRaster(String name, BrushStroke s, double scale, double ox, double oy, int w, int h, double r) throws IOException {
        ImageIO.write(renderMask(s, scale, ox, oy, w, h, 0.05), "png", new File(outDir, name + "_mask.png"));
        double step = 0.15 / scale;
        double x0 = ox - 3 * r, y0 = oy - 3 * r, x1 = ox + w / scale + 3 * r, y1 = oy + h / scale + 3 * r;
        try (PrintWriter pw = new PrintWriter(new File(outDir, name + "_center.csv"))) {
            for (Cubic c : s.segs) {
                double minx = Math.min(Math.min(c.x0, c.x1), Math.min(c.x2, c.x3)), maxx = Math.max(Math.max(c.x0, c.x1), Math.max(c.x2, c.x3));
                double miny = Math.min(Math.min(c.y0, c.y1), Math.min(c.y2, c.y3)), maxy = Math.max(Math.max(c.y0, c.y1), Math.max(c.y2, c.y3));
                if (maxx < x0 || minx > x1 || maxy < y0 || miny > y1) continue;
                double len = Math.hypot(c.x1 - c.x0, c.y1 - c.y0) + Math.hypot(c.x2 - c.x1, c.y2 - c.y1) + Math.hypot(c.x3 - c.x2, c.y3 - c.y2);
                int n = Math.max(2, (int) Math.ceil(len / step));
                for (int i = 0; i <= n; i++) { double t = (double) i / n; pw.printf(Locale.ROOT, "%.6f,%.6f,%.6f%n", c.x(t), c.y(t), c.r(t)); }
            }
        }
        try (PrintWriter pw = new PrintWriter(new File(outDir, name + "_meta.json"))) {
            StringBuilder cs = new StringBuilder();
            double[] ta = new double[2], tb = new double[2];
            for (int i = 1; i < s.segs.size(); i++) {
                s.segs.get(i - 1).tangent(1, ta); s.segs.get(i).tangent(0, tb);
                if (ta[0] * tb[0] + ta[1] * tb[1] < 0.999) {
                    if (cs.length() > 0) cs.append(',');
                    cs.append(String.format(Locale.ROOT, "[%.4f,%.4f]", s.segs.get(i).x0, s.segs.get(i).y0));
                }
            }
            pw.printf(Locale.ROOT, "{\"scale\":%f,\"ox\":%f,\"oy\":%f,\"w\":%d,\"h\":%d,\"r\":%f,\"corners\":[%s]}%n", scale, ox, oy, w, h, r, cs);
        }
    }

    static void rasterCase(String name, Run r, int w, int h, double radius) throws IOException {
        dumpRaster(name, r.stroke, 2.0, 0, 0, w * 2, h * 2, radius);
    }

    // ------------------------------------------------------------------ scénarios
    /** Réglages des scénarios historiques : jointures rondes, sans pointes, comme avant le style Flash. */
    static BrushParams base(double size) {
        BrushParams p = new BrushParams();
        p.size = size; p.pressure = false; p.velocityWidth = false; p.smoothing = 0.5; p.miterLimit = 1; p.taper = 0;
        return p;
    }

    public static void main(String[] args) throws Exception {
        outDir = new File(args.length > 0 ? args[0] : "out");
        outDir.mkdirs();
        report = new PrintWriter(new File(outDir, "report.txt"));
        String only = args.length > 1 ? args[1] : "";

        // 1. Cercle rapide
        {
            Truth tr = new Truth(u -> new double[]{320 + 180 * Math.cos(u * 2 * Math.PI * 1.3), 320 + 180 * Math.sin(u * 2 * Math.PI * 1.3)}, 8000);
            Input in = sample(tr, 900, 120, 0.0, null);
            Run r = run(in, base(14), 1);
            metrics("cercle_rapide", in, r, tr, 1);
            visual("cercle_rapide", r.stroke, in, 640, 640, 1.5);
            rasterCase("cercle_rapide", r, 640, 640, 7);
        }
        // 2. Spirale serrée (rayon de courbure < demi-épaisseur au centre)
        {
            Truth tr = new Truth(u -> { double th = u * 2 * Math.PI * 10.5; double rr = 4 + 24 / (2 * Math.PI) * th; return new double[]{300 + rr * Math.cos(th), 300 + rr * Math.sin(th)}; }, 40000);
            Input in = sample(tr, 450, 90, 0.0, null);
            Run r = run(in, base(18), 1);
            metrics("spirale", in, r, tr, 1);
            visual("spirale", r.stroke, in, 600, 600, 1.5);
            rasterCase("spirale", r, 600, 600, 9);
        }
        // 3a. Zigzag à coins aigus, rapide
        {
            double[][] v = {{40, 60}, {560, 120}, {60, 200}, {560, 280}, {60, 360}, {560, 440}};
            Truth tr = polyline(v);
            Input in = sample(tr, 1500, 120, 0.0, null);
            Run r = run(in, base(12), 1);
            metrics("zigzag_aigu (4 coins attendus)", in, r, tr, 1);
            reportCornerDist(r, v);
            visual("zigzag", r.stroke, in, 620, 500, 1.5);
            rasterCase("zigzag", r, 620, 500, 6);
        }
        // 3b. Chemin à angles droits
        {
            double[][] v = {{50, 50}, {450, 50}, {450, 300}, {150, 300}, {150, 150}};
            Truth tr = polyline(v);
            Input in = sample(tr, 1200, 120, 0.0, null);
            Run r = run(in, base(10), 1);
            metrics("angles_droits (3 coins attendus)", in, r, tr, 1);
            reportCornerDist(r, v);
            visual("angles_droits", r.stroke, in, 520, 360, 1.5);
        }
        // 4. Ligne lente avec bruit tactile
        for (double sm : new double[]{0.0, 0.5}) {
            Truth tr = new Truth(u -> new double[]{50 + 400 * u, 100 + 60 * u}, 400);
            Input in = sample(tr, 60, 90, 0.6, null);
            BrushParams p = base(6); p.smoothing = sm;
            Run r = run(in, p, 1);
            metrics("ligne_lente_bruit sigma=0.6 smoothing=" + sm, in, r, tr, 1);
            if (sm == 0.5) visual("ligne_lente", r.stroke, in, 500, 200, 3);
        }
        // 5a. Huit (auto-intersection)
        {
            Truth tr = new Truth(u -> new double[]{300 + 250 * Math.sin(u * 2 * Math.PI), 200 + 140 * Math.sin(2 * u * 2 * Math.PI)}, 20000);
            Input in = sample(tr, 800, 120, 0.0, null);
            Run r = run(in, base(26), 1);
            metrics("huit_auto_intersection", in, r, tr, 1);
            visual("huit", r.stroke, in, 600, 400, 1.5);
            rasterCase("huit", r, 600, 400, 13);
        }
        // 5b. Boucles cursives très serrées (epaisseur > rayon de boucle)
        {
            Truth tr = new Truth(u -> { double th = u * 2 * Math.PI * 5; return new double[]{40 + 22 * th - 40 * Math.sin(th), 200 - 40 * Math.cos(th)}; }, 20000);
            Input in = sample(tr, 700, 120, 0.0, null);
            Run r = run(in, base(30), 1);
            metrics("boucles_cursives", in, r, tr, 1);
            visual("cursif", r.stroke, in, 760, 300, 1.5);
            rasterCase("cursif", r, 760, 300, 15);
        }
        // 6. Pression variable
        {
            Truth tr = new Truth(u -> new double[]{40 + 600 * u, 150 + 60 * Math.sin(u * 14)}, 6000);
            Input in = sample(tr, 500, 120, 0.0, s -> 0.55 + 0.45 * Math.sin(s / 70.0));
            BrushParams p = base(34); p.pressure = true;
            Run r = run(in, p, 1);
            metrics("pression_sinusoidale", in, r, tr, 1);
            double maxDr = 0;
            double[] c = r.stroke.centerline(0.5);
            List<double[]> fp = r.eng.filtered();
            for (double[] q : fp) {
                double best = 1e18, rr = 0;
                for (int i = 0; i < c.length / 3; i++) { double d = Math.hypot(c[3 * i] - q[0], c[3 * i + 1] - q[1]); if (d < best) { best = d; rr = c[3 * i + 2]; } }
                maxDr = Math.max(maxDr, Math.abs(rr - q[2]));
            }
            log(String.format("    erreur de rayon max (tracé final vs pression saisie) : %.2f (rayon max %.1f)", maxDr, 17.0));
            visual("pression", r.stroke, in, 680, 300, 1.5);
        }
        // 7. Courbes rapides, échantillonnage grossier
        for (double hz : new double[]{60, 120}) {
            Truth tr = new Truth(u -> new double[]{300 + 230 * Math.sin(u * 6.5) + 40 * Math.sin(u * 19), 250 + 170 * Math.cos(u * 5.3) + 30 * Math.cos(u * 23)}, 30000);
            Input in = sample(tr, 2600, hz, 0.0, null);
            Run r = run(in, base(10), 1);
            metrics("courbe_rapide_2600px/s @" + (int) hz + "Hz", in, r, tr, 1);
            visual("rapide_" + (int) hz, r.stroke, in, 600, 500, 1.5);
        }
        // 8. Performance sur trait très long
        for (int n : new int[]{10000, 100000}) {
            Truth tr = longWalk(n);
            Input in = new Input();
            in.x = new double[n]; in.y = new double[n]; in.p = new double[n]; in.t = new double[n];
            for (int i = 0; i < n; i++) { in.x[i] = tr.x[i]; in.y[i] = tr.y[i]; in.p[i] = 1; in.t[i] = i / 120.0; }
            Run r = run(in, base(6), 1);
            double[] ns = r.perAddNs.clone(); Arrays.sort(ns);
            double avg = 0; for (double v : r.perAddNs) avg += v; avg /= n;
            long t0 = System.nanoTime();
            double[][] poly = r.stroke.outline(1, 0.25);
            double tess = (System.nanoTime() - t0) / 1e6;
            log(String.format("[perf n=%d] add(): moyenne=%.0f ns  p99=%.0f ns  max=%.0f ns | tracé complet %.0f ms | cubiques=%d | tessellation=%.0f ms (%d sommets)",
                    n, avg, ns[(int) (n * 0.99)], ns[n - 1], r.msTotal, r.stroke.segs.size(), tess, vcount(poly)));
        }
        // 9. Zoom : mêmes tracés, rendu à fort grossissement
        {
            Truth tr = new Truth(u -> { double th = u * 2 * Math.PI * 4; double rr = 20 + 24 / (2 * Math.PI) * th; return new double[]{300 + rr * Math.cos(th), 300 + rr * Math.sin(th)}; }, 20000);
            Input in = sample(tr, 450, 90, 0.0, null);
            Run r = run(in, base(18), 1);
            double[] c = r.stroke.centerline(1);
            int mid = c.length / 3 / 2;
            for (double z : new double[]{1, 4, 16, 64}) {
                double cx = c[3 * mid], cy = c[3 * mid + 1];
                int W = 800, H = 800;
                double ox = cx - W / 2.0 / z, oy = cy - H / 2.0 / z;
                long t0 = System.nanoTime();
                double[][] poly = r.stroke.outline(z, 0.25);
                double ms = (System.nanoTime() - t0) / 1e6;
                log(String.format("[zoom x%.0f] sommets=%d  polygones=%d  tessellation=%.1f ms", z, vcount(poly), poly.length, ms));
                dumpRaster("zoom" + (int) z, r.stroke, z, ox, oy, W, H, 9);
                ImageIO.write(renderMask(r.stroke, z, ox, oy, W, H, 0.25), "png", new File(outDir, "zoom" + (int) z + "_view.png"));
            }
        }

        // 10. Style Flash : pointes de coins (miter), biseau au-delà de la limite, pointes effilées
        {
            double[][] v = {{50, 50}, {450, 50}, {450, 300}, {150, 300}, {150, 150}};
            Truth tr = polyline(v);
            Input in = sample(tr, 1200, 120, 0.3, null);
            BrushParams p = base(12); p.miterLimit = 6; p.smoothing = 0.41;
            Run r = run(in, p, 1);
            metrics("flash_angles_droits miter=6 (3 coins attendus)", in, r, tr, 1);
            reportCornerDist(r, v);
            reportMiterTips(r, v, 6, 6.0);
            visual("flash_angles_droits", r.stroke, in, 520, 360, 1.5);
            dumpRaster("flashcoins", r.stroke, 2.0, 0, 0, 1040, 720, 6);
        }
        {
            double[][] v = {{40, 60}, {560, 120}, {60, 200}, {560, 280}, {60, 360}, {560, 440}};
            Truth tr = polyline(v);
            Input in = sample(tr, 1500, 120, 0.3, null);
            BrushParams p = base(12); p.miterLimit = 6; p.smoothing = 0.41;
            Run r = run(in, p, 1);
            metrics("flash_zigzag_aigu miter=6 (4 coins attendus, biseautés si > limite)", in, r, tr, 1);
            reportCornerDist(r, v);
            visual("flash_zigzag", r.stroke, in, 620, 500, 1.5);
            dumpRaster("flashzig", r.stroke, 2.0, 0, 0, 1240, 1000, 6);
        }
        // Pointes : l'épaisseur doit tomber à ~0 aux deux bouts et rester pleine au milieu.
        {
            Truth tr = new Truth(u -> new double[]{40 + 500 * u, 120 + 40 * Math.sin(u * 6)}, 4000);
            Input in = sample(tr, 600, 120, 0.0, null);
            BrushParams p = base(10); p.taper = 0.35; p.miterLimit = 4;
            Run r = run(in, p, 1);
            double[] c = r.stroke.centerline(0.5);
            int m = c.length / 3;
            double rEnd0 = c[2], rEnd1 = c[3 * (m - 1) + 2], rMid = c[3 * (m / 2) + 2];
            double len = 0; for (int i = 1; i < m; i++) len += Math.hypot(c[3 * i] - c[3 * i - 3], c[3 * i + 1] - c[3 * i - 2]);
            double acc = 0, at90 = -1;
            for (int i = 1; i < m && at90 < 0; i++) { acc += Math.hypot(c[3 * i] - c[3 * i - 3], c[3 * i + 1] - c[3 * i - 2]); if (c[3 * i + 2] >= 0.9 * 5) at90 = acc; }
            log(String.format("[pointes taper=0.35 size=10] rayon départ=%.2f arrivée=%.2f milieu=%.2f (plein=5.00) | longueur trait=%.0f | rayon à 90%% atteint à %.1f de l'origine (pointe nominale %.1f)",
                    rEnd0, rEnd1, rMid, len, at90, p.taperLength()));
            visual("flash_pointes", r.stroke, in, 580, 220, 2);
        }
        // Démo : tête + cheveux en pointes, tracés rapides façon croquis, réglages par défaut
        {
            List<BrushStroke> list = new ArrayList<>();
            BrushParams p = new BrushParams();   // défauts : Smoothing 41, miter 4, pointes 35 %, pression
            p.size = 6;
            double[][][] shapes = {
                // contour de tête avec angles
                {{60, 210}, {70, 120}, {120, 60}, {200, 40}, {270, 70}, {300, 130}, {290, 200}},
                // cheveux en pointes
                {{80, 200}, {40, 170}, {90, 160}, {55, 120}, {110, 125}, {85, 80}, {140, 100}},
                // œil/sourcil
                {{150, 150}, {200, 140}, {245, 150}},
                {{165, 165}, {200, 172}, {235, 160}},
                // pointes de cheveux supérieures
                {{210, 60}, {250, 20}, {245, 70}, {290, 50}},
                // griffonnage rapide (zigzag serré)
                {{120, 250}, {150, 290}, {170, 240}, {200, 295}, {225, 245}, {255, 290}},
                // bouche : courbe douce
                {{150, 200}, {190, 215}, {230, 205}},
            };
            Random q = new Random(5);
            for (double[][] v : shapes) {
                Truth tr = polyline(v);
                double sp = 700 + q.nextInt(500);
                Input in = sample(tr, sp, 120, 0.25, sArg -> 0.55 + 0.4 * Math.sin(sArg / 40.0));
                list.add(run(in, p, 1).stroke);
            }
            int W = 340, H = 320; double sc = 3;
            BufferedImage img = new BufferedImage((int) (W * sc), (int) (H * sc), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(Color.WHITE); g.fillRect(0, 0, img.getWidth(), img.getHeight());
            g.setColor(Color.BLACK);
            for (BrushStroke st : list) g.fill(path(st.outline(sc, 0.1), sc, 0, 0));
            g.dispose();
            ImageIO.write(img, "png", new File(outDir, "flash_demo.png"));
            log("[flash_demo] " + list.size() + " tracés, cubiques par tracé : " + cubicCounts(list));
        }
        report.close();
    }

    static String cubicCounts(List<BrushStroke> l) {
        StringBuilder sb = new StringBuilder();
        for (BrushStroke s : l) sb.append(s.segs.size()).append(' ');
        return sb.toString().trim();
    }

    /** Pointe attendue d'un coin à angle droit (ou autre) : sommet + côté extérieur · r · (n0+n1)/(1+t0·t1). */
    static void reportMiterTips(Run r, double[][] v, double radius, double limit) {
        double[][] polys = r.stroke.outline(1, 0.05);
        StringBuilder sb = new StringBuilder("    pointe de coin : écart entre pointe théorique et sommet le plus proche du contour (px) :");
        for (int k = 1; k < v.length - 1; k++) {
            double t0x = v[k][0] - v[k - 1][0], t0y = v[k][1] - v[k - 1][1], l0 = Math.hypot(t0x, t0y);
            double t1x = v[k + 1][0] - v[k][0], t1y = v[k + 1][1] - v[k][1], l1 = Math.hypot(t1x, t1y);
            t0x /= l0; t0y /= l0; t1x /= l1; t1y /= l1;
            double cross = t0x * t1y - t0y * t1x, dot = t0x * t1x + t0y * t1y;
            double ratio = 1.0 / Math.sqrt(Math.max(1e-9, (1 + dot) / 2));
            if (ratio > limit) { sb.append(" (biseau)"); continue; }
            double side = cross > 0 ? -1 : 1, kk = side * radius / (1 + dot);
            double ex = v[k][0] + (-t0y - t1y) * kk, ey = v[k][1] + (t0x + t1x) * kk;
            double best = 1e18;
            for (double[] poly : polys) for (int i = 0; i < poly.length / 2; i++)
                best = Math.min(best, Math.hypot(poly[2 * i] - ex, poly[2 * i + 1] - ey));
            sb.append(String.format(" %.2f", best));
        }
        log(sb.toString());
    }

    static Truth polyline(double[][] v) {
        double[] cum = new double[v.length];
        for (int i = 1; i < v.length; i++) cum[i] = cum[i - 1] + Math.hypot(v[i][0] - v[i - 1][0], v[i][1] - v[i - 1][1]);
        double tot = cum[v.length - 1];
        return new Truth(u -> {
            double s = u * tot; int i = 1;
            while (i < v.length - 1 && cum[i] < s) i++;
            double t = (s - cum[i - 1]) / (cum[i] - cum[i - 1]);
            return new double[]{v[i - 1][0] + (v[i][0] - v[i - 1][0]) * t, v[i - 1][1] + (v[i][1] - v[i - 1][1]) * t};
        }, (int) (tot / 0.5));
    }

    static void reportCornerDist(Run r, double[][] v) {
        double[] c = r.stroke.centerline(0.25);
        StringBuilder sb = new StringBuilder("    écart du tracé final au vrai sommet (px) :");
        for (int k = 1; k < v.length - 1; k++) {
            double best = 1e18;
            for (int i = 0; i < c.length / 3; i++) best = Math.min(best, Math.hypot(c[3 * i] - v[k][0], c[3 * i + 1] - v[k][1]));
            sb.append(String.format(" %.1f", best));
        }
        log(sb.toString());
    }

    static Truth longWalk(int n) {
        double[] x = new double[n], y = new double[n];
        double h = 0, px = 0, py = 0;
        Random q = new Random(7);
        for (int i = 0; i < n; i++) {
            h += q.nextGaussian() * 0.06;
            px += 5 * Math.cos(h); py += 5 * Math.sin(h);
            x[i] = px; y[i] = py;
        }
        Truth t = new Truth(u -> new double[]{0, 0}, 1);
        // Reconstruit un Truth à partir des points
        return new Truth(u -> { int i = (int) Math.min(n - 1, Math.round(u * (n - 1))); return new double[]{x[i], y[i]}; }, n - 1);
    }
}
