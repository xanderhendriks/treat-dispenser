"""
assembly.py - the treat dispenser put together, as in the Fusion 360 design
"treat_dispenser", and a fit check against the PCB.

All part scripts share one frame: origin on the dispenser axis, Z up from the
underside, the display on the -Y side. Most parts are in place as modelled. The
parts that turn stand -45 degrees about Z in the assembly: the tray, its drive
module and the hub in the home position, with the blind quadrant of the tray
under the feeding opening, and the cover locked on the bayonet.

The JGY-370 gear motor and the ER-TFTM1.28-1 display are in the assembly too,
from the STEP files in ../bought. The other bought parts are not modelled: the
two attention LEDs, the magnets, the heat-set inserts and the screws.

Give the script the STEP export of the PCB (attached to every PCB release) and
the board is added to the assembly and checked, with everything on it, against
the housing. The script exits with an error if anything collides or the board
does not sit on its bosses.

Run:  python assembly.py [path/to/treat_dispenser.step]
      -> writes ./out/assembly.step (every part in place) and shows the
         assembly in OCP CAD Viewer if ocp_vscode is installed.

The part scripts have to be run first: the parts are read from the STEP files
they wrote. A part whose STEP file is missing, or older than its script, is
built afresh.
"""

import sys
from pathlib import Path

from build123d import *
from build123d.topology import Shape
from OCP.BRepAlgoAPI import BRepAlgoAPI_Common
from OCP.BRepGProp import BRepGProp
from OCP.GProp import GProp_GProps

HERE = Path(__file__).resolve().parent
PART_FOLDERS = ("baseplate", "bottom_lid", "cover_shell", "display_clamp", "drive_hub", "drive_module", "food_tray")
for folder in PART_FOLDERS:
    sys.path.insert(0, str(HERE.parent / folder))

import baseplate
import bottom_lid
import cover_shell
import display_clamp
import drive_hub
import drive_module
import food_tray

OUT = HERE / "out"
BOUGHT = HERE.parent / "bought"

# ------------------------------------------------------------------ bought parts
# STEP files as exported from the Fusion design, each in its own frame, and where they sit in the dispenser.
MOTOR_STEP = BOUGHT / "jgy_370.step"                  # shaft up through the deck, gearbox screwed on from below
MOTOR_POSE = Plane(origin=(72.81, -9.87, 24.5), x_dir=(0, -1, 0), z_dir=(-1, 0, 0)).location
DISPLAY_STEP = BOUGHT / "er_tftm1_28_1.step"          # behind the window, glass towards -Y
DISPLAY_POSE = Plane(origin=(0.28, -94.75, 24.0), x_dir=(0, 0, 1), z_dir=(1, 0, 0)).location
BOUGHT_COLOUR = Color(179 / 255, 179 / 255, 179 / 255)                      # for bodies without a colour of their own

# ------------------------------------------------------------------ PCB
# The KiCad STEP export has the board in KiCad's coordinates, with the Y axis the other way up and the
# components on top. In the dispenser the board hangs component side down on the bosses under the deck.
PCB_AXIS = (139.75, 32.0)    # KiCad coordinates of the dispenser axis
PCB_POSE = Pos(-PCB_AXIS[0], -PCB_AXIS[1], baseplate.PCB_BOSS_Z) * Rot(180, 0, 0)
PCB_BODY = "treat_dispenser_PCB"                      # label of the board itself in the STEP export
PCB_HALL = "TO-92_Inline"                             # the hall sensor, which stands up through the deck
PCB_USB = "USB_C_Receptacle_GCT_USB4105-xx-A_16P_TopMnt_Horizontal"

EPS = 1e-3                   # mm3; smaller overlaps are numerical noise
# The board seats 0.5 mm under the deck, and the solder pins of the through-hole connectors stand 1.4 to 1.8 mm
# out of the back of the board: they reach into the deck. As in the Fusion design. Cut them flush after
# soldering, or they keep the board off its bosses.
EXPECTED = {                 # (part, component): overlap allowed in mm3
    ("baseplate_base", "JST_PH_B2B-PH-K_1x02_P2_00mm_Vertical"): 1.0,
    ("baseplate_base", "JST_XH_B2B-XH-A_1x02_P2_50mm_Vertical"): 1.5,
    ("baseplate_base", "PinHeader_1x05_P2_54mm_Vertical"): 2.5,
}


# ================================================================== the printed parts

