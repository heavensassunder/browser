#!/usr/bin/env python3
"""Generate Vela's PNG app icons from a single vector-style drawing.

Development helper only — the generated PNGs are committed to the repository.
Requires Pillow:  python3 -m pip install pillow
"""

from __future__ import annotations

import sys
from pathlib import Path

try:
    from PIL import Image, ImageChops, ImageDraw
except ImportError:  # pragma: no cover
    print("Pillow is required: python3 -m pip install pillow", file=sys.stderr)
    raise SystemExit(1)

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = ROOT / "assets" / "icons"
SIZES = (16, 24, 32, 48, 64, 128, 256, 512)
MASTER = 2048
ACCENT_FROM = (56, 189, 248)   # #38bdf8
ACCENT_TO = (99, 102, 241)     # #6366f1


def _gradient(size: int) -> Image.Image:
    """Diagonal gradient, drawn small and upscaled for smoothness."""
    base = 512
    image = Image.new("RGB", (base, base))
    draw = ImageDraw.Draw(image)
    for y in range(base):
        for x in range(0, base, 4):
            t = (x / base + y / base) / 2
            t = max(0.0, min(1.0, t))
            colour = tuple(
                round(ACCENT_FROM[i] + (ACCENT_TO[i] - ACCENT_FROM[i]) * t)
                for i in range(3)
            )
            draw.rectangle((x, y, x + 3, y), fill=colour)
    return image.resize((size, size), Image.LANCZOS)


def _draw_master() -> Image.Image:
    canvas = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    gradient = _gradient(MASTER).convert("RGBA")

    mask = Image.new("L", (MASTER, MASTER), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        (0, 0, MASTER - 1, MASTER - 1), radius=int(MASTER * 0.265), fill=255
    )
    canvas.paste(gradient, (0, 0), mask)

    # Soft top-left light for depth.
    glow = Image.radial_gradient("L").resize((MASTER, MASTER), Image.BILINEAR)
    glow = glow.point(lambda value: int(value * 0.22))
    glow = ImageChops.multiply(glow, mask)
    overlay = Image.new("RGBA", (MASTER, MASTER), (255, 255, 255, 255))
    canvas.paste(overlay, (0, 0), glow)

    draw = ImageDraw.Draw(canvas)
    unit = MASTER / 64.0

    def point(x: float, y: float) -> tuple[float, float]:
        return (x * unit, y * unit)

    stroke = max(2, int(round(5.5 * unit)))
    nodes = [point(19.5, 23.0), point(32.0, 45.5), point(44.5, 23.0)]

    # Subtle shadow under the mark.
    shadow_offset = (0, max(1, int(round(1.1 * unit))))
    shadow_nodes = [(x + shadow_offset[0], y + shadow_offset[1]) for x, y in nodes]
    draw.line(shadow_nodes, fill=(2, 6, 14, 90), width=stroke, joint="curve")
    for x, y in shadow_nodes:
        r = stroke / 2
        draw.ellipse((x - r, y - r, x + r, y + r), fill=(2, 6, 14, 90))

    draw.line(nodes, fill=(255, 255, 255, 255), width=stroke, joint="curve")
    radius = stroke / 2
    for x, y in nodes:
        draw.ellipse((x - radius, y - radius, x + radius, y + radius), fill=(255, 255, 255, 255))

    # Little navigation star, tucked into the corner.
    star_r = 2.6 * unit
    sx, sy = point(48.0, 15.0)
    draw.ellipse(
        (sx - star_r, sy - star_r, sx + star_r, sy + star_r), fill=(255, 255, 255, 240)
    )
    return canvas


def main() -> int:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    master = _draw_master()
    for size in SIZES:
        icon = master.resize((size, size), Image.LANCZOS)
        path = OUT_DIR / f"{size}x{size}.png"
        icon.save(path, "PNG", optimize=True)
        print(f"wrote {path.relative_to(ROOT)} ({path.stat().st_size} bytes)")

    # A convenience alias used by desktop integrations.
    master.resize((512, 512), Image.LANCZOS).save(OUT_DIR / "icon.png", "PNG", optimize=True)
    print(f"wrote {(OUT_DIR / 'icon.png').relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
