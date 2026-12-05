"""
drive_hub.py - build123d port of the DriveHub component of the Fusion 360
design "treat_dispenser": the hub on the shaft of the JGY-370 gear motor that
turns the food tray.

A disc with a D-bore for the 6 mm motor shaft, clamped by an M2.5 grub screw
onto the flat of the shaft, and a raised cross on top that engages the socket
of the drive module in the tray. The drive module rests on the disc.

Frame matches the Fusion component: origin on the dispenser axis, Z up from the
underside of the baseplate. In the assembly the hub is turned -45 degrees about
Z in its home position (ASSEMBLY_ANGLE), together with the tray. Units: mm.

Printed part : drive_hub (prints as modelled, disc on the bed)

Run:  python drive_hub.py
      -> writes ./out/drive_hub.step and .stl (STL in print orientation) and
         shows the part in OCP CAD Viewer if ocp_vscode is installed.
"""

import sys
from pathlib import Path

from build123d import *

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

from threads import M2_5, tap

OUT = HERE / "out"
COLOUR = Color(246 / 255, 246 / 255, 243 / 255)       # white, as in the Fusion design

ASSEMBLY_ANGLE = -45.0       # home pose in the assembly, about Z (same as the food tray)

# ------------------------------------------------------------------ disc
DISC_D = 34.0                # covers the corners of the cross arms
Z_BOTTOM = 43.0              # 1 mm above the deck of the baseplate
Z_DISC_TOP = 52.5            # the drive module bears on this face

# ------------------------------------------------------------------ shaft bore (6 mm D-shaft)
BORE_D = 6.2
BORE_FLAT = 2.65             # distance of the flat from the axis, on the +Y side
BORE_TOP = 50.0              # blind: the shaft ends under the cross

# ------------------------------------------------------------------ grub screw (M2.5, onto the round of the shaft)
GRUB_Z = 45.0                # the hole runs from the bore out to the rim, along -Y
GRUB_PHASE = 3.0             # start of the thread about its axis, as modelled in Fusion

# ------------------------------------------------------------------ cross
CROSS_L = 32.0               # arm length, tip to tip
CROSS_W = 10.0               # arm width
CROSS_WALL_Z = 54.5          # top of the straight sides
CROSS_RIDGE_Z = 56.5         # ridge of the gabled top


def cross_arm():
    """One arm of the cross, along X: straight sides and a gabled top."""
    half = CROSS_W / 2
    with BuildSketch(Plane.YZ) as section:
        Polygon((-half, Z_DISC_TOP - 1), (half, Z_DISC_TOP - 1), (half, CROSS_WALL_Z), (0, CROSS_RIDGE_Z),
                (-half, CROSS_WALL_Z), align=None)
    return extrude(section.sketch, CROSS_L / 2, both=True)


def bore():
    """D-shaped shaft bore from the underside."""
    with BuildSketch(Plane.XY.offset(Z_BOTTOM - 1)) as section:
        Circle(BORE_D / 2)
        with Locations((0, BORE_FLAT)):
            Rectangle(BORE_D, BORE_D, align=(Align.CENTER, Align.MIN), mode=Mode.SUBTRACT)
    return extrude(section.sketch, BORE_TOP - Z_BOTTOM + 1)


def drive_hub():
    part = Pos(0, 0, Z_BOTTOM) * Cylinder(DISC_D / 2, Z_DISC_TOP - Z_BOTTOM, align=(Align.CENTER, Align.CENTER, Align.MIN))
    part += cross_arm() + cross_arm().rotate(Axis.Z, 90)
    part -= bore()
    # threaded hole for the grub screw, from the axis out through the rim
    grub = Plane(origin=(0, 0, GRUB_Z), x_dir=(0, 0, 1), z_dir=(0, -1, 0))
    part -= grub * tap(M2_5, DISC_D / 2 + 1, GRUB_PHASE)
    return part


def print_orientation(part):
    """As modelled, disc on the bed."""
    return Pos(0, 0, -Z_BOTTOM) * part


def export_all():
    OUT.mkdir(exist_ok=True)
    part = drive_hub()
    part.label, part.color = "drive_hub", COLOUR
    export_step(part, OUT / "drive_hub.step")
    export_stl(print_orientation(part), OUT / "drive_hub.stl")
    print(f"drive_hub volume {part.volume / 1000:8.3f} cm3")
    return part


if __name__ == "__main__":
    part = export_all()
    try:
        from ocp_vscode import show
        show(part)
    except ImportError:
        print("ocp_vscode not installed; skipping the viewer (pip install ocp_vscode)")
