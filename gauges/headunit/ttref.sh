#!/bin/sh
# ttref.sh (tele59): reference shots of the telemetry view, for the native view (option B).
#   sh ttref.sh classic    with the Classic view on screen: its 3 pages and the glyph sheets (about 2.5 min)
#   sh ttref.sh sport      with the Sport view on screen: its 3 pages (about 1.5 min)
#   sh ttref.sh off        back to the normal view (an MMI restart does it too)
# Parked, the telemetry view showing, the Haldex control pop-up closed. Don't touch the wheel buttons
# while it runs. For each frame the request goes to /tmp/tt-tele-ref, the jar draws it (fixed data,
# a layout of its own: your session's curves and peaks stay) and writes what it drew to
# /tmp/tt-ref/NAME.txt, then the head unit's own screenshot (as sh tt.sh shot) goes to
# /tmp/tt-ref/NAME.png. Copy the whole /tmp/tt-ref folder off afterwards.
R=/tmp/tt-tele-ref
O=/tmp/tt-ref
mkdir -p $O
fail=0

# $1 request, $2 name: wait for the jar's NAME.txt, give the pictures time to load, then the screenshot
frame() {
    rm -f "$O/$2.txt" "$O/$2.png"
    echo "$1" > $R
    n=0
    while test $n -lt 25 && ! test -s "$O/$2.txt"; do sleep 1; n=$((n + 1)); done
    if ! test -s "$O/$2.txt"; then
        echo "  $2: the jar drew nothing (is the telemetry view on screen, in the $V view?)"
        fail=$((fail + 1))
        return 1
    fi
    sleep 3
    echo "$O/$2.png" > /tmp/tt-shot
    n=0
    while test $n -lt 15 && ! test -s "$O/$2.png"; do sleep 1; n=$((n + 1)); done
    sleep 1
    if test -s "$O/$2.png"; then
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
sleep 2 # the jar sees "no request" first, so a repeated request counts as new
echo "== ttref $V $(date)" >> $O/ttref.log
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
M="ttref $V: done, $fail problem(s); $(ls $O/*.png 2>/dev/null | wc -l) pictures in $O so far"
echo "$M"
echo "$M" >> $O/ttref.log
