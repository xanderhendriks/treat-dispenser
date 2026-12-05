Treat Dispenser App
===================

Android app for the treat dispenser board. It finds the dispenser over BLE,
pairs with it and drives the drum. ``Dispense a treat`` does what a feeding
time does — a slot forward with the treat chime and the attention light, so the
dog is called over the same way. The rest is manual control: ``Home`` parks the
drum on the home magnet, the numbered buttons park a chosen slot at the opening,
and ``Next`` and ``Previous`` step one slot with only a short acknowledging
beep.

The firmware lives in ``esp32`` (``esp32/components/ble_remote``), and the
board in ``kicad``.

Written in Kotlin with Jetpack Compose. ``minSdk`` is 26, so both permission
models are handled: Android 11 and older gate BLE scanning behind the location
permissions, Android 12 and newer use ``BLUETOOTH_SCAN`` and
``BLUETOOTH_CONNECT`` instead.

Development environment
-----------------------

Android Studio, opened on the ``android`` directory rather than the repository
root. It picks up the Gradle wrapper and uses its own SDK; nothing else has to
be installed.

The dev container is the other way in: open the repository in VS Code and
reopen it in the container, which provides a JDK 21, the Android SDK and Gradle
next to the firmware's tools. It opens on ``esp32``; ``.code-workspace`` adds
the ``android`` folder. Either path builds the same thing.

Versions
~~~~~~~~

``compileSdk`` and ``targetSdk`` are 36, with build tools 36.1.0. The AndroidX
and Compose versions in ``android/gradle/libs.versions.toml`` are pinned to the
newest releases that still compile against SDK 36 — everything above them
(core-ktx 1.19, activity-compose 1.13, Compose 1.12, lifecycle 2.11) refuses
anything below SDK 37.

AGP 9.4.0 on Gradle 9.7.1, and it has to be that line rather than 8.x: Android
Studio 2026.1 bundles a Java 25 JBR, and Gradle 8.x refuses to run on anything
above Java 24 — it fails the sync with nothing but ``25.0.3`` as the error
message, which leaves the project with no modules and no run configuration.

AGP 9.0 also folds Kotlin support into AGP itself, so there is no
``kotlin-android`` plugin in the build files; the Compose compiler plugin is
still applied separately, and ``jvmTarget`` moved from the ``kotlinOptions``
block to ``kotlin { compilerOptions { } }`` in Kotlin 2.4.

The first build installs whatever SDK packages are missing on its own, given
the licences have been accepted, so SDK Platform 36 and Build-Tools 36.1.0 do
not have to be fetched by hand.

Building
--------

From the ``android`` directory, in Android Studio or the container::

    ./gradlew assembleDebug

The APK lands in ``android/app/build/outputs/apk/debug``.

Installing
----------

From Android Studio, with the phone plugged in and USB debugging on, just run
the app.

From the container, the phone has to be attached to WSL first, the same way the
J-Link is for the firmware::

    usbipd list
    usbipd attach --wsl --busid <id>

Then, from the ``android`` directory::

    ./gradlew installDebug

``adb devices`` should list the phone first; USB debugging has to be on and the
computer trusted.

How the link works
------------------

The ESP32-S3 has no Bluetooth Classic radio, so this is BLE GATT rather than a
serial profile. One custom service carries two characteristics:

======================================  ==========================================
ffc50e4e-afd5-4edd-86a1-b41c94120001    service
ffc50e4e-afd5-4edd-86a1-b41c94120002    command, write, one byte: 1 home, 2 next
ffc50e4e-afd5-4edd-86a1-b41c94120003    status, read and notify, four bytes
======================================  ==========================================

The four status bytes are the state (0 idle, 1 busy), the last command, how it
ended (1 ok, 2 timeout, 3 home magnet not found, 4 failed) and whether the drum
is parked on the home magnet. A move takes seconds, so a write is acknowledged
straight away and the app waits for the status notification, which is what
greys the buttons out while the drum turns.

Pairing
~~~~~~~

Both characteristics need an encrypted link, so the app bonds before it does
anything else. Pairing is LE Secure Connections with Just Works — the board has
no display to show a passkey on — and Android shows its own pairing dialog for
it.

**The firmware only accepts new phones during the first 60 seconds after a
reset.** After that it hangs up on any phone it does not already hold keys for,
which the app reports as *Reset the dispenser and try within a minute*. A phone
that has bonded once reconnects silently from then on, whatever the window is
doing.

Bonding is done up front with ``createBond()`` rather than by waiting for a
write to come back with an authentication error. It costs a few lines but it
makes pairing a step the UI can show, and it fails legibly when the window has
already shut.

If pairing goes wrong badly enough to need starting over, both halves of the
bond have to go: ``ble_forget`` on the dispenser console, and *Forget* on the
dispenser in the Android Bluetooth settings.

Connection lifetime
~~~~~~~~~~~~~~~~~~~

The dispenser accepts one connection at a time, so the app drops the link
whenever it is not in the foreground and reconnects on the way back in. That
also means the app has to be closed before anything else, such as nRF Connect,
can talk to the board.

Firmware updates
----------------

The settings screen (the cog) has a *Firmware* section that shows the version
the dispenser runs and installs a new one over Bluetooth. The protocol, and why
it is not Espressif's ``ble_ota``, is described in the firmware README under
*Over the air updates*; the app side is ``DispenserClient.startUpdate()``.

Where the firmware comes from
~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

The app carries no firmware of its own; the two are built and released
separately. **Install from a file** takes a ``treat_dispenser.bin`` that is on
the phone: the application image of a firmware release, or
``esp32/build/treat_dispenser.bin`` from a development build. The version string
in the image is what the app shows and compares, so build a release from a clean
tagged tree.

The app checks the image header — ESP32-S3, project ``treat_dispenser`` —
before it offers to install, and the firmware checks it again along with the
SHA-256 and its own image validation.

What happens
~~~~~~~~~~~~

The app asks for the 517 byte MTU, the 2M PHY and the shortest connection
interval, then streams the image as write commands, never more than the
firmware's 24 kB window ahead of what it has acknowledged writing to flash. A
dropped packet comes back as a resync and the app resends from there. Once every
byte is acknowledged it commits; the firmware checks the image, switches the
boot partition and restarts.

The app then reconnects by itself, throws away the phone's cached copy of the
GATT table, and reads the version back. The update counts as done only when
that version is the one it sent. The new image is confirmed by that same
reconnection; if it never gets that far, the dispenser rolls back to the old
image on its next reset and the app reports that.

Keep the app in front for the minute it takes: going to the background drops
the link, which abandons the update (safely — the old image keeps running). The
screen is kept on while an update runs. The drum does not move during it.
