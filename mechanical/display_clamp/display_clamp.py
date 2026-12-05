"""
display_clamp.py - build123d port of the DisplayClamp component of the Fusion
360 design "treat_dispenser": the bar that holds the bottom edge of the round
display module (ER-TFTM1.28-1) in the front of the baseplate.

The top edge of the display sits in a slot in the base. The clamp goes in from
below, through the lid opening: its stepped seat leg wedges under the display
PCB and lifts it onto the seat, and two M3x10 cap screws through the end tabs
pull it up against the screw blocks of the base.

Frame matches Fusion: origin on the dispenser axis, Z up from the underside of
the baseplate; the front of the dispenser is at -Y. Units: mm.

Printed part : display_clamp (prints as modelled, on its z = 5.2 face)

Run:  python display_clamp.py
      -> writes ./out/display_clamp.step and .stl (STL in print orientation) and
         shows the part in OCP CAD Viewer if ocp_vscode is installed.
"""

from pathlib import Path

from build123d import *

HERE = Path(__file__).resolve().parent
OUT = HERE / "out"
COLOUR = Color(251 / 255, 139 / 255, 35 / 255)       # orange, as in the Fusion design

Z_BOTTOM = 5.2               # underside, flush with the top of the bottom lid

# ------------------------------------------------------------------ body
BODY_X = (-22.0, 21.3)       # follows the display PCB, which is off-centre
BODY_Y = (-93.1, -90.5)      # front face 0.18 mm behind the display PCB
BODY_TOP = 12.0

# ------------------------------------------------------------------ seat leg, under the display PCB
LEG_Y = -94.3                # front of the seat
LEG_TOP = 5.95               # the PCB edge rests 0.08 mm above it
NOSE_Y = -94.9               # lower nose in front of the seat, leads it under the PCB
NOSE_TOP = 5.6

# ------------------------------------------------------------------ rail and screw tabs
RAIL_X = 28.5                # half length; the ends are the screw tabs
RAIL_Y = (-91.0, -85.0)
RAIL_TOP = 11.0
SCREW_X, SCREW_Y = 25.3, -88.0
HOLE_D = 3.4                 # M3 clearance
HEAD_D = 6.2                 # counterbore for the cap head
HEAD_Z = 8.2                 # counterbore floor: heads end flush with the underside


def box(x, y, z):
    """Box between two corners given as (min, max) per axis."""
    return Pos(x[0], y[0], z[0]) * Box(x[1] - x[0], y[1] - y[0], z[1] - z[0], align=Align.MIN)


def display_clamp():
    part = box(BODY_X, BODY_Y, (Z_BOTTOM, BODY_TOP))
    part += box(BODY_X, (LEG_Y, BODY_Y[0]), (Z_BOTTOM, LEG_TOP))
    part += box(BODY_X, (NOSE_Y, LEG_Y), (Z_BOTTOM, NOSE_TOP))
    part += box((-RAIL_X, RAIL_X), RAIL_Y, (Z_BOTTOM, RAIL_TOP))
    for side in (-1, 1):
        at = Pos(side * SCREW_X, SCREW_Y, 0)
        part -= at * Pos(0, 0, Z_BOTTOM - 1) * Cylinder(HOLE_D / 2, RAIL_TOP - Z_BOTTOM + 2,
                                                        align=(Align.CENTER, Align.CENTER, Align.MIN))
        part -= at * Pos(0, 0, Z_BOTTOM - 1) * Cylinder(HEAD_D / 2, HEAD_Z - Z_BOTTOM + 1,
                                                        align=(Align.CENTER, Align.CENTER, Align.MIN))
        # the counterbore is wider than the rail, so the tab is cut back to the
        # counterbore floor outboard of the screw instead of leaving slivers
        outboard = (SCREW_X, RAIL_X + 1) if side > 0 else (-RAIL_X - 1, -SCREW_X)
        part -= box(outboard, (RAIL_Y[0] - 1, RAIL_Y[1] + 1), (Z_BOTTOM - 1, HEAD_Z))
    return part


def print_orientation(part):
    """As modelled, underside on the bed."""
    return Pos(0, -(NOSE_Y + RAIL_Y[1]) / 2, -Z_BOTTOM) * part


def export_all():
    OUT.mkdir(exist_ok=True)
    part = display_clamp()
    part.label, part.color = "display_clamp", COLOUR
    export_step(part, OUT / "display_clamp.step")
    export_stl(print_orientation(part), OUT / "display_clamp.stl")
    print(f"display_clamp volume {part.volume / 1000:8.3f} cm3")
    return part


if __name__ == "__main__":
    part = export_all()
    try:
        from ocp_vscode import show
        show(part)
    except ImportError:
        print("ocp_vscode not installed; skipping the viewer (pip install ocp_vscode)")
