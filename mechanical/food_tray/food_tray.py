"""
food_tray.py - build123d port of the FoodTray component of the Fusion 360
design "treat_dispenser": the rotating tray with three treat pockets.

The tray turns under the cover shell; one quadrant has no pocket and closes the
feeding opening. Each pocket has a flat floor that sweeps up to the raised
middle in a cove, so a dog can lick it clean, and its number engraved in the
floor. Four magnets in the underside
tell the hall sensor in the baseplate which quadrant is at the opening: two sit
2.3 mm deeper than the other two, and with the two polarities that gives four
distinct readings. The octagonal pocket in the underside takes the drive module.

Frame matches the Fusion component: origin on the dispenser axis, Z up from the
underside of the baseplate. In the assembly the tray is turned -45 degrees
about Z (ASSEMBLY_ANGLE) in its home position. Units: mm.

Printed part : food_tray (prints as modelled, underside on the bed, no support)

Run:  python food_tray.py
      -> writes ./out/food_tray.step and .stl (STL in print orientation) and
         shows the part in OCP CAD Viewer if ocp_vscode is installed.
"""

import math
from pathlib import Path

from build123d import *

from pocket_numbers import NUMBERS

HERE = Path(__file__).resolve().parent
OUT = HERE / "out"
COLOUR = Color(246 / 255, 246 / 255, 243 / 255)       # white, as in the Fusion design

ASSEMBLY_ANGLE = -45.0       # home pose of the tray in the assembly, about Z

# ------------------------------------------------------------------ body
TRAY_R = 92.0
Z_BOTTOM = 52.5              # underside; rides 0.5 mm above the collar's support ring
Z_TOP = 76.9                 # flat top, 3.6 mm under the cover
RIM_R = 6.0                  # round-over of the top outer edge

# ------------------------------------------------------------------ pockets
POCKET_ANGLES = (45.0, 135.0, 225.0)   # centres; the quadrant at -45 degrees stays closed
POCKET_WIDTH = 76.0          # degrees
POCKET_R = (12.0, 84.0)
POCKET_FLOOR_Z = 57.8        # leaves 0.5 mm over the deep magnet recesses
COVE_R = 21.4                # cove from the floor up to the raised middle
CORNER_R = 10.0              # outer corners, in plan
FLOOR_R = 8.0                # round between the floor / cove and the walls
MOUTH_R = 1.4                # round-over of the mouth edge
MOUTH_OUTER_R = 0.8          # smaller on the outer arc, where the rim round is close
MOUTH_OUTER_INSET = 0.7526   # distance of that round's centre from the pocket wall

# ------------------------------------------------------------------ magnets (Ø6 x 2.5 discs)
MAGNET_PITCH_R = 80.0        # same radius as the hall sensor in the baseplate
MAGNET_D = 6.3
MAGNET_DEPTH = 2.5
MAGNET_EXTRA = 2.3           # the far pair sits this much deeper
MAGNETS = {                  # angle: deep; home and slot 1 near the sensor, slots 2 and 3 far
    124.267: False,          # home (closed quadrant at the opening)
    -145.733: False,         # slot 1 (pocket 45)
    -55.733: True,           # slot 2 (pocket 135)
    34.267: True,            # slot 3 (pocket 225)
}

# ------------------------------------------------------------------ drive module pocket
MODULE_ACROSS_FLATS = 40.4   # octagon, 0.2 mm clear of the module per side
MODULE_TAPER_Z = 57.6        # end of the straight walls, start of the 45 degree taper
MODULE_CEILING_Z = 68.4
INSERT_BORE_D = 3.7          # M3 heat-set insert (Ø4.0 knurl, 6 long), pressed in from below
INSERT_BORE_DEPTH = 7.0
INSERT_LEAD_IN = 0.35

# ------------------------------------------------------------------ pocket numbers
NUMBER_DEPTH = 1.0           # engraved in the pocket floors; outlines in pocket_numbers.py


def polar(r, angle, z=0.0):
    a = math.radians(angle)
    return (r * math.cos(a), r * math.sin(a), z)


def ring_sector(r_in, r_out, a0, a1):
    """Face of the annular sector r_in..r_out between the angles a0 and a1 (degrees)."""
    outer = CenterArc((0, 0), r_out, a0, a1 - a0)
    inner = CenterArc((0, 0), r_in, a0, a1 - a0)
    return make_face([outer, Line(outer @ 1, inner @ 1), inner, Line(inner @ 0, outer @ 0)])


