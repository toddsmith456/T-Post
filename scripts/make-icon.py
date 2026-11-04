#!/usr/bin/env python3
"""Generate the T-Post launcher icon set.

Concept: the bottom of a real T-post fence post — the tapered steel shaft with
its spade (anchor) plate driven into the ground — with two strands of wire
strung through the wire clips on the post.

Outputs (all from one SVG source of truth):
  app/src/main/res/drawable/ic_launcher_background.xml   adaptive background layer
  app/src/main/res/drawable/ic_launcher_foreground.xml   adaptive foreground layer (vector)
  app/src/main/res/drawable-nodpi/ic_launcher_foreground.png
  app/src/main/res/mipmap-*/ic_launcher.png              legacy square icon
  app/src/main/res/mipmap-*/ic_launcher_round.png        legacy round icon
  docs/icon/tpost-icon.svg, docs/icon/tpost-icon-1024.png (store / README art)

Run:  python3 scripts/make-icon.py
"""
import os
import cairosvg
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app/src/main/res")
DOCS = os.path.join(ROOT, "docs/icon")

STEEL_LIGHT = "#E4EAF0"
STEEL_MID = "#C3CCD5"
STEEL_DARK = "#8B959F"
STEEL_SHADE = "#5D666F"
WIRE = "#7FDE6B"          # BonyColors default accent
WIRE_SHADE = "#3E8E33"
BG_INNER = "#161C20"
BG_OUTER = "#0A0A0A"


def post_and_wires(dx=0.0, dy=0.0, s=1.0):
    """The icon artwork, drawn in the 108x108 adaptive-icon viewport.

    The post is cut off at the top on purpose: the icon shows the *bottom* of a
    T-post, so the shaft runs out of frame while the spade plate and the wire
    clips sit in the middle where they stay inside the adaptive safe zone.
    """
    def pt(x, y):
        # scale about the viewport centre, then offset
        return (54 + (x - 54) * s + dx, 54 + (y - 54) * s + dy)

    def poly(points):
        return " ".join(f"{pt(x, y)[0]:.2f},{pt(x, y)[1]:.2f}" for x, y in points)

    def rect(x0, y0, x1, y1):
        return poly([(x0, y0), (x1, y0), (x1, y1), (x0, y1)])

    def line(x0, y0, x1, y1, w, color, cap="round"):
        a, b = pt(x0, y0), pt(x1, y1)
        return (f'<line x1="{a[0]:.2f}" y1="{a[1]:.2f}" x2="{b[0]:.2f}" y2="{b[1]:.2f}" '
                f'stroke="{color}" stroke-width="{w * s:.2f}" stroke-linecap="{cap}"/>')

    out = []
    # ── wire strands (behind the post; the clips sit on top) ────────────────
    for wy in (33.0, 50.0):
        out.append(line(6, wy, 102, wy, 4.8, WIRE_SHADE, cap="butt"))
        out.append(line(6, wy, 102, wy, 3.0, WIRE, cap="butt"))

    # ── the post: spade plate, shaft, shading, rib, studs ───────────────────
    # Spade / anchor plate: shoulders flare out, flat foot driven into the soil.
    out.append(f'<polygon points="{poly([(46.5, 50), (61.5, 50), (70.0, 61), (62.5, 80), (45.5, 80), (38.0, 61)])}" '
               f'fill="{STEEL_MID}"/>')
    out.append(f'<polygon points="{poly([(55.0, 50), (61.5, 50), (70.0, 61), (62.5, 80), (56.0, 80), (59.5, 61)])}" '
               f'fill="{STEEL_DARK}"/>')
    # Shaft (runs out of the top of the icon: this is the bottom of the post).
    out.append(f'<polygon points="{poly([(45.0, 6), (63.0, 6), (61.4, 56), (46.6, 56)])}" fill="{STEEL_LIGHT}"/>')
    # Right-hand shade: the post reads as folded steel, not a flat bar.
    out.append(f'<polygon points="{poly([(58.6, 6), (63.0, 6), (61.4, 56), (57.4, 56)])}" fill="{STEEL_DARK}"/>')
    # Centre rib of the T profile.
    out.append(f'<polygon points="{poly([(52.8, 6), (55.2, 6), (55.2, 48), (52.8, 48)])}" fill="{STEEL_SHADE}"/>')
    # Studs that grip the wire, one pair per strand, on the left flange.
    for wy in (33.0, 50.0):
        out.append(f'<polygon points="{poly([(44.6, wy - 4.6), (49.2, wy - 2.4), (49.2, wy + 2.4), (44.6, wy + 4.6)])}" '
                   f'fill="{STEEL_SHADE}"/>')

    # ── wire clips over the two strands ─────────────────────────────────────
    for wy in (33.0, 50.0):
        out.append(f'<polygon points="{rect(44.2, wy - 4.0, 63.8, wy + 4.0)}" fill="{STEEL_SHADE}"/>')
        out.append(f'<polygon points="{rect(45.4, wy - 2.4, 62.6, wy + 2.4)}" fill="{STEEL_MID}"/>')

    # ── barbs, one pair per strand, either side of the post ─────────────────
    for wy in (33.0, 50.0):
        for bx in (22.0, 86.0):
            out.append(line(bx - 1.9, wy - 2.7, bx + 1.9, wy + 2.7, 1.5, WIRE))
            out.append(line(bx - 1.9, wy + 2.7, bx + 1.9, wy - 2.7, 1.5, WIRE))
    return "\n    ".join(out)


