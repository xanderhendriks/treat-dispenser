"""
baseplate.py - build123d port of the Baseplate component of the Fusion 360
design "treat_dispenser": the housing under the food tray, printed in two parts.

    base     wall and deck. The PCB hangs component side down under the deck, the
             gear motor is screwed on from below with its shaft through the deck,
             the round display sits behind a window in the flat on the front and
             the bottom lid closes the underside.
    collar   continues the wall above the deck, carries the shelf the tray runs
             on and the bayonet lip the cover locks onto.

The two are joined on the top face of the deck with three dowel pins and six
M2.5 screws from below. Screw holes that take a screw directly have a modelled
thread, as in Fusion: they are printed, not tapped.

Frame matches the Fusion component: origin on the dispenser axis, Z up from the
underside, the display on the -Y side and the USB-C socket on the +Y side.
Units: mm.

Printed parts : baseplate_base      (prints upside down, deck on the bed)
                baseplate_collar    (prints as modelled, joint face on the bed)
                baseplate_dowel_pin (x3, prints upright)

Run:  python baseplate.py
      -> writes ./out/baseplate_*.step and .stl (STL in print orientation) and
         shows the parts in OCP CAD Viewer if ocp_vscode is installed.
"""

import math
import sys
from functools import lru_cache
from pathlib import Path

from build123d import *

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

from facet_blend import facet_end
from threads import FUSION_PHASE, M1_6, M2_2, M2_5, tap

OUT = HERE / "out"
COLOURS = {                  # as in the Fusion design: orange, and steel for the pins
    "base": Color(251 / 255, 139 / 255, 35 / 255),
    "collar": Color(251 / 255, 139 / 255, 35 / 255),
    "dowel_pin": Color(160 / 255, 160 / 255, 160 / 255),
}

# ------------------------------------------------------------------ wall
R_OUT = 100.0
R_IN = 94.0
Z_SPLIT = 42.0               # joint between base and collar: the top of the deck
WALL_TOP = 64.0              # shoulder the cover sits on

# ------------------------------------------------------------------ base: lid seat, deck
LID_SEAT_R = 93.5            # recess for the bottom lid (r 93.2, 3 mm thick)
LID_SEAT_Z = 5.0
DECK_Z = 36.0                # underside of the deck
SHAFT_HOLE_D = 10.0
MOTOR_SCREWS = ((-8.9, -9.35), (-8.9, 9.35), (24.8, -9.35), (24.8, 9.35))    # JGY-370 gearbox face, M3
MOTOR_SCREW_D = 3.4
MOTOR_HEAD_D = 6.2
MOTOR_HEAD_DEPTH = 3.2       # counterbore from the top of the deck

# ------------------------------------------------------------------ base: PCB
PCB_SCREWS = ((-25.3554, 28.824), (25.2446, 28.824), (-25.3554, 84.6836), (25.2446, 84.6836))
PCB_BOSS_D = 7.0
PCB_BOSS_Z = 35.5            # the board seats here, 0.5 mm below the deck
PCB_THREAD_TOP = 39.0        # M2.2, blind in the deck

# ------------------------------------------------------------------ hall sensor (on the PCB, reads the tray magnets)
HALL_POS = (14.9446, 78.8411)
HALL_CAVITY_D = 9.0          # clearance around the sensor, through the deck
HALL_CAVITY_TOP = 45.0
HALL_POCKET = (4.8, 5.8)     # the sensor itself reaches further up
HALL_POCKET_TOP = 50.0       # leaves 2 mm under the tray
HALL_BLISTER_D = 13.0        # wall around the cavity where it breaks out of the shelf

