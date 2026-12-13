package com.flashmobile.engine;

/** Réglages du Brush Tool. Toutes les longueurs sont en unités de scène (stage units). */
public final class BrushParams {
    /** Diamètre du pinceau en unités de scène. */
    public double size = 5;
    /** Pression active ? Sinon épaisseur strictement constante (hors pointes). */
    public boolean pressure = true;
    /** Rapport d'épaisseur à pression 0 (1 = pas d'effet). */
    public double minPressureRatio = 0.2;
    public double pressureGamma = 0.85;
    /** 0..1 (0..100 dans l'interface, comme « Smoothing » de Flash). Bas = anguleux et fidèle, haut = simplifié. */
    public double smoothing = 0.50;
    /** Limite de pointe des coins (rapport longueur de pointe / demi-épaisseur). <= 1 : jointures rondes. */
    public double miterLimit = 4.0;
    /** 0..1 : longueur des pointes effilées aux deux extrémités (0 = extrémités rondes pleines). */
    public double taper = 0.35;
    /** Mode Crayon « Straighten » : segments droits (Ramer-Douglas-Peucker) au lieu de courbes. */
    public boolean straighten = false;
    /** Pipeline Flash CS4 : Douglas-Peucker + spline quadratique par milieux (sinon : ajustement de Bézier cubiques). */
    public boolean flashSpline = true;
    /** Sans pression réelle : largeur dynamique selon la vitesse (flick rapide -> 0,65 du rayon). */
    public boolean velocityWidth = true;
    public int color = 0xFF000000;

    // Filtre 1€ (en pixels écran, secondes).
    public double minCutoff = 2.0;
    public double beta = 0.06;
    public double dCutoff = 1.0;

    /** Tolérance d'ajustement des courbes, en pixels écran. */
    public double fitTolerancePx() {
        return 0.12 + 4.0 * smoothing * smoothing;
    }

    /** Angle de rotation (degrés) à partir duquel un point est un coin franc : plus de lissage, moins de coins. */
    public double cornerThresholdDeg() {
        return 40 + 45 * smoothing;
    }

    /** Écart-type (pixels écran) du lissage appliqué au geste entre les coins : 0 = aucun. */
    public double smoothSigmaPx() {
        return 8.0 * Math.pow(Math.max(0, smoothing), 1.3);
    }

    /** Longueur d'une pointe, en unités de scène (0 = pas de pointe). */
    public double taperLength() {
        return taper <= 0.01 ? 0 : taper * 6.0 * size;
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
        b.miterLimit = miterLimit; b.taper = taper; b.straighten = straighten; b.flashSpline = flashSpline; b.velocityWidth = velocityWidth; b.color = color;
        b.minCutoff = minCutoff; b.beta = beta; b.dCutoff = dCutoff;
        return b;
    }
}
