#!/usr/bin/env python3
"""
Generate OLED-clean PNG assets for HA-Watch-Vela (Xiaomi Home / Smart Hub UI grammar).

Rules enforced:
- glow_push.png: 480x480 pure RGB PNG (kept ONLY for pages/sync & empty state).
  glow_menu.png intentionally removed so main/control pages stay pure #000000 and .rpk stays lean.
- No palette quantization, no random noise, no metadata.
- All UI/device icons <= 56 px.
"""

from pathlib import Path
import math
from PIL import Image, ImageDraw, ImageFilter

OUT = Path(__file__).resolve().parent.parent / "watch" / "src" / "common"
OUT.mkdir(parents=True, exist_ok=True)


def save_clean_rgb_png(img: Image.Image, path: Path) -> None:
    img.convert("RGB").save(path, format="PNG", optimize=True, compress_level=9)


def save_clean_rgba_png(img: Image.Image, path: Path) -> None:
    img.convert("RGBA").save(path, format="PNG", optimize=True, compress_level=9)


def smoothstep(edge0: float, edge1: float, x: float) -> float:
    if edge1 == edge0:
        return 0.0
    t = max(0.0, min(1.0, (x - edge0) / (edge1 - edge0)))
    return t * t * (3.0 - 2.0 * t)


def render_aurora_glow(size, blobs, vertical_mask_fn) -> Image.Image:
    buf = bytearray(size * size * 3)
    inv_s = 1.0 / (size - 1)
    idx = 0
    for y in range(size):
        ny = y * inv_s
        vm = vertical_mask_fn(ny)
        if vm <= 0.0:
            idx += size * 3
            continue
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
            r *= vm
            g *= vm
            b *= vm
            r = 255.0 * (1.0 - math.exp(-r / 255.0)) if r > 0.0 else 0.0
            g = 255.0 * (1.0 - math.exp(-g / 255.0)) if g > 0.0 else 0.0
            b = 255.0 * (1.0 - math.exp(-b / 255.0)) if b > 0.0 else 0.0
            buf[idx] = max(0, min(255, round(r)))
            buf[idx + 1] = max(0, min(255, round(g)))
            buf[idx + 2] = max(0, min(255, round(b)))
            idx += 3
    img = Image.frombytes("RGB", (size, size), bytes(buf))
    return img.filter(ImageFilter.GaussianBlur(radius=3.5))


def make_glow_push() -> None:
    blobs = [
        (0.22, 0.72, 0.28, 0.20, (32.0, 124.0, 178.0)),
        (0.48, 0.68, 0.28, 0.19, (112.0, 48.0, 176.0)),
        (0.68, 0.78, 0.26, 0.18, (168.0, 46.0, 118.0)),
        (0.82, 0.86, 0.24, 0.17, (176.0, 108.0, 44.0)),
    ]

    def mask(ny: float) -> float:
        if ny < 0.38:
            return 0.0
        return smoothstep(0.38, 0.64, ny) * 0.92

    save_clean_rgb_png(render_aurora_glow(480, blobs, mask), OUT / "glow_push.png")


def new_ss(size: int, scale: int = 4):
    s = size * scale
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    return img, ImageDraw.Draw(img), s


def finish_icon(img: Image.Image, size: int, path: Path) -> None:
    save_clean_rgba_png(img.resize((size, size), Image.Resampling.LANCZOS), path)


def make_chevron() -> None:
    size = 28
    img, d, s = new_ss(size)
    col = (255, 255, 255, 190)
    w = int(s * 0.12)
    pts = [(s * 0.34, s * 0.20), (s * 0.66, s * 0.50), (s * 0.34, s * 0.80)]
    d.line(pts, fill=col, width=w, joint="curve")
    for p in (pts[0], pts[2]):
        r = w / 2
        d.ellipse((p[0] - r, p[1] - r, p[0] + r, p[1] + r), fill=col)
    finish_icon(img, size, OUT / "chevron_right.png")


def make_ic_power() -> None:
    size = 36
    img, d, s = new_ss(size)
    col = (255, 255, 255, 255)
    w = int(s * 0.11)
    pad = s * 0.20
    d.arc((pad, pad + s * 0.04, s - pad, s - pad + s * 0.04), start=-52, end=232, fill=col, width=w)
    cx = s * 0.5
    d.line((cx, s * 0.13, cx, s * 0.46), fill=col, width=w)
    for y in (s * 0.13, s * 0.46):
        r = w / 2
        d.ellipse((cx - r, y - r, cx + r, y + r), fill=col)
    finish_icon(img, size, OUT / "ic_power.png")


