"""
facet_blend.py - the blends at the two ends of the display facet of the baseplate.

The facet is a flat cut into the round wall. Where it ends it leaves a ledge, narrow in the middle and running out to
nothing at the sides. In Fusion two fillets blend that ledge into an S-shaped transition:

    end blend    a concave round between the facet and the ledge. The ledge is narrower than the radius, so the
                 round does not end on the ledge but runs through its rim: it is the surface swept by a ball that
                 lies against the facet and touches the rim of the ledge.
    outer round  a convex round between that blend and the outer surface of the wall: the surface swept by a ball
                 inside the wall that lies against the outer surface and against the first ball.

Neither is a surface that a fillet or a boolean of the CAD kernel reproduces reliably (every joint is tangent), so
the two surfaces are computed here and the piece of wall that carries them is lofted through cross-sections.

Frame: the wall is a cylinder about Z, the facet is the plane y = y_facet (y_facet < 0) and the ledge is the plane
z = z_ledge with the facet above it. Mirror the result for the upper end of the facet.
"""

import math
from bisect import bisect_left

from build123d import *


def _stations(r_wall, y_facet, z_ledge, r_end, r_outer, s_max, n=3000):
    """The two rolling balls at n + 1 stations s (the x of the first ball) from -s_max to s_max.

    Returns per station (p, n2, alpha, q): centre p of the end blend ball, the x and z of the normal of its path
    that is square to Y, the angle in that normal plane at which the outer ball touches it, and centre q of the
    outer ball.
    """
    ya, reach, r_centre = y_facet - r_end, r_end + r_outer, r_wall - r_outer
    rows, alpha = [], None
    for i in range(n + 1):
        s = s_max * (2 * i / n - 1)
        rho = math.hypot(s, ya)
        u = rho - r_wall                               # how far outside the wall the centre is
        w = math.sqrt(r_end ** 2 - u * u)              # so that the ball touches the rim of the ledge
        slope = -u * (s / rho) / w
        norm = math.hypot(1, slope)
        n2 = (-slope / norm, 1 / norm)
        p = (s, ya, z_ledge + w)

        def centre(a):
            return (p[0] + reach * math.sin(a) * n2[0], p[1] + reach * math.cos(a), p[2] + reach * math.sin(a) * n2[1])

        def outside(a):
            q = centre(a)
            return math.hypot(q[0], q[1]) > r_centre

        if alpha is None:                              # first station: come up from straight below the first ball
            lo = -math.pi / 2
            while outside(lo + 0.01):
                lo += 0.01
                if lo > 0:
                    raise ValueError("the outer round does not fit at the end of the facet")
            hi = lo + 0.01
        else:
            lo, hi = alpha - 0.02, alpha + 0.02
        for _ in range(50):
            mid = (lo + hi) / 2
            if outside(mid):
                lo = mid
            else:
                hi = mid
        alpha = (lo + hi) / 2
        rows.append((p, n2, alpha, centre(alpha)))
    return rows


def _crossing(points, x0):
    """(y, z) where a curve given as points with rising x crosses the plane x = x0."""
    xs = [pt[0] for pt in points]
    i = min(max(bisect_left(xs, x0), 1), len(xs) - 1)
    t = (x0 - xs[i - 1]) / (xs[i] - xs[i - 1])
    return tuple(points[i - 1][k] + t * (points[i][k] - points[i - 1][k]) for k in (1, 2))


def _surface_curves(rows, r_wall, r_end, r_outer, steps):
    """Curves along the two surfaces, from the contact with the wall to the contact with the facet.

    Every curve runs from one end of the facet to the other; curves 0..steps lie on the outer round and curves
    steps..2*steps on the end blend (curve `steps` is where the two balls touch).
    """
    r_centre = r_wall - r_outer
    frames = []
    for i, (p, n2, alpha, q) in enumerate(rows):
        qa, qb = rows[max(i - 1, 0)][3], rows[min(i + 1, len(rows) - 1)][3]
        t = [qb[k] - qa[k] for k in range(3)]
        length = math.sqrt(sum(c * c for c in t))
        t = [c / length for c in t]
        radial = (q[0] / r_centre, q[1] / r_centre, 0.0)
        up = (t[1] * radial[2] - t[2] * radial[1], t[2] * radial[0] - t[0] * radial[2], t[0] * radial[1] - t[1] * radial[0])
        if up[2] < 0:
            up = tuple(-c for c in up)
        d = [p[k] - q[k] for k in range(3)]
        touch = math.atan2(sum(d[k] * up[k] for k in range(3)), sum(d[k] * radial[k] for k in range(3)))
        frames.append((radial, up, touch))
    curves = []
    for j in range(steps + 1):                         # outer round: from the wall round to the other ball
        f = j / steps
        curves.append([tuple(q[k] + r_outer * (math.cos(f * touch) * radial[k] + math.sin(f * touch) * up[k]) for k in range(3))
                       for (p, n2, alpha, q), (radial, up, touch) in zip(rows, frames)])
    for j in range(1, steps + 1):                      # end blend: from the other ball round to the facet
        f = 1 - j / steps
        curves.append([(p[0] + r_end * math.sin(f * alpha) * n2[0], p[1] + r_end * math.cos(f * alpha),
                        p[2] + r_end * math.sin(f * alpha) * n2[1]) for p, n2, alpha, q in rows])
    return curves


def facet_end(r_wall, y_facet, z_ledge, r_corner, r_end, r_outer, y_back, z_below, z_above, sections=44, steps=8):
    """The piece of wall around the lower end of the facet, with the end blend and the outer round.

    r_corner is the radius of the rounds on the upright edges of the facet: the end blend runs between them.
    The piece fills x = -half_width..half_width, from the outside of the wall back to y_back, between z_below and
    z_above. Returns (piece, half_width). Outside half_width the ledge is left as it is: it is less than 0.2 mm
    wide there.
    """
    half_facet = math.sqrt((r_wall - r_corner) ** 2 - (y_facet + r_corner) ** 2)
    rows = _stations(r_wall, y_facet, z_ledge, r_end, r_outer, half_facet)
    curves = _surface_curves(rows, r_wall, r_end, r_outer, steps)
    half_width = curves[steps][-1][0]                  # where the contact between the balls ends

    faces = []
    for i in range(sections + 1):
        x = half_width * (2 * i / sections - 1)
        pts = [(x, *_crossing(curve, x)) for curve in curves]
        outer, blend = pts[:steps + 1], pts[steps:]
        tangent = tuple(blend[1][k] - outer[-2][k] for k in range(3))
        y_wall = -math.sqrt(r_wall ** 2 - x * x)
        outline = [
            Polyline((x, y_facet, z_above), (x, y_back, z_above), (x, y_back, z_below), (x, y_wall, z_below), outer[0]),
            Spline(*outer, tangents=((0, 0, 1), tangent)),
            Spline(*blend, tangents=(tangent, (0, 0, 1))),
            Line(blend[-1], (x, y_facet, z_above)),
        ]
        faces.append(make_face(outline).faces()[0])
    return loft(faces), half_width
