#!/bin/sh
# look.sh: the start animation, the moving background and the mute key (tele65).
#   sh /mnt/app/root/tt/view/look.sh start on|off           the start animation
#   sh /mnt/app/root/tt/view/look.sh background moving|still
#   sh /mnt/app/root/tt/view/look.sh keys                    shows for 20 s which keys the wheel sends
#   sh /mnt/app/root/tt/view/look.sh mute CODE               another key code for the mute button (21 = as built)
# Works at once, no restart.
R=${FAST_ROOT:-}
T=${FAST_TMP:-/tmp}
W=${LOOK_WAIT:-20}
TT=$R/mnt/app/root/tt
rw() { test -n "$R" || mount -uw /mnt/app || { echo "cannot write to /mnt/app"; exit 1; }; }
ro() { sync; test -n "$R" || mount -ur /mnt/app; }
flag() { # file there|gone
    rw
    if test "$2" = there; then echo on > "$TT/$1"; else rm -f "$TT/$1"; fi
    ro
}
case "${1:-} ${2:-}" in
"start on") flag tele-start-off gone; echo "start animation on";;
"start off") flag tele-start-off there; echo "start animation off";;
"background moving") flag tele-bg-still gone; echo "background moves";;
"background still") flag tele-bg-still there; echo "background stands still";;
"keys ")
    n=0
    test -f $T/tt-rgd.log && n=$(wc -l < $T/tt-rgd.log)
    n=$((n + 1))
    echo on > $T/tt-tele-keys
    sleep 2
    echo "NOW press mute twice, wait, then mute twice again. $W seconds."
    sleep $W
    rm -f $T/tt-tele-keys
    echo "What came:"
    sed -n "$n,\$p" $T/tt-rgd.log | grep "tele key"
    echo "(end)"
    ;;
"mute "*)
    case "$2" in ""|*[!0-9]*) echo "look.sh mute CODE"; exit 2;; esac
    rw; echo "$2" > $TT/tele-mute-code; ro
    echo "mute button = key $2"
    ;;
*)
    echo "sh look.sh start on|off | background moving|still | keys | mute CODE"
    test -f $TT/tele-start-off && echo "now: start animation off" || echo "now: start animation on"
    test -f $TT/tele-bg-still && echo "now: background still" || echo "now: background moving"
    exit 2;;
esac
