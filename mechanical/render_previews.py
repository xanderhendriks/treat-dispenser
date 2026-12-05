"""
render_previews.py - PNG previews of the mechanical design, for the release notes.

Renders into the out/ folders:
  assembly_closed.png      the dispenser as it stands, from the front
  assembly_exploded.png    every part, lifted apart
  assembly_inside.png      from below with the bottom lid off
                           (both with the PCB when its STEP export is given)
  baseplate_top.png, baseplate_bottom.png
  food_tray_top.png, food_tray_bottom.png
  cover_shell_top.png, cover_shell_bottom.png
  drive_hub.png, drive_module.png, bottom_lid.png, display_clamp.png

Rendering is off-screen with VTK on OSMesa (software OpenGL), so it needs no
display or GPU: pip install vtk, apt install libosmesa6.

Run:  python render_previews.py [path/to/treat_dispenser.step]

The part scripts have to be run first, see assembly/assembly.py.
"""

import os
import sys
from pathlib import Path

# Software rendering through OSMesa, chosen up front so VTK does not try X or EGL first.
os.environ.setdefault("VTK_DEFAULT_OPENGL_WINDOW", "vtkOSOpenGLRenderWindow")

import numpy as np
import vtk
from build123d import Pos
from vtk.util.numpy_support import numpy_to_vtk, numpy_to_vtkIdTypeArray, vtk_to_numpy

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE / "assembly"))

import assembly

SIZE = (2000, 1500)          # render size; the PNG is then cropped to the model
MARGIN = 0.03                # margin around the model, as a fraction of the render size
FINE, COARSE = 0.03, 0.1     # tessellation tolerance: printed parts, PCB components

# How far each part is lifted in the exploded view (mm). Everything under the deck goes in from below.
EXPLODED = {
    "bottom_lid": -175.0, "display_clamp": -80.0, "display": -60.0, "pcb": -115.0, "motor": -125.0,
    "baseplate_base": 0.0, "baseplate_dowel_pin": 18.0, "baseplate_collar": 36.0, "drive_hub": 70.0,
    "drive_module": 92.0, "food_tray": 112.0, "cover_shell": 150.0,
}


# ================================================================== rendering

def polydata(shape, tolerance):
    """Triangulate a build123d shape into VTK polygon data (None if it has no faces)."""
    verts, tris = shape.tessellate(tolerance, angular_tolerance=0.2)
    if not tris:
        return None
    pts = vtk.vtkPoints()
    pts.SetData(numpy_to_vtk(np.array([(v.X, v.Y, v.Z) for v in verts], dtype=np.float64), deep=True))
    offsets = np.arange(0, 3 * len(tris) + 1, 3, dtype=np.int64)
    polys = vtk.vtkCellArray()
    polys.SetData(numpy_to_vtkIdTypeArray(offsets, deep=True),
                  numpy_to_vtkIdTypeArray(np.array(tris, dtype=np.int64).ravel(), deep=True))
    pd = vtk.vtkPolyData()
    pd.SetPoints(pts)
    pd.SetPolys(polys)
    return pd


def actors(shape, color, opacity=1.0, tolerance=0.05):
    """A shaded surface plus dark feature edges, for a crisp CAD look."""
    pd = polydata(shape, tolerance)
    if pd is None:
        return []
    normals = vtk.vtkPolyDataNormals()
    normals.SetInputData(pd)
    normals.SetFeatureAngle(30)
    normals.SplittingOn()
    surface = vtk.vtkPolyDataMapper()
    surface.SetInputConnection(normals.GetOutputPort())
    a = vtk.vtkActor()
    a.SetMapper(surface)
    p = a.GetProperty()
    p.SetColor(*color)
    p.SetOpacity(opacity)
    p.SetAmbient(0.25)
    p.SetDiffuse(0.75)
    p.SetSpecular(0.15)
    p.SetSpecularPower(20)

    edges = vtk.vtkFeatureEdges()
    edges.SetInputConnection(normals.GetOutputPort())
    edges.SetFeatureAngle(30)
    edges.BoundaryEdgesOn()
    edges.FeatureEdgesOn()
    edges.ManifoldEdgesOff()
    edges.NonManifoldEdgesOff()
    edge_mapper = vtk.vtkPolyDataMapper()
    edge_mapper.SetInputConnection(edges.GetOutputPort())
    edge_mapper.ScalarVisibilityOff()
    e = vtk.vtkActor()
    e.SetMapper(edge_mapper)
    e.GetProperty().SetColor(*(c * 0.35 for c in color))
    e.GetProperty().SetOpacity(opacity)
    e.GetProperty().SetLineWidth(1.0)
    return [a, e]


