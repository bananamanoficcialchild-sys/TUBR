#!/usr/bin/env python3
"""Generates razor-sharp supersampled legacy PNG launcher icons + 512px repo preview for TUBR."""
import math
import os
from PIL import Image, ImageDraw

BRANDING_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(BRANDING_DIR, "..", ".."))

BG_TOP = (22, 24, 34)        # subtle top graphite #161822
BG_BOTTOM = (11, 12, 17)     # deep obsidian #0B0C11
WHITE = (255, 255, 255, 255)
CORAL = (255, 51, 75, 255)   # #FF334B


def rounded_polygon_points(vertices, radius, steps=20):
    pts = []
    n = len(vertices)
    for i in range(n):
        p_prev = vertices[(i - 1) % n]
        p_curr = vertices[i]
        p_next = vertices[(i + 1) % n]

        v1 = (p_prev[0] - p_curr[0], p_prev[1] - p_curr[1])
        v2 = (p_next[0] - p_curr[0], p_next[1] - p_curr[1])
        l1 = math.hypot(*v1)
        l2 = math.hypot(*v2)
        u1 = (v1[0] / l1, v1[1] / l1)
        u2 = (v2[0] / l2, v2[1] / l2)

        dot = max(-1.0, min(1.0, u1[0] * u2[0] + u1[1] * u2[1]))
        angle = math.acos(dot)
        dist = radius / math.tan(angle / 2.0)

        t1 = (p_curr[0] + u1[0] * dist, p_curr[1] + u1[1] * dist)
        t2 = (p_curr[0] + u2[0] * dist, p_curr[1] + u2[1] * dist)

        for s in range(steps + 1):
            t = s / steps
            mt = 1.0 - t
            x = mt * mt * t1[0] + 2 * mt * t * p_curr[0] + t * t * t2[0]
            y = mt * mt * t1[1] + 2 * mt * t * p_curr[1] + t * t * t2[1]
            pts.append((x, y))
    return pts


def make_smooth_background(w):
    bg = Image.new("RGBA", (w, w), (*BG_BOTTOM, 255))
    draw = ImageDraw.Draw(bg)
    for y in range(w):
        t = y / max(1, w - 1)
        r = int(round(BG_TOP[0] + (BG_BOTTOM[0] - BG_TOP[0]) * t))
        g = int(round(BG_TOP[1] + (BG_BOTTOM[1] - BG_TOP[1]) * t))
        b = int(round(BG_TOP[2] + (BG_BOTTOM[2] - BG_TOP[2]) * t))
        draw.line((0, y, w - 1, y), fill=(r, g, b, 255))
    return bg


def render_tubr_icon(size, squircle_margin_ratio=0.0):
    ss = 4
    w = size * ss
    bg = make_smooth_background(w)

    fg = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    fdraw = ImageDraw.Draw(fg)

    # Tight, balanced framing matching ic_launcher_foreground.xml
    def map_pt(x108, y108):
        lo, hi = 21.0, 87.0
        span = hi - lo
        pad = squircle_margin_ratio * w
        inner = w - 2 * pad
        return (pad + ((x108 - lo) / span) * inner, pad + ((y108 - lo) / span) * inner)

    # Crisp pure-white rounded crossbar (top of "T")
    bx1, by1 = map_pt(34.0, 36.5)
    bx2, by2 = map_pt(74.0, 43.5)
    bar_r = (by2 - by1) / 2.0
    fdraw.rounded_rectangle((bx1, by1, bx2, by2), radius=bar_r, fill=WHITE)

    # Vibrant crimson-coral rounded Play triangle (stem of "T" + Play mark)
    tri_verts = [map_pt(44.1, 48.2), map_pt(68.2, 61.0), map_pt(44.1, 73.8)]
    tri_r = (map_pt(0, 3.2)[1] - map_pt(0, 0)[1])
    tri_pts = rounded_polygon_points(tri_verts, radius=tri_r, steps=24)
    fdraw.polygon(tri_pts, fill=CORAL)

    composed = Image.alpha_composite(bg, fg)

    # Clean squircle mask with transparent outer corners
    pad = int(round(squircle_margin_ratio * w))
    mask = Image.new("L", (w, w), 0)
    mdraw = ImageDraw.Draw(mask)
    corner_r = int(round((w - 2 * pad) * 0.24))
    mdraw.rounded_rectangle((pad, pad, w - pad - 1, w - pad - 1), radius=corner_r, fill=255)

    canvas = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    canvas.paste(composed, (0, 0), mask)

    # Subtle hairline border so obsidian squircle pops cleanly on dark wallpapers too
    border = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    edraw = ImageDraw.Draw(border)
    edraw.rounded_rectangle(
        (pad + ss // 2, pad + ss // 2, w - pad - 1 - ss // 2, w - pad - 1 - ss // 2),
        radius=corner_r,
        outline=(255, 255, 255, 28),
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
        render_tubr_icon(px, squircle_margin_ratio=0.04).save(out_path, "PNG", optimize=True)
        print(f"Generated {out_path} ({px}x{px})")

    preview_path = os.path.join(REPO_ROOT, "assets", "tubr-logo.png")
    os.makedirs(os.path.dirname(preview_path), exist_ok=True)
    render_tubr_icon(512, squircle_margin_ratio=0.02).save(preview_path, "PNG", optimize=True)
    print(f"Generated {preview_path} (512x512)")


if __name__ == "__main__":
    main()
