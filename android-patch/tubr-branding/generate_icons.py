#!/usr/bin/env python3
"""Generates razor-sharp supersampled legacy PNG launcher icons + 512px preview for TUBR's minimalist Red T logo."""
import os
from PIL import Image, ImageDraw

BRANDING_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(BRANDING_DIR, "..", ".."))

BG_WHITE = (255, 255, 255, 255)
RED_T = (255, 0, 0, 255)        # #FF0000 YouTube Classic Red
BORDER_SUBTLE = (0, 0, 0, 20)   # crisp hairline on white wallpapers


def render_red_t_icon(size, squircle_margin_ratio=0.0):
    ss = 4
    w = size * ss
    bg = Image.new("RGBA", (w, w), BG_WHITE)
    fg = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    fdraw = ImageDraw.Draw(fg)

    # Exact same geometry as T_PATH in ic_launcher_foreground.xml mapped from [18..90] -> canvas
    def m(v):
        lo, hi = 18.0, 90.0
        span = hi - lo
        pad = squircle_margin_ratio * w
        inner = w - 2 * pad
        return pad + ((v - lo) / span) * inner

    def ms(len108):
        pad = squircle_margin_ratio * w
        inner = w - 2 * pad
        return (len108 / 72.0) * inner

    # Smooth concave inner neck fillets (exact match to A2.4,2.4 in T_PATH)
    r_inner = ms(2.4)
    r_outer = ms(3.6)

    # Top crossbar (32..76, 32..43.6)
    fdraw.rounded_rectangle((m(32.0), m(32.0), m(76.0), m(43.6)), radius=r_outer, fill=RED_T)
    # Vertical stem (48.2..59.8, 34..76)
    fdraw.rounded_rectangle((m(48.2), m(34.0), m(59.8), m(76.0)), radius=r_outer, fill=RED_T)

    # Add solid bridge square at each inner neck corner, then punch out the circular fillet!
    # Left inner corner center: (45.8, 46.0)
    fdraw.rectangle((m(45.8), m(43.6), m(48.2), m(46.0)), fill=RED_T)
    fdraw.ellipse((m(45.8 - 2.4), m(46.0 - 2.4), m(45.8 + 2.4), m(46.0 + 2.4)), fill=(0, 0, 0, 0))
    # Right inner corner center: (62.2, 46.0)
    fdraw.rectangle((m(59.8), m(43.6), m(62.2), m(46.0)), fill=RED_T)
    fdraw.ellipse((m(62.2 - 2.4), m(46.0 - 2.4), m(62.2 + 2.4), m(46.0 + 2.4)), fill=(0, 0, 0, 0))

    # Re-stamp stem/bar inner overlap just in case rounding trimmed a subpixel
    fdraw.rectangle((m(48.2), m(36.0), m(59.8), m(46.0)), fill=RED_T)
    fdraw.rectangle((m(35.6), m(32.0), m(72.4), m(43.6)), fill=RED_T)

    composed = Image.alpha_composite(bg, fg)

    # Clean squircle mask with transparent outer corners
    pad = int(round(squircle_margin_ratio * w))
    mask = Image.new("L", (w, w), 0)
    mdraw = ImageDraw.Draw(mask)
    corner_r = int(round((w - 2 * pad) * 0.24))
    mdraw.rounded_rectangle((pad, pad, w - pad - 1, w - pad - 1), radius=corner_r, fill=255)

    canvas = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    canvas.paste(composed, (0, 0), mask)

    border = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    edraw = ImageDraw.Draw(border)
    edraw.rounded_rectangle(
        (pad + ss // 2, pad + ss // 2, w - pad - 1 - ss // 2, w - pad - 1 - ss // 2),
        radius=corner_r,
        outline=BORDER_SUBTLE,
        width=max(2, ss),
    )
    canvas = Image.alpha_composite(canvas, border)

    return canvas.resize((size, size), Image.Resampling.LANCZOS)


def main():
    densities = {
        "mipmap-mdpi": 48,
        "mipmap-hdpi": 72,
        "mipmap-xhdpi": 96,
        "mipmap-xxhdpi": 144,
        "mipmap-xxxhdpi": 192,
    }
    for folder, px in densities.items():
        out_dir = os.path.join(BRANDING_DIR, folder)
        os.makedirs(out_dir, exist_ok=True)
        out_path = os.path.join(out_dir, "app_icon.png")
        render_red_t_icon(px, squircle_margin_ratio=0.04).save(out_path, "PNG", optimize=True)
        print(f"Generated {out_path} ({px}x{px})")

    preview_path = os.path.join(REPO_ROOT, "assets", "tubr-logo.png")
    os.makedirs(os.path.dirname(preview_path), exist_ok=True)
    render_red_t_icon(512, squircle_margin_ratio=0.02).save(preview_path, "PNG", optimize=True)
    print(f"Generated {preview_path} (512x512)")


if __name__ == "__main__":
    main()