def make_ic_climate() -> None:
    size = 48
    img, d, s = new_ss(size)
    cx, cy = s * 0.5, s * 0.5
    col = (112, 214, 255, 255)
    w = int(s * 0.085)
    r = s * 0.34
    for deg in (0, 60, 120):
        rad = math.radians(deg)
        dx, dy = math.cos(rad) * r, math.sin(rad) * r
        d.line((cx - dx, cy - dy, cx + dx, cy + dy), fill=col, width=w)
        for sign in (-1, 1):
            bx, by = cx + sign * dx * 0.62, cy + sign * dy * 0.62
            for bdeg in (deg + 45, deg - 45):
                brad = math.radians(bdeg)
                ex = bx + sign * math.cos(brad) * r * 0.30
                ey = by + sign * math.sin(brad) * r * 0.30
                d.line((bx, by, ex, ey), fill=col, width=max(2, int(w * 0.72)))
    d.ellipse((cx - w * 0.8, cy - w * 0.8, cx + w * 0.8, cy + w * 0.8), fill=col)
    finish_icon(img, size, OUT / "ic_climate.png")


def make_ic_fan() -> None:
    size = 48
    img, d, s = new_ss(size)
    cx, cy = s * 0.5, s * 0.5
    col = (242, 244, 248, 255)
    blade_r = s * 0.165
    dist = s * 0.205
    for deg in (-90, 30, 150):
        rad = math.radians(deg)
        bx = cx + math.cos(rad) * dist
        by = cy + math.sin(rad) * dist
        d.ellipse((bx - blade_r, by - blade_r, bx + blade_r, by + blade_r), fill=col)
    # Neutral monochrome hub (NO embedded green dot — status dot sits below icon!)
    hub_bg = s * 0.10
    d.ellipse((cx - hub_bg, cy - hub_bg, cx + hub_bg, cy + hub_bg), fill=(38, 38, 42, 255))
    hub = s * 0.052
    d.ellipse((cx - hub, cy - hub, cx + hub, cy + hub), fill=(210, 214, 222, 255))
    finish_icon(img, size, OUT / "ic_fan.png")


def make_ic_purifier() -> None:
    # Minimalist Xiaomi-style air purifier tower icon (pure monochrome white/gray — NO green dot)
    size = 48
    img, d, s = new_ss(size)
    col = (240, 244, 250, 255)
    sub = (186, 192, 204, 255)
    d.rounded_rectangle((s * 0.26, s * 0.12, s * 0.74, s * 0.88), radius=s * 0.08, outline=col, width=int(s * 0.07))
    # Monochrome circular vent/OLED ring in middle
    d.ellipse((s * 0.41, s * 0.27, s * 0.59, s * 0.45), outline=sub, width=int(s * 0.06))
    w = int(s * 0.05)
    for gy in (0.58, 0.67, 0.76):
        d.line((s * 0.36, s * gy, s * 0.64, s * gy), fill=col, width=w)
    finish_icon(img, size, OUT / "ic_purifier.png")


def make_ic_dehumidifier() -> None:
    # Distinct dehumidifier icon: rounded unit with water-droplet cutout (pure monochrome white/gray)
    size = 48
    img, d, s = new_ss(size)
    col = (240, 244, 250, 255)
    # Slightly wider body than purifier + top vent line
    d.rounded_rectangle((s * 0.20, s * 0.16, s * 0.80, s * 0.84), radius=s * 0.10, outline=col, width=int(s * 0.068))
    # Crisp droplet centered inside
    cx = s * 0.50
    d.polygon([(cx, s * 0.30), (s * 0.37, s * 0.54), (s * 0.63, s * 0.54)], fill=col)
    d.ellipse((s * 0.37, s * 0.44, s * 0.63, s * 0.70), fill=col)
    # Small water-level line near bottom
    d.line((s * 0.30, s * 0.75, s * 0.70, s * 0.75), fill=(186, 192, 204, 255), width=max(2, int(s * 0.042)))
    finish_icon(img, size, OUT / "ic_dehumidifier.png")


def make_ic_vacuum() -> None:
    size = 48
    img, d, s = new_ss(size)
    cx, cy = s * 0.5, s * 0.5
    ring_col = (240, 242, 248, 255)
    r = s * 0.36
    d.ellipse((cx - r, cy - r, cx + r, cy + r), outline=ring_col, width=int(s * 0.075))
    tr = s * 0.09
    ty = cy - s * 0.10
    d.ellipse((cx - tr, ty - tr, cx + tr, ty + tr), fill=ring_col)
    d.arc((cx - r * 0.72, cy - r * 0.72, cx + r * 0.72, cy + r * 0.72), start=220, end=320, fill=(10, 132, 255, 255), width=int(s * 0.06))
    finish_icon(img, size, OUT / "ic_vacuum.png")