def svg(bg="full", content_scale=1.0, size=108):
    """bg: 'full' (square, legacy), 'circle' (round, legacy), 'none' (foreground)."""
    layers = []
    if bg == "full":
        layers.append(
            f'<defs><radialGradient id="bg" cx="50%" cy="38%" r="78%">'
            f'<stop offset="0%" stop-color="{BG_INNER}"/>'
            f'<stop offset="100%" stop-color="{BG_OUTER}"/></radialGradient></defs>'
        )
        layers.append(f'<rect width="{size}" height="{size}" rx="{size * 0.22}" fill="url(#bg)"/>')
    elif bg == "circle":
        layers.append(
            f'<defs><radialGradient id="bgc" cx="50%" cy="38%" r="78%">'
            f'<stop offset="0%" stop-color="{BG_INNER}"/>'
            f'<stop offset="100%" stop-color="{BG_OUTER}"/></radialGradient></defs>'
        )
        layers.append(f'<circle cx="{size / 2}" cy="{size / 2}" r="{size / 2}" fill="url(#bgc)"/>')
    layers.append(post_and_wires(s=content_scale))
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" '
            f'viewBox="0 0 {size} {size}">\n    ' + "\n    ".join(layers) + "\n</svg>\n")


def png(svg_text, path, px):
    cairosvg.svg2png(bytestring=svg_text.encode(), write_to=path,
                     output_width=px, output_height=px)
    print("wrote", os.path.relpath(path, ROOT), f"{px}x{px}")


