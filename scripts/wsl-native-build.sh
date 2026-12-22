#!/bin/sh
# Builds the dashboard's native programs for the head unit (QNX 6.5 armle-v7) in WSL with docker.
# Run as root in WSL:  wsl -d Ubuntu-24.04 -u root sh <path>/scripts/wsl-native-build.sh <step>
#   tools    docker and binutils (once)
#   image    the GCC 4.9 toolchain image from luka-dev/qnx65-armv7-toolchain (once, long;
#            set TOOLCHAIN to your checkout of it)
#   gauges   ttvlive and ttlink into gauges/headunit/out/
set -eu
STEP=${1:-}
REPO=$(cd "$(dirname "$0")/.." && pwd)
IMG=qnx65-armv7-toolchain:4.9
TAG=mhi2-qnx65-armv7-public:4.9
GCC=arm-unknown-nto-qnx6.5.0eabi-gcc

case "$STEP" in
tools)
    apt-get update
    apt-get install -y --no-install-recommends docker.io ca-certificates file binutils
    # WSL with systemd starts dockerd itself; without it, start it by hand.
    (systemctl enable --now docker 2>/dev/null) || (pgrep dockerd >/dev/null || (dockerd >/var/log/dockerd.log 2>&1 &))
    sleep 3
    docker version
    ;;
image)
    test -n "${TOOLCHAIN:-}" || { echo 'Set TOOLCHAIN=/mnt/c/.../qnx65-armv7-toolchain'; exit 2; }
    cd "$TOOLCHAIN"
    sh host-scripts/qnx-run.sh build 4.9
    docker tag "$IMG" "$TAG"
    docker run --rm "$TAG" $GCC --version | head -1
    ;;
gauges)
    # Built in a copy under /root: docker volumes on /mnt/c are slow and keep Windows line endings.
    W=/root/tt-dash-build
    rm -rf "$W"; mkdir -p "$W"
    cp "$REPO/gauges/headunit/ttvlive.c" "$REPO/gauges/headunit/ttview.c" "$REPO/gauges/headunit/ttvstart.h" "$REPO/gauges/headunit/ttlink.c" "$W/"
    docker run --rm -v "$W:/w" -w /w "$TAG" sh -c "
        $GCC -O2 -std=gnu99 -Wall -Wextra -Wno-unused-function -mfloat-abi=softfp ttvlive.c -lsocket -lm -o ttvlive &&
        $GCC -O2 -std=gnu99 -mfloat-abi=softfp ttlink.c -lsocket -o ttlink"
    mkdir -p "$REPO/gauges/headunit/out"
    cp "$W/ttvlive" "$W/ttlink" "$REPO/gauges/headunit/out/"
    sha256sum "$REPO/gauges/headunit/out/ttvlive" "$REPO/gauges/headunit/out/ttlink"
    ;;
*)
    echo 'usage: wsl-native-build.sh tools | image | gauges'; exit 2;;
esac
