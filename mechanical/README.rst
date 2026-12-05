Treat Dispenser mechanical parts
================================

The printed parts of the dispenser, modelled in build123d. The scripts are
ports of the Fusion 360 design ``treat_dispenser`` and were checked against it
part by part; they are now the source of the parts. Each part has its own
folder, and its script writes STEP and STL files to an ``out`` folder next to
it, with every file name starting with the part's name. The STL files are
already in print orientation.

=====================================  ========================================================
Script                                 Part
=====================================  ========================================================
``baseplate/baseplate.py``             The housing, in two halves joined on top of the deck:
                                       ``baseplate_base`` (wall and deck, carries the PCB, the
                                       motor and the display) and ``baseplate_collar`` (shelf
                                       for the tray, bayonet lip for the cover), plus
                                       ``baseplate_dowel_pin``, to print three times
``bottom_lid/bottom_lid.py``           Lid that closes the underside
``display_clamp/display_clamp.py``     Bar that holds the bottom edge of the display
``drive_hub/drive_hub.py``             Hub with a cross, on the shaft of the gear motor
``drive_module/drive_module.py``       Socket for that cross, swappable in the tray
``food_tray/food_tray.py``             Tray with three pockets and a blind quadrant
``cover_shell/cover_shell.py``         Cover with the feeding opening, locks on the bayonet
``assembly/assembly.py``               Every part in place, and the fit of the PCB
=====================================  ========================================================

All scripts share one frame: origin on the axis of the dispenser, Z up from the
underside, the display on the -Y side and the USB-C socket on the +Y side.
Units are millimetres. Screw holes that take a screw directly have a modelled
thread (``threads.py``): they are printed, not tapped.

The parts have the colours of the Fusion design: orange housing, lid and clamp,
white tray and drive, blue cover.

``bought`` holds the STEP models of the two bought parts that the housing is
built around, as exported from the Fusion design: the JGY-370 gear motor and
the ER-TFTM1.28-1 display. The other bought parts are not modelled: the two
attention LEDs, the magnets, the heat-set inserts and the screws.

Running the scripts
-------------------

The dev container has build123d and the OCP CAD Viewer bridge in a Python
environment of their own, so they cannot disturb ESP-IDF. Run the scripts with
``cad-python``, from the repository root::

    cad-python mechanical/food_tray/food_tray.py

With the OCP CAD Viewer extension open, the part is also shown in VS Code.
Outside the container the scripts need ``pip install build123d==0.13.0``. The
baseplate takes about two minutes on a desktop with many cores and several
times that on a few; the others take half a minute at most.

Assembly and fit check
----------------------

``assembly/assembly.py`` reads the parts the other scripts wrote (run those
first; a part whose file is missing or older than its script is built afresh)
and writes ``assembly.step`` with every printed part in place, and the motor
and the display with them. The tray, its drive module, the hub and the cover
stand 45 degrees turned in it: the tray in its home position, with the blind
quadrant under the feeding opening, and the cover locked.

Give it the STEP export of the PCB, which is attached to every PCB release, and
the board is added to the assembly and checked against the housing::

    cad-python mechanical/assembly/assembly.py treat_dispenser_1.0.step

It reports every component that collides with a printed part, whether the board
sits on its four bosses with its holes over the threads, and where the hall
sensor and the USB-C socket end up relative to their pocket and opening. It
exits with an error if anything is off. One collision is known and reported as
expected: the board seats 0.5 mm under the deck, and the solder pins of the
three through-hole connectors (the two JST headers and the pin header J4) stand
1.4 to 1.8 mm out of the back of the board. Cut them flush after soldering.

Previews
--------

``render_previews.py`` renders PNG views of the assembly and of each part into
the ``out`` folders; give it the PCB STEP export to show the board under the
deck. The bought parts are shown in one colour per body. It renders off-screen with VTK on OSMesa (``pip install vtk==9.7.2``,
``apt install libosmesa6``; both are in the dev container).

Releases
--------

The ``Mechanical`` workflow runs all of the above when something under
``mechanical`` changes. Pushing a tag ``mech-v<version>`` also publishes a
release with the STL, STEP and PNG files, named ``<part>-<version>.<ext>``,
and the previews in its notes::

    git tag -a mech-v1.0 -m "Mechanical 1.0"
    git push origin mech-v1.0

Differences from the Fusion design
----------------------------------

The parts were compared with the solids exported from Fusion, by volume, by
cross-section and by subtracting one from the other. Cover, bottom lid, display
clamp and drive module are identical. What differs elsewhere is far below what
a printer resolves:

- The two blends at each end of the display facet of the base are surfaces that
  the CAD kernel cannot make with a fillet. They are computed in
  ``baseplate/facet_blend.py`` and lofted, and differ from Fusion's by about
  0.01 mm3 at each end. The sliver of ledge beside them, less than 0.2 mm wide,
  is left square.
- The thread for the grub screw in the hub differs by 0.2 mm3.
- The rounds on the rim and the pocket mouths of the tray differ by 0.3 mm3 in
  total.
- The numbers in the pockets of the tray are stored as outlines
  (``food_tray/pocket_numbers.py``) rather than set from a font.
