# Audi TT custom dashboard wiki

A live telemetry dashboard on the Audi TT 8S Virtual Cockpit (MHI2_US_AU43x_P5180, MU1462): data
from two ESP32 boards in the car (OpenHaldex and a powertrain board), drawn in the cockpit's map area.
Everything marked "works" was checked on one car (US TT, MU1462).

## Pages

- [Telemetry](Telemetry.md): the protocol, the channels, the layouts, every version and every car test,
  dead ends included, with the car photos and renders of each version
- [Design ideas and philosophy](Design.md): what the dashboard tries to be, and the rules behind it
- [Build and test](Build-and-test.md): building the jar and the native view, installing, logs
- [Cockpit drawing](Cockpit-drawing.md): drawing our own nodes with the EAL, and its traps
- [HMI patching](HMI-patching.md): how a jar changes stock HMI classes, and the rules learned on the car
- [Credits and exclusions](Credits.md): third-party work, what is never committed
- [Working with Claude](Working-with-Claude.md): how this was built with Claude Code

Cockpit drawing and HMI patching were written for the CarPlay port this project grew out of; the
rules in them hold for the dashboard too.

## Related repositories

- Boards: [OpenHaldex-S3](https://github.com/Tristar10/OpenHaldex-S3) (Haldex controller, ESP32-S3) and
  [mqbtelemetryreader](https://github.com/Tristar10/mqbtelemetryreader) (the engine board `TT-Engine`, MQB telemetry, ESP32-S3)
- CarPlay port: [audi-tt-8s-altscreen](https://github.com/Tristar10/audi-tt-8s-altscreen), from my forks of
  [aberbic's AltScreen](https://github.com/Tristar10/Audi-MHI2-Virtual-Cockpit-Altscreen-CarPlay-AndroidAuto) and
  [joeyQuery's MHI2-altScreen](https://github.com/Tristar10/MHI2-altScreen)
- Simulator: [audi-tt-8s-MHI2-drawing-sim](https://github.com/Tristar10/audi-tt-8s-MHI2-drawing-sim)

## Status (2026-12-26)

| Part | State |
|---|---|
| Boards to MMI over the hotspot (UDP 49162, TTG1 frames, TTA1 acks) | Works, about 46 frames/s with OpenHaldex's Bluetooth silent |
| Fast native view (ttvlive, displayable 61) started by the jar | Works on the road: 99.8 % of arriving frames drawn, 11-13 ms |
| Haldex pop-up (presets, mode, lock from the wheel) | Works |
| Start animation, fade-out, mute twice as a toggle (tele65-71) | Works in the car (tele71, 2026-12-24); frame rate not measured since tele64 |
| Shift buzzer | Works, with short gaps between clips; not fixed |
| Dashboard-only jar (`tt-dash.jar`, no CarPlay code) | Built and checked on the PC; the test car runs the same dashboard code in the CarPlay port's jar |
| Missing letters in the native view's font pack at some sizes | Known, not fixed |
