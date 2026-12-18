# Build and test

[Home](Home.md)

## The jar (`tt-dash.jar`)

```bash
STOCK_JAR=... ASM_DIR=... JAVA_LIB=... JDK_BIN=... bash hmi/tools/build.sh <tag> <outdir>
```

Steps: javac (`--release 8`) of `hmi/src`; `PatchDash` puts one call at the start of two stock
methods and rewrites our classes to the stock class version 46; `VerifyDash` (ASM verifier) checks
every class in the jar against the stock HMI; `checklib.py` checks every `java.*` call against the
car's Java 1.4 class library; `mkjar.py` writes a deterministic jar (same input, same sha256).

| Stock method (class version 46) | Our call | Why |
|---|---|---|
| `DisplayManagerEvo.setupKDKBackground(IZ)V` | `TeleBoot.skin(skin)` | Runs once at MMI start: starts the dashboard and the layer-list thread |
| static `AnimationMIB2HighSport.setViewSize(eal, layout, small)` | `TeleBoot.stage(eal, small)` | The cockpit's drawing manager and large/small view |

Both only look; the stock body always runs. Version-49 stock classes are never overridden (that
stopped navigation from starting on the car, see [HMI patching](HMI-patching.md)).

Inputs, all from your own copies, none in this repository:
- `STOCK_JAR`: the HMI image `lsd.jxe` converted to a jar ([jxe2jar](https://github.com/luka-dev/jxe2jar)).
- `ASM_DIR`: asm, asm-tree, asm-analysis and asm-util 9.7.
- `JAVA_LIB`: the car's `java/*` class library as `.class` files (`scripts/ifsx.py`,
  `scripts/qnx6x.py` and `scripts/unlzo1z.py` extract files from the firmware images).

The jar contains patched stock classes, so it is never committed.

On the car it goes to `/mnt/app/eso/hmi/lsd/jars/tt-dash.jar`; the HMI loads every jar in that
folder at start. Never next to the CarPlay port's `tt-zoom.jar`: that jar carries the dashboard
too, and both arrange the cockpit's layer lists.

## The native view (`ttvlive`)

C for QNX 6.5 armle-v7, built with the GCC 4.9 toolchain image from
[luka-dev/qnx65-armv7-toolchain](https://github.com/luka-dev/qnx65-armv7-toolchain) in WSL:
`scripts/wsl-native-build.sh tools`, `image` (once, long), then `gauges` (builds `ttvlive` and
`ttlink` into `gauges/headunit/out/`). Run as root in WSL:
`wsl -d Ubuntu-24.04 -u root sh <path>/scripts/wsl-native-build.sh <step>`.
The build is reproducible: the current source gives the same `ttvlive` as the one on the car
(sha256 4ccb07fb...).

`ttvlive` draws from a pack, `car.ttv` (the car's own fonts and pictures, cut from reference frames
taken on the car with `gauges/headunit/ttref.sh` and packed with `gauges/tools/sim/local/tt/ViewPack.java`).
It is made from your own car, never committed. On the car: `/mnt/app/root/tt/view/` holds `ttvlive`,
`car.ttv` and `ttview.sh`; `/mnt/app/root/tt/tele-fast` makes the jar start `ttvlive` by itself.

PC checks: `gcc -DPCTEST ttvlive.c -o ttvlive-pc -lm -ldl` draws into files with Mesa (no window);
`gauges/tools/sim` is the simulator, compiled against the jar's own `TeleLayout`, `TeleStrip` and
`TeleIcons`, so it shows the car's look (the older `TelePreview` does not).

## Logs

| File | Contents |
|---|---|
| `/tmp/tt-dash.log` | The jar: start, layer lists, link, frame statistics every 10 s (256 KB, then `.1`) |
| `/tmp/ttvlive.log` | The native view |

`/tmp` on the car is flat (no folders) and wiped at power-off: copy the logs off before.

## SSH

```bash
ssh root@<car> -o HostKeyAlgorithms=+ssh-rsa -o PubkeyAcceptedAlgorithms=+ssh-rsa
```

scp also needs `-O`.
