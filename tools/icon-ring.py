# Usage: python3 tools/icon-ring.py app/src/main/res <out-res-dir> <scale>
# Reads the ring from the current icons and writes resized ones; copy the result over app/src/main/res.
# Redraws the Holotrace launcher ring bigger. The ring is perfectly round, so its look is read
# off the existing foreground as a radial profile and drawn again at a larger radius, crisply,
# at every density.
import numpy as np, sys
from PIL import Image
RES = sys.argv[1]; OUT = sys.argv[2]; SCALE = float(sys.argv[3])
src = np.array(Image.open(f"{RES}/mipmap-xxxhdpi/ic_launcher_fg.png").convert("RGBA")).astype(np.float64)
N = src.shape[0]; c = (N - 1) / 2
# premultiplied colour, averaged round the circle, every 0.1 px of radius
def bilinear(img, x, y):
    x0 = np.floor(x).astype(int); y0 = np.floor(y).astype(int); fx = x - x0; fy = y - y0
    x0 = np.clip(x0, 0, N - 2); y0 = np.clip(y0, 0, N - 2)
    return (img[y0, x0] * ((1 - fx) * (1 - fy))[..., None] + img[y0, x0 + 1] * (fx * (1 - fy))[..., None]
            + img[y0 + 1, x0] * ((1 - fx) * fy)[..., None] + img[y0 + 1, x0 + 1] * (fx * fy)[..., None])
pm = src.copy(); pm[..., :3] *= pm[..., 3:4] / 255
radii = np.arange(0, c, 0.1); ang = np.linspace(0, 2 * np.pi, 720, endpoint=False)
prof = np.array([bilinear(pm, c + r * np.cos(ang), c + r * np.sin(ang)).mean(axis=0) for r in radii])
def render(size, ss=4):
    n = size * ss; cc = (n - 1) / 2
    yy, xx = np.mgrid[0:n, 0:n]
    r = np.hypot(xx - cc, yy - cc) * (N / n) / SCALE      # radius in source pixels
    out = np.zeros((n, n, 4))
    for ch in range(4): out[..., ch] = np.interp(r, radii, prof[:, ch], right=0)
    out = out.reshape(size, ss, size, ss, 4).mean(axis=(1, 3))
    a = out[..., 3:4]; rgb = np.where(a > 0, out[..., :3] * 255 / np.maximum(a, 1e-6), 0)
    return Image.fromarray(np.dstack([np.clip(rgb, 0, 255), np.clip(a, 0, 255)]).astype(np.uint8), "RGBA")
import os
for d, fg_size, legacy in [("mdpi", 108, 48), ("hdpi", 162, 72), ("xhdpi", 216, 96), ("xxhdpi", 324, 144), ("xxxhdpi", 432, 192)]:
    os.makedirs(f"{OUT}/mipmap-{d}", exist_ok=True)
    fg = render(fg_size); fg.save(f"{OUT}/mipmap-{d}/ic_launcher_fg.png")
    # the legacy icon: background plus ring, the middle 72 of 108 dp (what a launcher shows), in the old rounded mask
    bg = Image.open(f"{RES}/mipmap-{d}/ic_launcher_bg.png").convert("RGBA")
    full = Image.alpha_composite(bg, fg)
    k = fg_size / 108; crop = full.crop((round(18 * k), round(18 * k), round(90 * k), round(90 * k))).resize((legacy, legacy), Image.LANCZOS)
    mask = Image.open(f"{RES}/mipmap-{d}/ic_launcher.png").convert("RGBA").split()[3]
    crop.putalpha(mask); crop.save(f"{OUT}/mipmap-{d}/ic_launcher.png")
print("ok")
