#!/bin/sh
# ttbunch.sh (2026-12-16): records how the boards' frames arrive (the jar's "tele rxlog"), for the
# parked Wi-Fi/Bluetooth test agreed with the OpenHaldex session (wiki/Telemetry.md).
#   sh /tmp/ttbunch.sh a [N]     N recordings of 30 s back to back (default 10), for steps 1-6:
#                                OpenHaldex steps by itself, the files are cut by its seq numbers later
#   sh /tmp/ttbunch.sh NAME      one recording of 30 s: 7, 8, b1, b2 (again = NAME-2, NAME-3 ...)
#   sh /tmp/ttbunch.sh save      copies the jar and ttvlive logs next to the recordings
# Only reads and records; changes nothing on the head unit. Everything goes to /tmp/tt-bunch-*.
# Head unit shell: /tmp has no folders, no date command.
PATH=$PATH:/mnt/app/armle/sbin:/mnt/app/armle/bin:/mnt/app/armle/usr/bin
export PATH
T=${TTB_DIR:-/tmp}
REQ=$T/tt-tele-rxlog
OUT=$T/tt-tele-rxlog.txt
LOG=$T/tt-bunch-log.txt
SEC=30

say() { echo "$*"; echo "$*" >> $LOG; }

# the hotspot's own list of clients (signal, power save state), between recordings only
clients() {
    uaputl sta_list >> $LOG 2>&1 &
    c=$!
    n=0
    while kill -0 $c 2>/dev/null && test $n -lt 4; do sleep 1; n=$((n + 1)); done
    kill -9 $c 2>/dev/null
    wait $c 2>/dev/null
}

# one line per board: frames, pauses, longest pause. A pause is 40 ms or more from OpenHaldex (it
# sends every ~22 ms), 70 ms or more from the powertrain board (~40 ms). About 10 a second = in step
# with the Wi-Fi beacon (290 in 30 s on 2026-12-05). The limits are only for a first look in the car.
verdict() {
    awk '($2 == "OH" || $2 == "PT") && $1 + 0 == $1 {
             if ($1 + 0 > t) t = $1 + 0
             b = $2; n[b]++
             if ($4 + 0 > m[b]) m[b] = $4 + 0
             if ($4 + 0 >= (b == "OH" ? 40 : 70)) p[b]++
         }
         function line(b, name,   k, w) {
             if (n[b] < 60) { printf "   %s: only %d frames, not connected?\n", name, n[b]; return }
             k = p[b] * 30000 / t
             w = k < 40 ? "EVEN" : k < 150 ? "PARTLY BUNCHED" : "BUNCHED"
             printf "   %s: %s  (%d frames, %d pauses per 30 s, longest %d ms)\n", name, w, n[b], k, m[b]
         }
         END { if (t < 1) t = 1; line("OH", "OpenHaldex "); line("PT", "powertrain ") }' "$1"
}

# $1: file to write
record() {
    rm -f $OUT
    echo $SEC > $REQ
    n=0
    while test $n -lt $((SEC + 15)) && ! test -s $OUT; do sleep 1; n=$((n + 1)); done
    if ! test -s $OUT; then
        rm -f $REQ
        say "ttbunch: NO RECORDING after $n s. Telemetry on? Then start this step again."
        return 1
    fi
    sleep 1
    cp $OUT $1 || { say "ttbunch: cannot write $1"; return 1; }
    say "$1"
    x=$(verdict $1); say "$x"
}

warn_view() {
    if test "$1" != b2 && test -f $T/tt-ovl-view; then
        say "ttbunch: NOTE ttvlive is running; it should be off for this step"
    fi
}

case "${1:-}" in
    a)
        N=${2:-10}
        warn_view a
        clients
        say "ttbunch: $N recordings of $SEC s. Send TEST RUN to the OpenHaldex NOW. Ctrl-C when it says it is done."
        i=1
        while test $i -le $N; do
            k=$i
            test $i -lt 10 && k=0$i
            record $T/tt-bunch-a-$k.txt || exit 1
            i=$((i + 1))
        done
        clients
        say "ttbunch: steps 1-6 recorded"
        ;;
    save)
        for f in tt-dash.log ttvlive.log mu1438-cluster-runtime.log mu1462-supervisor.log; do
            test -f $T/$f && cp $T/$f $T/tt-bunch-$f
        done
        ls -l $T/tt-bunch-*
        ;;
    ""|-*|*[!a-z0-9]*)
        echo "ttbunch.sh a | NAME (7, 8, b1, b2) | save"
        exit 2
        ;;
    *)
        warn_view $1
        F=$T/tt-bunch-$1.txt
        k=2
        while test -f $F; do F=$T/tt-bunch-$1-$k.txt; k=$((k + 1)); done
        clients
        say "ttbunch: recording step $1, $SEC s, leave everything as it is"
        record $F || exit 1
        ;;
esac
exit 0
