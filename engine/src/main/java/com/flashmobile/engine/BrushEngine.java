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
    private double lastRawX, lastRawY;
    private double rawPrevX, rawPrevY, rawPrevT, speedLP;
    private boolean rawFirst = true;
    /** Vrai si le périphérique fournit une vraie pression (stylet) ; sinon la largeur suit la vitesse. */
    public boolean realPressure = false;

    /** x, y, rayon (avec pointe de départ), rayon de base, x brut, y brut. */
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
        // Vitesse écran lissée (px/s) pour la largeur dynamique sans pression.
        if (rawFirst) { rawFirst = false; speedLP = 0; }
        else {
            double dtv = Math.max(tSec - rawPrevT, 1e-3);
            double v = Math.hypot(x - rawPrevX, y - rawPrevY) * viewScale / dtv;
            double a = dtv / (dtv + 0.06);
            speedLP += a * (v - speedLP);
        }
        rawPrevX = x; rawPrevY = y; rawPrevT = tSec;
        lastRawX = x; lastRawY = y;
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
        if (params.velocityWidth && !(params.pressure && realPressure)) {
            double u = Math.max(0, Math.min(1, (speedLP - 400.0) / 1800.0));
            baseR = 0.5 * params.size * (1.0 - 0.35 * u * u * (3 - 2 * u));
        }
        double taperLen = params.taperLength();

        Live live = new Live();
        double minD = 1.5 / viewScale;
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
        pts.add(new double[]{fx, fy, r, baseR, x, y});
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
        int n0 = pts.size();
        List<Cubic> segs = new ArrayList<>();
        if (n0 == 0) return null;
        if (n0 == 1) {                      // simple pression : un point plein, sans pointe
            double[] p = pts.get(0);
            segs.add(new Cubic(p[0], p[1], p[0], p[1], p[0], p[1], p[0], p[1], p[3], p[3]));
            return new BrushStroke(segs, params.color, params.size, params.miterLimit);
        }
        double[] ax = new double[n0], ay = new double[n0], ar = new double[n0], rx = new double[n0], ry = new double[n0];
        for (int i = 0; i < n0; i++) {
            double[] q = pts.get(i);
            ax[i] = q[0]; ay[i] = q[1]; ar[i] = q[2]; rx[i] = q[4]; ry[i] = q[5];
        }
        int[] keep = hookRange(rx, ry, viewScale);          // détecté sur les points bruts : le filtre arrondit les crochets
        int n = keep[1] - keep[0] + 1;
        double[] px = java.util.Arrays.copyOfRange(ax, keep[0], keep[1] + 1);
        double[] py = java.util.Arrays.copyOfRange(ay, keep[0], keep[1] + 1);
        double[] pr = java.util.Arrays.copyOfRange(ar, keep[0], keep[1] + 1);
        // Le filtre retarde la fin de quelques pixels : le trait doit s'arrêter là où le doigt s'est levé.
        px[0] = rx[keep[0]]; py[0] = ry[keep[0]];
        if (keep[1] == n0 - 1) {
            double dEnd = Math.hypot(lastRawX - px[n - 1], lastRawY - py[n - 1]);
            if (dEnd > 0.5 / viewScale) {
                px = java.util.Arrays.copyOf(px, n + 1); py = java.util.Arrays.copyOf(py, n + 1); pr = java.util.Arrays.copyOf(pr, n + 1);
                px[n] = lastRawX; py[n] = lastRawY; pr[n] = pr[n - 1];
                n++;
            }
        } else {
            px[n - 1] = rx[keep[1]]; py[n - 1] = ry[keep[1]];
        }

        if (params.straighten) return straightStroke(px, py, pr);

        applyEndTaper(px, py, pr);
        double tol = params.fitTolerancePx() / viewScale;
        List<Integer> corners = detectCorners(px, py, params, viewScale);
        double[][] q = refineCorners(px, py, pr, corners, params, viewScale);   // {x[], y[], r[], cornerIdx[]}
        q = smoothBetweenCorners(q[0], q[1], q[2], q[3], params, viewScale);
        double[] qx = q[0], qy = q[1], qr = q[2];
        int a0 = 0;
        for (double ci : q[3]) { int c = (int) ci; chain(qx, qy, qr, a0, c, tol, segs); a0 = c; }
        chain(qx, qy, qr, a0, qx.length - 1, tol, segs);
        if (segs.isEmpty() && n >= 2) {     // dégénéré : au moins un segment
            segs.add(new Cubic(qx[0], qy[0], qx[0], qy[0], qx[qx.length - 1], qy[qy.length - 1],
                    qx[qx.length - 1], qy[qy.length - 1], qr[0], qr[qr.length - 1]));
        }
        return new BrushStroke(segs, params.color, params.size, params.miterLimit);
    }

    private void chain(double[] px, double[] py, double[] pr, int a, int b, double tol, List<Cubic> out) {
        if (params.flashSpline) quadSpline(px, py, pr, a, b, tol, out);
        else fitRange(px, py, pr, a, b, tol, out);
    }

    /**
     * Étape 4 de l'algorithme Flash : Douglas-Peucker (tolérance tau) sur la sous-chaîne [a, b], puis spline
     * quadratique « par milieux » : chaque sommet intermédiaire Q_k est point de contrôle, les ancres sont
     * aux milieux des segments (continuité C1 garantie), les bouts de chaîne (coins) restent exacts.
     * Chaque quadratique est écrite en cubique équivalente (élévation de degré exacte).
     */
    static void quadSpline(double[] px, double[] py, double[] pr, int a, int b, double tol, List<Cubic> out) {
        if (b <= a) return;
        boolean[] keep = new boolean[b - a + 1];
        keep[0] = keep[b - a] = true;
        int[] st = new int[64]; int sp = 0;
        st[sp++] = a; st[sp++] = b;
        while (sp > 0) {
            int hi = st[--sp], lo = st[--sp];
            double dx = px[hi] - px[lo], dy = py[hi] - py[lo], len = Math.hypot(dx, dy);
            double worst = -1; int wi = -1;
            for (int i = lo + 1; i < hi; i++) {
                double d = len < 1e-12 ? Math.hypot(px[i] - px[lo], py[i] - py[lo])
                        : Math.abs(dx * (py[lo] - py[i]) - (px[lo] - px[i]) * dy) / len;
                if (d > worst) { worst = d; wi = i; }
            }
            if (worst > tol && wi > lo) {
                keep[wi - a] = true;
                if (sp + 4 > st.length) st = java.util.Arrays.copyOf(st, st.length * 2);
                st[sp++] = lo; st[sp++] = wi; st[sp++] = wi; st[sp++] = hi;
            }
        }
        int cnt = 0;
        for (boolean k : keep) if (k) cnt++;
        double[] qx = new double[cnt], qy = new double[cnt], qr = new double[cnt];
        int m = 0;
        for (int i = a; i <= b; i++) if (keep[i - a]) { qx[m] = px[i]; qy[m] = py[i]; qr[m] = pr[i]; m++; }
        int p = cnt - 1;
        if (p == 1) { line(qx[0], qy[0], qr[0], qx[1], qy[1], qr[1], out); return; }
        double sx = qx[0], sy = qy[0], sr = qr[0];
        for (int k = 1; k <= p - 1; k++) {
            double ex, ey, er;
            if (k == p - 1) { ex = qx[p]; ey = qy[p]; er = qr[p]; }
            else { ex = (qx[k] + qx[k + 1]) / 2; ey = (qy[k] + qy[k + 1]) / 2; er = (qr[k] + qr[k + 1]) / 2; }
            double cx = qx[k], cy = qy[k];
            out.add(new Cubic(sx, sy, sx + 2.0 / 3 * (cx - sx), sy + 2.0 / 3 * (cy - sy),
                    ex + 2.0 / 3 * (cx - ex), ey + 2.0 / 3 * (cy - ey), ex, ey, sr, er));
            sx = ex; sy = ey; sr = er;
        }
    }

    private static void line(double x0, double y0, double r0, double x1, double y1, double r1, List<Cubic> out) {
        out.add(new Cubic(x0, y0, x0 + (x1 - x0) / 3, y0 + (y1 - y0) / 3, x0 + 2 * (x1 - x0) / 3, y0 + 2 * (y1 - y0) / 3, x1, y1, r0, r1));
    }

    /** Crayon « Straighten » : polyligne simplifiée, un coin à chaque sommet. */
    private BrushStroke straightStroke(double[] px, double[] py, double[] pr) {
        int n = px.length;
        double tol = (0.8 + 9.0 * params.smoothing) / viewScale;
        boolean[] keep = new boolean[n];
        keep[0] = keep[n - 1] = true;
        int[] stack = new int[64];
        int sp = 0;
        stack[sp++] = 0; stack[sp++] = n - 1;
        while (sp > 0) {
            int hi = stack[--sp], lo = stack[--sp];
            double dx = px[hi] - px[lo], dy = py[hi] - py[lo], len = Math.hypot(dx, dy);
            double worst = -1; int wi = -1;
            for (int i = lo + 1; i < hi; i++) {
                double d = len < 1e-12 ? Math.hypot(px[i] - px[lo], py[i] - py[lo])
                        : Math.abs(dx * (py[lo] - py[i]) - (px[lo] - px[i]) * dy) / len;
                if (d > worst) { worst = d; wi = i; }
            }
            if (worst > tol && wi > 0) {
                keep[wi] = true;
                if (sp + 4 > stack.length) stack = java.util.Arrays.copyOf(stack, stack.length * 2);
                stack[sp++] = lo; stack[sp++] = wi;
                stack[sp++] = wi; stack[sp++] = hi;
            }
        }
        List<Cubic> segs = new ArrayList<>();
        int prev = 0;
        for (int i = 1; i < n; i++) {
            if (!keep[i]) continue;
            double x0 = px[prev], y0 = py[prev], x1 = px[i], y1 = py[i];
            segs.add(new Cubic(x0, y0, x0 + (x1 - x0) / 3, y0 + (y1 - y0) / 3,
                    x0 + 2 * (x1 - x0) / 3, y0 + 2 * (y1 - y0) / 3, x1, y1, pr[prev], pr[i]));
            prev = i;
        }
        return new BrushStroke(segs, params.color, params.size, params.miterLimit);
    }

    /**
     * Retire les crochets de début et de fin : le doigt qui se pose ou se relève dessine un petit retour
     * (~6 px) à angle vif qui n'a jamais été voulu. Renvoie {premier, dernier} indices à conserver.
     */
    static int[] hookRange(double[] px, double[] py, double viewScale) {
        int n = px.length;
        int s = 0, e = n - 1;
        if (n < 8) return new int[]{s, e};
        double[] cum = cumulative(px, py);
        double H = 6.0 / viewScale;
        double Ht = 0.5 * H;                 // longueur de queue mesurée : un crochet de doigt fait ~3 à 6 px
        if (cum[n - 1] > 6 * H) {
            int j = n - 1;
            while (j > 0 && cum[n - 1] - cum[j] < Ht) j--;
            int k = j;
            while (k > 0 && cum[j] - cum[k] < 2 * H) k--;
            if (j > k && cum[j] - cum[k] >= 1.5 * H && cum[n - 1] - cum[j] >= 0.6 * Ht
                    && turn(px[j] - px[k], py[j] - py[k], px[n - 1] - px[j], py[n - 1] - py[j]) > Math.toRadians(55)) {
                int jf = n - 1;                      // coupe à H du bout : retire le crochet entier
                while (jf > 0 && cum[n - 1] - cum[jf] < H) jf--;
                e = jf;
            }
            int j2 = 0;
            while (j2 < n - 1 && cum[j2] < Ht) j2++;
            int k2 = j2;
            while (k2 < n - 1 && cum[k2] - cum[j2] < 2 * H) k2++;
            if (k2 > j2 && cum[k2] - cum[j2] >= 1.5 * H && cum[j2] >= 0.6 * Ht
                    && turn(px[j2] - px[0], py[j2] - py[0], px[k2] - px[j2], py[k2] - py[j2]) > Math.toRadians(55)) {
                int jf = 0;
                while (jf < n - 1 && cum[jf] < H) jf++;
                s = jf;
            }
        }
        if (e - s < 2) { s = 0; e = n - 1; }
        return new int[]{s, e};
    }

    private static double turn(double ux, double uy, double vx, double vy) {
        double lu = Math.hypot(ux, uy), lv = Math.hypot(vx, vy);
        if (lu < 1e-12 || lv < 1e-12) return 0;
        return Math.acos(Math.max(-1, Math.min(1, (ux * vx + uy * vy) / (lu * lv))));
    }

    /**
     * Lissage du geste entre les coins : rééchantillonnage régulier puis filtre binomial [1 2 1]/4 itéré
     * (≈ gaussienne d'écart-type σ pixels). Les coins et les extrémités sont fixes, donc les pointes restent
     * nettes ; c'est ce lissage, plus que la tolérance d'ajustement, qui fait « sentir » le Smoothing.
     */
    static double[][] smoothBetweenCorners(double[] px, double[] py, double[] pr, double[] ci,
                                           BrushParams prm, double viewScale) {
        double sigma = prm.smoothSigmaPx();
        double hPx = 1.5;
        int iters = (int) Math.min(80, Math.round(2 * sigma * sigma / (hPx * hPx)));
        if (sigma < 0.3 || iters < 1) return new double[][]{px, py, pr, ci};
        double h = hPx / viewScale;
        int n = px.length;
        double[] cum = cumulative(px, py);
        int[] fixed = new int[ci.length + 2];
        fixed[0] = 0;
        for (int k = 0; k < ci.length; k++) fixed[k + 1] = (int) ci[k];
        fixed[fixed.length - 1] = n - 1;
        BrushStroke.DList out = new BrushStroke.DList();
        double[] orad = new double[Math.max(16, n + 16)];
        int cnt = 0;
        double[] newCorner = new double[ci.length];
        for (int f = 0; f + 1 < fixed.length; f++) {
            int a = fixed[f], b = fixed[f + 1];
            if (b <= a) continue;
            double len = cum[b] - cum[a];
            int m = (int) Math.round(len / h) + 1;
            double[] rx, ry, rr;
            if (m < 5) {                      // trop court pour être rééchantillonné : copie telle quelle
                m = b - a + 1;
                rx = new double[m]; ry = new double[m]; rr = new double[m];
                for (int i = 0; i < m; i++) { rx[i] = px[a + i]; ry[i] = py[a + i]; rr[i] = pr[a + i]; }
            } else {
                rx = new double[m]; ry = new double[m]; rr = new double[m];
                int seg = a;
                for (int j = 0; j < m; j++) {
                    double target = cum[a] + len * j / (m - 1);
                    while (seg < b - 1 && cum[seg + 1] < target) seg++;
                    double sl = cum[seg + 1] - cum[seg];
                    double t = sl < 1e-12 ? 0 : Math.min(1, Math.max(0, (target - cum[seg]) / sl));
                    rx[j] = px[seg] + (px[seg + 1] - px[seg]) * t;
                    ry[j] = py[seg] + (py[seg + 1] - py[seg]) * t;
                    rr[j] = pr[seg] + (pr[seg + 1] - pr[seg]) * t;
                }
                binomial(rx, iters); binomial(ry, iters); binomial(rr, iters);
            }
            for (int j = (f == 0 ? 0 : 1); j < m; j++) {
                out.add(rx[j], ry[j]);
                if (cnt >= orad.length) orad = java.util.Arrays.copyOf(orad, orad.length * 2);
                orad[cnt++] = rr[j];
            }
            if (f < ci.length) newCorner[f] = cnt - 1;
        }
        return new double[][]{xs(out), ys(out), java.util.Arrays.copyOf(orad, cnt), newCorner};
    }

    private static void binomial(double[] v, int iters) {
        int m = v.length;
        double[] t = new double[m];
        for (int it = 0; it < iters; it++) {
            t[0] = v[0]; t[m - 1] = v[m - 1];
            for (int i = 1; i < m - 1; i++) t[i] = 0.25 * v[i - 1] + 0.5 * v[i] + 0.25 * v[i + 1];
            System.arraycopy(t, 0, v, 0, m);
        }
    }

    private static double[] xs(BrushStroke.DList d) { double[] o = new double[d.size()]; for (int i = 0; i < o.length; i++) o[i] = d.x(i); return o; }
    private static double[] ys(BrushStroke.DList d) { double[] o = new double[d.size()]; for (int i = 0; i < o.length; i++) o[i] = d.y(i); return o; }

    private void applyEndTaper(double[] px, double[] py, double[] pr) {
        double len = params.taperLength();
        if (len <= 0) return;
        int n = px.length;
        double[] cum = cumulative(px, py);
        double total = cum[n - 1];
        double te = Math.min(Math.max(len, params.taper * 0.25 * total), 0.6 * total);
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
        double spacing = cum[n - 1] / (n - 1);
        // Échelle courte : au moins 2 échantillons, sinon un coin arrondi par le filtre et étalé sur 2-3 points
        // ne montre que 45° à chacun et passe sous le seuil.
        double L = Math.max(cornerScale(prm, viewScale), 2.0 * spacing);
        double thr = Math.toRadians(prm.cornerThresholdDeg());
        double[] ang = new double[n];
        for (int k = 1; k < n - 1; k++) {
            double full = angleAt(px, py, cum, k, L);
            if (full <= thr) continue;
            // Un coin concentre son virage (angle à 3L ≈ angle à L) ; une courbe l'étale (≈ 3 fois plus à 3L).
            double wide = angleAt(px, py, cum, k, 3 * L);
            if (wide == 0 || full >= 0.7 * wide) ang[k] = full;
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
