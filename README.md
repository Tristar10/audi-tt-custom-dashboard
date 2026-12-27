# Audi TT custom dashboard

A live telemetry dashboard on the Audi TT 8S Virtual Cockpit: rpm, shift lights, boost, temperatures
and the Haldex (AWD) state, drawn in the cockpit's map area from data sent by two ESP32 boards in the car.

Target: **MHI2_US_AU43x_P5180 / MU1462**, Nvidia Tegra MHI2, QNX 6.5. Built and tested on one US TT.

<p align="center">
<img src="docs/screens/rev-sweep.png" alt="Classic view: revs rise, shift lights come on, past the shift point everything flashes red">
</p>

> **Works on one car.** It modifies the head unit's software. Do not install it on other firmware.
> You need root SSH access, a parked car and stable power.
>
> **Showcase only, no support.** See [Support](#support) below.

## Background

My TT has an [OpenHaldex](https://github.com/Tristar10/OpenHaldex-S3) controller on the Haldex (AWD)
coupling. The stock Virtual Cockpit has no shift light or shift buzzer, its rev
counter is small for a quick glance, and Haldex presets, modes and lock could only be changed from a
phone app. I wanted all of that directly in the cockpit:

- a **shift buzzer** I can hear without looking,
- a **big, obvious rpm** and **shift lights** in the middle of the cockpit,
- **Haldex control** (presets, mode, lock) from the steering-wheel scroll wheel.

The head unit (MIB2 High) draws the cockpit's map area, so the dashboard takes that area over. The data
comes from small ESP32 boards in the car over the MMI's own Wi-Fi hotspot.

## Screens

Simulator renders of the head unit's picture, made by the same drawing code the car runs (`ttview.c`,
PC build) from layouts the jar produced. On the car the cluster draws its own round dials and top/bottom
bars over this picture.

**On the car** (2026-12-04, tele44, filmed on the phone):

<p>
<img src="wiki/videos/2026-12-04-drive-1.webp" width="49%" alt="Parked, demo rpm sweep: shift lights, colour build-up and flash">
<img src="wiki/videos/2026-12-04-drive-2.webp" width="49%" alt="Parked, live data at idle">
</p>

Left: parked, demo rev sweep through the shift lights. Right: parked, live data at idle.
Silent clips; with sound: [video 1](wiki/videos/2026-12-04-drive-1.mp4), [video 2](wiki/videos/2026-12-04-drive-2.mp4).

**Classic view:** rev strip with shift lights, gear, boost, throttle, brake and five temperatures.

![Classic view, shift lights coming on at 5800 rpm](docs/screens/classic-live.png)
![Classic view past the shift point: everything flashes red](docs/screens/classic-shift.png)

**Haldex page:** front/rear split, lock and target, steering angle, clutch temperature.

![Classic view, Haldex page](docs/screens/classic-haldex.png)

**Launch:** shown while the OpenHaldex launch preset is active; it floats on top of the live page.

![Classic view, launch armed](docs/screens/classic-launch.png)

**Power page:** power and torque against rpm, with the peaks (estimated from the car's own data).

![Classic view, power page](docs/screens/classic-power.png)

**Sport view:** a narrower panel beside the cluster's large centre dial.

<p>
<img src="docs/screens/sport-live.png" width="32%" alt="Sport view, live page">
<img src="docs/screens/sport-shift.png" width="32%" alt="Sport view past the shift point">
<img src="docs/screens/sport-haldex.png" width="32%" alt="Sport view, Haldex page">
</p>

## Design ideas

- **Read it in a glance:** gear, rpm and the shift point are the biggest things, in the middle; colour
  carries the meaning (white, amber, red past the shift point).
- **Hear it, don't look:** a shift buzzer straight into the head unit's audio channel, started early
  by the sound's own delay.
- **Control without a phone:** Haldex presets, mode and lock from the steering wheel.
- **Respect the stock cockpit:** clear of the stock dials, the car's own warnings stay on top, the stock
  map rests behind and comes back at once, new things float on top.
- **Change as little as possible:** two look-only stock hooks, the engine board only listens on the CAN.
- **Real values, shown fast:** no smoothing, a native view, speed measured on the road.
- **Render first:** every look checked in the simulator before a build; parked tests, no street redline pulls.

More in [Design ideas and philosophy](wiki/Design.md).

## How it works

```mermaid
flowchart LR
    CAN[("Car CAN bus")] --> OH["OpenHaldex board<br/>ESP32-S3"]
    CAN --> PT["Engine board TT-Engine<br/>ESP32-S3"]
    OH --> WIFI{{"MMI Wi-Fi hotspot<br/>UDP, ~75 msgs/s"}}
    PT --> WIFI
    WIFI --> JAR
    JAR -. "Haldex preset / mode / lock" .-> OH
    subgraph MMI["MMI head unit (MIB2 High, QNX)"]
        JAR["tt-dash.jar<br/>in the stock Java HMI<br/>layout, wheel keys, shift logic"]
        JAR -- "finished layout<br/>127.0.0.1" --> TTV["ttvlive<br/>native GLES2 view"]
        JAR -- "shift buzzer" --> SND["audio channel"]
    end
    TTV --> COCK["Virtual Cockpit<br/>map area"]
    WHEEL["Steering-wheel<br/>scroll wheel"] --> JAR
```

- **The boards:** OpenHaldex (Haldex controller) and a powertrain board read the car's CAN data and send it
  over the MMI's Wi-Fi hotspot as small UDP datagrams, about 75 per second together.
  Each channel has one owner board.
- **The jar** (`tt-dash.jar`, `hmi/src/local/tt/Tele*.java`): runs inside the MMI's own Java HMI. It
  receives the data, lays out the view (Classic and Sport), handles the wheel pop-up for Haldex presets,
  modes and lock, and hides the stock map while the view shows. It changes only two stock methods, and
  only to look: one tells it the MMI has started, the other which cockpit view (large or small) is up.
- **The fast view** (`gauges/headunit/ttvlive.c`): a native GLES2 program on its own
  display window under the HMI. The jar sends it the finished layout, so frames do not wait for the HMI.
  The jar starts it by itself and takes the view back if it cannot run.

Result on the road (2026-12-17): 45 pictures per second drawn of 46 arriving, 13 ms from arrival to screen.

## Development roadmap

```mermaid
timeline
    title From idea to a smooth dashboard (2026)
    section Link and first view
        Nov 22 : Wi-Fi link and protocol
        Nov 23 : First view in the Java HMI : First road test
    section Features
        Nov 24 : Wheel keys : Sport view : Haldex control and page
        Nov 25 : Clip guides : Launch banner
        Dec 01 : Power page
        Dec 02-03 : Shift buzzer : Shift lights from 5000 rpm
    section Speed
        Dec 04 : Second board, one owner per value
        Dec 05 : Direct audio : Native overlay
        Dec 16 : Whole view native (ttvlive) : Smooth on the road
        Dec 17 : Starts by itself : Own repository
    section Look
        Dec 22-23 : Start animation : Livery scene
        Dec 24 : Works in the car (tele71)
```

Newest first. Each step links to the [Telemetry wiki page](wiki/Telemetry.md), which has the details, logs and
car results. **Structural** marks a change in how the system is built, not only in what it shows.

| Date | Step | What changed |
|---|---|---|
| 2026-12-24 | [tele71: on the latest AltScreen](wiki/Telemetry.md#tele71-the-same-dashboard-on-altscreen-v68-2026-12-24-works-on-the-car) | The same dashboard merged with AltScreen v68 in the test car. Works. |
| 2026-12-24 | [tele69/70: pages and wheel](wiki/Telemetry.md#tele70-the-wheel-works-on-the-dashboard-again-2026-12-24-on-the-car-as-part-of-tele71) | The long animation plays on every page; stray wheel rolls no longer change the page. |
| 2026-12-23 | [tele67/68: animation by gear](wiki/Telemetry.md#tele68-the-cut-off-found-livery-scene-still-background-while-driving-rev-strip-clear-of-the-dials-2026-12-23-on-the-car) | Long animation in P or N, a short outline in gear, a fade-out on closing; the livery scene; the background moves only at standstill. |
| 2026-12-22 | [tele65: start animation](wiki/Telemetry.md#tele65-start-animation-moving-background-mute-twice-2026-12-22-first-seen-on-the-car-with-tele67) | A start animation for Classic and Sport, a moving background, and mute twice as a second toggle. |
| 2026-12-17 | [dash1: own repository](wiki/Telemetry.md#dash1-the-dashboard-only-jar-2026-12-17-pc-checked) | **Structural:** a dashboard-only jar, separate from the CarPlay port. |
| 2026-12-17 | [tele63/64: starts by itself](wiki/Telemetry.md#tele64-in-the-car-2026-12-17-confirmed) | The jar starts the fast view itself; [drive 2](wiki/Telemetry.md#drive-2-on-2026-12-17-tele64-openhaldex-v1165-engine-board-v0136): 99.8 % drawn, wheel pop-up proven. |
| 2026-12-16 | [Smooth on the road](wiki/Telemetry.md#stock-map-off-and-openhaldex-bluetooth-silent-smooth-on-the-road-2026-12-16-car) | Data came in bunches with the [Wi-Fi beacon](wiki/Telemetry.md#data-arrives-in-step-with-the-wi-fi-beacon-2026-12-16-cause-bluetooth-on-the-board) (board Bluetooth) and the [stock map](wiki/Telemetry.md#tele62-the-stock-map-rests-behind-the-view-2026-12-16-car-tested-this-was-the-lost-frames) kept redrawing behind; both fixed: about 47 pictures a second. |
| 2026-12-16 | [ttvlive + tele60](wiki/Telemetry.md#ttvlive--tele60-the-whole-view-native-2026-12-16) | **Structural:** the whole view drawn by `ttvlive` (GLES2); the jar sends it the layout. |
| 2026-12-06 | [Whole view in C](wiki/Telemetry.md#option-b-the-whole-view-in-c-and-tele59-reference-shots-2026-12-06) | **Structural:** decision to draw everything natively; the jar only computes the layout. |
| 2026-12-05 | [Native overlay](wiki/Telemetry.md#native-overlay-step-1-ttovl-2026-12-05) | **Structural:** a native C program draws on its own display window; first the [rev strip](wiki/Telemetry.md#tele57--ovl2-the-rev-strip-on-the-native-overlay-2026-12-06). |
| 2026-12-05 | [tele55: direct sound](wiki/Telemetry.md#tele55-lead-time-and-the-direct-ann2-sound-2026-12-05) | **Structural:** the buzzer goes straight to an NVIDIA audio channel, no audio manager, much less delay. |
| 2026-12-04 | [tele47: one owner per channel](wiki/Telemetry.md#tele47-one-owner-board-per-channel-2026-12-04) | **Structural:** a second board (powertrain) sends the fast engine data; each value has one sender. |
| 2026-12-03 | [tele40: lights and buzzer points](wiki/Telemetry.md#tele40-lights-from-5000-shift-sound-at-6200-drive-select-2026-12-03) | Shift lights from 5000 rpm, buzzer at 6200 (this ringtone version was armed only in Dynamic + Tiptronic). |
| 2026-12-02 | [tele39: shift sound](wiki/Telemetry.md#tele39-shift-sound-2026-12-02) | **Shift buzzer:** my own sound played by the head unit while the lights are red. |
| 2026-12-01 | [tele37: power page](wiki/Telemetry.md#tele37-engine-power-page-2026-12-01) | Live power and torque against rpm, like a dyno sheet. |
| 2026-11-25 | [tele25/26: clip guides, launch](wiki/Telemetry.md#tele25) | Layout fitted to what the cluster leaves visible; [launch banner](wiki/Telemetry.md#tele26). |
| 2026-11-24 | [tele19/20: Haldex page](wiki/Telemetry.md#earlier-tele19) | Front/rear split, lock, steering and clutch temperature on the car's own top-down picture. |
| 2026-11-24 | [tele17/18: Haldex control](wiki/Telemetry.md#earlier-tele17) | Presets, mode and lock from the wheel, as a [pop-up](wiki/Telemetry.md#earlier-tele18) over the view. |
| 2026-11-24 | [tele13-16: Sport view](wiki/Telemetry.md#earlier-tele13-to-tele16) | A second layout for the cockpit's small (Sport) view, beside the large centre dial. |
| 2026-11-24 | [tele12: wheel keys](wiki/Telemetry.md#earlier-tele12) | The steering-wheel scroll wheel drives the view (double press on/off, roll for pages). |
| 2026-11-23 | [tele5/6: first road test](wiki/Telemetry.md#earlier-tele6) | Live data on the road. The screen froze at the limiter; fixed by redrawing less. |
| 2026-11-23 | [tele1: first view](wiki/Telemetry.md#parked-test-tele1) | **Structural:** the view runs inside the MMI's own Java HMI (a jar), drawn in the map area. Parked test with demo values. |
| 2026-11-22 | [Goal and the link](wiki/Telemetry.md#goal-user-2026-11-22) | **Structural:** boards send UDP datagrams over the [MMI's hotspot](wiki/Telemetry.md#which-side-is-the-access-point) with a small [protocol](wiki/Telemetry.md#link-protocol) (frames, acks, commands). |

Next: a gap-free shift buzzer (a resident native player instead of restarting one per clip), and a fuller
font pack for the native view.

## Related repositories

| Repository | What it is |
|---|---|
| [Tristar10/OpenHaldex-S3](https://github.com/Tristar10/OpenHaldex-S3) | ESP32-S3 Haldex controller firmware (my fork of [dandwyer/OpenHaldex-S3](https://github.com/dandwyer/OpenHaldex-S3)); its `mmi-link` / `one-board-ble` work sends the Haldex data to the MMI and takes the wheel commands |
| [Tristar10/mqbtelemetryreader](https://github.com/Tristar10/mqbtelemetryreader) | The engine board (`TT-Engine`, MQB telemetry reader; ESP32-S3, LilyGo T-2CAN): reads the powertrain CAN and sends the fast engine data (rpm, pedal, gear, boost, temperatures) |
| [Tristar10/audi-tt-8s-altscreen](https://github.com/Tristar10/audi-tt-8s-altscreen) | My CarPlay (AltScreen) port for the TT; its jar carries this dashboard on my car |
| [Tristar10/Audi-MHI2-Virtual-Cockpit-Altscreen-CarPlay-AndroidAuto](https://github.com/Tristar10/Audi-MHI2-Virtual-Cockpit-Altscreen-CarPlay-AndroidAuto) | My fork of [aberbic's AltScreen](https://github.com/aberbic/Audi-MHI2-Virtual-Cockpit-Altscreen-CarPlay-AndroidAuto), where the CarPlay port started |
| [Tristar10/MHI2-altScreen](https://github.com/Tristar10/MHI2-altScreen) | My fork of [joeyQuery/MHI2-altScreen](https://github.com/joeyQuery/MHI2-altScreen) |
| [Tristar10/audi-tt-8s-MHI2-drawing-sim](https://github.com/Tristar10/audi-tt-8s-MHI2-drawing-sim) | Simulator to see how drawings look before testing them on the car |

## Where to read more

- [Telemetry wiki page](wiki/Telemetry.md): protocol, channels, every version and car test, with the car photos of each.
- [Build and test](wiki/Build-and-test.md), [Credits](wiki/Credits.md).

## History

This repository holds only my own work. It was cut out of the telemetry branch of
[audi-tt-8s-altscreen](https://github.com/Tristar10/audi-tt-8s-altscreen), my CarPlay port for the TT
(which began as a fork of [aberbic's AltScreen](https://github.com/aberbic/Audi-MHI2-Virtual-Cockpit-Altscreen-CarPlay-AndroidAuto)),
keeping only the TT folder and its commits. Since 2026-12-17 it builds a dashboard-only jar: no CarPlay
code. On a car with my CarPlay port, the CarPlay port's own jar carries the dashboard instead (both
arrange the cockpit's picture layers, so only one of them may be installed).

## Support

This is a showcase of my own project. It is big, and I don't have the time to teach people how to set it
up or use it, so I don't offer support, answer setup questions or take feature requests. You are free to
read and use the code under the licence below.

The exception is someone who is genuinely interested and willing to do the work: if you have bought the
two LilyGo T-2CAN boards and can show me you are working to make it run on your car, get in touch and
I will help where I can.

## Licence

GPL-3.0 (see LICENSE and [Credits](wiki/Credits.md)). No firmware, stock Audi/Harman files, built jars,
fonts extracted from the car or third-party pictures are included; the build uses your own firmware copy.