def cached(module, name, build):
    """The part from the STEP file its script wrote, or built afresh if that is missing or out of date."""
    step = module.OUT / f"{name}.step"
    sources = [HERE.parent / "threads.py", *Path(module.__file__).resolve().parent.glob("*.py")]
    if step.exists() and step.stat().st_mtime >= max(source.stat().st_mtime for source in sources):
        return import_step(step)
    print(f"building {name} ({step.name} is missing or older than its script)")
    return build()


def placed_parts():
    """[(name, shape, colour)] of every printed part, in place."""
    home = Rot(0, 0, food_tray.ASSEMBLY_ANGLE)
    locked = Rot(0, 0, cover_shell.ASSEMBLY_ANGLE)
    pin = cached(baseplate, "baseplate_dowel_pin", baseplate.dowel_pin)
    parts = [
        ("bottom_lid", cached(bottom_lid, "bottom_lid", bottom_lid.bottom_lid), bottom_lid.COLOUR),
        ("display_clamp", cached(display_clamp, "display_clamp", display_clamp.display_clamp), display_clamp.COLOUR),
        ("baseplate_base", cached(baseplate, "baseplate_base", baseplate.base), baseplate.COLOURS["base"]),
        ("baseplate_collar", cached(baseplate, "baseplate_collar", baseplate.collar), baseplate.COLOURS["collar"]),
    ]
    parts += [(f"baseplate_dowel_pin_{i + 1}", at * pin, baseplate.COLOURS["dowel_pin"])
              for i, at in enumerate(baseplate.dowel_positions())]
    parts += [
        ("drive_hub", Rot(0, 0, drive_hub.ASSEMBLY_ANGLE) * cached(drive_hub, "drive_hub", drive_hub.drive_hub), drive_hub.COLOUR),
        ("drive_module", Rot(0, 0, drive_module.ASSEMBLY_ANGLE)
         * cached(drive_module, "drive_module", drive_module.drive_module), drive_module.COLOUR),
        ("food_tray", home * cached(food_tray, "food_tray", food_tray.food_tray), food_tray.COLOUR),
        ("cover_shell", locked * cached(cover_shell, "cover_shell", cover_shell.cover_shell), cover_shell.COLOUR),
    ]
    return parts


def load_bodies(path, pose, colour=BOUGHT_COLOUR):
    """[(name, shape, colour)] for every body in a STEP file, placed with pose. Bodies keep their own colour."""
    bodies = []
    for leaf in import_step(path).leaves:
        # a leaf carries only its own location; where it sits in the file is its parent's
        at = pose * leaf.parent.global_location if leaf.parent is not None else pose
        # only the OpenCASCADE location changes, which is instant; build123d's moved() copies the whole shape
        bodies.append((leaf.label, Shape.cast(leaf.wrapped.Moved(at.wrapped)), leaf.color or colour))
    return bodies


def placed_bought(pcb_step=None):
    """{name: [(name, shape, colour)]} of the motor, the display and, when its STEP export is given, the PCB."""
    bought = {"motor": load_bodies(MOTOR_STEP, MOTOR_POSE),
              "display": load_bodies(DISPLAY_STEP, DISPLAY_POSE, Color(1.0, 1.0, 1.0))}
    if pcb_step:
        bought["pcb"] = load_bodies(pcb_step, PCB_POSE)
    return bought


def assembly(parts=None, bought=None):
    children = []
    for name, shape, colour in parts or placed_parts():
        shape.label, shape.color = name, colour
        children.append(shape)
    for group, bodies in (placed_bought() if bought is None else bought).items():
        for name, shape, colour in bodies:
            shape.label, shape.color = name, colour
        children.append(Compound(label=group, children=[shape for _, shape, _ in bodies]))
    return Compound(label="treat_dispenser", children=children)


# ================================================================== the PCB

def load_pcb(path):
    """[(name, shape)] for the board and every component on it, placed under the deck."""
    return [(part.label, Shape.cast(part.wrapped.Moved(PCB_POSE.wrapped))) for part in import_step(path).children]


def bbox(shape) -> BoundBox:
    return shape.bounding_box(optimal=False)           # the optimal box is several times slower


def apart(a: BoundBox, b: BoundBox) -> bool:
    return (a.max.X < b.min.X or a.min.X > b.max.X or a.max.Y < b.min.Y or a.min.Y > b.max.Y
            or a.max.Z < b.min.Z or a.min.Z > b.max.Z)


def vol_common(a, b) -> float:
    """Volume shared by a and b (nan if OpenCASCADE cannot compute it)."""
    if apart(bbox(a), bbox(b)):
        return 0.0
    op = BRepAlgoAPI_Common(a.wrapped, b.wrapped)
    if not op.IsDone():
        return float("nan")
    props = GProp_GProps()
    BRepGProp.VolumeProperties_s(op.Shape(), props)
    return props.Mass()


