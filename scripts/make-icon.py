#!/usr/bin/env python3
"""Generate the T-Post launcher icon set.

Style: the **original T-Bone mark** — a thin, hand-drawn white line drawing on
pure black, round-capped strokes, no fills, no gradients, no chrome.

Subject: the bottom of a T-post in a wire fence. The shaft runs out of the top
of the frame with the stud rib visible, the spade plate flares out at the foot,
and two barbed wire strands meet the post from both sides. The T-Bone signature
fork-with-a-bone becomes a T-with-a-spade: same "T" family, same drawing hand.

Outputs (all from one SVG source of truth):
  app/src/main/res/drawable/ic_launcher_background.xml   adaptive background layer
  app/src/main/res/drawable/ic_launcher_foreground.xml   adaptive foreground layer (vector)
  app/src/main/res/mipmap-*/ic_launcher.png              legacy square icon
  app/src/main/res/mipmap-*/ic_launcher_round.png        legacy round icon
  docs/icon/tpost-icon.svg, docs/icon/tpost-icon-1024.png (store / README art)

Run:  python3 scripts/make-icon.py
"""
import os

import cairosvg

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app/src/main/res")
DOCS = os.path.join(ROOT, "docs/icon")

INK = "#F2F0EA"       # the T-Bone mark's warm white
BG = "#000000"        # the T-Bone mark's pure black

# Stroke weights in the 108-unit viewport. Chosen so the drawing still reads at
# 48 px (mdpi) where 1 unit is ~0.44 px.
W_POST = 3.8
W_WIRE = 3.0
W_BARB = 2.2

WIRE_Y = (38.0, 52.0)
BARB_X = (26.0, 82.0)
POST_LEFT = 48.0
POST_RIGHT = 60.0

# The post, bottom of frame -> out of the top. Open path: the shaft is cut off by
# the top edge, so the icon reads as a close-up on a fence, not a floating post.
POST_CMDS = [
    ("M", POST_LEFT, -10),
    ("V", 66),
    ("L", 42.0, 88),
    ("H", 66.0),
    ("L", POST_RIGHT, 66),
    ("V", -10),
]


def compile_path(commands, transform=None):
    """Turns (op, x, y) tuples into an SVG path string, optionally transformed."""
    transform = transform or (lambda x, y: (x, y))
    parts = []
    cx = cy = 0.0
    for command in commands:
        op = command[0]
        if op == "M":
            cx, cy = command[1], command[2]
            x, y = transform(cx, cy)
            parts.append(f"M{x:.2f},{y:.2f}")
        elif op == "L":
            cx, cy = command[1], command[2]
            x, y = transform(cx, cy)
            parts.append(f"L{x:.2f},{y:.2f}")
        elif op == "V":
            cy = command[1]
            x, y = transform(cx, cy)
            parts.append(f"L{x:.2f},{y:.2f}")
        elif op == "H":
            cx = command[1]
            x, y = transform(cx, cy)
            parts.append(f"L{x:.2f},{y:.2f}")
        else:  # pragma: no cover - defensive
            raise ValueError(f"unsupported path command {op}")
    return " ".join(parts)


POST_PATH = compile_path(POST_CMDS)


def _line(x1, y1, x2, y2, width, color, cap="round"):
    return (
        f'<line x1="{x1:g}" y1="{y1:g}" x2="{x2:g}" y2="{y2:g}" '
        f'stroke="{color}" stroke-width="{width:g}" stroke-linecap="{cap}" '
        f'stroke-linejoin="round"/>'
    )


def _path(d, width, color=INK):
    return (
        f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{width:g}" '
        f'stroke-linecap="round" stroke-linejoin="round"/>'
    )


def artwork(dx=0.0, dy=0.0, s=1.0):
    """The line drawing, in the 108x108 adaptive-icon viewport."""
    def pt(x, y):
        return (54 + (x - 54) * s + dx, 54 + (y - 54) * s + dy)

    def line(x1, y1, x2, y2, width, cap="round"):
        a, b = pt(x1, y1), pt(x2, y2)
        return _line(a[0], a[1], b[0], b[1], width * s, INK, cap)

    out = []

    # ── wire strands: two runs per strand, meeting the post on both sides ───
    for wy in WIRE_Y:
        out.append(line(3, wy, POST_LEFT, wy, W_WIRE))
        out.append(line(POST_RIGHT, wy, 105, wy, W_WIRE))
        # barbs, one either side of the post, per strand
        for bx in BARB_X:
            out.append(line(bx - 3.2, wy - 3.2, bx + 3.2, wy + 3.2, W_BARB))
            out.append(line(bx - 3.2, wy + 3.2, bx + 3.2, wy - 3.2, W_BARB))

    # ── the post: shaft + stud rib + spade plate ────────────────────────────
    # Drawn last so the wire runs terminate visually *behind* the steel.
    out.append(_path(compile_path(POST_CMDS, pt), W_POST * s))
    return "\n    ".join(out)