# ------------------------------------------------------------------ USB-C (+Y side)
USB_X = -0.06                # centre of the socket on the PCB
USB_Z = 32.25
USB_STRAIGHT = 5.8           # centre distance of the round ends of the openings
USB_MOUTH_R = 4.4            # funnel at the outside of the wall...
USB_MOUTH_Y = 100.3
USB_MOUTH_DEPTH = 3.8
USB_MOUTH_TAPER = 11.9       # ...narrowing by this angle to the seat
USB_SEAT_R = 3.6             # seat for the overmould of the plug
USB_SEAT_Y = (94.6, 96.7)
USB_BEZEL_STRAIGHT = 5.6     # opening for the plug tip, leaves a 0.6 mm bezel
USB_BEZEL_R = 2.0
USB_NOTCH_X = 7.0            # relief in the underside of the deck above the socket
USB_NOTCH = ((80.0, 36.5), (85.0, 36.0))     # (from y, from z) steps
USB_NOTCH_TOP = 37.0

# ------------------------------------------------------------------ joint between base and collar
JOINT_R = 90.0
JOINT_ANGLES = (0.0, 45.0, 130.0, 175.0, 235.0, 305.0)
JOINT_CLEARANCE_D = 3.4      # through the deck
JOINT_THREAD_DEPTH = 9.0     # M2.5 into the collar
DOWEL_R = 97.0
DOWEL_ANGLES = (30.0, 150.0, 225.0)
DOWEL_HOLE_D = 4.0
DOWEL_HOLE_BASE = 9.0
DOWEL_HOLE_COLLAR = 6.0
DOWEL_D = 3.75
DOWEL_L = 14.0
DOWEL_CHAMFER = 0.5

# ------------------------------------------------------------------ lid screw bosses (M3 heat-set inserts)
LID_SCREW_R = 88.0
LID_SCREW_ANGLES = (22.0, 70.0, 105.0, 152.0, 205.0, 247.0, 293.0, 332.0)
LID_BOSS_D = 9.0
LID_BOSS_TOP = 13.5          # above it the boss fades into the wall at 45 degrees
INSERT_D = 3.7
INSERT_DEPTH = 7.0
INSERT_LEAD_IN = 0.35

# ------------------------------------------------------------------ display facet (-Y side)
FACET_Y = -97.5              # flat for the display window
FACET_Z = (2.5, 47.5)
FACET_CORNER_R = 4.0         # rounds on the upright edges
FACET_END_R = 4.0            # concave blend at the lower and upper end
FACET_OUTER_R = 6.0          # round between that blend and the outside of the wall
WINDOW_D = 35.0
WINDOW_Z = 24.0
WINDOW_Y = -96.0             # the window is cut in to here
WINDOW_EDGE_R = 0.8

# ------------------------------------------------------------------ display mount (ER-TFTM1.28-1 behind the window)
MODULE_X = 23.4              # half width of the pocket for the module
MODULE_Y = (-96.4, -92.5)    # leaves a 1.1 mm front wall
MODULE_Z = (5.6, 42.4)
BOARD_X = (-22.75, 21.45)    # clearance for the board itself...
BOARD_Z = (5.9, 42.1)
RIB_X = ((-23.4, -22.85), (21.55, 23.4))     # ...between two ribs that pinch it sideways
RIB_Y = (-96.2, -93.4)
RIB_Z = (18.0, 30.0)
RELIEF_Y = -85.0             # the deck is opened behind the module, to slide it in from above
RELIEF_TOP = 42.6
PAD_X = 26.0                 # floor pad under the module: this much of the cavity stays solid
PAD_Y = -88.0
PAD_TOP = 9.0
CORRIDOR_X = 23.5            # room behind the module for its cable and the clamp
CORRIDOR_Y = (-93.5, -84.0)
TROUGH_Y = (-95.7, -92.5)    # the bottom edge of the module drops through the pad into the clamp
TROUGH_TOP = 6.5
FOOT_X = (8.35, 15.65)       # pockets for the feet of the display bracket, either side
FOOT_Y = (-94.55, -93.3)
FOOT_Z = (4.6, 5.85)
TAB_X = (23.4, 28.8)         # pockets for the tabs of the display clamp, either side
TAB_Y = (-91.5, -84.0)
TAB_TOP = 11.0
CLAMP_BLOCK_X = (23.4, 28.5)                 # blocks above them that take the clamp screws
CLAMP_BLOCK_Y = (-92.0, -85.5)
CLAMP_SCREW = (25.3, -88.0)                  # M2.5, either side
CLAMP_THREAD_DEPTH = 7.0
SLOT_LIP_Y = (-92.5, -84.5)                  # closes the deck again behind the top edge of the module
SLOT_LIP_Z = 39.5

