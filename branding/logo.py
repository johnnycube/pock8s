"""Generates every pock8s logo asset from one geometry, so the app icon, the site and the repository never drift.

The mark: a blue circle holding an "8" drawn as one continuous loop that passes over itself, the control loop that
reconciles a cluster, with a green dot travelling on it: a pod in the app's own "healthy" colour. A circle, because it
goes with the round loops and because a blue shape with seven sides would be taken for the Kubernetes logo.

The app icon has no circle: the blue fills the whole tile, and the loop stands on it. A circle on a tile would be a ring
of another colour under a round launcher mask.

Run from this directory: python3 logo.py <out-dir> <android-res-dir> <android-debug-res-dir>
"""
import math
import os
import sys

# ---- geometry, in a 1024 x 1024 design space ------------------------------------------------------------------------
CX, CY = 512.0, 530.0          # centre of the circle and of the loop
PLATE_R = 366.0                 # radius of the circle
R1, R2, S = 100.0, 118.0, 0.84  # top and bottom loop radii; sine of the half angle at the crossing
STROKE, HALO = 70.0, 26.0       # loop width; gap around the strand that passes over
DOT_AT, DOT_R, DOT_RING = 0.62, 42.0, 18.0

BLUE_TOP, BLUE_BOTTOM = "#AFC0FF", "#3D66E6"
AMBER_TOP, AMBER_BOTTOM = "#F6D58E", "#D9922B"  # debug builds
INK, POD = "#141A24", "#4FC48C"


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
TILE_SCALE = 1.18  # on the tile, without the circle, the loop may be larger
BOX = PLATE_R + 4  # without the tile the view is cropped to the circle, so the mark fills its box on a page
CROP = f"{CX - BOX:.0f} {CY - BOX:.0f} {2 * BOX:.0f} {2 * BOX:.0f}"


def svg_mark(top=BLUE_TOP, bottom=BLUE_BOTTOM, tile=False, size=1024):
    grad = (f'<linearGradient id="pl" gradientUnits="userSpaceOnUse" x1="{CX-120:.0f}" y1="{CY-370:.0f}" '
            f'x2="{CX+150:.0f}" y2="{CY+330:.0f}"><stop offset="0" stop-color="{top}"/><stop offset="1" stop-color="{bottom}"/>'
            '</linearGradient>')
    plate = (f'<rect x="{CX - 512 / TILE_SCALE:.2f}" y="{CY - 512 / TILE_SCALE:.2f}" width="{1024 / TILE_SCALE:.2f}" '
             f'height="{1024 / TILE_SCALE:.2f}" rx="{224 / TILE_SCALE:.2f}" fill="url(#pl)"/>' if tile else
             f'<circle cx="{CX:.0f}" cy="{CY:.0f}" r="{PLATE_R:.0f}" fill="url(#pl)"/>')
    body = [
        plate,
        f'<path d="{LOOP}" fill="none" stroke="{INK}" stroke-width="{STROKE:.0f}" stroke-linejoin="round"/>',
        f'<path d="{OVER}" fill="none" stroke="url(#pl)" stroke-width="{STROKE + 2 * HALO:.0f}"/>',
        f'<path d="{OVER}" fill="none" stroke="{INK}" stroke-width="{STROKE:.0f}" stroke-linecap="round"/>',
        f'<circle cx="{POD_AT[0]:.2f}" cy="{POD_AT[1]:.2f}" r="{DOT_R:.0f}" fill="{POD}" stroke="{INK}" stroke-width="{DOT_RING:.0f}"/>',
    ]
    vb = (f"{CX - 512 / TILE_SCALE:.2f} {CY - 512 / TILE_SCALE:.2f} {1024 / TILE_SCALE:.2f} {1024 / TILE_SCALE:.2f}" if tile else CROP)
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}" width="{size}" height="{size}">'
            f'<title>pock8s</title><defs>{grad}</defs>' + "".join(body) + "</svg>\n")


def svg_mono():
    """One colour (currentColor): the circle with the loop and the pod cut out, for favicons and monochrome places."""
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{CROP}"><title>pock8s</title><defs><mask id="m">'
            f'<circle cx="{CX:.0f}" cy="{CY:.0f}" r="{PLATE_R:.0f}" fill="#fff"/>'
            f'<path d="{LOOP}" fill="none" stroke="#000" stroke-width="{STROKE:.0f}" stroke-linejoin="round"/>'
            f'<path d="{OVER}" fill="none" stroke="#fff" stroke-width="{STROKE + 2 * HALO:.0f}"/>'
            f'<path d="{OVER}" fill="none" stroke="#000" stroke-width="{STROKE:.0f}" stroke-linecap="round"/>'
            f'<circle cx="{POD_AT[0]:.2f}" cy="{POD_AT[1]:.2f}" r="{DOT_R + DOT_RING/2:.0f}" fill="#000"/>'
            f'<circle cx="{POD_AT[0]:.2f}" cy="{POD_AT[1]:.2f}" r="{DOT_R - DOT_RING/2:.0f}" fill="#fff"/>'
            f'</mask></defs><rect x="0" y="0" width="1024" height="1024" fill="currentColor" mask="url(#m)"/></svg>\n')


# ---- Android adaptive icon (108 x 108 dp, of which a launcher mask shows 72, safe zone a 66 dp circle) ---------------
# The loop has the same share of the visible 72 dp as of the tile of the SVG icon.
SCALE = 72 * TILE_SCALE / 1024
TX, TY = 54 - CX * SCALE, 54 - CY * SCALE
VD_HEAD = ('<?xml version="1.0" encoding="utf-8"?>\n'
           '<!-- Generated by branding/logo.py. Do not edit by hand. -->\n'
           '<vector xmlns:android="http://schemas.android.com/apk/res/android"{aapt}\n'
           '    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n')
