"""
bottom_lid.py - build123d port of the BottomLid component of the Fusion 360
design "treat_dispenser": the disc that closes the underside of the baseplate.

Eight M3x8 countersunk screws (90 degrees, DIN 7991) go through it into heat-set
inserts in the bosses of the baseplate base; the heads sit flush with the
underside.

Frame matches Fusion: origin on the dispenser axis, Z up from the underside of
the baseplate. The lid sits recessed, 2 mm above the table. Units: mm.

Printed part : bottom_lid (prints as modelled, countersinks on the bed)

Run:  python bottom_lid.py
      -> writes ./out/bottom_lid.step and .stl (STL in print orientation) and
         shows the part in OCP CAD Viewer if ocp_vscode is installed.
"""

import math
from pathlib import Path

from build123d import *

HERE = Path(__file__).resolve().parent
OUT = HERE / "out"
COLOUR = Color(251 / 255, 139 / 255, 35 / 255)       # orange, as in the Fusion design

# ------------------------------------------------------------------ disc
LID_R = 93.2                 # 0.8 mm clear of the Ø188 recess in the base
Z_BOTTOM, Z_TOP = 2.0, 5.0

# ------------------------------------------------------------------ screws
SCREW_R = 88.0               # pitch radius, same as the lid bosses of the base
SCREW_ANGLES = (22.0, 70.0, 105.0, 152.0, 205.0, 247.0, 293.0, 332.0)
HOLE_D = 3.4                 # M3 clearance
SINK_D = 6.2                 # countersink at the underside, 90 degrees


def screw_positions():
    return [(SCREW_R * math.cos(math.radians(a)), SCREW_R * math.sin(math.radians(a))) for a in SCREW_ANGLES]


def bottom_lid():
    part = Pos(0, 0, Z_BOTTOM) * Cylinder(LID_R, Z_TOP - Z_BOTTOM, align=(Align.CENTER, Align.CENTER, Align.MIN))
    sink_depth = (SINK_D - HOLE_D) / 2
    hole = Pos(0, 0, Z_BOTTOM - 1) * Cylinder(HOLE_D / 2, Z_TOP - Z_BOTTOM + 2,
                                               align=(Align.CENTER, Align.CENTER, Align.MIN))
    sink = Pos(0, 0, Z_BOTTOM) * Cone(SINK_D / 2, HOLE_D / 2, sink_depth,
                                      align=(Align.CENTER, Align.CENTER, Align.MIN))
    for x, y in screw_positions():
        part -= Pos(x, y, 0) * (hole + sink)
    return part


def print_orientation(part):
    """As modelled, underside on the bed."""
    return Pos(0, 0, -Z_BOTTOM) * part


def export_all():
    OUT.mkdir(exist_ok=True)
    part = bottom_lid()
    part.label, part.color = "bottom_lid", COLOUR
    export_step(part, OUT / "bottom_lid.step")
    export_stl(print_orientation(part), OUT / "bottom_lid.stl")
    print(f"bottom_lid volume {part.volume / 1000:8.3f} cm3")
    return part


if __name__ == "__main__":
    part = export_all()
    try:
        from ocp_vscode import show
        show(part)
    except ImportError:
        print("ocp_vscode not installed; skipping the viewer (pip install ocp_vscode)")
