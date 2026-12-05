"""
threads.py - modelled internal ISO metric threads for the treat dispenser parts.

The Fusion design models the threads of its screw holes (they are printed, not
tapped), so the build123d ports do the same. tap() returns a cutter shaped like
the screw: subtract it from a part to get the threaded hole.

The profile is the one Fusion generates for tolerance class 6H: 60 degree
flanks through the middle of the pitch diameter tolerance, where the groove is
half a pitch wide, cut off at the middle of the minor diameter tolerance and at
Fusion's major diameter.
"""

import math
from dataclasses import dataclass

from build123d import *


@dataclass(frozen=True)
class IsoThread:
    name: str
    pitch: float
    major_d: float           # root of the internal thread
    pitch_d: float
    minor_d: float           # crest of the internal thread, the hole you see


M1_6 = IsoThread("M1.6x0.35", 0.35, 1.6680, 1.4155, 1.2710)
M2_2 = IsoThread("M2.2x0.45", 0.45, 2.2800, 1.9555, 1.7754)
M2_5 = IsoThread("M2.5x0.45", 0.45, 2.5800, 2.2555, 2.0755)

FUSION_PHASE = -90.0         # tap(thread, length, FUSION_PHASE) from the start face matches Fusion


def tap(thread: IsoThread, length: float, phase: float = 0.0) -> Solid:
    """Cutter for a right-hand internal thread along +Z, from z = 0 to z = length.

    A threaded hole has the same cross-section at every height, only turned, so the cutter is
    that cross-section extruded with a twist of one turn per pitch.

    phase turns the thread about its axis (degrees). At phase 0 a ridge of the hole is centred
    on z = 0 where it crosses the +X side. Fusion starts a thread with the ridge a quarter of a
    pitch above the start face there (FUSION_PHASE), X being the X of the sketch of the hole.
    """
    p = thread.pitch
    r_minor, r_pitch, r_major = thread.minor_d / 2, thread.pitch_d / 2, thread.major_d / 2
    tan30 = math.tan(math.radians(30))

    def groove(r):
        """Axial width of the groove of the hole at radius r."""
        return p / 2 - 2 * (r - r_pitch) * tan30

    crest = p - groove(r_minor)                  # flat of the ridge, at the minor diameter
    root = groove(r_major)                       # flat of the groove, at the major diameter
    flank = (p - crest - root) / 2

    def degrees(z):
        return 360.0 * z / p

    def point(r, angle):
        return (r * math.cos(math.radians(angle)), r * math.sin(math.radians(angle)))

    # one turn of the outline: ridge flat, flank out to the groove, groove flat, flank back.
    # Seen from +Z a right-hand thread shows what lies further up the axis at smaller angles.
    a0 = phase + degrees(crest / 2)
    a1 = a0 - degrees(crest)
    a2 = a1 - degrees(flank)
    a3 = a2 - degrees(root)
    a4 = a3 - degrees(flank)
    steps = 16
    out = [point(r_minor + (r_major - r_minor) * i / steps, a1 + (a2 - a1) * i / steps) for i in range(steps + 1)]
    back = [point(r_major + (r_minor - r_major) * i / steps, a3 + (a4 - a3) * i / steps) for i in range(steps + 1)]
    outline = [CenterArc((0, 0), r_minor, a1, a0 - a1), Spline(*out),
               CenterArc((0, 0), r_major, a3, a2 - a3), Spline(*back)]
    section = make_face(outline).faces()[0]
    return Solid.extrude_linear_with_rotation(section, (0, 0, 0), (0, 0, length), degrees(length))
