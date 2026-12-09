#!/bin/sh
# ttpopup.sh (tele59): which display-manager context each cockpit pop-up switches to, so the native
# view (layer 61) can be added to those layer lists and stay under the pop-ups.
#   sh ttpopup.sh [SECONDS]    default 120
# Telemetry view on, engine running, parked. While it runs, one at a time, about 5 s apart:
# drive select, start-stop button, ESC/traction button, anything else that pops up on the cockpit.
# Every 0.2 s it asks the display manager for the current screen state (dmdt gs) and logs it when
# it changes (shown here and in /tmp/tt-ref-popup.txt); at the end all layer lists (dmdt gc).
# (2026-12-09: flat /tmp name and no date: the head unit's /tmp has no folders, the car no date.)
# A dmdt call that does not answer within 2 s is killed (it hung the supervisor before); after
# three of those the probe stops.
export LD_LIBRARY_PATH=/eso/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib
export IPL_CONFIG_DIR=/etc/eso/production
D=/eso/bin/apps/dmdt
L=/tmp/tt-ref-popup.txt
G=/tmp/tt-popup-gs.$$
SEC=${1:-120}
# "sleep 0.2" must really sleep (as the supervisor checks); otherwise poll once a second
s0=$SECONDS
sleep 0.5 2>/dev/null; sleep 0.5 2>/dev/null; sleep 0.5 2>/dev/null; sleep 0.5 2>/dev/null
if test $((SECONDS - s0)) -ge 1; then NAP=0.2; else NAP=1; fi

# $1: dmdt command; output to $G; returns 1 if it had to be killed
dm() {
    $D $1 > $G 2>&1 &
    p=$!
    (sleep 2; kill -9 $p 2>/dev/null) &
    w=$!
    wait $p
    r=$?
    kill $w 2>/dev/null
    test $r -lt 128
}

echo "===== ttpopup $SEC s, every $NAP s" >> $L
echo "ttpopup: $SEC s. Now, one at a time, about 5 s apart: drive select, start-stop, ESC, ..."
echo "  (each change of the screen state is printed with the time; note which button it was)"
t0=$SECONDS
last=
hung=0
polls=0
while test $((SECONDS - t0)) -lt "$SEC"; do
    if dm gs; then
        cur=$(cat $G)
        if test "$cur" != "$last"; then
            echo "--- $((SECONDS - t0)) s (poll $polls)" >> $L
            cat $G >> $L
            echo "--- $((SECONDS - t0)) s:"
            cat $G
            last=$cur
        fi
    else
        hung=$((hung + 1))
        M="--- $((SECONDS - t0)) s: dmdt gs did not answer (killed), $hung"
        echo "$M"
        echo "$M" >> $L
        test $hung -ge 3 && break
    fi
    polls=$((polls + 1))
    sleep $NAP
done
echo "===== all layer lists (dmdt gc) at the end" >> $L
dm gc && cat $G >> $L
rm -f $G
echo "ttpopup: done, $polls polls; log: $L"
