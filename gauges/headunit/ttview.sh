#!/bin/sh
# ttview.sh (ttview6): the whole telemetry view drawn by ttvlive on layer 61, under the HMI layer.
#   sh /mnt/app/root/tt/view/ttview.sh [SECONDS] [under|over|hold] [hide|keep|freeze|auto]
#                                                                      default 120 s, 0 = until Ctrl-C
#   sh /mnt/app/root/tt/view/ttview.sh off | on                        fast view off / by itself again
# From tele63 the jar starts ttvlive itself while telemetry is on (TeleAuto; /mnt/app/root/tt/tele-fast).
# This script is then only for tests: it takes over, and after it ends the jar goes on by itself.
# Needs ttvlive and car.ttv next to this script and the tele61 jar or later. The telemetry view has to be on.
#   under  (default) the HMI's own pop-ups stay on top
#   over   ttvlive on top of the HMI layer (as the rev strip overlay ran)
#   hold   as under, but stays in our own layer list (for comparing, pop-ups may drop it)
# The third word: what the stock map behind the view does (tele62 jar, only with under):
#   hide    (default) switched off as when the map tab is left; 98 % of the frames drawn on the road
#   keep    goes on drawing, as before tele62: about half of the frames
#   freeze  its picture stands still; no better than keep (car, 2026-12-16)
#   auto    takes turns every 60 s: as before, hide, as before, freeze; log /tmp/tt-map-rest.log
# The first call after an MMI start starts ttvlive, which then stays until the MMI restarts. This
# script only writes and removes its order, /tmp/tt-view-go. NEVER kill ttvlive: closing its window
# while the display manager still has it is what took the MMI down (tele60, tele61).
# At the end (or Ctrl-C) the jar draws the view itself again and puts the layer lists back, in about 5 s.
export LD_LIBRARY_PATH=/eso/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib
export IPL_CONFIG_DIR=/etc/eso/production
T=${TTVIEW_TMP:-/tmp}
H=$(dirname "$0")
B=$H/ttvlive
GO=$T/tt-view-go
FLAG=$T/tt-ovl-view
LOG=$T/ttvlive.log
SEC=${1:-120}
MODE=${2:-under}
REST=${3:-hide}
if test "$SEC" = off; then
    echo > $T/tt-fast-off
    rm -f $GO
    echo "ttview.sh: off until \"ttview.sh on\" or the next MMI start; the jar takes the view back within about 5 s"
    exit 0
fi
if test "$SEC" = on; then
    rm -f $T/tt-fast-off
    test -f "$H/../tele-fast" && echo "ttview.sh: the jar starts the fast view while telemetry is on" || echo "ttview.sh: no $H/../tele-fast, so nothing starts by itself"
    exit 0
fi
case "$SEC" in *[!0-9]*) echo "ttview.sh [SECONDS|off|on] [under|over|hold] [hide|keep|freeze|auto]"; exit 2;; esac
case "$REST" in hide|keep|freeze|auto) ;; *) echo "ttview.sh [SECONDS|off|on] [under|over|hold] [hide|keep|freeze|auto]"; exit 2;; esac
case "$MODE" in under|over|hold) ;; *) echo "ttview.sh [SECONDS|off|on] [under|over|hold] [hide|keep|freeze|auto]"; exit 2;; esac
if test -f $T/tt-ovl-strip; then echo "ttview.sh: the rev strip overlay runs (ttovl.sh), stop it first"; exit 1; fi
test -f "$H/car.ttv" || { echo "ttview.sh: no $H/car.ttv"; exit 1; }
if pidin ar 2>/dev/null | grep '[t]tvlive -t' > /dev/null; then
    echo "ttview.sh: an OLD ttvlive (tele60/61) still hangs in memory. Not touching it: restart the MMI first."
    exit 1
fi
lines() { n=0; test -f $LOG && n=$(wc -l < $LOG); echo $((n + 0)); }
at=$(lines)
more() {
    to=$(lines)
    test $to -gt $at && sed -n "$((at + 1)),${to}p" $LOG
    at=$to
}
if ! pidin ar 2>/dev/null | grep '[t]tvlive -p' > /dev/null; then
    rm -f $GO $FLAG
    # /mnt/app is read-only, so a missing exec bit cannot be set there: run a copy from /tmp instead.
    if ! test -x "$B"; then
        cp "$B" $T/ttvlive && chmod +x $T/ttvlive && B=$T/ttvlive || { echo "ttview.sh: cannot run $H/ttvlive"; exit 1; }
        echo "ttview.sh: running $T/ttvlive (the flash copy is not executable)"
    fi
    "$B" -p "$H/car.ttv" -a /mnt/app/root/tt < /dev/null > /dev/null 2>&1 &
fi
ended=0
echo "$REST" > $T/tt-map-rest
trap 'ended=1' INT TERM HUP
echo "$SEC $MODE $$" > $GO
n=0
while ! test -f $FLAG && test $ended = 0 && test $n -lt 15; do sleep 1; n=$((n + 1)); done
more
if ! test -f $FLAG && test $ended = 0; then
    rm -f $GO
    trap - INT TERM HUP
    echo "ttview.sh: ttvlive did not answer in 15 s. Do not kill it; save $LOG and restart the MMI."
    exit 1
fi
# until Ctrl-C, the time is over (ttvlive removes the order) or another ttview.sh took over
while test $ended = 0 && grep " $$\$" $GO > /dev/null 2>&1; do
    sleep 1
    more
done
trap '' INT TERM HUP
if test -f $GO && ! grep " $$\$" $GO > /dev/null 2>&1; then
    echo "ttview.sh: another ttview.sh took over"
    exit 0
fi
rm -f $GO
echo "ttview.sh: stopping, wait 6 s"
sleep 6
more
grep "tele nat\|layers:\|tele map" $T/tt-dash.log 2>/dev/null | tail -6
echo "ttview.sh: done"