# ------------------------------------------------------------------ attention LEDs (2x XM-L2 on a star, in the front wall)
LED_ANGLES = (250.0, 290.0)
LED_Z = 30.5
LED_SEAT = (93.3, 95.8)      # distances from the axis: the star board seats at the second
LED_SEAT_D = 10.6
LED_CHANNEL = (3.0, 13.6)    # height and width of the slot for the wires, across the seat
LED_CHANNEL_END = 98.0
LED_PACKAGE = 5.4            # square pocket for the LED package
LED_PACKAGE_R = (95.6, 96.9)
LED_DOME_D = 4.6             # pocket for the lens, leaves a 0.8 mm skin to shine through
LED_DOME_R = (96.8, 99.2)
LED_SCREW_PITCH = 6.4        # two M1.6 screws, one above the other
LED_SCREW_END = 98.8
LED_PILOT_D = 1.6            # the screws of the second LED cut their own thread
LED_THREADED = (True, False)

# ------------------------------------------------------------------ collar: shelf and bayonet
SHELF_R = 82.0               # inner radius of the shelf under the tray rim
SHELF_TOP = 52.0
LIP_R = (93.7, 96.8)         # bayonet lip on top of the wall
LIP_TOP = 75.0
LIP_CHAMFER = 0.8            # lead-in on the outer top edge (starts 0.8 below the top, 45 degrees)
GROOVE_R = 95.2              # floor of the grooves for the lugs of the cover
BAYONET_ANGLES = (0.0, 90.0, 180.0, 270.0)
ENTRY_HALF_WIDTH = 7.0       # degrees: the lugs drop in here...
GROOVE_Z = 67.7
LEG_END = 52.0               # ...and turn to here under the lip
LEG_TOP = 71.2
DETENT_START = 38.0          # the last part of the leg is deeper: the lug drops in and locks
DETENT_Z = 66.8


# ------------------------------------------------------------------ helpers
def cyl(radius, z0, z1, x=0.0, y=0.0):
    """Upright cylinder from z0 to z1."""
    return Pos(x, y, z0) * Cylinder(radius, z1 - z0, align=(Align.CENTER, Align.CENTER, Align.MIN))


def box(x, y, z):
    """Box from its (min, max) in x, y and z."""
    return Pos(x[0], y[0], z[0]) * Box(x[1] - x[0], y[1] - y[0], z[1] - z[0], align=Align.MIN)


def both_sides(x, y, z):
    """The box and its mirror image in the YZ plane."""
    return box(x, y, z) + box((-x[1], -x[0]), y, z)


def polar(radius, angle):
    return (radius * math.cos(math.radians(angle)), radius * math.sin(math.radians(angle)))


def ring_sector(r_in, r_out, a0, a1, z0, z1):
    """Annular sector r_in..r_out between the angles a0 and a1 (degrees), from z0 to z1."""
    outer = CenterArc((0, 0), r_out, a0, a1 - a0)
    inner = CenterArc((0, 0), r_in, a0, a1 - a0)
    face = make_face([outer, Line(outer @ 1, inner @ 1), inner, Line(inner @ 0, outer @ 0)])
    return extrude(Pos(0, 0, z0) * face, z1 - z0)


def stadium(straight, radius, y, depth):
    """Slot along X with round ends in the wall at the USB socket, from y inwards."""
    plane = Plane(origin=(USB_X, y, USB_Z), x_dir=(1, 0, 0), z_dir=(0, -1, 0))
    return extrude(plane * SlotCenterToCenter(straight, 2 * radius), depth)


