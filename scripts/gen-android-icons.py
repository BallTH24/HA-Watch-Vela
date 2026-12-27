#!/usr/bin/env python3
"""
Generate matching HA Watch Bridge Android launcher icons (adaptive + legacy densities).
Matches the Watch S4 logo: emerald (#00D95F) + electric blue (#0A84FF) smooth aurora + crisp white house mark.
"""

from pathlib import Path
import math
from PIL import Image, ImageDraw, ImageFilter

RES_DIR = Path(__file__).resolve().parent.parent / "android" / "app" / "src" / "main" / "res"

DENSITIES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}


def render_aurora_bg(size: int) -> Image.Image:
    blobs = [
        (0.24, 0.28, 0.42, 0.42, (0.0, 178.0, 96.0)),   # emerald green
        (0.76, 0.72, 0.44, 0.40, (10.0, 132.0, 255.0)), # electric blue
        (0.58, 0.20, 0.34, 0.34, (14.0, 88.0, 140.0)),  # deep cyan tint
    ]
    buf = bytearray(size * size * 3)
    inv_s = 1.0 / (size - 1)
    idx = 0
    for y in range(size):
        ny = y * inv_s
        for x in range(size):
            nx = x * inv_s
            r = g = b = 0.0
            for cx, cy, rx, ry, col in blobs:
                dx = (nx - cx) / rx
                dy = (ny - cy) / ry
                w = math.exp(-0.5 * (dx * dx + dy * dy))
                r += col[0] * w
                g += col[1] * w
                b += col[2] * w
            # Rich dark base so icon pops on both light and dark HyperOS themes
            r = 8.0 + 247.0 * (1.0 - math.exp(-r / 255.0))
            g = 12.0 + 243.0 * (1.0 - math.exp(-g / 255.0))
            b = 20.0 + 235.0 * (1.0 - math.exp(-b / 255.0))
            buf[idx] = max(0, min(255, round(r)))
            buf[idx + 1] = max(0, min(255, round(g)))
            buf[idx + 2] = max(0, min(255, round(b)))
            idx += 3
    img = Image.frombytes("RGB", (size, size), bytes(buf))
    return img.filter(ImageFilter.GaussianBlur(radius=max(1.0, size * 0.015)))


def draw_house_mark(size: int, safe_scale: float = 1.0) -> Image.Image:
    ss = 4
    hi = size * ss
    fg = Image.new("RGBA", (hi, hi), (0, 0, 0, 0))
    d = ImageDraw.Draw(fg)
    c = hi * 0.5
    half = hi * 0.25 * safe_scale
    stroke = max(2, round(hi * 0.068 * safe_scale))

    top_y = c - half * 1.02
    eave_y = c - half * 0.06
    bot_y = c + half * 0.94

    # Roof
    d.line(
        [(c - half * 1.05, eave_y), (c, top_y), (c + half * 1.05, eave_y)],
        fill=(255, 255, 255, 255),
        width=stroke,
        joint="curve",
    )
    # Round roof tips
    for px, py in ((c - half * 1.05, eave_y), (c + half * 1.05, eave_y)):
        r = stroke * 0.5
        d.ellipse((px - r, py - r, px + r, py + r), fill=(255, 255, 255, 255))

    # Body rounded rectangle
    bw = half * 0.72
    d.rounded_rectangle(
        (c - bw, eave_y - stroke * 0.15, c + bw, bot_y),
        radius=max(2, round(hi * 0.06 * safe_scale)),
        outline=(255, 255, 255, 255),
        width=max(2, round(stroke * 0.88)),
    )

    # Smart green center dot
    dr = half * 0.27
    dy = (eave_y + bot_y) * 0.52
    d.ellipse((c - dr, dy - dr, c + dr, dy + dr), fill=(0, 217, 95, 255))
    return fg.resize((size, size), Image.Resampling.LANCZOS)


def make_rounded_rect_mask(size: int, radius_frac: float = 0.22) -> Image.Image:
    ss = 4
    hi = size * ss
    m = Image.new("L", (hi, hi), 0)
    d = ImageDraw.Draw(m)
    rad = round(hi * radius_frac)
    d.rounded_rectangle((0, 0, hi - 1, hi - 1), radius=rad, fill=255)
    return m.resize((size, size), Image.Resampling.LANCZOS)


def make_circle_mask(size: int) -> Image.Image:
    ss = 4
    hi = size * ss
    m = Image.new("L", (hi, hi), 0)
    d = ImageDraw.Draw(m)
    d.ellipse((0, 0, hi - 1, hi - 1), fill=255)
    return m.resize((size, size), Image.Resampling.LANCZOS)


def main() -> None:
    # 1) Adaptive icon layers (432x432 xxxhdpi canvas = 108dp @ 4x)
    adap_bg_dir = RES_DIR / "drawable-nodpi"
    adap_bg_dir.mkdir(parents=True, exist_ok=True)
    bg_432 = render_aurora_bg(432)
    bg_432.save(adap_bg_dir / "ic_launcher_bg.png", format="PNG", optimize=True)

    # Foreground kept safely inside 66/108 adaptive safe zone
    fg_432 = draw_house_mark(432, safe_scale=0.66)
    fg_432.save(adap_bg_dir / "ic_launcher_fg.png", format="PNG", optimize=True)

    # 2) Legacy mipmap icons (square-rounded + round)
    base_bg = render_aurora_bg(512).convert("RGBA")
    base_fg = draw_house_mark(512, safe_scale=0.98)
    base_full = Image.alpha_composite(base_bg, base_fg)

    # Also save 192px copy for in-app Compose header logo
    header_logo = base_full.resize((192, 192), Image.Resampling.LANCZOS)
    header_logo.putalpha(make_rounded_rect_mask(192, 0.24))
    header_logo.save(adap_bg_dir / "ic_app_logo.png", format="PNG", optimize=True)

    for dpi, px in DENSITIES.items():
        out_dir = RES_DIR / f"mipmap-{dpi}"
        out_dir.mkdir(parents=True, exist_ok=True)

        sq = base_full.resize((px, px), Image.Resampling.LANCZOS)
        sq.putalpha(make_rounded_rect_mask(px, 0.22))
        sq.save(out_dir / "ic_launcher.png", format="PNG", optimize=True)

        rd = base_full.resize((px, px), Image.Resampling.LANCZOS)
        rd.putalpha(make_circle_mask(px))
        rd.save(out_dir / "ic_launcher_round.png", format="PNG", optimize=True)

    # 3) Adaptive XML descriptors
    anydpi = RES_DIR / "mipmap-anydpi-v26"
    anydpi.mkdir(parents=True, exist_ok=True)
    adaptive_xml = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_bg" />
    <foreground android:drawable="@drawable/ic_launcher_fg" />
    <monochrome android:drawable="@drawable/ic_launcher_fg" />
</adaptive-icon>
"""
    (anydpi / "ic_launcher.xml").write_text(adaptive_xml, encoding="utf-8")
    (anydpi / "ic_launcher_round.xml").write_text(adaptive_xml, encoding="utf-8")

    print("Generated Android launcher icons & in-app logo in:", RES_DIR)
    for p in sorted(RES_DIR.rglob("ic_*")):
        print(" ", p.relative_to(RES_DIR), f"({p.stat().st_size} B)")


if __name__ == "__main__":
    main()