def octagon(across_flats):
    return RegularPolygon(across_flats / 2, 8, major_radius=False, rotation=22.5)


def body():
    with BuildSketch(Plane.XZ) as section:
        with BuildLine():
            Polyline((0, Z_TOP), (0, Z_BOTTOM), (TRAY_R, Z_BOTTOM), (TRAY_R, Z_TOP - RIM_R))
            RadiusArc((TRAY_R, Z_TOP - RIM_R), (TRAY_R - RIM_R, Z_TOP), -RIM_R)
            Line((TRAY_R - RIM_R, Z_TOP), (0, Z_TOP))
        make_face()
    return revolve(section.sketch, Axis.Z)


def pocket_tool():
    """Tool for the pocket centred on the X axis, with every internal rounding on it."""
    half = POCKET_WIDTH / 2
    r_in, r_out = POCKET_R
    face = ring_sector(r_in, r_out, -half, half)
    outer_corners = face.vertices().filter_by(lambda v: math.hypot(v.X, v.Y) > (r_in + r_out) / 2)
    face = fillet(outer_corners, CORNER_R)
    tool = extrude(Pos(0, 0, POCKET_FLOOR_Z) * face, Z_TOP + 2 - POCKET_FLOOR_Z)

    # the cove: the tray keeps the material under a quarter circle from the floor up to r_in
    z_c = POCKET_FLOOR_Z + COVE_R
    with BuildSketch(Plane.XZ) as section:
        with BuildLine():
            Polyline((r_in + COVE_R, POCKET_FLOOR_Z), (r_in - 1, POCKET_FLOOR_Z), (r_in - 1, z_c), (r_in, z_c))
            RadiusArc((r_in, z_c), (r_in + COVE_R, POCKET_FLOOR_Z), -COVE_R)
        make_face()
    tool -= revolve(section.sketch.rotate(Axis.Z, -half - 1), Axis.Z, POCKET_WIDTH + 2)

    # one tangent chain: floor / walls and cove / side walls
    def on_floor(e):
        return all(abs((e @ t).Z - POCKET_FLOOR_Z) < 1e-6 for t in (0, 0.5, 1))

    def radius(e):
        return math.hypot((e @ 0.5).X, (e @ 0.5).Y)

    chain = tool.edges().filter_by(
        lambda e: (on_floor(e) and radius(e) > r_in + COVE_R + 0.5)
        or (e.geom_type != GeomType.LINE and not on_floor(e) and (e @ 0.5).Z < z_c - 0.5 and radius(e) < r_in + COVE_R))
    return fillet(chain, FLOOR_R)


def outer_arc_round():
    """The mouth round on the outer arc of a pocket is smaller than on the rest of the outline.

    The fillet above rounds the whole mouth with MOUTH_R, so this returns the material to put
    back along the outer arc and the tool that re-cuts it with MOUTH_OUTER_R, for the pocket
    centred on the X axis. As in Fusion the small round starts MOUTH_OUTER_INSET outside the
    wall, so it meets the wall at a slight angle, and the corner rounds run on until they meet it.
    """
    r_out = POCKET_R[1]
    corner_r = r_out - CORNER_R                                   # corner centres, from the axis
    a_t = POCKET_WIDTH / 2 - math.degrees(math.asin(CORNER_R / corner_r))   # where the corners end
    z0 = Z_TOP - MOUTH_R
    with BuildSketch(Plane.XZ) as ring:
        Polygon((r_out, z0 - 0.1), (r_out + MOUTH_R + 0.1, z0 - 0.1), (r_out + MOUTH_R + 0.1, Z_TOP), (r_out, Z_TOP),
                align=None)
    fill = revolve(ring.sketch.rotate(Axis.Z, -a_t - 3), Axis.Z, 2 * a_t + 6)

    r_c = r_out + MOUTH_OUTER_INSET                               # centre of the small round
    z_c = Z_TOP - MOUTH_OUTER_R
    z_k = z_c + math.sqrt(MOUTH_OUTER_R ** 2 - MOUTH_OUTER_INSET ** 2)   # where it meets the wall
    with BuildSketch(Plane.XZ) as outer:
        with BuildLine():
            Polyline((r_c, Z_TOP), (r_c, Z_TOP + 1), (r_out - 0.5, Z_TOP + 1), (r_out - 0.5, z_k), (r_out, z_k))
            RadiusArc((r_out, z_k), (r_c, Z_TOP), MOUTH_OUTER_R)
        make_face()
    cut = revolve(outer.sketch.rotate(Axis.Z, -a_t), Axis.Z, 2 * a_t)

    # the corner rounds, continued past the end of the corner along the outer arc
    with BuildSketch(Plane.XZ) as corner:
        with BuildLine():
            Polyline((CORNER_R + MOUTH_R, Z_TOP), (CORNER_R + MOUTH_R, Z_TOP + 1), (CORNER_R - 0.5, Z_TOP + 1),
                     (CORNER_R - 0.5, z0), (CORNER_R, z0))
            RadiusArc((CORNER_R, z0), (CORNER_R + MOUTH_R, Z_TOP), MOUTH_R)
        make_face()
    for side in (-1, 1):
        x, y, _ = polar(corner_r, side * a_t)
        start = side * a_t - 30
        cut += Pos(x, y, 0) * revolve(corner.sketch.rotate(Axis.Z, start), Axis.Z, 60)
    return fill, cut


