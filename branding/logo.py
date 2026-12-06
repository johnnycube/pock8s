"""Generates every pock8s logo asset from one geometry, so the app icon, the site and the repository never drift.

The mark: a rounded heptagon (seven sides, a nod to the Kubernetes helm without copying its trademarked wheel) holding
an "8" drawn as one continuous loop that passes over itself, the control loop that reconciles a cluster, with a green
dot travelling on it: a pod in the app's own "healthy" colour.

Run from this directory: python3 logo.py <out-dir> <android-res-dir> <android-debug-res-dir>
"""
import math
import os
import sys

# ---- geometry, in a 1024 x 1024 design space ------------------------------------------------------------------------
CX, CY = 512.0, 530.0          # circumcentre of the heptagon, a little below the middle for optical balance
HEPT_R, HEPT_ROUND = 330.0, 80.0  # circumradius; the outline stroke that rounds the corners
R1, R2, S = 100.0, 118.0, 0.84  # top and bottom loop radii; sine of the half angle at the crossing
STROKE, HALO = 70.0, 26.0       # loop width; gap around the strand that passes over
DOT_AT, DOT_R, DOT_RING = 0.62, 42.0, 18.0

VIOLET_TOP, VIOLET_BOTTOM = "#D2C4FF", "#7656EE"
AMBER_TOP, AMBER_BOTTOM = "#F6D58E", "#D9922B"  # debug builds
INK, POD = "#141A24", "#4FC48C"
BG_CENTER, BG_EDGE = "#252E3E", "#0F131A"


def heptagon():
    pts = [(CX + HEPT_R * math.cos(math.radians(-90 + i * 360 / 7)), CY + HEPT_R * math.sin(math.radians(-90 + i * 360 / 7)))
           for i in range(7)]
    return "M" + " L".join(f"{x:.2f},{y:.2f}" for x, y in pts) + " Z"


d1, d2 = R1 / S, R2 / S
y_x = CY - ((d2 + R2) - (d1 + R1)) / 2 + 6
y_t, y_b = y_x - d1, y_x + d2
th = math.acos(S)


def on(cy, r, a):
    return CX + r * math.cos(a), cy + r * math.sin(a)


TR, TL = on(y_t, R1, math.pi / 2 - th), on(y_t, R1, math.pi / 2 + th)
BR, BL = on(y_b, R2, -math.pi / 2 + th), on(y_b, R2, -math.pi / 2 - th)
X = (CX, y_x)


def f(p):
    return f"{p[0]:.2f},{p[1]:.2f}"


# One closed trace: X, up-right to the top loop, around it, down through X to the bottom loop, around it, back to X.
LOOP = (f"M{f(X)} L{f(TR)} A{R1:.2f},{R1:.2f} 0 1 0 {f(TL)} L{f(X)} L{f(BR)} "
        f"A{R2:.2f},{R2:.2f} 0 1 1 {f(BL)} Z")
OVER = f"M{f(BL)} L{f(TR)}"  # the strand drawn again on top, with a halo, so the loop crosses over itself


def point_on_loop(t):
    """A point at fraction t of the loop's length, for the pod."""
    segs = []
    segs.append(("l", X, TR))
    a0, a1 = math.pi / 2 - th, math.pi / 2 + th - 2 * math.pi
    segs.append(("a", y_t, R1, a0, a1))
    segs.append(("l", TL, X)); segs.append(("l", X, BR))
    b0, b1 = -math.pi / 2 + th, -math.pi / 2 - th + 2 * math.pi
    segs.append(("a", y_b, R2, b0, b1))
    segs.append(("l", BL, X))
    lens = [math.dist(s[1], s[2]) if s[0] == "l" else abs(s[4] - s[3]) * s[2] for s in segs]
    target = t * sum(lens)
    for s, ln in zip(segs, lens):
        if target <= ln:
            u = target / ln
            if s[0] == "l":
                return s[1][0] + (s[2][0] - s[1][0]) * u, s[1][1] + (s[2][1] - s[1][1]) * u
            return on(s[1], s[2], s[3] + (s[4] - s[3]) * u)
        target -= ln
    return X


POD_AT = point_on_loop(DOT_AT)


