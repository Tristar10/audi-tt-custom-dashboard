#!/bin/sh
# ttview.sh (tele60): the whole telemetry view drawn by ttvlive on layer 61, under the HMI layer.
#   sh /mnt/app/root/tt/view/ttview.sh [SECONDS] [under|over|hold]     default 120 s, 0 = until Ctrl-C
# Needs ttvlive and car.ttv next to this script and the tele60 jar. The telemetry view has to be on.
#   under  (default) the HMI's own pop-ups stay on top
#   over   ttvlive on top of the HMI layer (as the rev strip overlay ran)
#   hold   as under, but stays in our own layer list; only if "under" shows the stock map instead
# ttvlive makes /tmp/tt-ovl-view once its window is up. The jar then sends it every layout, puts 61
# in the cockpit's map lists in place of the map and hides its own view. At the end (or Ctrl-C, or if
# ttvlive dies) the jar draws the view itself again and puts the lists back, within about 5 s.
export LD_LIBRARY_PATH=/eso/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib
export IPL_CONFIG_DIR=/etc/eso/production
H=$(dirname "$0")
B=$H/ttvlive
FLAG=/tmp/tt-ovl-view
SEC=${1:-120}
MODE=${2:-under}
case "$MODE" in under|over|hold) ;; *) echo "ttview.sh [SECONDS] [under|over|hold]"; exit 2;; esac
if test -f /tmp/tt-ovl-strip; then echo "ttview.sh: the rev strip overlay runs (ttovl.sh), stop it first"; exit 1; fi
test -f "$H/car.ttv" || { echo "ttview.sh: no $H/car.ttv"; exit 1; }
# /mnt/app is read-only, so a missing exec bit cannot be set there: run a copy from /tmp instead.
if ! test -x "$B"; then
    cp "$B" /tmp/ttvlive && chmod +x /tmp/ttvlive && B=/tmp/ttvlive || { echo "ttview.sh: cannot run $H/ttvlive"; exit 1; }
    echo "ttview.sh: running /tmp/ttvlive (the flash copy is not executable)"
fi
# ttview2: one left from an ssh window that was closed still holds the port: stop it first
old() { pidin ar 2>/dev/null | grep '[t]tvlive -t' | awk '{print $1}'; }
if test -n "$(old)"; then
    echo "ttview.sh: stopping the ttvlive that still runs"
    for p in $(old); do kill "$p" 2>/dev/null; done
    n=0
    while test -n "$(old)" && test $n -lt 6; do sleep 1; n=$((n + 1)); done
    for p in $(old); do kill -9 "$p" 2>/dev/null; done
fi
rm -f $FLAG
echo "== ttvlive $SEC s, $MODE" >> /tmp/ttvlive.log
"$B" -t "$SEC" -p "$H/car.ttv" -a /mnt/app/root/tt -F $FLAG -M "$MODE" &
P=$!
trap 'kill $P 2>/dev/null' INT TERM HUP
# after 8 s: the head unit's picture of the HMI layer alone, to see what the stock HMI draws over us
(
    sleep 8
    if test -f $FLAG && kill -0 $P 2>/dev/null; then
        rm -f /tmp/tt-view-hmi-$MODE*.png
        echo /tmp/tt-view-hmi-${MODE}x.png > /tmp/tt-shot
    fi
) &
wait $P
wait $P 2>/dev/null
rm -f $FLAG
trap - INT TERM HUP
grep "tele nat\|layers:" /tmp/tt-rgd.log | tail -6
