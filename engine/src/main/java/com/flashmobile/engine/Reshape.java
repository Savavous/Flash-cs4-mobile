package com.flashmobile.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * Commandes « Lisser » et « Redresser » de Flash sur un tracé sélectionné (plus d'appuis = effet plus fort).
 * Les coins (ruptures de tangente) sont conservés : seules les portions entre coins sont modifiées.
 */
public final class Reshape {
    private Reshape() {}

    private static List<int[]> runs(BrushStroke s) {
        List<int[]> r = new ArrayList<>();
        int a = 0;
        for (int k = 1; k < s.segs.size(); k++) {
            if (Anchors.isCorner(s, k)) { r.add(new int[]{a, k}); a = k; }
        }
        r.add(new int[]{a, s.segs.size()});
        return r;
    }

    private static double[][] sample(BrushStroke s, int a, int b) {
        List<double[]> p = new ArrayList<>();
        for (int k = a; k < b; k++) {
            Cubic c = s.segs.get(k);
            int n = Math.max(2, (int) Math.ceil(c.controlLength() / 1.5));
            for (int i = (k == a ? 0 : 1); i <= n; i++) {
                double t = (double) i / n;
                p.add(new double[]{c.x(t), c.y(t), c.r(t)});
            }
        }
        int m = p.size();
        double[][] o = new double[3][m];
        for (int i = 0; i < m; i++) for (int j = 0; j < 3; j++) o[j][i] = p.get(i)[j];
        return o;
    }

    public static BrushStroke smooth(BrushStroke s) {
        if (s.isDot()) return s;
        List<Cubic> out = new ArrayList<>();
        for (int[] r : runs(s)) {
            double[][] d = sample(s, r[0], r[1]);
            int m = d[0].length;
            if (m < 5) { for (int k = r[0]; k < r[1]; k++) out.add(s.segs.get(k)); continue; }
            BrushEngine.binomial(d[0], 12);
            BrushEngine.binomial(d[1], 12);
            BrushEngine.quadSpline(d[0], d[1], d[2], 0, m - 1, 0.6, out);
        }
        return out.isEmpty() ? s : s.withSegs(out);
    }

    public static BrushStroke straighten(BrushStroke s, double tol) {
        if (s.isDot()) return s;
        List<Cubic> out = new ArrayList<>();
        for (int[] r : runs(s)) {
            double[][] d = sample(s, r[0], r[1]);
            int m = d[0].length;
            boolean[] keep = new boolean[m];
            keep[0] = keep[m - 1] = true;
            ArrayList<int[]> st = new ArrayList<>();
            st.add(new int[]{0, m - 1});
            while (!st.isEmpty()) {
                int[] q = st.remove(st.size() - 1);
                int lo = q[0], hi = q[1];
                double dx = d[0][hi] - d[0][lo], dy = d[1][hi] - d[1][lo], len = Math.hypot(dx, dy);
                double worst = -1; int wi = -1;
                for (int i = lo + 1; i < hi; i++) {
                    double e = len < 1e-12 ? Math.hypot(d[0][i] - d[0][lo], d[1][i] - d[1][lo])
                            : Math.abs(dx * (d[1][lo] - d[1][i]) - (d[0][lo] - d[0][i]) * dy) / len;
                    if (e > worst) { worst = e; wi = i; }
                }
                if (worst > tol && wi > lo) { keep[wi] = true; st.add(new int[]{lo, wi}); st.add(new int[]{wi, hi}); }
            }
            int prev = 0;
            for (int i = 1; i < m; i++) {
                if (!keep[i]) continue;
                double x0 = d[0][prev], y0 = d[1][prev], x1 = d[0][i], y1 = d[1][i];
                out.add(new Cubic(x0, y0, x0 + (x1 - x0) / 3, y0 + (y1 - y0) / 3,
                        x0 + 2 * (x1 - x0) / 3, y0 + 2 * (y1 - y0) / 3, x1, y1, d[2][prev], d[2][i]));
                prev = i;
            }
        }
        return out.isEmpty() ? s : s.withSegs(out);
    }
}