# ------------------------------------------------------------------ blank
def facet_plan():
    """Plan of the wall at the height of the facet: the circle cut off flat, with rounded corners."""
    with BuildSketch() as plan:
        Circle(R_OUT)
        with Locations((0, FACET_Y - 10)):
            Rectangle(80, 20, mode=Mode.SUBTRACT)
        fillet([v for v in plan.vertices() if abs(v.Y - FACET_Y) < 1e-6], FACET_CORNER_R)
    return plan.sketch


@lru_cache(maxsize=None)
def blank():
    """Solid cylinder with the display facet and the window: base and collar are cut from it."""
    z0, z1 = FACET_Z
    part = cyl(R_OUT, -1, WALL_TOP)
    part -= extrude(Pos(0, 0, z0) * (Circle(R_OUT) - facet_plan()), z1 - z0)

    # the ends of the facet blend into the wall: swap in a piece of wall that has the blends
    y_back, z_below, z_above = FACET_Y + 1, -0.5, z0 + FACET_END_R + 0.5
    end, half_width = facet_end(R_OUT, FACET_Y, z0, FACET_CORNER_R, FACET_END_R, FACET_OUTER_R, y_back, z_below, z_above)
    zone = box((-half_width, half_width), (-R_OUT - 1, y_back), (z_below, z_above))
    middle = Plane.XY.offset((z0 + z1) / 2)
    part = part - zone - zone.mirror(middle) + end + end.mirror(middle)

    # window, blind for now: the pocket for the display module opens it up
    axis = Plane(origin=(0, FACET_Y - 1.5, WINDOW_Z), x_dir=(1, 0, 0), z_dir=(0, 1, 0))
    part -= axis * Cylinder(WINDOW_D / 2, WINDOW_Y - FACET_Y + 1.5, align=(Align.CENTER, Align.CENTER, Align.MIN))
    rim = [e for f in part.faces().filter_by(GeomType.CYLINDER) if abs(f.radius - WINDOW_D / 2) < 1e-6
           for e in f.edges() if (e @ 0.5).Y < FACET_Y + 0.01]
    part = fillet(rim, WINDOW_EDGE_R)
    return part


# ------------------------------------------------------------------ base
def lid_boss(angle):
    """Boss for a lid screw: a round boss tied to the wall, fading into the wall at 45 degrees above it."""
    plan = Pos(LID_SCREW_R, 0) * Circle(LID_BOSS_D / 2) \
        + Pos((LID_SCREW_R + R_OUT) / 2, 0) * Rectangle(R_OUT - LID_SCREW_R, LID_BOSS_D)
    r_inner = LID_SCREW_R - LID_BOSS_D / 2
    fade = R_IN - r_inner
    boss = extrude(Pos(0, 0, LID_SEAT_Z) * plan, LID_BOSS_TOP + fade - LID_SEAT_Z)
    boss -= Pos(0, 0, LID_BOSS_TOP) * Cone(r_inner, R_IN, fade, align=(Align.CENTER, Align.CENTER, Align.MIN))
    return Rot(0, 0, angle) * boss


def insert_bore(angle):
    """Bore for an M3 heat-set insert, from the lid seat, with a lead-in."""
    x, y = polar(LID_SCREW_R, angle)
    lead = Pos(x, y, LID_SEAT_Z) * Cone(INSERT_D / 2 + INSERT_LEAD_IN, INSERT_D / 2, INSERT_LEAD_IN,
                                        align=(Align.CENTER, Align.CENTER, Align.MIN))
    return cyl(INSERT_D / 2, LID_SEAT_Z, LID_SEAT_Z + INSERT_DEPTH, x, y) + lead


def usb_opening():
    """Funnel, seat for the overmould of the plug and the opening for its tip."""
    r_inner = USB_MOUTH_R - USB_MOUTH_DEPTH * math.tan(math.radians(USB_MOUTH_TAPER))
    mouth = [Plane(origin=(USB_X, y, USB_Z), x_dir=(1, 0, 0), z_dir=(0, -1, 0)) * SlotCenterToCenter(USB_STRAIGHT, 2 * r)
             for y, r in ((USB_MOUTH_Y, USB_MOUTH_R), (USB_MOUTH_Y - USB_MOUTH_DEPTH, r_inner))]
    tool = loft(mouth, ruled=True)
    tool += stadium(USB_STRAIGHT, USB_SEAT_R, USB_SEAT_Y[1], USB_SEAT_Y[1] - USB_SEAT_Y[0])
    tool += stadium(USB_BEZEL_STRAIGHT, USB_BEZEL_R, USB_SEAT_Y[0], 1.1)
    return tool


