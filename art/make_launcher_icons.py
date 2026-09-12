"""Render blake-head.png into the launcher icon set. Run it again after editing the art."""
import os, math
from PIL import Image, ImageDraw

SRC = os.path.join(os.path.dirname(os.path.abspath(__file__)), "blake-head.png")
RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "android", "app", "src", "main", "res")
BG = (0xDE, 0xE3, 0xE7, 255)  # keep in step with @color/ic_launcher_background

# Adaptive icons are a 108dp canvas of which only the middle 72dp is ever shown,
# and a circular mask can bite into that, so everything has to sit inside a
# safe circle. 68dp rather than the recommended 66 buys a slightly bigger head
# for a couple of dp of clearance the common masks never use.
SAFE_D = 68.0 / 108.0
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}

master = Image.open(SRC).convert("RGBA")
alpha = master.split()[3]
box = alpha.point(lambda v: 255 if v > 8 else 0).getbbox()
art = master.crop(box)
print("trimmed to", art.size)

# Centre on the alpha-weighted centre of mass, which is where the eye reads the
# middle of him. Centring on the smallest circle that encloses every pixel
# instead balances the extremes, and his raised ear drags that centre right and
# leaves him visibly sitting to the left of the tile. The radius is then
# whatever reaches furthest from that centre, so the ear still cannot clip.
small = art.split()[3].resize((256, int(256 * art.height / art.width)), Image.BILINEAR)
pts = [(x, y, small.getpixel((x, y))) for y in range(small.height) for x in range(small.width)
       if small.getpixel((x, y)) > 8]
weight = sum(p[2] for p in pts)
cx = sum(p[0] * p[2] for p in pts) / weight
cy = sum(p[1] * p[2] for p in pts) / weight
radius = max(math.hypot(p[0] - cx, p[1] - cy) for p in pts)
scale = 256 / art.width
cx, cy, radius = cx / scale, cy / scale, radius / scale
print("centre of mass (%.0f, %.0f) r=%.0f in %s" % (cx, cy, radius, art.size))


def save(img, folder, name):
    out = os.path.join(RES, folder)
    os.makedirs(out, exist_ok=True)
    img.save(os.path.join(out, name), optimize=True)


for suffix, mult in DENSITIES.items():
    # Foreground: 108dp, head centred on its enclosing circle inside the safe zone.
    n = int(round(108 * mult))
    fg = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    k = (n * SAFE_D / 2) / radius
    head = art.resize((max(1, round(art.width * k)), max(1, round(art.height * k))), Image.LANCZOS)
    fg.paste(head, (round(n / 2 - cx * k), round(n / 2 - cy * k)), head)
    save(fg, "mipmap-" + suffix, "ic_launcher_foreground.png")

    # Legacy: a finished 48dp tile, so the head fills the square and only the
    # corners are rounded off.
    m = int(round(48 * mult))
    tile = Image.new("RGBA", (m, m), (0, 0, 0, 0))
    mask = Image.new("L", (m * 4, m * 4), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, m * 4 - 1, m * 4 - 1], radius=m * 4 * 0.22, fill=255)
    tile.paste(Image.new("RGBA", (m, m), BG), (0, 0), mask.resize((m, m), Image.LANCZOS))
    k = min(m * 0.88 / art.width, m * 0.88 / art.height)
    head = art.resize((max(1, round(art.width * k)), max(1, round(art.height * k))), Image.LANCZOS)
    tile.paste(head, (round((m - head.width) / 2), round((m - head.height) / 2)), head)
    save(tile, "mipmap-" + suffix, "ic_launcher.png")

print("done")