AAPT = ' xmlns:aapt="http://schemas.android.com/aapt"'
GROUP = (f'    <group android:scaleX="{SCALE:.6f}" android:scaleY="{SCALE:.6f}" '
         f'android:translateX="{TX:.4f}" android:translateY="{TY:.4f}">\n')


def around_the_crossing():
    """Everything but the gap beside the strand that passes over, as one clip path: the whole square one way round and
    the gap the other way, so the winding there is zero. The loop can then lie on any background, also while a launcher
    moves the two layers against each other."""
    (x1, y1), (x2, y2) = BL, TR
    n = math.hypot(x2 - x1, y2 - y1)
    w = STROKE / 2 + HALO
    nx, ny = -(y2 - y1) / n * w, (x2 - x1) / n * w
    band = [(x1 + nx, y1 + ny), (x2 + nx, y2 + ny), (x2 - nx, y2 - ny), (x1 - nx, y1 - ny)]
    area = sum(a[0] * b[1] - b[0] * a[1] for a, b in zip(band, band[1:] + band[:1]))
    if area > 0:  # the square below runs clockwise on the screen, which is a positive area with y down
        band.reverse()
    return "M0,0 L1024,0 L1024,1024 L0,1024 Z M" + " L".join(f(p) for p in band) + " Z"


def pod_circle(r):
    return (f"M{POD_AT[0]-r:.2f},{POD_AT[1]:.2f} a{r:.2f},{r:.2f} 0 1 0 {2*r:.2f},0 "
            f"a{r:.2f},{r:.2f} 0 1 0 {-2*r:.2f},0 Z")


def vd_foreground():
    return (VD_HEAD.format(aapt="") + GROUP +
            '        <group>\n'
            f'            <clip-path android:pathData="{around_the_crossing()}"/>\n'
            f'            <path android:pathData="{LOOP}" android:strokeColor="{INK}" android:strokeWidth="{STROKE:.0f}" android:strokeLineJoin="round"/>\n'
            '        </group>\n'
            f'        <path android:pathData="{OVER}" android:strokeColor="{INK}" android:strokeWidth="{STROKE:.0f}" android:strokeLineCap="round"/>\n'
            f'        <path android:pathData="{pod_circle(DOT_R)}" android:fillColor="{POD}" android:strokeColor="{INK}" android:strokeWidth="{DOT_RING:.0f}"/>\n'
            '    </group>\n</vector>\n')


def vd_monochrome():
    """Themed icons (Android 13+) tint one alpha layer: the loop and the pod, with the pod's ring cut out as a gap."""
    ring = DOT_R + DOT_RING / 2
    around_the_pod = (f" M{POD_AT[0]-ring:.2f},{POD_AT[1]:.2f} a{ring:.2f},{ring:.2f} 0 1 0 {2*ring:.2f},0 "
                      f"a{ring:.2f},{ring:.2f} 0 1 0 {-2*ring:.2f},0 Z")
    return (VD_HEAD.format(aapt="") + GROUP +
            '        <group>\n'
            f'            <clip-path android:pathData="{around_the_crossing()}{around_the_pod}"/>\n'
            f'            <path android:pathData="{LOOP}" android:strokeColor="#FFFFFFFF" android:strokeWidth="{STROKE:.0f}" android:strokeLineJoin="round"/>\n'
            '        </group>\n'
            f'        <path android:pathData="{OVER}" android:strokeColor="#FFFFFFFF" android:strokeWidth="{STROKE:.0f}" android:strokeLineCap="round"/>\n'
            f'        <path android:pathData="{pod_circle(DOT_R - DOT_RING / 2)}" android:fillColor="#FFFFFFFF"/>\n'
            '    </group>\n</vector>\n')


def vd_background(top, bottom):
    """The gradient of the plate, in the place it has under the loop, over the whole layer."""
    x1, y1, x2, y2 = (CX - 120) * SCALE + TX, (CY - 370) * SCALE + TY, (CX + 150) * SCALE + TX, (CY + 330) * SCALE + TY
    return (VD_HEAD.format(aapt=AAPT) +
            '    <path android:pathData="M0,0 L108,0 L108,108 L0,108 Z">\n'
            '        <aapt:attr name="android:fillColor">\n'
            f'            <gradient android:type="linear" android:startX="{x1:.2f}" android:startY="{y1:.2f}" android:endX="{x2:.2f}" android:endY="{y2:.2f}">\n'
            f'                <item android:offset="0" android:color="{top}"/>\n'
            f'                <item android:offset="1" android:color="{bottom}"/>\n'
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
    write(f"{res}/drawable/ic_launcher_foreground.xml", vd_foreground())
    write(f"{res}/drawable/ic_launcher_background.xml", vd_background(BLUE_TOP, BLUE_BOTTOM))
    write(f"{res}/drawable/ic_launcher_monochrome.xml", vd_monochrome())
    write(f"{res}/mipmap-anydpi/ic_launcher.xml", ADAPTIVE)
    write(f"{res}/mipmap-anydpi/ic_launcher_round.xml", ADAPTIVE)
    write(f"{debug_res}/drawable/ic_launcher_background.xml", vd_background(AMBER_TOP, AMBER_BOTTOM))
