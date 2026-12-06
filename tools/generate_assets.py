#!/usr/bin/env python3
"""Generate Chiroot TV launcher assets from the official logo source (favicon.svg).

Source of truth (chiroot.my.id / Chiroot-Website repo favicon.svg):
  <rect  width=64 height=64 rx=14 fill="#d7ed86"/>
  <path star fill="#202019"/>
  <ellipse cx=29 cy=30 rx=3 ry=6  fill="#f4efdf"/>
  <ellipse cx=39 cy=30 rx=3 ry=6  fill="#f4efdf"/>

Outputs:
  app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png  (legacy)
  app/src/main/res/drawable-{mdpi,xhdpi}/tv_banner.png                      (Android TV banner 320x180 / 640x360)
  docs/assets/logo-512.png, logo-1024.png                                   (masters)

No redrawing: geometry is taken verbatim from the official SVG.
"""
import math
import os
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res")
DOCS = os.path.join(ROOT, "docs", "assets")

LIME = (215, 237, 134, 255)      # #d7ed86 official logo tile
DARK = (32, 32, 25, 255)         # #202019 star
CREAM = (244, 239, 223, 255)     # #f4efdf eyes
BG = (11, 11, 15, 255)           # #0B0B0F Chiroot background
ACCENT = (216, 255, 122, 255)    # #D8FF7A UI accent
TEXT = (234, 234, 234, 255)      # #EAEAEA

# Star polygon from official SVG path (absolute coordinates in 64x64 space)
STAR = [(34, 5), (28, 22), (10, 16), (21, 31), (5, 41), (26, 41),
        (29, 59), (37, 42), (54, 49), (46, 34), (60, 24), (41, 25)]

SS = 8  # supersampling factor for antialiasing


def font(size, bold=True):
    path = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf" if bold else \
           "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
    return ImageFont.truetype(path, size)


def draw_star(draw, box, fill):
    """Draw the official star scaled into box=(x0,y0,x1,y1)."""
    x0, y0, x1, y1 = box
    sx = (x1 - x0) / 64.0
    sy = (y1 - y0) / 64.0
    pts = [(x0 + x * sx, y0 + y * sy) for x, y in STAR]
    draw.polygon(pts, fill=fill)


def draw_eyes(draw, box, fill):
    x0, y0, x1, y1 = box
    sx = (x1 - x0) / 64.0
    sy = (y1 - y0) / 64.0
    for cx in (29, 39):
        cx0, cy0 = x0 + (cx - 3) * sx, y0 + (30 - 6) * sy
        cx1, cy1 = x0 + (cx + 3) * sx, y0 + (30 + 6) * sy
        draw.ellipse([cx0, cy0, cx1, cy1], fill=fill)


def render_logo_tile(size, star_only=False):
    """Official logo: lime rounded tile + star + eyes (star_only: transparent bg)."""
    s = size * SS
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0) if star_only else LIME)
    d = ImageDraw.Draw(img)
    if not star_only:
        r = int(14 / 64 * s)
        d.rounded_rectangle([0, 0, s - 1, s - 1], radius=r, fill=LIME)
    # star fills nearly the whole tile, eyes drawn on top (official layering:
    # star first, then cream eyes over it)
    draw_star(d, [0, 0, s - 1, s - 1], DARK)
    draw_eyes(d, [0, 0, s - 1, s - 1], CREAM)
    return img.resize((size, size), Image.LANCZOS)


def render_foreground_only(size):
    """Adaptive-icon foreground: star + eyes only (transparent), for lime background."""
    s = size * SS
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    pad = int(s * 0.06)
    draw_star(d, [pad, pad, s - pad, s - pad], DARK)
    draw_eyes(d, [pad, pad, s - pad, s - pad], CREAM)
    return img.resize((size, size), Image.LANCZOS)


def save(img, *parts):
    path = os.path.join(RES, *parts) if parts[0].startswith(("mipmap", "drawable")) \
        else os.path.join(*parts)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path)
    print("wrote", path, img.size)