# ---- SVG --------------------------------------------------------------------------------------------------------------
def svg_mark(top=VIOLET_TOP, bottom=VIOLET_BOTTOM, tile=False, size=1024):
    grad = (f'<linearGradient id="hx" gradientUnits="userSpaceOnUse" x1="{CX-120:.0f}" y1="{CY-370:.0f}" '
            f'x2="{CX+150:.0f}" y2="{CY+330:.0f}"><stop offset="0" stop-color="{top}"/><stop offset="1" stop-color="{bottom}"/>'
            '</linearGradient>')
    bg = (f'<radialGradient id="bg" cx="50%" cy="35%" r="80%"><stop offset="0" stop-color="{BG_CENTER}"/>'
          f'<stop offset="1" stop-color="{BG_EDGE}"/></radialGradient>')
    body = []
    if tile:
        body.append('<rect width="1024" height="1024" rx="224" fill="url(#bg)"/>')
    body += [
        f'<path d="{heptagon()}" fill="url(#hx)" stroke="url(#hx)" stroke-width="{HEPT_ROUND:.0f}" stroke-linejoin="round"/>',
        f'<path d="{LOOP}" fill="none" stroke="{INK}" stroke-width="{STROKE:.0f}" stroke-linejoin="round"/>',
        f'<path d="{OVER}" fill="none" stroke="url(#hx)" stroke-width="{STROKE + 2 * HALO:.0f}"/>',
        f'<path d="{OVER}" fill="none" stroke="{INK}" stroke-width="{STROKE:.0f}" stroke-linecap="round"/>',
        f'<circle cx="{POD_AT[0]:.2f}" cy="{POD_AT[1]:.2f}" r="{DOT_R:.0f}" fill="{POD}" stroke="{INK}" stroke-width="{DOT_RING:.0f}"/>',
    ]
    # Without the tile, crop the view to the heptagon so the mark fills its box on a page.
    vb = "0 0 1024 1024" if tile else f"{CX - HEPT_R - HEPT_ROUND/2 - 4:.0f} {CY - HEPT_R - HEPT_ROUND/2 - 4:.0f} " \
                                       f"{2 * (HEPT_R + HEPT_ROUND/2 + 4):.0f} {2 * (HEPT_R + HEPT_ROUND/2 + 4):.0f}"
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}" width="{size}" height="{size}">'
            f'<title>pock8s</title><defs>{grad}{bg}</defs>' + "".join(body) + "</svg>\n")


def svg_mono():
    """One colour (currentColor): the heptagon with the loop and the pod cut out, for favicons and monochrome places."""
    vb = f"{CX - HEPT_R - HEPT_ROUND/2 - 4:.0f} {CY - HEPT_R - HEPT_ROUND/2 - 4:.0f} {2 * (HEPT_R + HEPT_ROUND/2 + 4):.0f} {2 * (HEPT_R + HEPT_ROUND/2 + 4):.0f}"
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}"><title>pock8s</title><defs><mask id="m">'
            f'<path d="{heptagon()}" fill="#fff" stroke="#fff" stroke-width="{HEPT_ROUND:.0f}" stroke-linejoin="round"/>'
            f'<path d="{LOOP}" fill="none" stroke="#000" stroke-width="{STROKE:.0f}" stroke-linejoin="round"/>'
            f'<path d="{OVER}" fill="none" stroke="#fff" stroke-width="{STROKE + 2 * HALO:.0f}"/>'
            f'<path d="{OVER}" fill="none" stroke="#000" stroke-width="{STROKE:.0f}" stroke-linecap="round"/>'
            f'<circle cx="{POD_AT[0]:.2f}" cy="{POD_AT[1]:.2f}" r="{DOT_R + DOT_RING/2:.0f}" fill="#000"/>'
            f'<circle cx="{POD_AT[0]:.2f}" cy="{POD_AT[1]:.2f}" r="{DOT_R - DOT_RING/2:.0f}" fill="#fff"/>'
            f'</mask></defs><rect x="0" y="0" width="1024" height="1024" fill="currentColor" mask="url(#m)"/></svg>\n')


# ---- Android adaptive icon (108 x 108 dp, safe zone a 66 dp circle) --------------------------------------------------
# The heptagon's outer extent (circumradius plus half the rounding stroke) is scaled to 27.5 dp around the centre, leaving a ring of the dark tile inside the launcher mask.
EXTENT = HEPT_R + HEPT_ROUND / 2
SCALE = 27.5 / EXTENT
TX, TY = 54 - CX * SCALE, 54 - CY * SCALE
VD_HEAD = ('<?xml version="1.0" encoding="utf-8"?>\n'
           '<!-- Generated by branding/logo.py. Do not edit by hand. -->\n'
           '<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
           '    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n')


def vd_gradient(attr, top, bottom):
    return (f'        <aapt:attr name="{attr}">\n'
            f'            <gradient android:type="linear" android:startX="{CX-120:.0f}" android:startY="{CY-370:.0f}" '
            f'android:endX="{CX+150:.0f}" android:endY="{CY+330:.0f}">\n'
            f'                <item android:offset="0" android:color="{top}"/>\n'
            f'                <item android:offset="1" android:color="{bottom}"/>\n'
            f'            </gradient>\n        </aapt:attr>\n')


