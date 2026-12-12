package com.flashmobile.engine;

import java.util.ArrayList;
import java.util.List;

/** Constructeurs de formes vectorielles (mêmes cubiques que le pinceau : tout reste éditable). */
public final class Shapes {
    private Shapes() {}

    private static Cubic straight(double x0, double y0, double x1, double y1, double r) {
        return new Cubic(x0, y0, x0 + (x1 - x0) / 3, y0 + (y1 - y0) / 3,
                x0 + 2 * (x1 - x0) / 3, y0 + 2 * (y1 - y0) / 3, x1, y1, r, r);
    }

    public static BrushStroke line(double x0, double y0, double x1, double y1, double size, int color, double miter) {
        List<Cubic> l = new ArrayList<>();
        l.add(straight(x0, y0, x1, y1, size / 2));
        return new BrushStroke(l, color, size, miter);
    }

    /** Rectangle : on part du milieu du côté haut, de sorte que la couture soit sur un côté (jamais sur un coin). */
    public static BrushStroke rect(double x0, double y0, double x1, double y1, double size, int color, double miter) {
        double l = Math.min(x0, x1), r = Math.max(x0, x1), t = Math.min(y0, y1), b = Math.max(y0, y1);
        double rad = size / 2, cx = (l + r) / 2;
        List<Cubic> c = new ArrayList<>();
        c.add(straight(cx, t, r, t, rad));
        c.add(straight(r, t, r, b, rad));
        c.add(straight(r, b, l, b, rad));
        c.add(straight(l, b, l, t, rad));
        c.add(straight(l, t, cx, t, rad));
        return new BrushStroke(c, color, size, miter);
    }

    private static final double K = 0.5522847498;

    public static BrushStroke oval(double x0, double y0, double x1, double y1, double size, int color, double miter) {
        double l = Math.min(x0, x1), r = Math.max(x0, x1), t = Math.min(y0, y1), b = Math.max(y0, y1);
        double cx = (l + r) / 2, cy = (t + b) / 2, a = (r - l) / 2, h = (b - t) / 2, rad = size / 2;
        List<Cubic> c = new ArrayList<>();
        c.add(new Cubic(cx, t, cx + K * a, t, r, cy - K * h, r, cy, rad, rad));
        c.add(new Cubic(r, cy, r, cy + K * h, cx + K * a, b, cx, b, rad, rad));
        c.add(new Cubic(cx, b, cx - K * a, b, l, cy + K * h, l, cy, rad, rad));
        c.add(new Cubic(l, cy, l, cy - K * h, cx - K * a, t, cx, t, rad, rad));
        return new BrushStroke(c, color, size, miter);
    }
}
