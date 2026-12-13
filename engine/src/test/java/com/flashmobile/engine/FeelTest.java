package com.flashmobile.engine;

import java.util.*;

/** Tests de « sensation » : crochets, effet croissant du Smoothing, coins conservés. Échoue (code 1) si une attente est violée. */
public class FeelTest {
    static int failures = 0;
    static final Random rnd = new Random(11);

    static void check(boolean ok, String msg) {
        System.out.println((ok ? "OK    " : "ÉCHEC ") + msg);
        if (!ok) failures++;
    }

    static BrushStroke draw(double[][] path, double speed, double hz, double sigma, BrushParams p, double scale) {
        // path : polyligne dense de vérité (x,y)
        double[] cum = new double[path.length];
        for (int i = 1; i < path.length; i++) cum[i] = cum[i - 1] + Math.hypot(path[i][0] - path[i - 1][0], path[i][1] - path[i - 1][1]);
        double total = cum[path.length - 1];
        BrushEngine eng = new BrushEngine(p, scale);
        int n = (int) (total / speed * hz) + 1;
        int seg = 0;
        for (int i = 0; i < n; i++) {
            double t = i / hz, s = Math.min(total, speed * t);
            while (seg < path.length - 2 && cum[seg + 1] < s) seg++;
            double sl = cum[seg + 1] - cum[seg], u = sl < 1e-12 ? 0 : (s - cum[seg]) / sl;
            double x = path[seg][0] + (path[seg + 1][0] - path[seg][0]) * u + rnd.nextGaussian() * sigma / scale;
            double y = path[seg][1] + (path[seg + 1][1] - path[seg][1]) * u + rnd.nextGaussian() * sigma / scale;
            eng.add(x, y, 1.0, t);
        }
        return eng.end();
    }

    static double[][] dense(java.util.function.DoubleFunction<double[]> f, int n) {
        double[][] o = new double[n + 1][];
        for (int i = 0; i <= n; i++) o[i] = f.apply((double) i / n);
        return o;
    }

    static double[][] poly(double[][] v) {
        List<double[]> l = new ArrayList<>();
        for (int k = 1; k < v.length; k++) {
            double len = Math.hypot(v[k][0] - v[k - 1][0], v[k][1] - v[k - 1][1]);
            int m = Math.max(1, (int) (len / 0.5));
            for (int i = (k == 1 ? 0 : 1); i <= m; i++) {
                double t = (double) i / m;
                l.add(new double[]{v[k - 1][0] + (v[k][0] - v[k - 1][0]) * t, v[k - 1][1] + (v[k][1] - v[k - 1][1]) * t});
            }
        }
        return l.toArray(new double[0][]);
    }

    /** Rugosité : somme des variations d'angle de tangente par longueur d'arc (rad/100px), ligne centrale échantillonnée à 3 px. */
    static double roughness(BrushStroke s) {
        double[] c = s.centerline(3.0);
        int n = c.length / 3;
        double tot = 0, len = 0, prevA = 0;
        boolean has = false;
        for (int i = 1; i < n; i++) {
            double dx = c[3 * i] - c[3 * i - 3], dy = c[3 * i + 1] - c[3 * i - 2];
            double l = Math.hypot(dx, dy);
            if (l < 1e-6) continue;
            double a = Math.atan2(dy, dx);
            if (has) { double d = a - prevA; while (d > Math.PI) d -= 2 * Math.PI; while (d < -Math.PI) d += 2 * Math.PI; tot += Math.abs(d); }
            prevA = a; has = true; len += l;
        }
        return tot / Math.max(len, 1) * 100;
    }

    static double rmsVs(BrushStroke s, double[][] truth) {
        double[] c = s.centerline(1.0);
        double sum = 0; int n = c.length / 3;
        for (int i = 0; i < n; i++) {
            double best = 1e18;
            for (int k = 0; k + 1 < truth.length; k++) {
                double ax = truth[k][0], ay = truth[k][1], bx = truth[k + 1][0], by = truth[k + 1][1];
                double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
                double t = l2 < 1e-18 ? 0 : Math.max(0, Math.min(1, ((c[3 * i] - ax) * dx + (c[3 * i + 1] - ay) * dy) / l2));
                best = Math.min(best, Math.hypot(c[3 * i] - ax - t * dx, c[3 * i + 1] - ay - t * dy));
            }
            sum += best * best;
        }
        return Math.sqrt(sum / n);
    }

    /** Sans pression : la largeur suit la vitesse (rapide -> ~0,65 du rayon), lent -> rayon plein. */
    static double midRadius(double speedPxPerS) {
        BrushParams p = new BrushParams(); p.pressure = false; p.taper = 0; p.size = 10;
        BrushEngine e = new BrushEngine(p, 1.0);
        double dt = 1.0 / 120, step = speedPxPerS * dt, x = 10;
        for (int i = 0; i < 240; i++) { e.add(x, 100, 1.0, i * dt); x += step; }
        java.util.List<double[]> f = e.filtered();
        return f.get(f.size() / 2)[3];
    }

    static void velocityTest() {
        double slow = midRadius(150), fast = midRadius(3000);
        check(Math.abs(slow - 5.0) < 0.05, "trait lent : rayon plein (" + slow + ")");
        check(Math.abs(fast - 3.25) < 0.1, "flick rapide : rayon ~0,65 R (" + fast + ")");
    }