def render(items, path, direction, up=(0, 0, 1)):
    """Render [(shape, rgb, opacity, tolerance)] seen from `direction` (towards the
    model centre) into a PNG with a transparent background, cropped to the model."""
    ren = vtk.vtkRenderer()
    ren.SetBackground(1, 1, 1)
    ren.SetBackgroundAlpha(0.0)
    ren.SetUseDepthPeeling(1)
    ren.SetMaximumNumberOfPeels(8)
    ren.UseFXAAOn()
    for shape, color, opacity, tol in items:
        for a in actors(shape, color, opacity, tol):
            ren.AddActor(a)
    light_kit = vtk.vtkLightKit()
    light_kit.AddLightsToRenderer(ren)

    win = vtk.vtkRenderWindow()
    win.SetOffScreenRendering(1)
    win.SetAlphaBitPlanes(1)
    win.SetMultiSamples(0)
    win.AddRenderer(ren)
    win.SetSize(*SIZE)

    cam = ren.GetActiveCamera()
    d = np.array(direction, dtype=float)
    cam.SetFocalPoint(0, 0, 0)
    cam.SetPosition(*(-d / np.linalg.norm(d)))
    cam.SetViewUp(*up)
    ren.ResetCamera()
    ren.ResetCameraClippingRange()
    win.Render()

    w2i = vtk.vtkWindowToImageFilter()
    w2i.SetInput(win)
    w2i.SetInputBufferTypeToRGBA()
    w2i.ReadFrontBufferOff()
    w2i.Update()

    # crop to the pixels the model covers (alpha > 0), plus a margin
    img = w2i.GetOutput()
    w, h, _ = img.GetDimensions()
    alpha = vtk_to_numpy(img.GetPointData().GetScalars()).reshape(h, w, 4)[:, :, 3]
    ys, xs = np.nonzero(alpha)
    pad = int(MARGIN * max(w, h))
    crop = vtk.vtkExtractVOI()
    crop.SetInputData(img)
    crop.SetVOI(max(xs.min() - pad, 0), min(xs.max() + pad, w - 1),
                max(ys.min() - pad, 0), min(ys.max() + pad, h - 1), 0, 0)

    writer = vtk.vtkPNGWriter()
    writer.SetFileName(str(path))
    writer.SetInputConnection(crop.GetOutputPort())
    writer.Write()
    print("rendered", path.name)


def rgb(colour):
    return tuple(colour)[:3]


# ================================================================== the design

def group(name):
    """The name of a part without the number of a repeated one (the dowel pins)."""
    return name.rstrip("0123456789").rstrip("_") if name.startswith("baseplate_dowel_pin") else name


def previews(pcb_step=None):
    parts = assembly.placed_parts()
    items = {name: (shape, rgb(colour), 1.0, FINE) for name, shape, colour in parts}
    bought = {kind: [(shape, rgb(colour), 1.0, COARSE) for _, shape, colour in bodies]
              for kind, bodies in assembly.placed_bought(pcb_step).items()}
    all_bought = [item for kind_items in bought.values() for item in kind_items]

    def select(*names):
        return [item for name, item in items.items() if group(name) in names]

    def lifted(item, dz):
        return (Pos(0, 0, dz) * item[0], *item[1:])

    out = assembly.OUT
    out.mkdir(exist_ok=True)
    # as it stands, from the front (display window and feeding opening) and above
    render(list(items.values()) + all_bought, out / "assembly_closed.png", direction=(-0.45, 1.0, -0.55))
    # every part lifted apart along the axis
    exploded = [lifted(item, EXPLODED[group(name)]) for name, item in items.items()]
    exploded += [lifted(item, EXPLODED[kind]) for kind, kind_items in bought.items() for item in kind_items]
    render(exploded, out / "assembly_exploded.png", direction=(-0.6, 1.0, -0.35))
    # from below, without the bottom lid: PCB, motor, display and its clamp
    inside = select("baseplate_base", "baseplate_collar", "display_clamp") + all_bought
    render(inside, out / "assembly_inside.png", direction=(0.25, -0.55, 1.0), up=(0, 1, 0))

    housing = select("baseplate_base", "baseplate_collar", "baseplate_dowel_pin")
    render(housing, assembly.baseplate.OUT / "baseplate_top.png", direction=(-0.45, 1.0, -0.8))
    render(housing, assembly.baseplate.OUT / "baseplate_bottom.png", direction=(0.45, 1.0, 0.8))
    for name, module in (("food_tray", assembly.food_tray), ("cover_shell", assembly.cover_shell)):
        render(select(name), module.OUT / f"{name}_top.png", direction=(-0.45, 1.0, -0.8))
        render(select(name), module.OUT / f"{name}_bottom.png", direction=(0.45, 1.0, 0.8))
    render(select("drive_hub"), assembly.drive_hub.OUT / "drive_hub.png", direction=(-0.45, 1.0, -0.8))
    # the socket for the cross of the hub is in the underside of the module
    render(select("drive_module"), assembly.drive_module.OUT / "drive_module.png", direction=(0.45, 1.0, 0.8))
    render(select("bottom_lid"), assembly.bottom_lid.OUT / "bottom_lid.png", direction=(0.45, 1.0, 0.8))
    render(select("display_clamp"), assembly.display_clamp.OUT / "display_clamp.png", direction=(0.45, 1.0, 0.8))


if __name__ == "__main__":
    previews(sys.argv[1] if len(sys.argv) > 1 else None)