def vd_foreground(top, bottom):
    pod = (f"M{POD_AT[0]-DOT_R:.2f},{POD_AT[1]:.2f} a{DOT_R:.2f},{DOT_R:.2f} 0 1 0 {2*DOT_R:.2f},0 "
           f"a{DOT_R:.2f},{DOT_R:.2f} 0 1 0 {-2*DOT_R:.2f},0 Z")
    g = f'    <group android:scaleX="{SCALE:.6f}" android:scaleY="{SCALE:.6f}" android:translateX="{TX:.4f}" android:translateY="{TY:.4f}">\n'
    return (VD_HEAD + g +
            f'        <path android:pathData="{heptagon()}" android:strokeWidth="{HEPT_ROUND:.0f}" android:strokeLineJoin="round">\n'
            + vd_gradient("android:fillColor", top, bottom) + vd_gradient("android:strokeColor", top, bottom) + '        </path>\n'
            f'        <path android:pathData="{LOOP}" android:strokeColor="{INK}" android:strokeWidth="{STROKE:.0f}" android:strokeLineJoin="round"/>\n'
            f'        <path android:pathData="{OVER}" android:strokeWidth="{STROKE + 2*HALO:.0f}">\n'
            + vd_gradient("android:strokeColor", top, bottom) + '        </path>\n'
            f'        <path android:pathData="{OVER}" android:strokeColor="{INK}" android:strokeWidth="{STROKE:.0f}" android:strokeLineCap="round"/>\n'
            f'        <path android:pathData="{pod}" android:fillColor="{POD}" android:strokeColor="{INK}" android:strokeWidth="{DOT_RING:.0f}"/>\n'
            '    </group>\n</vector>\n')


def vd_monochrome():
    """Themed icons (Android 13+) tint one alpha layer: the loop and the pod only, the heptagon would turn into a blob."""
    pod = (f"M{POD_AT[0]-DOT_R:.2f},{POD_AT[1]:.2f} a{DOT_R:.2f},{DOT_R:.2f} 0 1 0 {2*DOT_R:.2f},0 "
           f"a{DOT_R:.2f},{DOT_R:.2f} 0 1 0 {-2*DOT_R:.2f},0 Z")
    s = SCALE * 1.18  # without the heptagon the loop may use more of the safe zone
    tx, ty = 54 - CX * s, 54 - CY * s
    return (VD_HEAD + f'    <group android:scaleX="{s:.6f}" android:scaleY="{s:.6f}" android:translateX="{tx:.4f}" android:translateY="{ty:.4f}">\n'
            f'        <path android:pathData="{LOOP}" android:strokeColor="#FFFFFFFF" android:strokeWidth="{STROKE:.0f}" android:strokeLineJoin="round"/>\n'
            f'        <path android:pathData="{pod}" android:fillColor="#FFFFFFFF"/>\n'
            '    </group>\n</vector>\n')


def vd_background():
    return (VD_HEAD +
            '    <path android:pathData="M0,0 L108,0 L108,108 L0,108 Z">\n'
            '        <aapt:attr name="android:fillColor">\n'
            '            <gradient android:type="radial" android:centerX="54" android:centerY="38" android:gradientRadius="86">\n'
            f'                <item android:offset="0" android:color="{BG_CENTER}"/>\n'
            f'                <item android:offset="1" android:color="{BG_EDGE}"/>\n'
            '            </gradient>\n        </aapt:attr>\n    </path>\n</vector>\n')


ADAPTIVE = ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Generated by branding/logo.py. Do not edit by hand. -->\n'
            '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '    <background android:drawable="@drawable/ic_launcher_background"/>\n'
            '    <foreground android:drawable="@drawable/ic_launcher_foreground"/>\n'
            '    <monochrome android:drawable="@drawable/ic_launcher_monochrome"/>\n'
            '</adaptive-icon>\n')


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as fh:
        fh.write(text)


if __name__ == "__main__":
    out, res, debug_res = sys.argv[1], sys.argv[2], sys.argv[3]
    write(f"{out}/pock8s-icon.svg", svg_mark(tile=True))
    write(f"{out}/pock8s-mark.svg", svg_mark(size=512))
    write(f"{out}/pock8s-mark-mono.svg", svg_mono())
    write(f"{out}/pock8s-icon-debug.svg", svg_mark(AMBER_TOP, AMBER_BOTTOM, tile=True))
    write(f"{res}/drawable/ic_launcher_foreground.xml", vd_foreground(VIOLET_TOP, VIOLET_BOTTOM))
    write(f"{res}/drawable/ic_launcher_background.xml", vd_background())
    write(f"{res}/drawable/ic_launcher_monochrome.xml", vd_monochrome())
    write(f"{res}/mipmap-anydpi/ic_launcher.xml", ADAPTIVE)
    write(f"{res}/mipmap-anydpi/ic_launcher_round.xml", ADAPTIVE)
    write(f"{debug_res}/drawable/ic_launcher_foreground.xml", vd_foreground(AMBER_TOP, AMBER_BOTTOM))
