# Credits and exclusions

[Home](Home.md)

## Third-party work this builds on

| What | From | Licence | Use |
|---|---|---|---|
| Converting `lsd.jxe` to a jar | [luka-dev/jxe2jar](https://github.com/luka-dev/jxe2jar) | See its repository | Build input (your own HMI image) |
| QNX 6.5 ARM toolchain | [luka-dev/qnx65-armv7-toolchain](https://github.com/luka-dev/qnx65-armv7-toolchain) | See its repository | Builds `ttvlive` |
| ASM 9.7 | [ow2 ASM](https://asm.ow2.io/) | BSD-3-Clause | Build tool: patches the two stock methods, verifies |
| OpenHaldex-S3 | [dandwyer/OpenHaldex-S3](https://github.com/dandwyer/OpenHaldex-S3), my fork [Tristar10/OpenHaldex-S3](https://github.com/Tristar10/OpenHaldex-S3) | See its repository | The board firmware that sends the data; not in this repository |

All code in this repository is my own. The idea of changing stock HMI classes from a jar in the HMI's
jar folder comes from the CarPlay AltScreen projects
([aberbic](https://github.com/aberbic/Audi-MHI2-Virtual-Cockpit-Altscreen-CarPlay-AndroidAuto) and
the work it credits); none of their code is here.

## Never committed

- Firmware and any stock Audi/Harman file.
- Converted HMI jars, and `tt-dash.jar` (it contains patched stock classes).
- `car.ttv` (fonts and pictures cut from the car's own screen) and the reference frames it is made from.
- Car photos with real map areas or locations.

The build uses your own firmware copy.