    public static void main(String[] a) {
        velocityTest();
        // 1. Crochets : ligne de 300 px avec un retour de 6 px à angle droit au bout, puis au début
        {
            double[][] line = poly(new double[][]{{50, 100}, {350, 100}});
            double[][] withEnd = poly(new double[][]{{50, 100}, {350, 100}, {350, 94}});
            double[][] withStart = poly(new double[][]{{50, 94}, {50, 100}, {350, 100}});
            BrushParams p = new BrushParams(); p.pressure = false; p.velocityWidth = false; p.taper = 0;
            BrushStroke s1 = draw(withEnd, 400, 120, 0.3, p, 1);
            BrushStroke s2 = draw(withStart, 400, 120, 0.3, p, 1);
            Cubic last = s1.segs.get(s1.segs.size() - 1), first = s2.segs.get(0);
            check(Math.abs(last.y3 - 100) < 1.5, String.format("crochet de fin supprimé : dernière ordonnée %.2f (ligne = 100, crochet = 94)", last.y3));
            check(Math.abs(first.y0 - 100) < 1.5, String.format("crochet de début supprimé : première ordonnée %.2f (ligne = 100, crochet = 94)", first.y0));
            // témoin : un vrai coin loin du bout est conservé
            double[][] corner = poly(new double[][]{{50, 100}, {250, 100}, {250, 40}});
            BrushStroke s3 = draw(corner, 400, 120, 0.3, p, 1);
            Cubic l3 = s3.segs.get(s3.segs.size() - 1);
            check(Math.abs(l3.y3 - 40) < 2.5, String.format("vrai segment final de 60 px conservé : dernière ordonnée %.2f (attendu 40)", l3.y3));
        }
        // 2. Smoothing : courbe tremblante au doigt (σ = 0,8 px, 60 Hz, 250 px/s)
        {
            double[][] truth = dense(u -> new double[]{40 + 520 * u, 150 + 60 * Math.sin(u * 7) + 25 * Math.sin(u * 17)}, 6000);
            double prev = 1e9;
            boolean mono = true;
            StringBuilder sb = new StringBuilder();
            double rmsAt41 = 0;
            for (double s : new double[]{0.0, 0.2, 0.41, 0.7, 1.0}) {
                BrushParams p = new BrushParams(); p.pressure = false; p.velocityWidth = false; p.taper = 0; p.smoothing = s;
                double rough = 0, rms = 0;
                int trials = 5;
                for (int t = 0; t < trials; t++) { BrushStroke st = draw(truth, 250, 60, 0.8, p, 1); rough += roughness(st); rms += rmsVs(st, truth); }
                rough /= trials; rms /= trials;
                if (rough > prev + 0.05) mono = false;
                prev = rough;
                if (Math.abs(s - 0.41) < 1e-9) rmsAt41 = rms;
                sb.append(String.format("  s=%.2f: rugosité=%.2f rad/100px, écart à la vérité=%.2f px%n", s, rough, rms));
            }
            System.out.print(sb);
            check(mono, "la rugosité décroît quand le Smoothing augmente");
            check(rmsAt41 < 2.0, String.format("fidélité à Smoothing 41 : écart %.2f px (< 2)", rmsAt41));
        }
        // 3. Coins conservés à tous les niveaux de Smoothing
        {
            double[][] v = {{50, 50}, {450, 50}, {450, 300}, {150, 300}, {150, 150}};
            double[][] truth = poly(v);
            // À 100, le seuil de coin (85°) dépasse un virage de 90° arrondi : les coins s'adoucissent volontairement.
            for (double s : new double[]{0.2, 0.41, 0.7}) {
                BrushParams p = new BrushParams(); p.pressure = false; p.velocityWidth = false; p.taper = 0; p.smoothing = s;
                BrushStroke st = draw(truth, 700, 120, 0.8, p, 1);
                double[] c = st.centerline(0.25);
                double worst = 0;
                for (int k = 1; k < v.length - 1; k++) {
                    double best = 1e18;
                    for (int i = 0; i < c.length / 3; i++) best = Math.min(best, Math.hypot(c[3 * i] - v[k][0], c[3 * i + 1] - v[k][1]));
                    worst = Math.max(worst, best);
                }
                check(worst < 2.5, String.format("coins nets à Smoothing %.0f : écart max au vrai sommet %.2f px (< 2,5)", s * 100, worst));
            }
        }
        // 4. Crayon « Straighten » : un tracé quasi droit donne peu de segments
        {
            double[][] truth = poly(new double[][]{{50, 50}, {400, 60}, {420, 250}});
            BrushParams p = new BrushParams(); p.pressure = false; p.velocityWidth = false; p.taper = 0; p.size = 2; p.straighten = true; p.smoothing = 0.5;
            BrushStroke st = draw(truth, 300, 60, 0.8, p, 1);
            check(st.segs.size() >= 2 && st.segs.size() <= 4, "Straighten : " + st.segs.size() + " segments droits pour 2 côtés + bruit (attendu 2 à 4)");
        }
        System.out.println(failures == 0 ? "TOUS LES TESTS DE SENSATION PASSENT" : failures + " ÉCHEC(S)");
        System.exit(failures == 0 ? 0 : 1);
    }
}
