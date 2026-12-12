#!/usr/bin/env python3
"""Compare le masque rendu par Java à la vérité géométrique : union de disques le long de la ligne centrale.

- trous    : pixels nettement à l'intérieur du pinceau (>1 px de marge) absents du rendu
- excès    : pixels du rendu nettement hors du pinceau (>1 px de marge)
- bord     : pixels dans la bande ±1 px (tolérés : quantification du raster)
"""
import json, sys, os
import numpy as np
from PIL import Image
from scipy.spatial import cKDTree

d = sys.argv[1]
names = sys.argv[2:]
tot_bad = 0
for name in names:
    meta = json.load(open(os.path.join(d, name + "_meta.json")))
    S, ox, oy, W, H, r = meta["scale"], meta["ox"], meta["oy"], meta["w"], meta["h"], meta["r"]
    mask = np.array(Image.open(os.path.join(d, name + "_mask.png")).convert("L")) > 127
    pts = np.loadtxt(os.path.join(d, name + "_center.csv"), delimiter=",", ndmin=2)
    if pts.size == 0:
        print(f"{name}: aucun point de ligne centrale dans la fenêtre"); continue
    tree = cKDTree(pts[:, :2])
    ys, xs = np.mgrid[0:H, 0:W]
    px = ox + (xs + 0.5) / S
    py = oy + (ys + 0.5) / S
    dist, _ = tree.query(np.c_[px.ravel(), py.ravel()], k=1)
    dist = dist.reshape(H, W)
    margin = 1.0 / S                      # 1 pixel écran en unités de scène
    inside = dist <= r - margin
    outside = dist >= r + margin
    holes = int(np.count_nonzero(inside & ~mask))
    excess = int(np.count_nonzero(outside & mask))
    band = int(np.count_nonzero(~inside & ~outside & (mask != (dist <= r))))
    area_ref = int(np.count_nonzero(dist <= r))
    area_got = int(np.count_nonzero(mask))
    status = "OK " if holes == 0 and excess == 0 else "ÉCHEC"
    if holes or excess: tot_bad += 1
    print(f"{status} {name:18s} trous={holes:6d} excès={excess:6d} bord_différent={band:6d} "
          f"aire rendu/réf={area_got/max(area_ref,1):.4f}")
sys.exit(1 if tot_bad else 0)
