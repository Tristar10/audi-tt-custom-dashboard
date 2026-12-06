#!/bin/sh
# ttovl.sh (ovl3): the rev strip drawn by ttovl on displayable 61, on top of the telemetry view,
# from the jar's live rpm (tele58; the demo sweep works too).
#   sh /mnt/app/root/tt/ovl/ttovl.sh [SECONDS] [more ttovl options, e.g. -r]   default 120 s, 0 = until Ctrl-C
# Needs ttovl and ovl-strip.rgba next to this script and the tele58 jar.
# Puts 61 on top of the HMI (16) and the map (19) in test layer list 905, then makes
# /tmp/tt-ovl-strip: the jar then sends ttovl every rpm it receives and leaves out its own lit strip,
# edge and dark numbers, its shadows and the HMI rest pause. ttovl keeps that file fresh; if ttovl
# stops in any way, the jar takes the strip back within 5 s. At the end (or Ctrl-C) the file goes and
# the HMI's own layer list comes back (dmdt sb 0). iPhone unplugged (CarPlay off). Any HMI layer
# switch (another screen, a nav banner, a call) leaves 905: the overlay is then hidden but the jar
# still leaves the strip out - Ctrl-C (or come back and run it again).
export LD_LIBRARY_PATH=/eso/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib
export IPL_CONFIG_DIR=/etc/eso/production
D=/eso/bin/apps/dmdt
H=$(dirname "$0")
B=$H/ttovl
F=$H/ovl-strip.rgba
FLAG=/tmp/tt-ovl-strip
test -x "$B" || chmod +x "$B" 2>/dev/null
# /mnt/app is normally read-only, so chmod there fails: run a copy from /tmp instead.
if ! test -x "$B"; then
    cp "$B" /tmp/ttovl && chmod +x /tmp/ttovl && B=/tmp/ttovl && echo "ttovl.sh: running /tmp/ttovl (the flash copy is not executable)"
fi
test -f "$F" || { echo "ttovl.sh: no $F (copy ovl-strip.rgba next to ttovl)"; exit 1; }
SEC=${1:-120}
test $# -gt 0 && shift
echo "== ttovl $SEC s, live, options: $*" >> /tmp/ttovl.log
rm -f $FLAG
"$B" -t "$SEC" -f "$F" -u 49171 -F $FLAG "$@" &
P=$!
trap 'rm -f $FLAG; kill $P 2>/dev/null' INT TERM HUP
sleep 2
if kill -0 $P 2>/dev/null; then
    $D dc 905 61 16 19 && $D sc 0 905 && echo "ttovl: layer list 905 = 61 16 19 shown"
    touch $FLAG && echo "ttovl: the jar sends its rpm and leaves the lit strip to ttovl (within 1 s)"
fi
wait $P
rm -f $FLAG
$D sb 0 && echo "ttovl: back to the HMI's own layer list; the jar draws the whole strip again"
trap - INT TERM HUP
