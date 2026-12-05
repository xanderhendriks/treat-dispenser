"""
drive_module.py - build123d port of the DriveModule component of the Fusion 360
design "treat_dispenser": the swappable insert in the middle of the food tray
that carries the socket for the cross of the drive hub.

The module is an octagonal prism with a 45 degree tapered top. It seats on the
matching taper of the pocket in the tray, which centres it, and is held by one
M3 countersunk screw from below into a heat-set insert in the tray (M3x14
recommended, M3x16 at most). To try another drive interface only this part and
the drive hub have to be reprinted.

Frame matches the Fusion component (the same frame as the food tray): origin on
the dispenser axis, Z up from the underside of the baseplate. In the assembly
it is turned -45 degrees about Z together with the tray. Units: mm.

Printed part : drive_module (prints as modelled, bottom face on the bed; the
               45 degree roof of the socket needs no support)

Run:  python drive_module.py
      -> writes ./out/drive_module.step and .stl (STL in print orientation) and
         shows the part in OCP CAD Viewer if ocp_vscode is installed.
"""

import math
from pathlib import Path

from build123d import *

HERE = Path(__file__).resolve().parent
OUT = HERE / "out"
COLOUR = Color(246 / 255, 246 / 255, 243 / 255)       # white, as in the Fusion design

ASSEMBLY_ANGLE = -45.0       # pose in the assembly, about Z (same as the food tray)

# ------------------------------------------------------------------ body
ACROSS_FLATS = 40.0          # octagon; 0.2 mm clear of the tray pocket per side
Z_BOTTOM = 52.5              # bears on the disc of the drive hub
Z_TAPER = 57.8               # top of the prism, start of the 45 degree taper
Z_TOP = 68.0                 # flat top, 0.4 mm below the pocket ceiling

# ------------------------------------------------------------------ cross socket
SOCKET_L = 32.6              # arm length, 0.3 mm clear of the hub cross per side
SOCKET_W = 10.6              # arm width
SOCKET_WALL_Z = 55.0         # top of the straight walls
SOCKET_LEAD_IN = 1.0         # 45 degree chamfer round the mouth

# ------------------------------------------------------------------ retention screw (M3 countersunk)
HEAD_D = 6.2
HEAD_SEAT_Z = 58.6           # start of the 90 degree countersink
HOLE_D = 3.4


def octagon(across_flats):
    return RegularPolygon(across_flats / 2, 8, major_radius=False, rotation=22.5)


def body():
    prism = extrude(Pos(0, 0, Z_BOTTOM) * octagon(ACROSS_FLATS), Z_TAPER - Z_BOTTOM)
    top = ACROSS_FLATS - 2 * (Z_TOP - Z_TAPER)       # 45 degrees on the flats
    taper = loft([Pos(0, 0, Z_TAPER) * octagon(ACROSS_FLATS), Pos(0, 0, Z_TOP) * octagon(top)])
    return prism + taper


def socket_arm():
    """Tool for one arm of the cross socket, along X: straight walls and a 45 degree roof."""
    half = SOCKET_W / 2
    with BuildSketch(Plane.YZ) as section:
        Polygon((-half, Z_BOTTOM - 0.1), (half, Z_BOTTOM - 0.1), (half, SOCKET_WALL_Z),
                (0, SOCKET_WALL_Z + half), (-half, SOCKET_WALL_Z), align=None)
    return extrude(section.sketch, SOCKET_L / 2, both=True)


def screw_hole():
    """Head pocket, 90 degree countersink and clearance hole on the axis, from the socket up."""
    sink_top = HEAD_SEAT_Z + (HEAD_D - HOLE_D) / 2
    with BuildSketch(Plane.XZ) as section:
        Polygon((0, SOCKET_WALL_Z), (HEAD_D / 2, SOCKET_WALL_Z), (HEAD_D / 2, HEAD_SEAT_Z), (HOLE_D / 2, sink_top),
                (HOLE_D / 2, Z_TOP + 0.2), (0, Z_TOP + 0.2), align=None)
    return revolve(section.sketch, Axis.Z)


def drive_module():
    part = body()
    part -= socket_arm() + socket_arm().rotate(Axis.Z, 90)
    part -= screw_hole()
    mouth = part.edges().filter_by_position(Axis.Z, Z_BOTTOM - 0.01, Z_BOTTOM + 0.01).filter_by(
        lambda e: math.hypot(e.center().X, e.center().Y) < ACROSS_FLATS / 2 - 1)   # not the octagon's outline
    return chamfer(mouth, SOCKET_LEAD_IN)


def print_orientation(part):
    """As modelled, bottom face on the bed."""
    return Pos(0, 0, -Z_BOTTOM) * part


def export_all():
    OUT.mkdir(exist_ok=True)
    part = drive_module()
    part.label, part.color = "drive_module", COLOUR
    export_step(part, OUT / "drive_module.step")
    export_stl(print_orientation(part), OUT / "drive_module.stl")
    print(f"drive_module volume {part.volume / 1000:8.3f} cm3")
    return part


if __name__ == "__main__":
    part = export_all()
    try:
        from ocp_vscode import show
        show(part)
    except ImportError:
        print("ocp_vscode not installed; skipping the viewer (pip install ocp_vscode)")