def usb_notch():
    """Relief in the underside of the deck above the socket."""
    tool = Part()
    for y, z in USB_NOTCH:
        tool += box((-USB_NOTCH_X, USB_NOTCH_X), (y, R_IN + 1), (z, USB_NOTCH_TOP))
    return tool & cyl(R_IN, DECK_Z - 1, USB_NOTCH_TOP + 1)


def led_pocket(angle, threaded):
    """Tools for one attention LED, cut into the wall from the inside along the radius at `angle`."""
    c, s = math.cos(math.radians(angle)), math.sin(math.radians(angle))

    def at(distance):                                  # local X is up, local Y along the wall, Z outwards
        return Plane(origin=(distance * c, distance * s, LED_Z), x_dir=(0, 0, 1), z_dir=(c, s, 0))

    def bar(plane, x, y, depth):
        return plane * Box(x, y, depth, align=(Align.CENTER, Align.CENTER, Align.MIN))

    def rod(plane, diameter, depth):
        return plane * Cylinder(diameter / 2, depth, align=(Align.CENTER, Align.CENTER, Align.MIN))

    tool = rod(at(LED_SEAT[0]), LED_SEAT_D, LED_SEAT[1] - LED_SEAT[0])
    tool += bar(at(LED_SEAT[0]), *LED_CHANNEL, LED_CHANNEL_END - LED_SEAT[0])
    tool += bar(at(LED_PACKAGE_R[0]), LED_PACKAGE, LED_PACKAGE, LED_PACKAGE_R[1] - LED_PACKAGE_R[0])
    tool += rod(at(LED_DOME_R[0]), LED_DOME_D, LED_DOME_R[1] - LED_DOME_R[0])
    screws = []
    for up in (-LED_SCREW_PITCH / 2, LED_SCREW_PITCH / 2):
        if threaded:                                   # the thread starts on the seat
            screws.append(at(LED_SEAT[1]) * Pos(up, 0, 0) * tap(M1_6, LED_SCREW_END - LED_SEAT[1], FUSION_PHASE))
        else:
            tool += at(LED_PACKAGE_R[0]) * Pos(up, 0, 0) * Cylinder(
                LED_PILOT_D / 2, LED_SCREW_END - LED_PACKAGE_R[0], align=(Align.CENTER, Align.CENTER, Align.MIN))
    return tool, screws


def display_mount(part):
    """Pocket, ribs and clamp seats for the display module behind the window."""
    part -= box((-MODULE_X, MODULE_X), MODULE_Y, MODULE_Z)
    part -= box((-MODULE_X, MODULE_X), (MODULE_Y[0], RELIEF_Y), (DECK_Z, RELIEF_TOP))
    for x in RIB_X:
        part += box(x, RIB_Y, RIB_Z)
    part -= box(BOARD_X, MODULE_Y, BOARD_Z)
    part -= box((-CORRIDOR_X, CORRIDOR_X), CORRIDOR_Y, (LID_SEAT_Z, DECK_Z))
    part -= both_sides(FOOT_X, FOOT_Y, FOOT_Z)
    part -= box((-MODULE_X, MODULE_X), TROUGH_Y, (LID_SEAT_Z, TROUGH_TOP))
    part -= both_sides(TAB_X, TAB_Y, (LID_SEAT_Z, TAB_TOP))
    part += both_sides(CLAMP_BLOCK_X, CLAMP_BLOCK_Y, (TAB_TOP, Z_SPLIT))
    part += box((-CORRIDOR_X, CORRIDOR_X), SLOT_LIP_Y, (SLOT_LIP_Z, Z_SPLIT))
    return part