def make_ic_light() -> None:
    size = 48
    img, d, s = new_ss(size)
    cx = s * 0.5
    col = (255, 212, 92, 255)
    d.ellipse((cx - s * 0.23, s * 0.14, cx + s * 0.23, s * 0.60), fill=col)
    d.rounded_rectangle((cx - s * 0.115, s * 0.54, cx + s * 0.115, s * 0.70), radius=s * 0.04, fill=col)
    d.rounded_rectangle((cx - s * 0.10, s * 0.74, cx + s * 0.10, s * 0.84), radius=s * 0.04, fill=(255, 226, 155, 220))
    d.ellipse((cx - s * 0.08, s * 0.29, cx + s * 0.08, s * 0.45), fill=(255, 248, 220, 255))
    finish_icon(img, size, OUT / "ic_light.png")


def make_ic_switch() -> None:
    size = 48
    img, d, s = new_ss(size)
    col = (232, 238, 248, 255)
    d.rounded_rectangle((s * 0.12, s * 0.28, s * 0.88, s * 0.72), radius=s * 0.22, outline=col, width=int(s * 0.07))
    # Pure white/silver knob (NO embedded green dot — status dot sits below icon!)
    d.ellipse((s * 0.50, s * 0.36, s * 0.78, s * 0.64), fill=(214, 220, 230, 255))
    finish_icon(img, size, OUT / "ic_switch.png")


def make_ic_sync() -> None:
    size = 48
    img, d, s = new_ss(size)
    col = (182, 220, 255, 255)
    w = int(s * 0.08)
    box = (s * 0.20, s * 0.20, s * 0.80, s * 0.80)
    d.arc(box, start=205, end=345, fill=col, width=w)
    d.arc(box, start=25, end=165, fill=col, width=w)
    d.polygon([(s * 0.82, s * 0.24), (s * 0.80, s * 0.44), (s * 0.64, s * 0.34)], fill=col)
    d.polygon([(s * 0.18, s * 0.76), (s * 0.20, s * 0.56), (s * 0.36, s * 0.66)], fill=col)
    finish_icon(img, size, OUT / "ic_sync.png")


def make_mode_auto() -> None:
    size = 32
    img, d, s = new_ss(size)
    col = (255, 255, 255, 255)
    w = int(s * 0.10)
    # Stylized 'A' mark inside subtle ring
    d.line((s * 0.50, s * 0.18, s * 0.24, s * 0.80), fill=col, width=w)
    d.line((s * 0.50, s * 0.18, s * 0.76, s * 0.80), fill=col, width=w)
    d.line((s * 0.33, s * 0.58, s * 0.67, s * 0.58), fill=col, width=w)
    finish_icon(img, size, OUT / "ic_mode_auto.png")


def make_mode_sleep() -> None:
    size = 32
    img, d, s = new_ss(size)
    col = (255, 255, 255, 255)
    d.ellipse((s * 0.18, s * 0.16, s * 0.82, s * 0.80), fill=col)
    d.ellipse((s * 0.36, s * 0.10, s * 0.96, s * 0.70), fill=(0, 0, 0, 0))
    finish_icon(img, size, OUT / "ic_mode_sleep.png")


def make_mode_fav() -> None:
    size = 32
    img, d, s = new_ss(size)
    col = (255, 255, 255, 255)
    # Crisp heart shape
    d.ellipse((s * 0.18, s * 0.22, s * 0.52, s * 0.56), fill=col)
    d.ellipse((s * 0.48, s * 0.22, s * 0.82, s * 0.56), fill=col)
    d.polygon([(s * 0.20, s * 0.46), (s * 0.80, s * 0.46), (s * 0.50, s * 0.82)], fill=col)
    finish_icon(img, size, OUT / "ic_mode_fav.png")


def make_mode_breeze() -> None:
    size = 32
    img, d, s = new_ss(size)
    col = (255, 255, 255, 255)
    w = int(s * 0.095)
    d.line((s * 0.16, s * 0.34, s * 0.72, s * 0.34), fill=col, width=w)
    d.line((s * 0.16, s * 0.54, s * 0.84, s * 0.54), fill=col, width=w)
    d.line((s * 0.16, s * 0.72, s * 0.58, s * 0.72), fill=col, width=w)
    finish_icon(img, size, OUT / "ic_mode_breeze.png")