def main():
    # Legacy launcher icons (pre-API-26 devices / some TV launchers)
    for dpi, size in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96),
                      ("xxhdpi", 144), ("xxxhdpi", 192)]:
        save(render_logo_tile(size), f"mipmap-{dpi}", "ic_launcher.png")

    # Android TV banner (spec: 320x180 mdpi, 640x360 for xhdpi TVs)
    for dpi, (w, h) in [("mdpi", (320, 180)), ("xhdpi", (640, 360))]:
        img = render_banner(w, h)
        save(img, f"drawable-{dpi}", "tv_banner.png")

    # Masters for docs / store listings
    os.makedirs(DOCS, exist_ok=True)
    render_logo_tile(512).save(os.path.join(DOCS, "logo-512.png"))
    render_logo_tile(1024).save(os.path.join(DOCS, "logo-1024.png"))
    print("wrote docs/assets/logo-512.png, logo-1024.png")


def _fit_font(text, max_w, start_size, bold=True):
    """Largest DejaVu font whose rendered text fits max_w."""
    size = start_size
    tmp = ImageDraw.Draw(Image.new("RGBA", (8, 8)))
    while size > 8:
        f = font(size, bold=bold)
        bbox = tmp.textbbox((0, 0), text, font=f)
        if bbox[2] - bbox[0] <= max_w:
            return f
        size -= 2
    return font(8, bold=bold)


def render_banner(w, h):
    """Launcher banner: dark atmospheric bg + lime glow + logo tile + wordmark.

    Mirrors the reference board (image-1) and UI palette:
    #0B0B0F bg, #d7ed86 tile, white wordmark, tagline accent.
    """
    from PIL import ImageFilter
    s = 4  # supersample
    W, H = w * s, h * s
    img = Image.new("RGBA", (W, H), BG)

    # smooth lime radial glow behind the tile (blurred — no banding)
    glow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gx, gy = int(W * 0.30), int(H * 0.5)
    gr = int(H * 0.85)
    gd.ellipse([gx - gr, gy - gr, gx + gr, gy + gr], fill=(150, 215, 70, 90))
    glow = glow.filter(ImageFilter.GaussianBlur(radius=int(H * 0.22)))
    img = Image.alpha_composite(img, glow)
    d = ImageDraw.Draw(img)

    # logo tile with soft glow ring
    tile = int(H * 0.72)
    tx, ty = int(H * 0.14), (H - tile) // 2
    radius = int(tile * 0.22)
    d.rounded_rectangle([tx - 2 * s, ty - 2 * s, tx + tile + 2 * s, ty + tile + 2 * s],
                        radius=radius + 2 * s, outline=(216, 255, 122, 170), width=2 * s)
    d.rounded_rectangle([tx, ty, tx + tile, ty + tile], radius=radius, fill=LIME)

    # star + eyes in the upper ~70% of the tile, wordmark below (launcher look)
    inset = int(tile * 0.09)
    star_box = [tx + inset, ty + inset, tx + tile - inset,
                ty + inset + int((tile - 2 * inset) * 0.72)]
    draw_star(d, star_box, DARK)
    draw_eyes(d, star_box, CREAM)

    tw = _fit_font("Chiroot", int(tile * 0.84), max(10, int(tile * 0.16)))
    bbox = d.textbbox((0, 0), "Chiroot", font=tw)
    txw = bbox[2] - bbox[0]
    d.text((tx + (tile - txw) // 2, ty + int(tile * 0.82) - bbox[1]),
           "Chiroot", font=tw, fill=DARK)

    # right side: wordmark + tagline, both fitted to the remaining width
    fx = tx + tile + int(H * 0.12)
    avail = W - fx - int(H * 0.10)
    big = _fit_font("Chiroot", avail, int(H * 0.30))
    bbox = d.textbbox((0, 0), "Chiroot", font=big)
    d.text((fx, int(H * 0.26) - bbox[1]), "Chiroot", font=big, fill=TEXT)
    small = _fit_font("Your music, everywhere.", avail, int(H * 0.115))
    bbox = d.textbbox((0, 0), "Your music, everywhere.", font=small)
    d.text((fx, int(H * 0.66) - (bbox[3] - bbox[1]) // 2),
           "Your music, everywhere.", font=small, fill=ACCENT)

    return img.resize((w, h), Image.LANCZOS)


if __name__ == "__main__":
    main()
