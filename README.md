# Audi TT custom dashboard

A live telemetry dashboard on the Audi TT 8S Virtual Cockpit: rpm, shift lights, boost, temperatures
and the Haldex (AWD) state, drawn in the cockpit's map area from data sent by two ESP32 boards in the car.

Target: **MHI2_US_AU43x_P5180 / MU1462**, Nvidia Tegra MHI2, QNX 6.5. Built and tested on one US TT.

> **Works on one car.** It modifies the head unit's software. Do not install it on other firmware.
> You need root SSH access, a parked car and stable power.

## How it works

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

## Where to read more

- [Telemetry wiki page](wiki/Telemetry.md): protocol, channels, every version and car test.
- [Build and test](wiki/Build-and-test.md), [Credits](wiki/Credits.md).

## History

This repository holds only my own work. It was cut out of the telemetry branch of
[audi-tt-8s-altscreen](https://github.com/Tristar10/audi-tt-8s-altscreen), my CarPlay port for the TT
(which began as a fork of [aberbic's AltScreen](https://github.com/aberbic/Audi-MHI2-Virtual-Cockpit-Altscreen-CarPlay-AndroidAuto)),
keeping only the TT folder and its commits. Since 2026-12-17 it builds a dashboard-only jar: no CarPlay
code. On a car with my CarPlay port, the CarPlay port's own jar carries the dashboard instead (both
arrange the cockpit's picture layers, so only one of them may be installed).

## Licence

GPL-3.0 (see LICENSE and [Credits](wiki/Credits.md)). No firmware, stock Audi/Harman files, built jars,
fonts extracted from the car or third-party pictures are included; the build uses your own firmware copy.
