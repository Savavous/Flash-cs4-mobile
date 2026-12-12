package com.flashmobile.engine;

/** Réglages du Brush Tool. Toutes les longueurs sont en unités de scène (stage units). */
public final class BrushParams {
    /** Diamètre du pinceau en unités de scène. */
    public double size = 8;
    /** Pression active ? Sinon épaisseur strictement constante. */
    public boolean pressure = false;
    /** Rapport d'épaisseur à pression 0 (1 = pas d'effet). */
    public double minPressureRatio = 0.15;
    public double pressureGamma = 1.0;
    /** 0 = fidèle au geste, 1 = très lissé (équivalent du réglage Smooth de Flash). */
    public double smoothing = 0.5;
    /** Angle de rotation (degrés) au-delà duquel un point est traité comme un coin franc. */
    public double cornerAngleDeg = 70;
    public int color = 0xFF000000;

    // Filtre 1€ (en pixels écran, secondes).
    public double minCutoff = 2.0;
    public double beta = 0.06;
    public double dCutoff = 1.0;

    /** Tolérance d'ajustement des courbes, en pixels écran. */
    public double fitTolerancePx() {
        return 0.1 + 2.4 * smoothing * smoothing;
    }

    /** Rayon pour une pression donnée [0..1]. */
    public double radiusFor(double p) {
        if (!pressure) return 0.5 * size;
        double q = Math.pow(Math.max(0, Math.min(1, p)), pressureGamma);
        return 0.5 * size * (minPressureRatio + (1 - minPressureRatio) * q);
    }

    public BrushParams copy() {
        BrushParams b = new BrushParams();
        b.size = size; b.pressure = pressure; b.minPressureRatio = minPressureRatio;
        b.pressureGamma = pressureGamma; b.smoothing = smoothing;
        b.cornerAngleDeg = cornerAngleDeg; b.color = color;
        b.minCutoff = minCutoff; b.beta = beta; b.dCutoff = dCutoff;
        return b;
    }
}
