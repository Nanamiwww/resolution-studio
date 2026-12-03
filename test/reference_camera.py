"""Recompute the reference thresholds. Pass the original camera.png and the pinned sfr.py."""
import hashlib
import importlib.util
from pathlib import Path
import sys

import numpy as np
from PIL import Image
from scipy.ndimage import gaussian_filter

photo, oracle = map(Path, sys.argv[1:3])
for file, expected in [(photo,"b0793d2adda0fa6ae899c03989482bff9a42d3d5690fc7e3648f2795d730c23a"),
                       (oracle,"d5c87e76058eb7d432b9d4a0624fe6d21b956a0f0807d735ed2bde18b48ac762")]:
    if hashlib.sha256(file.read_bytes()).hexdigest() != expected:
        raise ValueError("Input SHA-256 mismatch: " + str(file))
spec = importlib.util.spec_from_file_location("reference_sfr", oracle)
sfr = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = sfr
spec.loader.exec_module(sfr)
v = np.asarray(Image.open(photo)) / 255
linear = np.where(v <= .04045, v / 12.92, ((v + .055) / 1.055)**2.4).astype("float32")
for name, data in [("camera-edge",linear), ("camera-edge-blur",gaussian_filter(linear,1.4,mode="reflect"))]:
    region = data[116:140,100:132].T.copy()
    fixture = Path(__file__).resolve().parents[1] / "samples" / "实拍参考" / (name + ".tif")
    if not np.array_equal(region, np.asarray(Image.open(fixture))):
        raise ValueError("Packaged crop differs: " + name)
    result = sfr.compute_sfr(region)
    print(name, *(sfr._first_crossing(result.freq, result.mtf, level) for level in (.5,.2,.1)))