def svg(background="full", content_scale=1.0, size=108):
    """background: 'full' (square), 'circle' (round), 'none' (foreground only)."""
    layers = []
    if background == "full":
        layers.append(f'<rect width="{size}" height="{size}" rx="{size * 0.22:g}" fill="{BG}"/>')
    elif background == "circle":
        layers.append(f'<circle cx="{size / 2:g}" cy="{size / 2:g}" r="{size / 2:g}" fill="{BG}"/>')
    layers.append(artwork(s=content_scale))
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" '
        f'viewBox="0 0 {size} {size}">\n    ' + "\n    ".join(layers) + "\n</svg>\n"
    )


def png(svg_text, path, px):
    cairosvg.svg2png(
        bytestring=svg_text.encode(),
        write_to=path,
        output_width=px,
        output_height=px,
    )
    print("wrote", os.path.relpath(path, ROOT), f"{px}x{px}")


def adaptive_foreground_xml():
    """Vector drawable of the drawing alone (108dp canvas, 72dp safe zone)."""

    def stroke(d, width):
        return (
            f'    <path android:strokeColor="{INK}" android:strokeWidth="{width:g}" '
            f'android:strokeLineCap="round" android:strokeLineJoin="round" '
            f'android:fillColor="#00000000" android:pathData="{d}"/>'
        )

    body = []
    for wy in WIRE_Y:
        body.append(stroke(f"M3,{wy:g} H{POST_LEFT:g}", W_WIRE))
        body.append(stroke(f"M{POST_RIGHT:g},{wy:g} H105", W_WIRE))
        for bx in BARB_X:
            body.append(stroke(f"M{bx - 3.2:g},{wy - 3.2:g} L{bx + 3.2:g},{wy + 3.2:g}", W_BARB))
            body.append(stroke(f"M{bx - 3.2:g},{wy + 3.2:g} L{bx + 3.2:g},{wy - 3.2:g}", W_BARB))
    body.append(stroke(POST_PATH, W_POST))

    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- T-Post adaptive foreground: T-Bone's white line-drawing style. -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp"\n'
        '    android:height="108dp"\n'
        '    android:viewportWidth="108"\n'
        '    android:viewportHeight="108">\n'
        + "\n".join(body)
        + "\n</vector>\n"
    )


BACKGROUND_XML = f'''<?xml version="1.0" encoding="utf-8"?>
<!-- T-Post adaptive-icon background: the original T-Bone black. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="{BG}"
        android:pathData="M0,0h108v108h-108z" />
</vector>
'''


def main():
    os.makedirs(DOCS, exist_ok=True)

    # master art (README / store listing)
    master = svg(background="full", size=108)
    with open(os.path.join(DOCS, "tpost-icon.svg"), "w") as f:
        f.write(master)
    png(master, os.path.join(DOCS, "tpost-icon-1024.png"), 1024)

    # adaptive icon layers
    with open(os.path.join(RES, "drawable/ic_launcher_foreground.xml"), "w") as f:
        f.write(adaptive_foreground_xml())
    with open(os.path.join(RES, "drawable/ic_launcher_background.xml"), "w") as f:
        f.write(BACKGROUND_XML)
    print("wrote adaptive vector layers")

    # the PNG foreground was superseded by the vector layer long ago
    stale = os.path.join(RES, "drawable-nodpi/ic_launcher_foreground.png")
    if os.path.exists(stale):
        os.remove(stale)
        print("removed stale", os.path.relpath(stale, ROOT))

    # legacy raster icons (no safe zone → the drawing can fill the tile)
    for density, px in (
        ("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192),
    ):
        directory = os.path.join(RES, f"mipmap-{density}")
        os.makedirs(directory, exist_ok=True)
        png(svg("full", content_scale=1.1), os.path.join(directory, "ic_launcher.png"), px)
        png(svg("circle", content_scale=1.1), os.path.join(directory, "ic_launcher_round.png"), px)

    # 512 px square preview for release notes
    png(svg("full", content_scale=1.1), os.path.join(DOCS, "tpost-icon-legacy-512.png"), 512)


if __name__ == "__main__":
    main()
