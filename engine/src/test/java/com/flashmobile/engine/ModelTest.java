package com.flashmobile.engine;

import java.util.ArrayList;
import java.util.List;

/** Tests du modèle de scène : formes, gomme vectorielle, ancres, sélection, annuler/rétablir. */
public class ModelTest {
    static int fails = 0;
    static void check(boolean ok, String msg) {
        System.out.println((ok ? "OK    " : "ECHEC ") + msg);
        if (!ok) fails++;
    }

    static double polyArea(double[] p) {
        double a = 0; int n = p.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) a += p[2 * j] * p[2 * i + 1] - p[2 * i] * p[2 * j + 1];
        return Math.abs(a) / 2;
    }

    public static void main(String[] args) {
        // Oval : aire de la ligne centrale ~ pi*a*b, et fermeture détectée
        BrushStroke ov = Shapes.oval(0, 0, 200, 100, 4, 0xFF000000, 1);
        Item io = Item.of(ov, 2);
        double ar = polyArea(io.fillPolygon());
        check(io.closed, "oval fermé");
        check(Math.abs(ar - Math.PI * 100 * 50) / (Math.PI * 100 * 50) < 0.002, "aire oval " + ar + " ~ " + Math.PI * 5000);
        // Rect
        Item ir = Item.of(Shapes.rect(10, 20, 110, 80, 3, 0xFF000000, 4), 2);
        check(ir.closed && Math.abs(polyArea(ir.fillPolygon()) - 6000) < 1, "aire rect = 6000");
        check(ir.insideFill(60, 50) && !ir.insideFill(5, 50), "point dans le rectangle");
        // Trait ouvert non fermé
        Item il = Item.of(Shapes.line(0, 0, 100, 0, 10, 0xFF000000, 1), 2);
        check(!il.closed, "ligne non fermée");

        // Gomme : ligne épaisse 10, gomme R=8 centrée en x=100 -> reste jusqu'à ~87 et à partir de ~113
        BrushStroke ln = Shapes.line(0, 0, 200, 0, 10, 0xFF000000, 1);
        List<BrushStroke> cut = Eraser.cut(ln, 100, 0, 100, 0, 8);
        check(cut != null && cut.size() == 2, "gomme: 2 morceaux");
        if (cut != null && cut.size() == 2) {
            Cubic a = cut.get(0).segs.get(cut.get(0).segs.size() - 1);
            Cubic b = cut.get(1).segs.get(0);
            check(Math.abs(a.x3 - 87) < 0.1, "fin du morceau gauche x=" + a.x3);
            check(Math.abs(b.x0 - 113) < 0.1, "début du morceau droit x=" + b.x0);
        }
        check(Eraser.cut(ln, 100, 50, 100, 50, 8) == null, "gomme loin : intact");
        // Gomme balayée sur un cercle : aucun point restant dans le disque
        BrushStroke circ = Shapes.oval(0, 0, 200, 200, 6, 0xFF000000, 1);
        double ex = 100, ey = 0, R = 10;
        List<BrushStroke> rest = Eraser.cut(circ, ex, ey, ex, ey, R);
        boolean outside = rest != null && !rest.isEmpty();
        double worst = 1e9;
        if (rest != null) for (BrushStroke s : rest) {
            double[] c = s.centerline(0.25);
            for (int i = 0; i < c.length / 3; i++) worst = Math.min(worst, Math.hypot(c[3 * i] - ex, c[3 * i + 1] - ey) - (R + c[3 * i + 2]));
        }
        check(outside && worst > -0.05, "cercle gommé: restes hors du disque (marge min " + worst + ")");
        check(rest != null && rest.size() == 1, "cercle coupé en 1 morceau ouvert");
        // Gomme balayée en trait sur plusieurs cubiques
        List<BrushStroke> sw = Eraser.cut(circ, 0, 100, 200, 100, 5);
        check(sw != null && sw.size() == 3, "balayage horizontal: 3 morceaux (2 coupes + couture du cercle) (" + (sw == null ? -1 : sw.size()) + ")");
        // Gomme qui efface tout
        List<BrushStroke> all = Eraser.cut(Shapes.line(0, 0, 10, 0, 4, 0xFF000000, 1), 5, 0, 5, 0, 30);
        check(all != null && all.isEmpty(), "gomme géante : tout effacé");

        // Ancres
        BrushStroke rc = Shapes.rect(0, 0, 100, 60, 4, 0xFF000000, 4);
        check(Anchors.count(rc) == 6, "rect: 6 ancres");
        check(Anchors.isCorner(rc, 1) && !Anchors.isCorner(rc, 0), "coin détecté en 1, pas en 0");
        BrushStroke mv = Anchors.moveAnchor(rc, 1, 10, -5);
        Cubic c0 = mv.segs.get(0), c1 = mv.segs.get(1);
        check(Math.abs(c0.x3 - c1.x0) < 1e-9 && Math.abs(c0.y3 - c1.y0) < 1e-9 && Math.abs(c0.x3 - 110) < 1e-9, "ancre déplacée : continuité");
        BrushStroke ovs = Shapes.oval(0, 0, 100, 100, 4, 0xFF000000, 1);
        BrushStroke mh = Anchors.moveHandle(ovs, 0, 2, 100, 10, true);   // poignée entrante de l'ancre 1
        double[] t1 = new double[2], t2 = new double[2];
        mh.segs.get(0).tangent(1, t1); mh.segs.get(1).tangent(0, t2);
        check(Math.abs(t1[0] * t2[1] - t1[1] * t2[0]) < 1e-6 && t1[0] * t2[0] + t1[1] * t2[1] > 0.999999, "poignée lisse : tangentes colinéaires");

        // Hit tests
        Item h = Item.of(Shapes.rect(0, 0, 100, 100, 4, 0xFF000000, 4), 2).withFill(0xFFFF0000);
        check(h.hit(50, 0, 3) == Item.HIT_STROKE, "hit trait");
        check(h.hit(50, 50, 3) == Item.HIT_FILL, "hit remplissage");
        check(h.hit(150, 50, 3) == Item.HIT_NONE, "hit rien");
        Item hn = Item.of(Shapes.rect(0, 0, 100, 100, 4, 0xFF000000, 4), 2);
        check(hn.hit(50, 50, 3) == Item.HIT_NONE, "sans remplissage : l'intérieur n'est pas touché");
        check(h.touches(50, 40, 50, 60, 3) && !h.withFill(0).touches(50, 40, 50, 60, 3), "touches : remplissage seulement si rempli");
        Item moved = h.translated(10, 20);
        check(moved.hit(60, 20, 3) == Item.HIT_STROKE && moved.fill == 0xFFFF0000, "translation conserve le remplissage");

        // Cubic.sub exact
        Cubic cc = new Cubic(0, 0, 10, 30, 40, 30, 50, 0, 1, 3);
        Cubic sb = cc.sub(0.25, 0.75);
        double d = Math.max(Math.hypot(sb.x(0) - cc.x(0.25), sb.y(0) - cc.y(0.25)),
                Math.max(Math.hypot(sb.x(0.5) - cc.x(0.5), sb.y(0.5) - cc.y(0.5)), Math.hypot(sb.x(1) - cc.x(0.75), sb.y(1) - cc.y(0.75))));
        check(d < 1e-9 && Math.abs(sb.r(0.5) - cc.r(0.5)) < 1e-9, "Cubic.sub exacte (" + d + ")");

        // Lisser / Redresser
        java.util.Random rnd = new java.util.Random(3);
        List<Cubic> nz = new ArrayList<>();
        double[] nx = new double[81], ny = new double[81], nr = new double[81];
        for (int i = 0; i <= 80; i++) { nx[i] = i * 2.5; ny[i] = 2.0 * (rnd.nextDouble() - 0.5) * 2; nr[i] = 2; }
        BrushEngine.quadSpline(nx, ny, nr, 0, 80, 0.01, nz);   // courbe G1 bruitée, comme un tracé réel
        BrushStroke noisy = new BrushStroke(nz, 0xFF000000, 4, 1);
        BrushStroke sm = Reshape.smooth(noisy);
        check(sm.segs.size() < noisy.segs.size(), "Lisser réduit les points (" + noisy.segs.size() + " -> " + sm.segs.size() + ")");
        check(Math.abs(Anchors.anchor(sm, 0)[0]) < 1e-9 && Math.abs(Anchors.anchor(sm, Anchors.count(sm) - 1)[0] - 200) < 1e-9, "Lisser conserve les extrémités");
        double[] cn = noisy.centerline(1.0), cs = sm.centerline(1.0);
        double vn = 0, vs = 0;
        for (int i = 0; i < cn.length / 3; i++) vn += cn[3 * i + 1] * cn[3 * i + 1];
        for (int i = 0; i < cs.length / 3; i++) vs += cs[3 * i + 1] * cs[3 * i + 1];
        vn /= cn.length / 3; vs /= cs.length / 3;
        check(vs < 0.5 * vn, "Lisser réduit les ondulations (" + vn + " -> " + vs + ")");
        BrushStroke rs = Reshape.smooth(Shapes.rect(0, 0, 100, 60, 4, 0xFF000000, 4));
        int corners = 0;
        for (int k = 1; k < rs.segs.size(); k++) if (Anchors.isCorner(rs, k)) corners++;
        check(corners == 4, "Lisser conserve les 4 coins du rectangle (" + corners + ")");
        BrushStroke ci = Reshape.straighten(Shapes.oval(0, 0, 200, 200, 4, 0xFF000000, 4), 3.0);
        check(ci.segs.size() >= 6 && ci.segs.size() <= 24, "Redresser : le cercle devient un polygone (" + ci.segs.size() + " côtés)");

        // Annuler / rétablir
        Scene sc = new Scene(550, 400);
        List<Item> l = new ArrayList<>(sc.items());
        l.add(il); sc.commit(l);
        l = new ArrayList<>(sc.items()); l.add(ir); sc.commit(l);
        check(sc.items().size() == 2, "scène: 2 objets");
        sc.undo();
        check(sc.items().size() == 1 && sc.canRedo(), "undo -> 1");
        sc.redo();
        check(sc.items().size() == 2 && !sc.canRedo(), "redo -> 2");
        sc.undo(); l = new ArrayList<>(sc.items()); l.add(io); sc.commit(l);
        check(!sc.canRedo() && sc.items().size() == 2, "nouvelle action vide redo");
        for (int i = 0; i < 150; i++) { l = new ArrayList<>(sc.items()); sc.commit(l); }
        int n = 0; while (sc.undo()) n++;
        check(n == 100, "historique limité à 100 (" + n + ")");

        System.out.println(fails == 0 ? "TOUS LES TESTS DU MODELE PASSENT" : fails + " ECHEC(S)");
        System.exit(fails == 0 ? 0 : 1);
    }
}
