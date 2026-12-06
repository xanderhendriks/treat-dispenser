# Treat Dispenser

This project started when Blake, our dog, had two epileptic seizures. He was
put on medicine that he has to take every 8 hours, and I made this device to
make it easy to give it to him at the right time.

The dispenser turns a tray of treats under a feeding opening at set times,
calls the dog with a melody and a light, and shows a clock on a round display.
A phone app moves the tray, changes the settings and updates the firmware over
Bluetooth.

![The dispenser](https://github.com/xanderhendriks/treat-dispenser/releases/download/mech-v1.0/assembly_closed-1.0.png)

## Repository layout

The firmware, the board, the phone app and the printed parts share this
repository. Each is built by its own workflow (`.github/workflows`) when
something under its folder changes, and released by pushing a tag with its own
prefix:

| Folder       | Contents                                         | Release tag       |
|--------------|--------------------------------------------------|-------------------|
| `esp32`      | [firmware](#firmware) for the ESP32-S3 board     | `fw-v<version>`   |
| `kicad`      | schematic and PCB                                | `pcb-v<version>`  |
| `android`    | [Android app](#android-app)                      | `app-v<version>`  |
| `mechanical` | [printed parts](#mechanical-parts), in build123d | `mech-v<version>` |

`git tag -a fw-v1.0.0 -m "Firmware 1.0.0"` followed by
`git push origin fw-v1.0.0` releases firmware 1.0.0, and nothing else. An app
tag has to carry the `versionName` in `android/app/build.gradle.kts`, and its
APK is signed with the key in the repository secrets listed at the top of
`.github/workflows/app.yml`. `art` holds the source of the app's launcher
icon. The files of every release are on the
[releases page](https://github.com/xanderhendriks/treat-dispenser/releases).

## Development environment

Open the repository in VS Code and reopen it in the dev container
(`.devcontainer/devcontainer.json`, which builds the `Dockerfile`). One
container serves the whole repository: ESP-IDF, clang-format and the SEGGER
J-Link tools for the firmware, a JDK, the Android SDK and Gradle for the app,
and build123d with the OCP CAD Viewer bridge for the scripts in `mechanical`.
Those run with `cad-python` rather than `python`, which in every shell is
the ESP-IDF one.

The container opens on `esp32`. `.code-workspace` adds `android` and the
repository root next to it.

## Mechanical parts

The printed parts are modelled in build123d under `mechanical`. Each part has
its own folder, and its script writes STEP and STL files to an `out` folder
next to it, with every file name starting with the part's name. The STL files
are already in print orientation.

| Script | Part |
|----|----|
| `mechanical/baseplate/baseplate.py` | The housing, in two halves joined on top of the deck: `baseplate_base` (wall and deck, carries the PCB, the motor and the display) and `baseplate_collar` (shelf for the tray, bayonet lip for the cover), plus `baseplate_dowel_pin`, to print three times |
| `mechanical/bottom_lid/bottom_lid.py` | Lid that closes the underside |
| `mechanical/display_clamp/display_clamp.py` | Bar that holds the bottom edge of the display |
| `mechanical/drive_hub/drive_hub.py` | Hub with a cross, on the shaft of the gear motor |
| `mechanical/drive_module/drive_module.py` | Socket for that cross, swappable in the tray |
| `mechanical/food_tray/food_tray.py` | Tray with three pockets and a blind quadrant |
| `mechanical/cover_shell/cover_shell.py` | Cover with the feeding opening, locks on the bayonet |
| `mechanical/assembly/assembly.py` | Every part in place, and the fit of the PCB |

<!-- Renders from the latest mechanical release; update the links when a new mech-v* tag is released. -->
| Exploded | Inside, from below |
| --- | --- |
| ![Exploded](https://github.com/xanderhendriks/treat-dispenser/releases/download/mech-v1.0/assembly_exploded-1.0.png) | ![Inside](https://github.com/xanderhendriks/treat-dispenser/releases/download/mech-v1.0/assembly_inside-1.0.png) |

The STL, STEP and preview files are attached to each
[mechanical release](https://github.com/xanderhendriks/treat-dispenser/releases?q=mech-v&expanded=true).

All scripts share one frame: origin on the axis of the dispenser, Z up from the
underside, the display on the -Y side and the USB-C socket on the +Y side.
Units are millimetres. Screw holes that take a screw directly have a modelled
thread (`mechanical/threads.py`): they are printed, not tapped.

`mechanical/bought` holds the STEP models of the two bought parts that the
housing is built around: the JGY-370 gear motor and the ER-TFTM1.28-1 display.
The other bought parts are not modelled: the two attention LEDs, the magnets,
the heat-set inserts and the screws.

### Running the scripts

In the dev container the scripts run with `cad-python`, from the repository
root:

```sh
cad-python mechanical/food_tray/food_tray.py
```

With the OCP CAD Viewer extension open, the part is also shown in VS Code.
Outside the container the scripts need `pip install build123d==0.13.0`. The
baseplate takes about two minutes on a desktop with many cores and several
times that on a few; the others take half a minute at most.

### Assembly and fit check

`assembly.py` reads the parts the other scripts wrote (run those first; a part
whose file is missing or older than its script is built afresh) and writes
`assembly.step` with every printed part in place, and the motor and the display
with them. The tray, its drive module, the hub and the cover stand 45 degrees
turned in it: the tray in its home position, with the blind quadrant under the
feeding opening, and the cover locked.

Give it the STEP export of the PCB, which is attached to every PCB release, and
the board is added to the assembly and checked against the housing:

```sh
cad-python mechanical/assembly/assembly.py treat_dispenser_1.0.step
```

It reports every component that collides with a printed part, whether the board
sits on its four bosses with its holes over the threads, and where the hall
sensor and the USB-C socket end up relative to their pocket and opening. It
exits with an error if anything is off. One collision is known and reported as
expected: the board seats 0.5 mm under the deck, and the solder pins of the
three through-hole connectors (the two JST headers and the pin header J4) stand
1.4 to 1.8 mm out of the back of the board. Cut them flush after soldering.

### Previews

`mechanical/render_previews.py` renders PNG views of the assembly and of each
part into the `out` folders; give it the PCB STEP export to show the board
under the deck. The bought parts are shown in one colour per body. It renders
off-screen with VTK on OSMesa (`pip install vtk==9.7.2`,
`apt install libosmesa6`; both are in the dev container). The mechanical
release shows the previews in its notes.

## Android app

The app in `android`. It finds the dispenser over BLE,
pairs with it and drives the drum. `Dispense a treat` does what a feeding
time does — a slot forward with the treat chime and the attention light, so the
dog is called over the same way. The rest is manual control: `Home` parks the
drum on the home magnet, the numbered buttons park a chosen slot at the opening,
and `Next` and `Previous` step one slot with only a short acknowledging
beep.

The firmware side of the link is `esp32/components/ble_remote`.

Written in Kotlin with Jetpack Compose. `minSdk` is 26, so both permission
models are handled: Android 11 and older gate BLE scanning behind the location
permissions, Android 12 and newer use `BLUETOOTH_SCAN` and
`BLUETOOTH_CONNECT` instead.

### App development environment

Android Studio, opened on the `android` directory rather than the repository
root. It picks up the Gradle wrapper and uses its own SDK; nothing else has to
be installed.

The dev container is the other way in: open the repository in VS Code and
reopen it in the container, which provides a JDK 21, the Android SDK and Gradle
next to the firmware's tools. It opens on `esp32`; `.code-workspace` adds
the `android` folder. Either path builds the same thing.

#### Versions

`compileSdk` and `targetSdk` are 36, with build tools 36.1.0. The AndroidX
and Compose versions in `android/gradle/libs.versions.toml` are pinned to the
newest releases that still compile against SDK 36 — everything above them
(core-ktx 1.19, activity-compose 1.13, Compose 1.12, lifecycle 2.11) refuses
anything below SDK 37.

AGP 9.4.0 on Gradle 9.7.1, and it has to be that line rather than 8.x: Android
Studio 2026.1 bundles a Java 25 JBR, and Gradle 8.x refuses to run on anything
above Java 24 — it fails the sync with nothing but `25.0.3` as the error
message, which leaves the project with no modules and no run configuration.

AGP 9.0 also folds Kotlin support into AGP itself, so there is no
`kotlin-android` plugin in the build files; the Compose compiler plugin is
still applied separately, and `jvmTarget` moved from the `kotlinOptions`
block to `kotlin { compilerOptions { } }` in Kotlin 2.4.

The first build installs whatever SDK packages are missing on its own, given
the licences have been accepted, so SDK Platform 36 and Build-Tools 36.1.0 do
not have to be fetched by hand.

### Building the app

From the `android` directory, in Android Studio or the container:

```sh
./gradlew assembleDebug
```

The APK lands in `android/app/build/outputs/apk/debug`.

### Installing the app

From Android Studio, with the phone plugged in and USB debugging on, just run
the app.

From the container, the phone has to be attached to WSL first, the same way the
J-Link is for the firmware:

```sh
usbipd list
usbipd attach --wsl --busid <id>
```

WSL also has to let an ordinary user open the phone, which it does not by
default: the device node belongs to root, and `adb devices` then lists the
phone with `no permissions`. The container shares `/dev` with WSL, so the udev
rule goes into WSL, once, and applies to any phone with USB debugging on:

```sh
echo 'SUBSYSTEM=="usb", ENV{ID_USB_INTERFACES}=="*:ff4201:*", MODE="0660", GROUP="plugdev"' \
    | sudo tee /etc/udev/rules.d/51-android.rules
sudo udevadm control --reload-rules
sudo udevadm trigger --subsystem-match=usb --action=change
```

Then, from the `android` directory in the container:

```sh
adb devices
./gradlew installDebug
```

`adb devices` should list the phone as `device`. `unauthorized` means the
prompt on the phone to trust the computer has not been accepted yet; USB
debugging has to be on.

A released version is the `treat_dispenser-<version>.apk` attached to its
[app release](https://github.com/xanderhendriks/treat-dispenser/releases?q=app-v&expanded=true).
Download it on the phone and open it there, or install it over the same
connection:

```sh
adb install treat_dispenser-1.0.0.apk
```

Keep the phone unlocked while it installs: it may ask to confirm the install,
and the command waits until that is answered.

A debug build, a build from Android Studio and a release are each signed with a
different key, and Android refuses to replace an app with one signed
differently (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Uninstall the app from the
phone first when switching between them.

### How the link works

The ESP32-S3 has no Bluetooth Classic radio, so this is BLE GATT rather than a
serial profile. One custom service carries two characteristics:

| UUID | Role |
|----|----|
| ffc50e4e-afd5-4edd-86a1-b41c94120001 | service |
| ffc50e4e-afd5-4edd-86a1-b41c94120002 | command, write, one byte: 1 home, 2 next |
| ffc50e4e-afd5-4edd-86a1-b41c94120003 | status, read and notify, four bytes |

The four status bytes are the state (0 idle, 1 busy), the last command, how it
ended (1 ok, 2 timeout, 3 home magnet not found, 4 failed) and whether the drum
is parked on the home magnet. A move takes seconds, so a write is acknowledged
straight away and the app waits for the status notification, which is what
greys the buttons out while the drum turns.

#### Pairing from the app

Both characteristics need an encrypted link, so the app bonds before it does
anything else. Pairing is LE Secure Connections with Just Works — the board has
no display to show a passkey on — and Android shows its own pairing dialog for
it.

**The firmware only accepts new phones during the first 60 seconds after a
reset.** After that it hangs up on any phone it does not already hold keys for,
which the app reports as *Reset the dispenser and try within a minute*. A phone
that has bonded once reconnects silently from then on, whatever the window is
doing.

Bonding is done up front with `createBond()` rather than by waiting for a
write to come back with an authentication error. It costs a few lines but it
makes pairing a step the UI can show, and it fails legibly when the window has
already shut.

If pairing goes wrong badly enough to need starting over, both halves of the
bond have to go: `ble_forget` on the dispenser console, and *Forget* on the
dispenser in the Android Bluetooth settings.

#### Connection lifetime

The dispenser accepts one connection at a time, so the app drops the link
whenever it is not in the foreground and reconnects on the way back in. That
also means the app has to be closed before anything else, such as nRF Connect,
can talk to the board.

### Firmware updates from the app

The settings screen (the cog) has a *Firmware* section that shows the version
the dispenser runs and installs a new one over Bluetooth. The protocol, and why
it is not Espressif's `ble_ota`, is described under
[Over the air updates](#over-the-air-updates); the app side is `DispenserClient.startUpdate()`.

#### Where the firmware comes from

The app carries no firmware of its own; the two are built and released
separately. **Install from a file** takes a `treat_dispenser.bin` that is on
the phone: the application image of a firmware release, or
`esp32/build/treat_dispenser.bin` from a development build. The version string
in the image is what the app shows and compares, so build a release from a clean
tagged tree.

The app checks the image header — ESP32-S3, project `treat_dispenser` —
before it offers to install, and the firmware checks it again along with the
SHA-256 and its own image validation.

#### What happens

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

## Firmware

The firmware in `esp32`, for the treat dispenser board (ESP32-S3-WROOM-1-N16). The board
drives a DC motor through a TI DRV8871 H-bridge (IN1 on GPIO4, IN2 on GPIO5)
and a speaker through a MAX98357A I2S amplifier (BCLK on GPIO16, LRCLK on
GPIO17, DIN on GPIO18, SD_MODE on GPIO21). An RV-3028-C7 RTC (0x52) and the
CH224A USB-PD sink controller (0x22 or 0x23) share an I2C bus on SDA GPIO6 and
SCL GPIO7; the RTC drives its open drain INT pin into GPIO15 against a 4k7
pull-up. A 100k/27k divider (R5/R8) brings the +9V rail down to GPIO2 so the
firmware can measure it. An ER-TFTM1.28-1 round 240x240 display hangs off
SPI2 (CS GPIO9, DC GPIO10, MOSI GPIO11, SCK GPIO12, RES GPIO13, backlight
GPIO14). An off-board attention light hangs off the spare header J4 (IO35,
IO36, IO37, 3V3, GND on pins 1 to 5); its transistor is driven from IO35.
Developed with ESP-IDF v5.5.1.

The CH224A is strapped for single resistor configuration with a 6.8k resistor
from CFG1 to GND, which requests 9V and enables its I2C interface. That output
is the board's only supply rail and D1 (SMBJ12A) clamps it, so the firmware
refuses to request anything above 9V.

### Building the firmware

From the `esp32` directory inside the container:

```sh
idf.py build
```

### Flashing and monitoring

The board is normally flashed through the J-Link on the STDC14 debug adapter
(J6), using the custom `jtag-flash` action defined in `esp32/idf_ext.py`.
JTAG flashing needs no button presses and works regardless of what the chip is
currently running:

```sh
idf.py jtag-flash
idf.py -p /dev/ttyUSB0 monitor
```

`jtag-flash` accepts `--app-only` to flash just the application (skipping
bootloader and partition table) and `--jtag-speed <kHz>` (default 4000). The
monitor runs over the FTDI cable on J6 pins 1/2.

Both the J-Link and the FTDI cable enumerate on Windows; attach them to WSL
with `usbipd attach --wsl --busid <id>` (list with `usbipd list`) before
using them inside the container.

#### One-time eFuse setup

A fresh ESP32-S3 routes JTAG to its internal USB-Serial-JTAG peripheral, and
this board does not wire out the USB data lines, so external JTAG is dead
until the `DIS_USB_JTAG` eFuse is burned. This is permanent and must be done
once per board. Put the chip in download mode (hold BOOT, tap RESET, release
BOOT) and run:

```sh
python -m espefuse --port /dev/ttyUSB0 burn_efuse DIS_USB_JTAG
```

Verify that `DIS_USB_JTAG = True` afterwards:

```sh
python -m espefuse --port /dev/ttyUSB0 summary
```

#### Serial flashing (backup)

Flashing over the UART works without the J-Link and is unaffected by the
eFuse, but the FTDI cable has no DTR/RTS auto-reset wiring, so the ROM
bootloader must be entered by hand: hold BOOT, tap RESET, release BOOT,
then:

```sh
idf.py -p /dev/ttyUSB0 flash monitor
```

Because esptool cannot reset the board either, tap RESET once more after
flashing to boot the new firmware.

### Drum positioning

The drum carries one magnet per treat slot, and the DRV5055 Hall sensor sees
each of them go by. The magnet at the home position is mounted the other way
round, so it is the only one that reads as a negative field; every other magnet
reads positive. `home` uses that to find a known starting position, driving
past normal magnets until the negative one shows up, and `next` steps the
drum on by exactly one slot regardless of polarity.

Both moves brake the motor as soon as a magnet is detected and then release the
brake, and both give up with an error if no magnet turns up within five
seconds, which is how a jammed drum reports itself.

Each move ends with a sound: reaching home plays a short tada, and reaching the
next position plays the slow whoop ten times over, a little more than half a
minute of it, which is how long it takes a dog who is asleep in another room
to work out that a treat has arrived. Playback runs in the
background, so it does not hold the move up.

### Feeding schedule

Treats are dispensed automatically at three times a day, 07:00, 15:00 and 23:00
out of the box, changeable from the phone (see [Settings](#settings)). The RV-3028 alarm
matches on the hour and minute with the day masked off, so it can only hold one
time at once; the firmware arms it for the next feeding time, and re-arms it for
the one after that every time it fires. Keeping the alarm pinned to wall clock
times this way means the schedule cannot drift the way a repeating interval
would.

The alarm pulls the RTC INT pin low, which wakes a task that runs one `next`
move and then re-arms. Clearing the alarm flag is what releases INT again, so
that happens on every path, including a failed move. The task also re-reads the
alarm flag once a minute as a safety net, which covers the one case an edge
cannot: a flag that was already set, and INT therefore already low, before the
interrupt was hooked up.

The schedule is computed from the RTC, so `time_set` re-arms the alarm for
whatever the next feeding time is under the new clock. Without a working RTC the
firmware still runs, but only `home` and `next` from the console.

### Phone link

The dispenser is driven from an Android phone over BLE; the app lives in
`app-treat-dispenser`. The ESP32-S3 has no Bluetooth Classic radio, so BLE
GATT is the only option, and NimBLE is used rather than Bluedroid because it
costs about half the flash and RAM for a peripheral this small.

WiFi is never brought up — nothing calls `esp_wifi_init` — and
`CONFIG_ESP_COEX_SW_COEXIST_ENABLE` is off, which hands the whole radio to
BLE. `CONFIG_ESP_WIFI_ENABLED` cannot be turned off in `sdkconfig`: it is a
hidden symbol that only tracks what the silicon can do.

One custom service carries seven characteristics (the last two, update and
image, are described under [Over the air updates](#over-the-air-updates)):

- command, write only, one byte: `0x01` runs `home`, `0x02` runs `next`,
  `0x03` runs `previous`, `0x04` dispenses a treat exactly as a feeding
  time does (`next` with the treat chime rather than the short remote one),
  and `0x10` plus a drum slot number parks that slot at the opening

- status, read and notify, five bytes: state (0 idle, 1 busy), the last command,
  how it ended (1 ok, 2 timeout, 3 slot not found, 4 failed, 5 no slot map),
  whether the drum is parked on the home magnet, and the drum slot at the
  opening (`0xff` when it cannot be named)

- time, read and write, eight bytes: flags (`0x01` clock fitted, `0x02` time
  valid), year as little-endian `uint16`, month, day, hour, minute, second. A
  write takes the same layout with the flags ignored, sets the RTC to that wall
  clock and re-arms the alarm, exactly as `time_set` does

- schedule, read only: the number of feeding times, the hour and minute the
  alarm is armed for (`0xff` for none), then each feeding time as hour and
  minute

- settings, read and write, see [Settings](#settings)

  |          |                                      |
  |----------|--------------------------------------|
  | service  | ffc50e4e-afd5-4edd-86a1-b41c94120001 |
  | command  | ffc50e4e-afd5-4edd-86a1-b41c94120002 |
  | status   | ffc50e4e-afd5-4edd-86a1-b41c94120003 |
  | time     | ffc50e4e-afd5-4edd-86a1-b41c94120004 |
  | schedule | ffc50e4e-afd5-4edd-86a1-b41c94120005 |
  | settings | ffc50e4e-afd5-4edd-86a1-b41c94120006 |
  | update   | ffc50e4e-afd5-4edd-86a1-b41c94120007 |
  | image    | ffc50e4e-afd5-4edd-86a1-b41c94120008 |

A move takes seconds, so a write is acknowledged immediately and carried out by
a worker task; the app watches the status notification to see it finish.

#### Settings

What a person may change about the dispenser lives in the `settings`
component and is kept in NVS (namespace `settings`, key `user`), so it
survives a reset. `main.c` holds the defaults a fresh board starts from, and
goes back to when the stored blob is missing or unreadable. A change is applied
straight away: the feeding times re-arm the alarm, the treat tune replaces the
drum's advance chime, and the light picks up its new ceiling on its next tick.

The settings characteristic is read and written whole, so the phone reads it,
edits it and writes it back:

| Byte | Meaning |
|----|----|
| 0 | layout version, currently 1; anything else is refused |
| 1 | flags: `0x01` the attention light comes on for treats and remote moves |
| 2 | light brightness ceiling, 1-100 % |
| 3 | treat melody (`max98357a_melody_t`), or `0xff` for none |
| 4 | times the melody plays, 1-20 |
| 5 | melody volume, 0-100 % |
| 6 | number of feeding times *n*, 1-3 |
| 7… | *n* pairs of hour and minute; the firmware sorts them, duplicates are refused |

A write with any field out of range is refused as a whole with ATT error
`0x13` (value not allowed) and changes nothing. With the light switched off
the dispenser stays dark for everything, the two acknowledgement flashes
included. The melody only concerns treats — feeding times and the phone's
dispense button; the short tada that acknowledges other remote moves is not
part of the settings.

A phone bonded before the settings characteristic existed still has the old
service list cached. The app asks Android to refresh that cache when it finds
the characteristic missing, so re-pairing is not needed.

#### Pairing

Every characteristic requires an encrypted link, so an unpaired phone can find
the dispenser and discover the service but cannot turn the drum. Pairing uses
LE Secure Connections with Just Works, the board having neither a display nor a
keypad to show a passkey on.

Just Works can be intercepted, but only during the pairing exchange itself, so
that exchange is kept to a **60 second window from start-up**. After the window
shuts, a phone that is not already bonded is disconnected as soon as it
connects, and a request to pair again is ignored. Bonds live in NVS, so a paired
phone reconnects silently for as long as it is bonded, whatever the window is
doing.

To adopt another phone, either reset the board or run `ble_pair` on the
console. `ble_forget` deletes every bond; the phone keeps its own half, so it
has to forget the dispenser in the Android Bluetooth settings before it can pair
again.

#### Over the air updates

The app updates the firmware over the same encrypted BLE link, into whichever
of the two 8 MB OTA slots is not running. The protocol is our own rather than
Espressif's `ble_ota` component: that one waits for an acknowledgement after
every 4 kB sector, which leaves the radio idle during every flash write, and
it brings a service of its own outside the pairing and encryption everything
else here relies on. The code is `components/ble_remote/ble_remote_ota.c`,
whose header comment is the protocol reference.

Two more characteristics on the dispenser service:

- update `…0007`, read, write and notify. Written with `0x01` begin (uint32
  size and the image's SHA-256), `0x02` commit and `0x03` abort. Read for the
  protocol version, the session state, the window, the largest image and the
  running version string. Notifies progress (bytes written to flash), resyncs
  and state changes.
- image `…0008`, write without response only: a uint32 offset, then up to 508
  bytes of image.

How it stays fast:

- write commands, so several 514 byte packets go out per connection event; the
  phone asks for the 517 byte MTU, the shortest connection interval and the 2M
  PHY, and the firmware asks for the 2M PHY and 251 byte link-layer packets as
  soon as a phone connects
- a 24 kB window over a 32 kB receive buffer: the phone keeps sending while a
  worker task writes flash, and the firmware acknowledges every 4 kB
- `OTA_WITH_SEQUENTIAL_WRITES`, so sectors are erased as the data reaches them
  instead of all 8 MB being erased up front

How it stays safe:

- every packet carries its offset; one that is out of place is dropped, never
  written, and a single resync notification tells the phone where to resume
- the image header is checked (chip, `treat_dispenser` project name) before
  anything is written, the SHA-256 the phone sent is checked at commit, and
  `esp_ota_end()` validates the image before the boot partition is switched
- the drum is held still for the whole update (`dispenser_hold()`), because a
  sector erase stalls everything running from flash for long enough to miss a
  magnet. A feeding time that falls inside an update waits for it; if the
  update then succeeds, the restart loses that one treat
- a lost link, an abort, or 15 s without data abandons the partial image and
  releases the drum; a progress notification is repeated every 500 ms while
  nothing arrives, so a lost acknowledgement cannot deadlock the two ends

`CONFIG_BOOTLOADER_APP_ROLLBACK_ENABLE` is on. A new image boots on trial and
is kept once a bonded phone has connected to it over an encrypted link; the app
reconnects straight after an update to do exactly that, and checks the version
it reads back. A reset before that, a crash on the way up included, makes the
bootloader return to the image that installed it, and an image whose BLE fails
to start rolls itself back at once. Service Changed is never sent: on Android 15
it deadlocked the phone's GATT client (see `ble_remote_forget_service_changed()`),
so the app refreshes its own GATT cache after an update instead.

The rollback logic lives in the bootloader, which an OTA update cannot replace,
so **every board needs one serial flash of the full build** (`idf.py flash`,
bootloader included) before it can update over the air with rollback. Images
are not signed: anyone who can pair during the pairing window can install
firmware, and the project-name check only guards against mistakes.

An 850 kB image takes roughly 15-45 s depending on the phone.

### Display

The board carries an ER-TFTM1.28-1: a 1.28 inch round 240x240 IPS panel on a
breakout board, driven by a GC9A01A over 4-wire SPI. CS is GPIO9, DC GPIO10,
MOSI GPIO11, SCK GPIO12, RES GPIO13 and BLK GPIO14. MOSI and SCK land on the
ESP32-S3 IOMUX pins for SPI2, so the clock is not held down to what the GPIO
matrix can pass; R14 and R15 put 33R in series with both. The driver runs at
40 MHz, which is what the vendor sample code for the module uses, and the
controller's own 10 ns write cycle leaves headroom above that if the wiring
turns out to take it.

The controller always presents a square 240x240 frame memory but the glass only
shows the circle inscribed in it, so the four corners of every buffer are
written and never seen. The eight pin header brings out neither the tearing
effect pin nor a separate data output, so the driver never waits on TE and never
reads a register back: the frame is written blind, and the only confirmation
that the link works is what appears on the glass. `display_test` draws a
pattern for exactly that, with a grey wedge, a hue wedge and four coloured tabs
that say which edge of the frame is which.

Register setup is transcribed from the module's own sample code, most of it
undocumented gate timing, gamma and power settings for this particular glass.
The backlight is PWM on BLK from LEDC timer 1 channel 2, keeping clear of
timer 0 and channels 0 and 1 that the motor driver holds; the controller's own
LEDPWM output, which the brightness registers drive, is not on the header.

#### Clock face

The display shows three rows, white on black, with no frame, border or divider
anywhere: the dog at the top, how long until the next treat in large digits
across the middle, and the wall clock small at the bottom.

The digits are seven segment, drawn out of rectangles rather than from a font:
the face only ever needs ten digits and a colon, and seven rectangles per digit
gives any size the layout asks for, keeps every edge on a pixel boundary, and
lets a digit be changed in place without first clearing its cell and flickering.

The clock is twelve hour with AM or PM, this being for an Australian dog.
Midnight and noon both read as twelve and the leading hour digit is blanked
rather than zeroed before ten, which is what `SEVENSEG_BLANK` is for; the
digit keeps its slot, so the time does not shift sideways as the hour crosses
ten, at the cost of looking a few pixels right of centre for most of the day.

The label itself cannot be seven segment, and not for want of trying: A and P
are both fine on seven bars but M is the classic glyph that is not, having two
inner diagonals and nowhere to put them. So AM and PM come from `pixelfont.c`,
a three letter 5 by 7 font scaled up by whole pixels. Whole pixels rather than a
real typeface because at this size an antialiased glyph would only come out
mushy, and three letters because that is all that is needed — anything else is
refused rather than quietly dropped. Runs of like pixels go out as one rectangle,
which turns a glyph from thirty five writes into about a dozen.

The label sits on the same bottom edge as the digits rather than centred against
them. Centred, a label two thirds their height floats above the line they stand
on and reads as having come adrift; a shared baseline is what makes the time and
its AM or PM look like one row.

Rotation 90 is what the assembled enclosure needs. The three rows are 67 by 88
for the dog, 175 by 41 for the countdown and 94 by 23 for the clock and its
label, with eighteen pixels between them, and the stack of them is centred as a
whole: the dog lands at (86,26), the countdown at y 132 to 172 and the clock at
y 191 to 213, leaving twenty six pixels of air top and bottom.

Centring the stack rather than pinning the countdown to the middle of the panel
is deliberate. The dog is three times the height of the clock row, so holding
the countdown at the centre crowds the top of the dog against the bezel and
leaves a large empty arc under the time, and the whole face reads as having slid
upwards. The countdown is still the middle row and still what the eye goes to,
which is what being in the middle was for.

The face does not stay there. Once a minute it steps to the next of eight
positions round a ring twelve pixels out from the middle, and one full circuit
takes eight minutes, so no position is occupied more than an eighth of the time.
The step size is the whole point: consecutive positions are eight and a half
pixels apart, against a five pixel stroke, so a segment lands clear of where it
was rather than mostly on top of itself. The screen care layer's own two pixel
nudge is still there underneath and composes with this, but on its own it was
never going to do anything for a stroke that wide.

`screen_max_drift_radius()` walks the radius up a pixel at a time and stops
where a corner would leave the glass, so the layout decides what is affordable
and growing something on the face costs travel rather than pushing it under the
bezel. It measures the three rows individually rather than their bounding box,
and the difference is not small: the countdown is 175 wide and the other two
about half that, so a bounding box charges the dog and the clock for corners
that hold nothing, at the top and bottom of a circle where the room runs out.
For this layout the box allows four pixels of travel and the rows allow twelve.
It also tests the eight positions the ring actually visits instead of the worst
corner the radius could reach, since the ring never puts both offsets at full
stretch at once.

Twelve is where the sizes were set from, rather than the other way round. A
nineteen pixel hop once a minute reads as the face jumping rather than drifting,
so twelve is the figure worth keeping, and the dog and the gaps were then grown
until the layout allowed exactly that and no more. The furthest drawn corner
ends up 116 of 120 from the centre. Anything further — a taller dog, wider gaps —
comes straight out of the travel, and `screen_max_drift_radius()` will clamp
and log rather than let it slide under the bezel.

Moving the face means wiping where it was, which is done as the one bounding
box rather than the whole panel. Clearing all 240 by 240 would be about twice
the pixels and would read as a flicker once a minute; this way the gap between
the old face going and the new one arriving is a few milliseconds, inside a
frame. `display` reports where the face is currently sitting.

#### Bluetooth icon

The Bluetooth badge sits in the empty ground to the left of the dog, level with
the middle of his head, at 26 by 36: a white rune on a rounded blue field, which
is the form the logo is usually met in and the one that reads at a glance. A
bare rune on black is a few thin strokes; a filled badge is a shape the eye
catches without looking for it. It is one mark, so all a state has to say is
whether it is on the glass:

- blinking briskly, half a second on and half off, while the pairing window is
  open and a new phone may bond,
- pulsing at half that rate while a phone is actually connected,
- steady when neither, which is the dispenser saying it talks Bluetooth and is
  listening to phones it already knows,
- gone when the radio never came up. An icon that is there whether or not the
  thing works says nothing, so the useful state is drawing nothing at all.

The brisk pulse goes to pairing rather than to the connection because pairing
is the state that wants noticing and the only one with a deadline; a connected
phone is a calmer fact. A live link takes precedence over an open window, so a
phone that bonds during the pairing minute slows the badge rather than leaving
it hurrying.

Neither rate can go much quicker than the brisk one. The face is painted four
times a second, so a half period shorter than two ticks would be sampled at
about its own rate and beat against it, and the blink would stutter instead of
keeping time; five hundred milliseconds is that floor. The phase is taken off
the clock rather than off a counter, so a missed tick shortens one flash rather
than shifting the cadence.

`tools/draw_bluetooth.py` draws the master, by construction rather than by
tracing, because the rune is all right angles once you see it: put the two
apexes a quarter of the rune's height down from the top and up from the bottom,
and every stroke falls out at exactly 45 degrees. The run from the top of the
stem to the upper apex and the run from that apex back to the centre are then
the same length, which is what closes the triangle cleanly, and the left arms
end level with the apexes. It goes through the same converter as the dog:

```sh
~/.venvs/imgtools/bin/python tools/draw_bluetooth.py \
    components/screen/assets/bt_source.png
~/.venvs/imgtools/bin/python tools/img2rgb565.py \
    components/screen/assets/bt_source.png \
    --trim --size 26x36 --name bt_icon --out components/screen/assets
```

Two places it departs from the logo, both because the target is thirty six
pixels tall rather than a thousand. The stroke is a little over a twelfth of the
rune's height rather than the logo's own twentieth, which at this size would
come out under two pixels and read as scratchy; and the field is flat rather
than the gradient and gloss of the app icon, which would be invisible this small
and would only give the RGB565 dither something to chew on. Drawing it large and
scaling down rather than plotting it pixel by pixel is what gets the diagonals
and the rounded corners antialiased instead of stair-stepped.

Being a status mark rather than part of the composition, the dog stays centred
and the icon takes ground that was doing nothing. It is registered as a drawn
rectangle like the three rows, so the drift envelope accounts for it, and it
happens to sit where the circle is at its widest: travel is 12 with it and 12
without, so it costs nothing at all. The badge being wider than the bare rune
was does push the furthest drawn corner from 115.7 out to 117.0 of 120, which is
the margin it eats rather than travel.

The radio is started before the screen for this, the screen reading
`ble_remote_get_status()` on each tick.

#### The dog

There are two portraits, and the difference between them is entirely about
image sticking. The 67 by 88 badge at the top is permanent, so it has to be
small and it has to ride the drift with everything else. The 144 by 188 one is
shown only when a treat drops: it takes the whole panel for five seconds and
then the face comes back, and because it is over in seconds it carries no
sticking risk at all, which is what earns it the size and the colour.

Neither is square, and that is the point. His head is 944 by 1238 of drawing,
about three parts wide to four tall, so a square asset is a quarter empty before
anything is drawn in it. Nothing on this panel cares: `gc9a01a_draw_bitmap()`
takes a width and a height, `screen_layout()` reads both out of the generated
header, and the celebration centres whatever it is given. So both assets are cut
to his shape instead, which spends every pixel on him and needs no distortion to
do it.

For the large one that is worth a good deal. The biggest square inside a 240
circle is 168, and he only filled 125 by 165 of it; the biggest rectangle of his
own proportions is 145 by 190, and 144 by 188 is that with a pixel of margin
kept back. Same picture, fifteen per cent bigger on the glass, and slightly
fewer bytes.

The badge has grown twice, from 43 by 56 to 55 by 72 with the move to three
rows and then to 67 by 88. The first of those reads as costing travel and did
not: measuring the rows instead of their bounding box found so much more room
than the old model admitted to that the dog got thirty per cent bigger and the
travel went up as well. The second spent what was left, taking the layout from
nineteen pixels of available travel down to the twelve actually wanted.

He goes up whenever the drum turns, and stays up until the chime it ends on has
finished, so how long that is comes from the move and the melody rather than
from a timer. A treat dispensed on the schedule earns the whole run of whoops
and so keeps him on screen for the half minute they take; a move driven by hand
gets the short tada and hands the panel back sooner.

The dispenser is what says so, through `dispenser_set_move_observer()`, rather
than each caller remembering to. Every move anything asks for goes through
`dispenser_move()` or `dispenser_go_to_slot()` — the schedule, the phone and
the console all arrive there — so one observer around those two covers the lot,
and nothing can be added later that quietly misses it. The observer fires on
both paths out, a jam included, so a failed move cannot leave him stranded.

Waiting for the sound is `SCREEN_CELEBRATE_UNTIL_QUIET`: the observer asks for
a hold as the drum starts and for that as it stops, and the screen then watches
`max98357a_is_playing()`. There is no race in it, because `max98357a_play()`
raises the playing flag before it even spawns its task, so by the time the move
has returned the flag is already up. A move with no chime configured simply ends
on the next tick.

This replaced a narrower rule. The screen used to watch the armed alarm slot and
put the dog up for five seconds when it moved, that being its only local sign of
a dispense; it missed every move the console and the phone made, and it fired
wrongly when `time_set` re-armed the alarm without the drum turning at all.

The observer is hooked up only after the start-up sequence has finished, since
the drum's own position-finding move would otherwise have ended the splash
early: it plays no chime, so there would have been nothing to wait on.
`dog [seconds]` still does it by hand from the console, and `dog 0` cuts one
short.

He is also the first thing on the glass at start-up. `screen_start()` takes a
`splash` flag that puts him up as the very first frame rather than having him
asked for afterwards, so there is no moment where the clock is drawn and the
backlight then comes up on the wrong thing. He is held rather than timed, with
`SCREEN_CELEBRATE_HOLD`, because what he is covering is the drum going looking
for itself and nobody knows in advance how long that takes; a portrait that
vanished mid-move would read as a fault rather than a greeting. The boot then
runs:

- the dog appears and the backlight fades up over him,
- BLE and the console come up behind him,
- `dispenser_find_position()` turns the drum until it knows which slot it is
  on, which is the one part of the boot that takes a visible moment,
- a tada, on success only: that call stays deliberately quiet, being a move
  nobody asked for, and a triumphant noise over a drum that has no idea where it
  is would be a lie,
- two seconds later the face arrives.

`screen_resume()` ends a celebration as well as lifting a suspend, which
matters more than it sounds: without it, asking for the face back while the dog
is held would set the repaint and then be stepped over every tick until he
finished, and anything drawn over the panel in the meantime would simply stay
there.

Both come out of one master, `components/screen/assets/dog_source.png`,
through `tools/img2rgb565.py`:

```sh
~/.venvs/imgtools/bin/python tools/img2rgb565.py \
    components/screen/assets/dog_source.png \
    --trim --size 67x88 --name dog_badge --out components/screen/assets
~/.venvs/imgtools/bin/python tools/img2rgb565.py \
    components/screen/assets/dog_source.png \
    --trim --size 144x188 --name dog_large --out components/screen/assets
```

The master is kept next to what is generated from it, so those two commands are
the whole story for replacing the artwork. They write a `.c` and `.h` pair
per asset, a `const uint16_t` array in host byte order, which is what
`gc9a01a_draw_bitmap()` takes; it byte swaps into its own DMA buffer on the
way out, so the asset never has to care about the wire order, and being const it
lives in flash rather than RAM. The dog's two together are 64 kB of an 8 MB
partition, and the Bluetooth icon another 2 kB.

`--trim` is what cuts the transparent border away, and it is the whole reason
the assets can be cut to his shape: it measures where the drawing actually is
rather than trusting the frame it arrived in. `--size` then takes `WxH` as
well as a single number, and warns if the two aspects differ by more than a
couple of per cent, since that is the point at which a stretch starts to show.
Both of these come out under that, so neither is distorted.

There is a trap in `--crop` that is worth naming, because it caught this
layout once. Trimming a slice off one edge and then padding the result back out
to square gains nothing at all: the scale that follows is set by the longest
side either way, so the subject comes out exactly as small as it started and
short of whatever was cut. It only looks bigger because what was removed is no
longer there to draw the eye. `--crop` therefore does not pad, and choosing the
output shape is `--size`'s job.

Three things the converter has to do that are easy to miss. RGB565 keeps five
bits of red and blue and six of green, so smooth gradients band, worst of all in
the dark tones where a black dog spends most of its time; an ordered dither
scatters the rounding error rather than letting it pool into visible steps. The
panel has no alpha, so transparency is composited onto a background colour,
black by default because that is what the face is drawn on — anything else
would show up as a box around him. And artwork that arrives on white rather than
on alpha needs its background taken off first, since a straight colour key would
punch holes in his cream muzzle and his teeth. Pillow is not in the ESP-IDF
image; the script prints the venv incantation if it is missing.

Reading an asset back out of its `.c` file and rendering it is the way to
check all of that at once — the emitter, the dither and the compositing
together, rather than only the intent.

A tick runs twice a second and repaints only the digits whose value actually
moved, which in the usual second is one digit and seven small rectangles. The
countdown comes from the slot the RTC alarm is armed for, so the armed slot
changing is also this side's only sign that a treat has just been dispensed;
that is worth waking a dimmed panel for, since it is the moment somebody might
look. Without an RTC the clock shows dashes, and without a schedule so does the
countdown.

Anything that wants the whole panel to itself has to say so: `display_test`
and `display_fill` pause the face, and `screen` paints it again and takes
the panel back.

The layout is also deliberately shaped around the image sticking advice below.
A redraw is *not* reported to the screen care layer as activity, because a
countdown ticking once a second would otherwise reset the idle clock once a
second and the panel would never dim or nudge. Blanking is switched off instead
of that: the board has no button, no touch panel and nothing else a person can
press, so a blanked panel would stay dark until the next feeding time or a
phone connection woke it. Dimming to a third after five idle minutes is enough,
and a black field with thin white strokes is the least stressed state the glass
has. Turning blanking back on in `main.c` is a supported choice and the face
copes with it, the display then lighting up at each feeding time and going dark
ten minutes later.

#### Image sticking

The module datasheet devotes its last section to image sticking, and is blunt
about it: a fixed picture polarizes the liquid crystal, the crystal then cannot
relax back, and a ghost of the old picture stays visible under the new one. It
is inherent to the technology and explicitly not covered by warranty, so the
whole remedy is in how the panel is driven. A dispenser sitting on a shelf
showing the same next feeding time all day is exactly the case the datasheet
describes, so the policy lives in the driver rather than in whoever draws the
screen.

An optional task watches how long the picture has been unchanged and works down
the datasheet's own list of advice:

- after a minute, the whole picture is walked a couple of pixels up and back
  down again, which the controller does through its vertical scroll register
  and therefore costs no repaint. The point is that the boundary between two
  colours does not stand over the same row of crystal for hours.
- after five minutes the backlight fades to 20 percent.
- after ten minutes the panel goes into sleep mode, which blanks it, stops the
  DC/DC converter and the oscillator, and drains the charge off the glass.
  Frame memory survives it, so the picture is still there and still right when
  the panel comes back.

Whoever draws calls `gc9a01a_care_touch()` before each update. That resets the
clock, undoes the nudge so drawing coordinates land where they are expected, and
wakes and relights a sleeping panel, so the drawing code never has to know any
of this happened. Where a layout does have to sit still for hours, the datasheet
asks for mid grey and block fills rather than hard lines, and for the colours
either side of a long lived border to sit symmetrically around mid grey;
`GC9A01A_GREY_MID` is there for that.

Recovery is the other half of the advice: black on a powered panel for four to
six hours, and quicker if the panel is warm. `display_soak <minutes>` does
that. Deliberately sleep mode is *not* used for a soak, so that the crystal is
actively driven to its relaxed state rather than just left unpowered.

### Attention sounds

Neither tune fetches the dog, who is old and unmoved by Billy Joel but comes
straight over for a hand clap. Three sounds shaped like a clap rather than like
a tune sit alongside the tunes in `melodies.c`: `clap`, a burst that drops
in pitch fast enough to read as a thwack, played in an uneven two-then-three
pattern; `squeak`, a squeaky toy run up and back down twice; and `whistle`,
the rising two-tone recall whistle. All three stay between 1 and 2.6 kHz, which
clears room noise and this speaker's bass roll-off while staying under the top
of the range, that being the part an ageing dog loses first.

`whoop` is the fourth, and the odd one out: the slow whoop of a fire alarm,
which is a smooth sweep rather than a run of bursts. A real sounder sweeps
500 Hz to 1200 Hz over three and a half seconds; this keeps the shape and the
timing but carries it an octave up into the band the other three use, for the
same reasons. Putting 500 and 1200 back gives the textbook tone.

The sweep is why `melody_note_t` carries a `sweep_to_hz`: a note glides to
that frequency across its own length instead of holding one pitch. Ladders of
short notes cannot stand in for it, because the driver gives every note its own
attack and release, so each rung lands as a separate pulse. That pulsing is
wanted in the first three and would wreck the whoop.

`whoop` is the one a dispensed treat plays, ten times over, which is where
`TREAT_MELODY` and `TREAT_MELODY_TIMES` in `main/melodies.h` now point.
The other three are there to be tried from the console with `play 2 3 60` and
the like, and either of the two tunes can have the job back by putting its name
in those same two lines.

Volume is the other lever, and the board has little of it left. The amplifier
runs from the 3.3 V rail with its gain strapped to 6 dB, at which a full volume
sine already swings very nearly rail to rail: about 1.3 W into the 4 ohm
speaker, and no setting of `volume_pct` goes past it. What the driver can
still do is overdrive the sine and clip it back to the same peak, so that the
wave spends longer at the rail. `max98357a_set_drive()` takes that as a
percentage: 100 is the pure sine, and by 1000 the wave is close to square,
which is about twice the power from the same rail. The clipping also adds odd
harmonics above each note, which lifts the lower notes into the band where a
22 mm speaker does better, at the price of a buzzier tone.

`drive <100-1000>` on the console changes it until the next reboot, so the
two can be compared back to back: `drive 100`, `play 5 1 100`, then
`drive 400` and the same again. `MELODY_DRIVE_PCT` in `main/melodies.h`
is what the board boots with, and stays at 100 until one of the others has
earned the job.

### Attention light

The melody on its own does not fetch the dog, so a dispensed treat also lights
the room. The light is a harness rather than part of the board: two Cree XM-L2
emitters on star boards, in series off the +9V rail and switched by a logic
level MOSFET whose gate is driven from IO35 on J4 pin 1. It starts at the same moment as
the treat tune, wherever the dispense came from — the schedule, the phone or
`next` on the console — and runs for five minutes (`BEACON_DURATION_MS` in
`main.c`), starting over if another treat goes out meanwhile. Homing and
retreating turn the drum but feed nobody, so they leave it dark.

Any command cuts it short. The light and the tune are a call, and a command
means somebody is already at the dispenser, so every move made through
`dispenser_move()` or `dispenser_go_to_slot()` stops the melody and takes
the light down before the drum turns — whether that command is another treat or
a plain `home`.

A move asked for by hand then ends in two flashes instead of the pattern
(`beacon_blink()`, 120 ms on and 140 ms off, `BEACON_ACK_FLASHES` in
`main.c`). Enough to see the button land from across the room, and nothing
the dog can learn to come for: he is meant to come for treats, not for the drum
being shuffled about. What tells the two apart is the chime. A caller that
brings its own is announcing the move itself and is standing there to hear it —
the console and every button in the app but `Dispense a treat` — while the
schedule and `dispenser_advance()` bring none and get the drum's own treat
tune, and with it the five minutes of light.

That is one observer's worth of wiring.
`dispenser_set_attention_observer()` is told to attract when such a treat
lands, to acknowledge when any other move finishes, and to stand down as the
next move starts; `main.c` turns the three into `beacon_start()`,
`beacon_blink()` and `beacon_stop()`.

The pattern (`components/beacon`) is written for a dog rather than a person.
Attention comes from contrast and onset, so it snaps to full in 200 ms, holds
for most of a second, and then flashes for the rest of the five minutes, fading
out over the last second. It used to give the flashing up after a few seconds
and settle into a slow breathe, which is about when the dog stopped looking, so
the flashing is now the whole of it.

The flashing is irregular by construction, five minutes being far too long to
hold anyone's attention with a rhythm. Time is cut into 900 ms slots, and each
slot's number, mixed with a seed taken when the pattern starts, decides how
many flashes that slot holds (one to three), how long each is (60 to 130 ms),
how far apart they sit (70 to 150 ms) and where in the slot the burst falls. So
no two slots look alike, and no two dispenses flash the same way either. It
stays a pure function of the elapsed time for all that: nothing accumulates,
and restarting the pattern is still only moving the start time.

Levels are perceptual: the duty written to the pin is the 2.2th power of the
level, so a half-brightness step looks half as bright rather than nearly full.
PWM is 12 bit at 10 kHz on LEDC timer 2 / channel 3, clear of the motor
(timer 0, channels 0 and 1) and the backlight (timer 1, channel 2). IO35 to
IO37 are the octal PSRAM pins on the R8 modules; on this N16 part they are
free, and none of them is a strapping pin.

The harness, in Altronics parts (the emitters come from elsewhere):

```
+9V (CP1 +) --[ 2R7 5W, R0316 ]-- LED1 A>K -- LED2 A>K -- drain
J4.1 (IO35) --[ 100R, R7534 ]-- gate     Z1123 (MTP3055VL / NTP18N06LG, TO-220)
                  [ 100k, R7606 ] gate to source
                                          source -- GND (CP1 -)
```

The switch has to be a logic level MOSFET, one whose threshold is below 2 V
so that the 3.3 V pin turns it fully on. Altronics' Z1123 is that part (the
listing says MTP3055VL, the page says the part supplied is an NTP18N06LG;
both are logic level and either does). Jaycar has none: their IRF540N,
STP16NF06 and IRF1405 all want a 10 V gate, and a Darlington in their place
would drop over a volt and leave a series pair with almost no headroom. The
100R keeps the pin's charging current into the gate to a few tens of mA and
takes the edge off the wiring; the 100k holds the gate down while IO35 floats
through reset, without which the LEDs flash at every boot.

With 9 - 2 x 3.1 - 0.1 = 2.7 V across the ballast, 2R7 lands the pair at
about 1 A and roughly 1600 lm; the rail's 5 per cent tolerance moves that
between 0.83 and 1.17 A, all of it well inside the emitters' 3 A rating. 2R2
(R0315) gives about 1.2 A for a little more, 3R3 (R0317) about 0.8 A for a
little less. Two emitters in series need the full 9 V: should the supply fall
back to 5 V they stay dark, which `+9V_SENSE` can tell the firmware.

At 1 A each emitter dissipates about 3 W, the ballast 2.7 W and the MOSFET a
few tens of milliwatts, so the transistor needs no heatsink (H0630, a micro U,
is cheap insurance in a closed box). The pattern averages roughly a third of
that over its five minutes, so the 5 W resistor is comfortable; the star
boards are not, on their own, and want bonding to something with mass and a
diffuser in front of them. Take the light's +9V and return from CP1's
terminals rather than from J4, so the switched ampere never runs through the
signal header; J4 supplies only the gate drive. The light draws about 9 W from
the supply at its peak, so do not overlap it with the motor's start on a
9V/2A brick: the firmware starts the light after the drum has stopped, which
is already the right order.

`light [<seconds>]` runs the pattern from the console, `light 0` fades it
out, and `light_level <0-100>` holds a steady brightness for checking the
wiring and measuring the current.

### Serial console

The firmware starts a console REPL on UART0. Available commands:

- `speed <0-100>` — set the motor speed in percent (0 lets the motor coast)
- `direction <0|1>` — set the rotation direction (0 = forward, 1 = reverse)
- `stop` — stop the motor (coast)
- `brake` — actively brake the motor
- `play <melody> <times> <0-100>` — play a melody a number of times at the
  given volume (melody 0 = For the Longest Time, melody 1 = tada, melody 2 =
  clap, melody 3 = squeak, melody 4 = whistle, melody 5 = slow whoop)
- `quiet` — stop melody playback
- `drive [100-1000]` — show or set how hard melodies are overdriven, until
  the next reboot (100 = pure sine, 1000 = nearly square and loudest)
- `time_set <YYYY-MM-DD> <HH:MM:SS>` — set the RTC date and time
- `time_get` — show the RTC date and time
- `i2c_scan` — probe every 7-bit address on the I2C bus
- `pd_status` — show the CH224A protocol status and available current
- `pd_dump` — read every documented CH224A register
- `pd_read <reg>` — read a single CH224A register
- `pd_voltage <gear>` — request a USB-PD voltage gear (0 = 5V, 1 = 9V; higher
  gears are refused because the board cannot take them)
- `supply` — show the +9V rail voltage
- `supply_calibrate <mV>` — trim the rail voltage gain against a meter reading
- `supply_range [<under mV> <over mV> [<hyst mV>]]` — show or set the
  acceptable rail voltage window
- `status` — show the current speed, direction and playback state
- `home` — turn the drum until it parks on the home magnet
- `next` — turn the drum on to the next magnet
- `dispense_speed [<1-100>]` — show or set the speed `home` and
  `next` drive at
- `schedule` — show the automatic dispensing times and the one the RTC
  alarm is armed for
- `ble` — show the state of the phone link and the pairing window
- `ble_pair` — re-open the pairing window so another phone can bond
- `ble_forget` — delete every stored bond
- `display` — show the panel state and what the screen care policy is doing
- `display_test` — draw a test pattern, for checking the wiring and orientation
- `display_fill <color>` — fill the panel with a named colour or an RGB565 value
- `display_backlight [<pct> [<ms>]]` — show or set the backlight duty cycle,
  optionally ramping to it
- `display_rotation <0-3>` — rotate the panel by quarter turns
- `display_soak <minutes>` — hold the panel on black to unwind image sticking
- `screen` — repaint the clock face and take the panel back from a test pattern
- `dog [<seconds>]` — put the dog up on the panel, as a dispensed treat does
- `light [<seconds>]` — run the attention light pattern, as a dispensed treat
  does (default 300 s, 0 fades it out)
- `light_level <0-100>` — hold the attention light at a steady brightness
- `help` — list all commands