def base():
    part = blank() & cyl(R_OUT + 1, 0, Z_SPLIT)

    # lid seat and the cavity under the deck, with a pad left on the floor under the display
    part -= cyl(LID_SEAT_R, -1, LID_SEAT_Z)
    part -= cyl(R_IN, LID_SEAT_Z, DECK_Z) - box((-PAD_X, PAD_X), (-R_OUT, PAD_Y), (LID_SEAT_Z, PAD_TOP))

    # deck: motor, PCB bosses, hall sensor
    part -= cyl(SHAFT_HOLE_D / 2, DECK_Z - 1, Z_SPLIT + 1)
    for x, y in MOTOR_SCREWS:
        part -= cyl(MOTOR_SCREW_D / 2, DECK_Z - 1, Z_SPLIT + 1, x, y)
        part -= cyl(MOTOR_HEAD_D / 2, Z_SPLIT - MOTOR_HEAD_DEPTH, Z_SPLIT + 1, x, y)
    for x, y in PCB_SCREWS:
        part += cyl(PCB_BOSS_D / 2, PCB_BOSS_Z, DECK_Z + 0.5, x, y)
    part -= cyl(HALL_CAVITY_D / 2, DECK_Z - 1, Z_SPLIT + 1, *HALL_POS)
    part -= Pos(*HALL_POS, DECK_Z) * Box(*HALL_POCKET, 20)
    part -= usb_notch()

    # joint with the collar
    for angle in JOINT_ANGLES:
        part -= cyl(JOINT_CLEARANCE_D / 2, DECK_Z - 1, Z_SPLIT + 1, *polar(JOINT_R, angle))
    for angle in DOWEL_ANGLES:
        part -= cyl(DOWEL_HOLE_D / 2, Z_SPLIT - DOWEL_HOLE_BASE, Z_SPLIT + 1, *polar(DOWEL_R, angle))

    # lid screw bosses
    for angle in LID_SCREW_ANGLES:
        part += lid_boss(angle)
    for angle in LID_SCREW_ANGLES:
        part -= insert_bore(angle)

    part = display_mount(part)
    part -= usb_opening()

    # attention LEDs and all threads last, they cut into what was added above
    taps = []
    for angle, threaded in zip(LED_ANGLES, LED_THREADED):
        tool, screws = led_pocket(angle, threaded)
        part -= tool
        taps += screws
    for side in (-1, 1):
        taps.append(Pos(side * CLAMP_SCREW[0], CLAMP_SCREW[1], TAB_TOP) * tap(M2_5, CLAMP_THREAD_DEPTH, FUSION_PHASE))
    for x, y in PCB_SCREWS:
        taps.append(Pos(x, y, PCB_BOSS_Z) * tap(M2_2, PCB_THREAD_TOP - PCB_BOSS_Z, FUSION_PHASE))
    for thread in taps:
        part -= thread
    return part


# ------------------------------------------------------------------ collar
def bayonet_groove(angle):
    """Groove for one lug of the cover: entry from above, leg under the lip, detent at its end."""
    r = (GROOVE_R, R_OUT)
    tool = ring_sector(*r, -ENTRY_HALF_WIDTH, ENTRY_HALF_WIDTH, GROOVE_Z, LIP_TOP + 1)
    tool += ring_sector(*r, -ENTRY_HALF_WIDTH, LEG_END, GROOVE_Z, LEG_TOP)
    tool += ring_sector(*r, DETENT_START, LEG_END, DETENT_Z, LEG_TOP)
    # the underside of the lip above the leg slopes at 45 degrees, so that it prints without support
    with BuildSketch(Plane.XZ) as slope:
        Polygon((GROOVE_R, LEG_TOP), (R_OUT, LEG_TOP), (R_OUT, LEG_TOP + R_OUT - GROOVE_R), align=None)
    tool += revolve(slope.sketch.rotate(Axis.Z, -ENTRY_HALF_WIDTH), Axis.Z, LEG_END + ENTRY_HALF_WIDTH)
    return Rot(0, 0, angle) * tool