def adaptive_foreground_xml():
    """Vector drawable of the artwork alone (108dp canvas, 72dp safe zone)."""
    def p(points):
        return "M" + " L".join(f"{x:g},{y:g}" for x, y in points) + " Z"

    body = []
    # wires
    for wy in (33.0, 50.0):
        body.append(f'    <path android:fillColor="{WIRE_SHADE}" android:pathData="M6,{wy - 2.4} H102 V{wy + 2.4} H6 Z"/>')
        body.append(f'    <path android:fillColor="{WIRE}" android:pathData="M6,{wy - 1.5} H102 V{wy + 1.5} H6 Z"/>')
    # spade, shaft, shade, rib, studs, clips, barbs (same order as the SVG)
    body.append(f'    <path android:fillColor="{STEEL_MID}" android:pathData="{p([(46.5, 50), (61.5, 50), (70.0, 61), (62.5, 80), (45.5, 80), (38.0, 61)])}"/>')
    body.append(f'    <path android:fillColor="{STEEL_DARK}" android:pathData="{p([(55.0, 50), (61.5, 50), (70.0, 61), (62.5, 80), (56.0, 80), (59.5, 61)])}"/>')
    body.append(f'    <path android:fillColor="{STEEL_LIGHT}" android:pathData="{p([(45.0, 6), (63.0, 6), (61.4, 56), (46.6, 56)])}"/>')
    body.append(f'    <path android:fillColor="{STEEL_DARK}" android:pathData="{p([(58.6, 6), (63.0, 6), (61.4, 56), (57.4, 56)])}"/>')
    body.append(f'    <path android:fillColor="{STEEL_SHADE}" android:pathData="{p([(52.8, 6), (55.2, 6), (55.2, 48), (52.8, 48)])}"/>')
    for wy in (33.0, 50.0):
        body.append(f'    <path android:fillColor="{STEEL_SHADE}" android:pathData="{p([(44.6, wy - 4.6), (49.2, wy - 2.4), (49.2, wy + 2.4), (44.6, wy + 4.6)])}"/>')
    for wy in (33.0, 50.0):
        body.append(f'    <path android:fillColor="{STEEL_SHADE}" android:pathData="{p([(44.2, wy - 4.0), (63.8, wy - 4.0), (63.8, wy + 4.0), (44.2, wy + 4.0)])}"/>')
        body.append(f'    <path android:fillColor="{STEEL_MID}" android:pathData="{p([(45.4, wy - 2.4), (62.6, wy - 2.4), (62.6, wy + 2.4), (45.4, wy + 2.4)])}"/>')
    for wy in (33.0, 50.0):
        for bx in (22.0, 86.0):
            body.append(
                f'    <path android:strokeColor="{WIRE}" android:strokeWidth="1.5" android:strokeLineCap="round" '
                f'android:pathData="M{bx - 2.4:g},{wy - 3.2:g} L{bx + 2.4:g},{wy + 3.2:g}"/>')
            body.append(
                f'    <path android:strokeColor="{WIRE}" android:strokeWidth="1.5" android:strokeLineCap="round" '
                f'android:pathData="M{bx - 2.4:g},{wy + 3.2:g} L{bx + 2.4:g},{wy - 3.2:g}"/>')
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="108dp"\n    android:height="108dp"\n'
            '    android:viewportWidth="108"\n    android:viewportHeight="108">\n'
            + "\n".join(body) + "\n</vector>\n")


BACKGROUND_XML = f'''<?xml version="1.0" encoding="utf-8"?>
<!-- T-Post adaptive-icon background: dark steel, lit from the top. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:pathData="M0,0h108v108h-108z">
        <aapt:attr xmlns:aapt="http://schemas.android.com/aapt" name="android:fillColor">
            <gradient
                android:type="radial"
                android:centerX="54"
                android:centerY="41"
                android:gradientRadius="86"
                android:startColor="{BG_INNER}"
                android:endColor="{BG_OUTER}" />
        </aapt:attr>
    </path>
</vector>
'''


def main():
    os.makedirs(DOCS, exist_ok=True)
    # master art
    master = svg(bg="full", size=108)
    with open(os.path.join(DOCS, "tpost-icon.svg"), "w") as f:
        f.write(master)
    png(master, os.path.join(DOCS, "tpost-icon-1024.png"), 1024)

    # adaptive icon layers
    with open(os.path.join(RES, "drawable/ic_launcher_foreground.xml"), "w") as f:
        f.write(adaptive_foreground_xml())
    with open(os.path.join(RES, "drawable/ic_launcher_background.xml"), "w") as f:
        f.write(BACKGROUND_XML)
    print("wrote adaptive vector layers")

    # the old foreground PNG is superseded by the vector layer; drop it
    stale = os.path.join(RES, "drawable-nodpi/ic_launcher_foreground.png")
    if os.path.exists(stale):
        os.remove(stale)
        print("removed stale", os.path.relpath(stale, ROOT))

    # legacy raster icons (content scaled up: legacy icons have no safe zone)
    for density, px in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
        d = os.path.join(RES, f"mipmap-{density}")
        os.makedirs(d, exist_ok=True)
        png(svg(bg="full", content_scale=1.12), os.path.join(d, "ic_launcher.png"), px)
        png(svg(bg="circle", content_scale=1.12), os.path.join(d, "ic_launcher_round.png"), px)

    # Play-store style 512 px round/square preview
    png(svg(bg="full", content_scale=1.12), os.path.join(DOCS, "tpost-icon-legacy-512.png"), 512)


if __name__ == "__main__":
    main()
