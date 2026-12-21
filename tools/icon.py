# Draws the Holotrace icon: a holo wheel seen straight on, like looking into a tunnel. A dark
# tyre, a bright near rim ring, the far rim as a smaller ring inside it, and an even glow lining
# the inside of the tyre between them, with the middle open.
#
# Usage: python3 tools/icon.py            (run from the repo root; needs pillow, numpy, cairocffi)
# Writes the launcher icons (adaptive foreground + background, and the legacy icon for old
# Android versions) at every density, plus the website's icon and favicon.
import math, os
import cairocffi as cairo
import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter

CYAN = (0.25, 0.92, 1.0)    # rim rings
GLOW = (0.12, 0.62, 0.95)   # inside of the tyre
TYRE = (0.10, 0.13, 0.20)
EDGE = (0.30, 0.38, 0.55)   # the tyre's outline, like the cycles' ink edge

# Sizes are shares of the visible icon (the middle 72 of the adaptive icon's 108 dp).
OUTER = 0.31     # tyre radius
NEAR = 0.78      # near rim ring radius, as a share of the tyre radius
FAR = 0.72       # far rim ring, as a share of the near one (perspective)


def gradient(ctx, size):
    g = cairo.LinearGradient(0, 0, 0, size)
    g.add_color_stop_rgb(0, 0.04, 0.09, 0.19); g.add_color_stop_rgb(1, 0.01, 0.03, 0.08)
    ctx.set_source(g); ctx.paint()


def circle(ctx, c, r):
    ctx.new_path(); ctx.arc(c, c, r, 0, 2 * math.pi)


def image(surface, size):
    a = np.ndarray((size, size, 4), np.uint8, surface.get_data()).copy()
    return Image.fromarray(a[..., [2, 1, 0, 3]], "RGBA")


def draw(size, visible):
    """The icon on its background at [size] px, where the visible icon spans [visible] px.
    Returns (full picture, the tyre's mask)."""
    c = size / 2; R = OUTER * visible; ri = R * NEAR; rf = ri * FAR
    base = cairo.ImageSurface(cairo.FORMAT_ARGB32, size, size); ctx = cairo.Context(base)
    rings = cairo.ImageSurface(cairo.FORMAT_ARGB32, size, size); rc = cairo.Context(rings)
    tyre = cairo.ImageSurface(cairo.FORMAT_ARGB32, size, size); tc = cairo.Context(tyre)
    gradient(ctx, size)
    # the tyre, with its outline
    circle(ctx, c, R); ctx.set_source_rgb(*TYRE); ctx.fill_preserve()
    ctx.set_source_rgb(*EDGE); ctx.set_line_width(visible * 0.007); ctx.stroke()
    circle(tc, c, R + visible * 0.004); tc.set_source_rgb(1, 1, 1); tc.fill()
    # the opening: background, the glow lining the tyre, and the open middle
    ctx.save(); circle(ctx, c, ri); ctx.clip(); gradient(ctx, size)
    ctx.set_source_rgba(*GLOW, 0.5); ctx.paint(); ctx.restore()
    ctx.save(); circle(ctx, c, rf); ctx.clip(); gradient(ctx, size); ctx.restore()
    circle(tc, c, ri); tc.set_operator(cairo.OPERATOR_CLEAR); tc.fill()
    # the two rim rings, drawn sharp on the picture and again on their own for the glow
    for t in (ctx, rc):
        t.set_source_rgb(*CYAN)
        circle(t, c, rf); t.set_line_width(R * 0.045); t.stroke()
        circle(t, c, ri); t.set_line_width(R * 0.075); t.stroke()
    pic = image(base, size).convert("RGB"); rg = image(rings, size).convert("RGB")
    pic = ImageChops.add(pic, rg.filter(ImageFilter.GaussianBlur(visible * 14 / 432)))
    pic = ImageChops.add(pic, rg.filter(ImageFilter.GaussianBlur(visible * 3 / 432)))
    return pic, image(tyre, size).split()[3]


def background(size):
    s = cairo.ImageSurface(cairo.FORMAT_ARGB32, size, size); gradient(cairo.Context(s), size)
    return image(s, size).convert("RGB")


def foreground(size):
    """The adaptive icon's foreground: the picture with the background taken back out, so the
    glow stays see-through. The tyre is kept solid."""
    pic, tyre = draw(size, size * 72 / 108)
    full = np.asarray(pic, np.float64) / 255; bg = np.asarray(background(size), np.float64) / 255
    d = full - bg
    up = np.where(d > 0, d / np.maximum(1 - bg, 1e-6), 0).max(axis=2)
    down = np.where(d < 0, -d / np.maximum(bg, 1e-6), 0).max(axis=2)
    a = np.clip(np.maximum(np.maximum(up, down), np.asarray(tyre, np.float64) / 255), 0, 1)
    col = np.clip(bg + d / np.maximum(a, 1e-6)[..., None], 0, 1)
    out = np.dstack([col * 255, a * 255]).round().astype(np.uint8)
    return Image.fromarray(out, "RGBA")


def rounded(img, radius):
    m = Image.new("L", img.size, 0)
    ImageDraw.Draw(m).rounded_rectangle((0, 0, img.size[0] - 1, img.size[1] - 1), radius, fill=255)
    out = img.convert("RGBA"); out.putalpha(m); return out


def flat(size, ss=2):
    """The whole icon as one square picture (legacy launcher icon and website)."""
    pic, _ = draw(size * ss, size * ss)
    return pic.resize((size, size), Image.LANCZOS)


RES = "app/src/main/res"
for d, fg, legacy in [("mdpi", 108, 48), ("hdpi", 162, 72), ("xhdpi", 216, 96), ("xxhdpi", 324, 144), ("xxxhdpi", 432, 192)]:
    os.makedirs(f"{RES}/mipmap-{d}", exist_ok=True)
    foreground(fg).save(f"{RES}/mipmap-{d}/ic_launcher_fg.png")
    background(fg).save(f"{RES}/mipmap-{d}/ic_launcher_bg.png")
    rounded(flat(legacy), legacy * 0.2).save(f"{RES}/mipmap-{d}/ic_launcher.png")
rounded(flat(192), 192 * 0.2).save("site/assets/icon.png")
rounded(flat(64), 64 * 0.2).save("site/assets/favicon.png")
print("icons written")
