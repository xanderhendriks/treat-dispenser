"""
cover_shell.py - build123d port of the CoverShell component of the Fusion 360
design "treat_dispenser": the flat-topped cover that twists onto the baseplate
collar with a four-lug bayonet and leaves one pocket of the food tray open.

Frame matches the Fusion component: origin on the dispenser axis, Z up from the
underside of the baseplate. In the assembly the cover is turned -45 degrees
about Z (ASSEMBLY_ANGLE), which puts the feeding opening at the front-right.
Units: mm.

Printed part : cover_shell (prints upside down, flat top on the bed)

Run:  python cover_shell.py
      -> writes ./out/cover_shell.step and .stl (STL in print orientation) and
         shows the part in OCP CAD Viewer if ocp_vscode is installed.
"""

from pathlib import Path

from build123d import *

HERE = Path(__file__).resolve().parent
OUT = HERE / "out"
COLOUR = Color(48 / 255, 59 / 255, 150 / 255)       # blue, as in the Fusion design

ASSEMBLY_ANGLE = -45.0       # pose of the cover in the assembly, about Z

# ------------------------------------------------------------------ shell
R_OUT = 100.0                # outer radius
R_BORE = 97.3                # skirt bore, 0.5 mm clear of the bayonet lip
Z_BOTTOM = 64.0              # skirt rim, sits on the collar shoulder
Z_TOP = 83.2                 # flat top
LID_T = 2.72                 # thickness of the flat top
RIM_R_OUT = 10.0             # round-over between the skirt and the top
RIM_R_IN = 7.3               # cove inside it, keeps the wall an even 2.7 mm

# ------------------------------------------------------------------ bayonet lugs
LUG_ANGLES = (0.0, 90.0, 180.0, 270.0)
LUG_WIDTH = 12.0             # degrees
LUG_R = 95.7                 # tip radius
LUG_Z = (67.0, 70.0)
LUG_CHAMFER = 1.0            # 45 degrees on the lower tip edge, leads the lug into the groove

# ------------------------------------------------------------------ feeding opening
OPENING_R = (18.0, 88.0)
OPENING_CENTRE = -45.0       # degrees, component frame
OPENING_WIDTH = 76.0         # degrees
OPENING_CORNER_R = 8.0


def ring_sector(r_in, r_out, a0, a1):
    """Face of the annular sector r_in..r_out between the angles a0 and a1 (degrees)."""
    outer = CenterArc((0, 0), r_out, a0, a1 - a0)
    inner = CenterArc((0, 0), r_in, a0, a1 - a0)
    return make_face([outer, Line(outer @ 1, inner @ 1), inner, Line(inner @ 0, outer @ 0)])


def shell():
    """Skirt and flat top as one revolved section."""
    z_lid = Z_TOP - LID_T
    with BuildSketch(Plane.XZ) as section:
        with BuildLine():
            Polyline((0, Z_TOP), (R_OUT - RIM_R_OUT, Z_TOP))
            RadiusArc((R_OUT - RIM_R_OUT, Z_TOP), (R_OUT, Z_TOP - RIM_R_OUT), RIM_R_OUT)
            Polyline((R_OUT, Z_TOP - RIM_R_OUT), (R_OUT, Z_BOTTOM), (R_BORE, Z_BOTTOM), (R_BORE, z_lid - RIM_R_IN))
            RadiusArc((R_BORE, z_lid - RIM_R_IN), (R_BORE - RIM_R_IN, z_lid), -RIM_R_IN)
            Polyline((R_BORE - RIM_R_IN, z_lid), (0, z_lid), (0, Z_TOP))
        make_face()
    return revolve(section.sketch, Axis.Z)


def lug(angle):
    """One bayonet lug: a short ring sector on the bore with a chamfered lower tip edge."""
    z0, z1 = LUG_Z
    r_root = R_BORE + 0.5    # buried in the skirt
    with BuildSketch(Plane.XZ) as section:
        Polygon((LUG_R + LUG_CHAMFER, z0), (r_root, z0), (r_root, z1), (LUG_R, z1), (LUG_R, z0 + LUG_CHAMFER),
                align=None)
    return revolve(section.sketch.rotate(Axis.Z, angle - LUG_WIDTH / 2), Axis.Z, LUG_WIDTH)


def opening():
    """Tool for the feeding opening: a ring sector with rounded corners, through the top."""
    face = ring_sector(*OPENING_R, OPENING_CENTRE - OPENING_WIDTH / 2, OPENING_CENTRE + OPENING_WIDTH / 2)
    face = fillet(face.vertices(), OPENING_CORNER_R)
    return extrude(Pos(0, 0, Z_TOP - LID_T - 1) * face, LID_T + 2)


def cover_shell():
    part = shell()
    for angle in LUG_ANGLES:
        part += lug(angle)
    part -= opening()
    return part


def print_orientation(part):
    """Upside down, flat top on the bed."""
    return Pos(0, 0, Z_TOP) * Rot(180, 0, 0) * part


def export_all():
    OUT.mkdir(exist_ok=True)
    part = cover_shell()
    part.label, part.color = "cover_shell", COLOUR
    export_step(part, OUT / "cover_shell.step")
    export_stl(print_orientation(part), OUT / "cover_shell.stl")
    print(f"cover_shell volume {part.volume / 1000:8.3f} cm3")
    return part


if __name__ == "__main__":
    part = export_all()
    try:
        from ocp_vscode import show
        show(part)
    except ImportError:
        print("ocp_vscode not installed; skipping the viewer (pip install ocp_vscode)")