def check_fit(pcb, parts) -> bool:
    """Print the fit report of the PCB in the housing; returns whether it passed."""
    print(f"\nfit check: {len(pcb)} PCB components")
    housing = {name: shape for name, shape, _ in parts if name.startswith("baseplate") or name in ("bottom_lid", "display_clamp")}
    # the housing is large and the board small: compare against the neighbourhood of the board only
    box = None
    for _, shape in pcb:
        box = bbox(shape) if box is None else box.add(bbox(shape))
    zone = Pos(box.min.X - 2, box.min.Y - 2, box.min.Z - 2) * Box(box.size.X + 4, box.size.Y + 4, box.size.Z + 4, align=Align.MIN)
    near = {}
    for name, shape in housing.items():
        if not apart(bbox(shape), box):
            common = shape & zone
            if common is not None and common.volume > EPS:
                near[name] = common

    ok = True
    collisions = [(tag, name, vol_common(shape, enclosure))
                  for name, shape in pcb for tag, enclosure in near.items()]
    collisions = [c for c in collisions if c[2] > EPS or c[2] != c[2]]
    for tag, name, volume in collisions:
        allowed = EXPECTED.get((tag, name), 0.0)
        expected = volume <= allowed
        note = "expected: solder pins in the deck, cut them flush" if expected else "UNEXPECTED"
        print(f"  collision {tag:16s} x {name:45s} {volume:8.3f} mm3  ({note})")
        ok &= expected
    if not collisions:
        print("  no collisions")

    by_name = dict(pcb)
    base = near.get("baseplate_base")
    if PCB_BODY in by_name and base is not None:
        board = by_name[PCB_BODY]
        seat = base.distance_to(board)
        print(f"  board to bosses          {seat:6.3f} mm (0 = seated)")
        ok &= seat < 0.01
        # every mounting hole of the board over the thread in its boss
        holes = [(c.arc_center.X, c.arc_center.Y) for c in board.edges().filter_by(GeomType.CIRCLE)
                 if abs(c.arc_center.Z - baseplate.PCB_BOSS_Z) < 0.01]
        for x, y in baseplate.PCB_SCREWS:
            off = min(((hx - x) ** 2 + (hy - y) ** 2) ** 0.5 for hx, hy in holes) if holes else float("nan")
            print(f"  boss ({x:8.3f}, {y:7.3f})  nearest hole of the board {off:6.3f} mm off")
            ok &= off < 0.05
    else:
        print(f"  no {PCB_BODY} in the STEP file")
        ok = False
    if PCB_HALL in by_name:
        box = bbox(by_name[PCB_HALL])
        off = (((box.min.X + box.max.X) / 2 - baseplate.HALL_POS[0]) ** 2 + ((box.min.Y + box.max.Y) / 2 - baseplate.HALL_POS[1]) ** 2) ** 0.5
        print(f"  hall sensor              {off:6.3f} mm off the centre of its pocket, "
              f"top {baseplate.HALL_POCKET_TOP - box.max.Z:.2f} mm under the pocket ceiling")
        ok &= off < 0.3 and box.max.Z < baseplate.HALL_POCKET_TOP
    if PCB_USB in by_name:
        box = bbox(by_name[PCB_USB])
        print(f"  USB-C socket             centre x {(box.min.X + box.max.X) / 2:6.3f} (opening {baseplate.USB_X:6.3f}), "
              f"front at y {box.max.Y:5.2f} (inner face of the wall {baseplate.R_IN:5.2f})")
        ok &= abs((box.min.X + box.max.X) / 2 - baseplate.USB_X) < 0.3

    print("FIT CHECK " + ("PASSED" if ok else "FAILED"))
    return ok


def export_all(pcb_step=None):
    OUT.mkdir(exist_ok=True)
    parts = placed_parts()
    whole = assembly(parts, placed_bought(pcb_step))
    export_step(whole, OUT / "assembly.step")
    print(f"assembly      {len(parts)} parts, {sum(shape.volume for _, shape, _ in parts) / 1000:8.3f} cm3 to print")
    return parts, whole


if __name__ == "__main__":
    pcb_step = sys.argv[1] if len(sys.argv) > 1 else None
    parts, whole = export_all(pcb_step)
    ok = check_fit(load_pcb(pcb_step), parts) if pcb_step else True
    try:
        from ocp_vscode import show
        show(whole)
    except ImportError:
        print("ocp_vscode not installed; skipping the viewer (pip install ocp_vscode)")
    sys.exit(0 if ok else 1)