def collar():
    part = blank() & cyl(R_OUT + 1, Z_SPLIT, WALL_TOP)
    part -= cyl(SHELF_R, Z_SPLIT - 1, SHELF_TOP)
    part -= cyl(R_IN, SHELF_TOP, WALL_TOP + 1)

    # hall sensor: the cavity breaks out of the shelf, a blister closes it
    part += cyl(HALL_BLISTER_D / 2, Z_SPLIT, SHELF_TOP, *HALL_POS)
    part -= cyl(HALL_CAVITY_D / 2, Z_SPLIT - 1, HALL_CAVITY_TOP, *HALL_POS)
    part -= Pos(*HALL_POS, Z_SPLIT) * Box(*HALL_POCKET, 2 * (HALL_POCKET_TOP - Z_SPLIT))

    # the pocket of the display module ends just above the deck
    part -= box((-MODULE_X, MODULE_X), MODULE_Y, (Z_SPLIT - 1, RELIEF_TOP))

    # bayonet lip
    part += cyl(LIP_R[1], WALL_TOP, LIP_TOP) - cyl(LIP_R[0], WALL_TOP - 1, LIP_TOP + 1)
    for angle in BAYONET_ANGLES:
        part -= bayonet_groove(angle)
    with BuildSketch(Plane.XZ) as lead_in:
        Polygon((LIP_R[1], LIP_TOP - LIP_CHAMFER), (LIP_R[1] + 1, LIP_TOP - LIP_CHAMFER), (LIP_R[1] + 1, LIP_TOP + 1),
                (LIP_R[1] - LIP_CHAMFER - 1, LIP_TOP + 1), align=None)
    part -= revolve(lead_in.sketch, Axis.Z)

    # joint with the base
    for angle in DOWEL_ANGLES:
        part -= cyl(DOWEL_HOLE_D / 2, Z_SPLIT - 1, Z_SPLIT + DOWEL_HOLE_COLLAR, *polar(DOWEL_R, angle))
    for angle in JOINT_ANGLES:
        x, y = polar(JOINT_R, angle)
        part -= Pos(x, y, Z_SPLIT) * tap(M2_5, JOINT_THREAD_DEPTH, FUSION_PHASE)
    return part


# ------------------------------------------------------------------ dowel pin
def dowel_pin():
    """Locates the collar on the base; three are needed."""
    pin = Cylinder(DOWEL_D / 2, DOWEL_L, align=(Align.CENTER, Align.CENTER, Align.MIN))
    return chamfer(pin.edges().filter_by(GeomType.CIRCLE), DOWEL_CHAMFER)


def dowel_positions():
    """Where the three pins sit in the assembly: half in the base, half in the collar."""
    z = Z_SPLIT - DOWEL_HOLE_BASE + (DOWEL_HOLE_BASE + DOWEL_HOLE_COLLAR - DOWEL_L) / 2
    return [Pos(*polar(DOWEL_R, angle), z) for angle in DOWEL_ANGLES]


# ------------------------------------------------------------------ output
def print_orientation(name, part):
    if name == "base":                                 # upside down, deck on the bed
        return Pos(0, 0, Z_SPLIT) * Rot(180, 0, 0) * part
    if name == "collar":                               # joint face on the bed
        return Pos(0, 0, -Z_SPLIT) * part
    return part


def export_all():
    OUT.mkdir(exist_ok=True)
    parts = {"base": base(), "collar": collar(), "dowel_pin": dowel_pin()}
    for name, part in parts.items():
        part.label, part.color = f"baseplate_{name}", COLOURS[name]
        export_step(part, OUT / f"baseplate_{name}.step")
        export_stl(print_orientation(name, part), OUT / f"baseplate_{name}.stl")
        print(f"baseplate_{name:<10} volume {part.volume / 1000:8.3f} cm3")
    return parts


if __name__ == "__main__":
    parts = export_all()
    try:
        from ocp_vscode import show
        show(parts["base"], parts["collar"], *[at * parts["dowel_pin"] for at in dowel_positions()])
    except ImportError:
        print("ocp_vscode not installed; skipping the viewer (pip install ocp_vscode)")