def make_mode_nature() -> None:
    # Crisp leaf silhouette with central vein (distinct from Auto 'A')
    size = 32
    img, d, s = new_ss(size)
    col = (255, 255, 255, 255)
    # Leaf body built from rotated smooth diamond/oval polygon + curved tip
    pts = [
        (s * 0.22, s * 0.80),
        (s * 0.18, s * 0.54),
        (s * 0.30, s * 0.30),
        (s * 0.56, s * 0.18),
        (s * 0.82, s * 0.18),
        (s * 0.82, s * 0.44),
        (s * 0.70, s * 0.70),
        (s * 0.46, s * 0.82),
    ]
    d.polygon(pts, fill=col)
    # Cutout central vein + stem slit (transparent so it reads sharply on blue or gray circles)
    vein_w = max(2, int(s * 0.07))
    d.line((s * 0.26, s * 0.74, s * 0.66, s * 0.34), fill=(0, 0, 0, 0), width=vein_w)
    # Small side vein
    d.line((s * 0.44, s * 0.56, s * 0.62, s * 0.58), fill=(0, 0, 0, 0), width=max(2, int(s * 0.05)))
    d.line((s * 0.44, s * 0.56, s * 0.42, s * 0.38), fill=(0, 0, 0, 0), width=max(2, int(s * 0.05)))
    # Crisp short stem below bottom-left
    d.line((s * 0.14, s * 0.88, s * 0.25, s * 0.77), fill=col, width=max(2, int(s * 0.08)))
    finish_icon(img, size, OUT / "ic_mode_nature.png")


def make_app_icon() -> None:
    size = 192
    scale = 4
    hi = size * scale
    blobs = [
        (0.28, 0.32, 0.36, 0.36, (0.0, 178.0, 96.0)),
        (0.72, 0.68, 0.38, 0.34, (10.0, 132.0, 255.0)),
    ]
    bg = render_aurora_glow(size, blobs, lambda ny: 1.0).convert("RGBA")
    # Supersampled circular anti-aliased mask (full 192px circle with strictly transparent corners)
    mask_hi = Image.new("L", (hi, hi), 0)
    md = ImageDraw.Draw(mask_hi)
    pad = scale * 1  # 1px safety inset guarantees all 4 corners stay alpha == 0
    md.ellipse((pad, pad, hi - pad - 1, hi - pad - 1), fill=255)
    mask = mask_hi.resize((size, size), Image.Resampling.LANCZOS)

    # Crisp foreground house icon drawn at 4x supersampling
    fg_hi = Image.new("RGBA", (hi, hi), (0, 0, 0, 0))
    d = ImageDraw.Draw(fg_hi)
    cx = hi * 0.5
    d.line(
        [(hi * 0.25, hi * 0.48), (cx, hi * 0.26), (hi * 0.75, hi * 0.48)],
        fill=(255, 255, 255, 255),
        width=14 * scale,
        joint="curve",
    )
    d.rounded_rectangle(
        (hi * 0.33, hi * 0.47, hi * 0.67, hi * 0.73),
        radius=12 * scale,
        outline=(255, 255, 255, 255),
        width=12 * scale,
    )
    d.ellipse((cx - 12 * scale, hi * 0.54, cx + 12 * scale, hi * 0.66), fill=(0, 217, 95, 255))
    fg = fg_hi.resize((size, size), Image.Resampling.LANCZOS)

    out = Image.alpha_composite(bg, fg)
    out.putalpha(mask)
    save_clean_rgba_png(out, OUT / "icon.png")


def main() -> None:
    # Remove legacy glow_menu.png so main & control pages stay pure #000000
    old_menu = OUT / "glow_menu.png"
    if old_menu.exists():
        old_menu.unlink()
        print("Removed legacy:", old_menu)

    make_glow_push()
    make_chevron()
    make_ic_power()
    make_ic_climate()
    make_ic_fan()
    make_ic_purifier()
    make_ic_dehumidifier()
    make_ic_vacuum()
    make_ic_light()
    make_ic_switch()
    make_ic_sync()
    make_mode_auto()
    make_mode_sleep()
    make_mode_fav()
    make_mode_breeze()
    make_mode_nature()
    make_app_icon()

    print("Generated PNG assets in:", OUT)
    total = 0
    for p in sorted(OUT.glob("*.png")):
        im = Image.open(p)
        sz = p.stat().st_size
        total += sz
        print(f"  {p.name:20s} {im.size[0]:3d}x{im.size[1]:<3d} mode={im.mode:4s} {sz:7d} bytes")
    print(f"  TOTAL PNG size: {total} bytes ({total / 1024:.1f} KiB)")


if __name__ == "__main__":
    main()