def number_tool(outline):
    """Engraving cutter for one pocket number, from its outline in the tray frame."""
    face = make_face([Line(*points) if len(points) == 2 else Spline(*points) for points in outline])
    return extrude(Pos(0, 0, POCKET_FLOOR_Z - NUMBER_DEPTH) * face, NUMBER_DEPTH + 0.5)


def magnet_recess(angle, deep):
    depth = MAGNET_DEPTH + (MAGNET_EXTRA if deep else 0.0)
    x, y, _ = polar(MAGNET_PITCH_R, angle)
    return Pos(x, y, Z_BOTTOM - 1) * Cylinder(MAGNET_D / 2, depth + 1, align=(Align.CENTER, Align.CENTER, Align.MIN))


def module_pocket():
    prism = extrude(Pos(0, 0, Z_BOTTOM - 1) * octagon(MODULE_ACROSS_FLATS), MODULE_TAPER_Z - Z_BOTTOM + 1)
    top = MODULE_ACROSS_FLATS - 2 * (MODULE_CEILING_Z - MODULE_TAPER_Z)
    taper = loft([Pos(0, 0, MODULE_TAPER_Z) * octagon(MODULE_ACROSS_FLATS), Pos(0, 0, MODULE_CEILING_Z) * octagon(top)])
    return prism + taper


def insert_bore():
    r = INSERT_BORE_D / 2
    with BuildSketch(Plane.XZ) as section:
        Polygon((0, MODULE_CEILING_Z - 0.5), (r + INSERT_LEAD_IN + 0.5, MODULE_CEILING_Z - 0.5),
                (r, MODULE_CEILING_Z + INSERT_LEAD_IN), (r, MODULE_CEILING_Z + INSERT_BORE_DEPTH),
                (0, MODULE_CEILING_Z + INSERT_BORE_DEPTH), align=None)
    return revolve(section.sketch, Axis.Z)


def food_tray():
    part = body()
    tool = pocket_tool()
    for angle in POCKET_ANGLES:
        part -= tool.rotate(Axis.Z, angle)

    mouth = part.edges().filter_by_position(Axis.Z, Z_TOP - 0.01, Z_TOP + 0.01).filter_by(
        lambda e: math.hypot((e @ 0.5).X, (e @ 0.5).Y) < TRAY_R - RIM_R - 0.5)
    part = fillet(mouth, MOUTH_R)
    fill, cut = outer_arc_round()
    for angle in POCKET_ANGLES:
        part += fill.rotate(Axis.Z, angle)
        part -= cut.rotate(Axis.Z, angle)

    for outline in NUMBERS.values():
        part -= number_tool(outline)
    for angle, deep in MAGNETS.items():
        part -= magnet_recess(angle, deep)
    part -= module_pocket()
    part -= insert_bore()
    return part


def print_orientation(part):
    """As modelled, underside on the bed."""
    return Pos(0, 0, -Z_BOTTOM) * part


def export_all():
    OUT.mkdir(exist_ok=True)
    part = food_tray()
    part.label, part.color = "food_tray", COLOUR
    export_step(part, OUT / "food_tray.step")
    export_stl(print_orientation(part), OUT / "food_tray.stl")
    print(f"food_tray volume {part.volume / 1000:8.3f} cm3")
    return part


if __name__ == "__main__":
    part = export_all()
    try:
        from ocp_vscode import show
        show(part)
    except ImportError:
        print("ocp_vscode not installed; skipping the viewer (pip install ocp_vscode)")
