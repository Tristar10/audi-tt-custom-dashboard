# Audi TT custom dashboard wiki

A live telemetry dashboard on the Audi TT 8S Virtual Cockpit (MHI2_US_AU43x_P5180, MU1462): data
from two ESP32 boards in the car (OpenHaldex and a powertrain board), drawn in the cockpit's map area.
Everything marked "works" was checked on one car (US TT, MU1462).

## Pages

- [Telemetry](Telemetry.md): the protocol, the channels, the layouts, every version and every car test,
  dead ends included
- [Build and test](Build-and-test.md): building the jar and the native view, installing, logs
- [Cockpit drawing](Cockpit-drawing.md): drawing our own nodes with the EAL, and its traps
- [HMI patching](HMI-patching.md): how a jar changes stock HMI classes, and the rules learned on the car
- [Credits and exclusions](Credits.md): third-party work, what is never committed
- [Working with Claude](Working-with-Claude.md): how this was built with Claude Code

Cockpit drawing and HMI patching were written for the CarPlay port this project grew out of; the
rules in them hold for the dashboard too.

## Status (2026-12-17)

| Part | State |
|---|---|
| Boards to MMI over the hotspot (UDP 49162, TTG1 frames, TTA1 acks) | Works, about 46 frames/s with OpenHaldex's Bluetooth silent |
| Fast native view (ttvlive, displayable 61) started by the jar | Works on the road: 99.8 % of arriving frames drawn, 11-13 ms |
| Haldex pop-up (presets, mode, lock from the wheel) | Works |
| Dashboard-only jar (`tt-dash.jar`, no CarPlay code) | Built and checked on the PC; the test car runs the same dashboard code in the CarPlay port's jar |
| Missing letters in the native view's font pack at some sizes | Known, not fixed |
