#!/bin/sh
# ttref.sh (tele59): reference shots of the telemetry view, for the native view (option B).
#   sh ttref.sh classic    with the Classic view on screen: its 3 pages and the glyph sheets (about 2.5 min)
#   sh ttref.sh sport      with the Sport view on screen: its 3 pages (about 1.5 min)
#   sh ttref.sh off        back to the normal view (an MMI restart does it too)
# Parked, the telemetry view showing, the Haldex control pop-up closed. Don't touch the wheel buttons
# while it runs. For each frame the request goes to /tmp/tt-tele-ref, the jar draws it (fixed data,
# a layout of its own: your session's curves and peaks stay) and writes what it drew to
# /tmp/tt-ref/NAME.txt, then the head unit's own screenshot (as sh tt.sh shot) goes to
# /tmp/tt-ref-NAME.png. ttref1 (2026-12-09, first car run): /tmp on the head unit has no folders
# (mkdir: Function not implemented) and no date command; the screenshot into /tmp/tt-ref/ never
# came. So every file it keeps is a flat /tmp/tt-ref-* name (the jar's lists are copied there too):
# scp 'root@10.173.189.1:/tmp/tt-ref-*' .
# ttref2: the stock screenshot call renames the file: FwHMI.takeScreenshot drops the character
# before the last "." and puts "_prOn" / "_prOff" (+ "_no_offscreen_pr") there. So we ask for
# NAMEx.png, wait for NAME_pr*.png and rename it to NAME.png.
R=/tmp/tt-tele-ref
O=/tmp/tt-ref
F=/tmp/tt-ref-
fail=0

# $1: the wanted PNG path. Returns 0 when it is there (complete: same size twice in a row).
shot() {
    b=${1%.png}
    rm -f "$1" "$b"_pr*.png
    echo "${b}x.png" > /tmp/tt-shot
    n=0
    f=
    while test $n -lt 20; do
        f=$(ls "$b"_pr*.png 2>/dev/null | head -1)
        test -n "$f" && test -s "$f" && break
        f=
        sleep 1
        n=$((n + 1))
    done
    test -z "$f" && return 1
    z0=-1
    z=$(ls -l "$f" | awk '{print $5}')
    k=0
    while test "$z" != "$z0" && test $k -lt 10; do
        sleep 1
        z0=$z
        z=$(ls -l "$f" | awk '{print $5}')
        k=$((k + 1))
    done
    mv "$f" "$1"
    test -s "$1"
}

# $1 request, $2 name: wait for the jar's NAME.txt, give the pictures time to load, then the screenshot
frame() {
    rm -f "$O/$2.txt" "$F$2.png" "$F$2.txt"
    echo "$1" > $R
    n=0
    while test $n -lt 25 && ! test -s "$O/$2.txt"; do sleep 1; n=$((n + 1)); done
    if ! test -s "$O/$2.txt"; then
        echo "  $2: the jar drew nothing (is the telemetry view on screen, in the $V view?)"
        fail=$((fail + 1))
        return 1
    fi
    cp "$O/$2.txt" "$F$2.txt"
    sleep 3
    if shot "$F$2.png"; then
        echo "  $2 ok"
    else
        echo "  $2: NO SCREENSHOT"
        fail=$((fail + 1))
    fi
}

V=${1:-}
case "$V" in
off)
    rm -f $R
    echo "ttref: off (the normal view within 1 s)"
    exit 0;;
classic|sport) ;;
*)
    echo "usage: sh ttref.sh classic | sport | off"
    exit 2;;
esac
trap 'rm -f $R; echo "ttref: stopped, normal view"; exit 1' INT TERM HUP
rm -f $R
# the screenshot path first, on its own: a flat /tmp name, as sh tt.sh shot always used
if shot ${F}selftest.png; then
    echo "ttref: screenshot works ($(ls -l ${F}selftest.png | awk '{print $5}') bytes)"
else
    echo "ttref: the head unit wrote no screenshot in 20 s. Its log says:"
    grep "tt shot" /tmp/tt-dash.log | tail -3
    echo "PNG files in /tmp:"
    ls -l /tmp/*.png /tmp/tt-ref/*.png 2>/dev/null | tail -5
    echo "Stopped. Send me this screen."
    exit 1
fi
sleep 1 # the jar sees "no request" first, so a repeated request counts as new
echo "== ttref $V" >> ${F}log.txt
echo "ttref: $V view, don't touch the wheel buttons until it says done"
for P in 0 2 3; do
    case $P in
        0) PN=live; SETS="static d1 d2 d3 d4 d5 d6";;
        2) PN=haldex; SETS="static d1 d2";;
        3) PN=power; SETS="static d1 d2";;
    esac
    for W in $SETS; do
        frame "$W $P" "$V-$PN-$W"
    done
done
if test "$V" = classic; then
    # the first sheet plans every text style of both views: it takes a few seconds more
    if frame "sheet 0" sheet-0; then
        N=$(awk '$1 == "sheets" {print $2; exit}' $O/sheet-0.txt)
        i=1
        while test "$i" -lt "${N:-1}"; do
            frame "sheet $i" "sheet-$i"
            i=$((i + 1))
        done
    fi
fi
rm -f $R
trap - INT TERM HUP
test -s $O/metrics.txt && cp $O/metrics.txt ${F}metrics.txt
M="ttref $V: done, $fail problem(s); $(ls ${F}*.png 2>/dev/null | wc -l) pictures so far (/tmp/tt-ref-*)"
echo "$M"
echo "$M" >> ${F}log.txt
