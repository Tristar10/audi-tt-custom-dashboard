#!/bin/sh
# ttovl.sh (ovl2): the rev strip drawn by ttovl on displayable 61, on top of the telemetry view.
#   sh /tmp/ttovl.sh [SECONDS] [more ttovl options, e.g. -r or -L 16]     default 120 s
# Needs ttovl and ovl-strip.rgba next to this script, the tele57 jar and the demo sweep
# (sh tt.sh tele demo sweep): ttovl draws the same sweep on the same clock.
# Puts 61 on top of the HMI (16) and the map (19) in test layer list 905, then makes
# /tmp/tt-ovl-strip: the jar leaves out its own lit strip, edge and dark numbers, its shadows and the
# HMI rest pause while it exists. At the end (or Ctrl-C) the file goes and the HMI's own layer list
# comes back (dmdt sb 0). iPhone unplugged (CarPlay off), parked.
export LD_LIBRARY_PATH=/eso/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib
export IPL_CONFIG_DIR=/etc/eso/production
D=/eso/bin/apps/dmdt
H=$(dirname "$0")
B=$H/ttovl
F=$H/ovl-strip.rgba
test -x "$B" || chmod +x "$B" 2>/dev/null
test -f "$F" || { echo "ttovl.sh: no $F (copy ovl-strip.rgba next to ttovl)"; exit 1; }
SEC=${1:-120}
test $# -gt 0 && shift
# The sweep runs in 1st gear: its shift point is the first value of the jar's shift setting (else 6000).
S=$(cat /tmp/tt-tele-shift 2>/dev/null || cat /mnt/app/root/tt/tele-shift 2>/dev/null)
S=${S%% *}
case "$S" in [3-7][0-9][0-9][0-9]) ;; *) S=6000;; esac
grep sweep /tmp/tt-tele-demo >/dev/null 2>&1 || echo "ttovl.sh: the demo sweep is not on (sh tt.sh tele demo sweep): the two will not agree"
echo "== ttovl $SEC s, shift $S, options: $*" >> /tmp/ttovl.log
"$B" -t "$SEC" -f "$F" -s "$S" "$@" &
P=$!
trap 'rm -f /tmp/tt-ovl-strip; kill $P 2>/dev/null' INT TERM
sleep 2
if kill -0 $P 2>/dev/null; then
    $D dc 905 61 16 19 && $D sc 0 905 && echo "ttovl: layer list 905 = 61 16 19 shown"
    touch /tmp/tt-ovl-strip && echo "ttovl: the jar leaves the lit strip to ttovl (within 1 s)"
fi
wait $P
rm -f /tmp/tt-ovl-strip
$D sb 0 && echo "ttovl: back to the HMI's own layer list; the jar draws the whole strip again"
trap - INT TERM
