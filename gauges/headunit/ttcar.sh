#!/bin/sh
# ttcar.sh (2026-12-09): one parked car session for the native view, everything into /tmp/tt-ref-*.
#   sh /tmp/ttcar.sh            all parts in order (Enter between them, q stops)
#   sh /tmp/ttcar.sh dmdt       only part 3 (display manager), sh /tmp/ttcar.sh rx  only part 4
# Parts:
#   1  Classic reference frames + screenshots   (sh /tmp/ttref.sh classic)
#   2  Sport reference frames + screenshots     (sh /tmp/ttref.sh sport)
#   3  display manager: raw dmdt output, then the screen state while pop-ups show
#      (ttpopup logged nothing on 2026-12-09; on 2026-12-06 "dmdt gs" answered once, then hung:
#      so no endless polling, short windows, every answer logged raw with its exit code)
#   4  rpm update rate: 20 s receive trace (the jar's tele rxlog), counted here
#   5  copy of the jar log
# Head unit shell: /tmp has no folders, no date command; files stay flat /tmp/tt-ref-*.
export LD_LIBRARY_PATH=/eso/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib
export IPL_CONFIG_DIR=/etc/eso/production
D=/eso/bin/apps/dmdt
L=/tmp/tt-ref-car.txt
M=/tmp/tt-ref-dmdt.txt
G=/tmp/tt-car-dm.$$
ONLY=${1:-all}

say() { echo "$*"; echo "$*" >> $L; }
next() {
    echo "      [Enter] next part, s = skip it, q = stop"
    read a
    case "$a" in q|Q) wrap; exit 0;; s|S) return 1;; esac
    return 0
}

# $1..: dmdt arguments. Raw output to $G, killed after 3 s. Prints "rc=N bytes=N" for the log.
dm() {
    $D "$@" > $G 2>&1 &
    p=$!
    (sleep 3; kill -9 $p 2>/dev/null) &
    w=$!
    wait $p
    r=$?
    kill $w 2>/dev/null
    z=$(ls -l $G 2>/dev/null | awk '{print $5}')
    if test $r -ge 128; then DMRES="killed after 3 s (rc=$r) bytes=${z:-0}"; else DMRES="rc=$r bytes=${z:-0}"; fi
    test $r -lt 128
}

# one dmdt call into the dmdt log, raw
dmlog() {
    echo "--- dmdt $* ($((SECONDS - T0)) s)" >> $M
    dm "$@"; ok=$?
    cat $G >> $M
    echo "--- end: $DMRES" >> $M
    return $ok
}

wrap() {
    cp /tmp/tt-dash.log /tmp/tt-ref-rgd.log 2>/dev/null
    cp /tmp/tt-dash.log.1 /tmp/tt-ref-rgd1.log 2>/dev/null
    rm -f $G
    say "ttcar: finished at $((SECONDS - T0)) s. Files:"
    ls -l /tmp/tt-ref-* 2>/dev/null | awk '{print "   " $5 "  " $NF}'
    echo
    echo "On the laptop, in an empty folder:"
    echo "   scp -O -o HostKeyAlgorithms=+ssh-rsa -o PubkeyAcceptedAlgorithms=+ssh-rsa 'root@10.173.189.1:/tmp/tt-ref-*' ."
}

T0=$SECONDS
echo "===== ttcar ($ONLY)" >> $L

# ---------------------------------------------------------------- 1 + 2: reference frames
ref() {
    if ! test -f /tmp/ttref.sh; then say "ttcar: /tmp/ttref.sh is missing (copy it too)"; return; fi
    sh /tmp/ttref.sh "$1"
    say "ttcar: ttref $1 ended with $? at $((SECONDS - T0)) s"
}
if test "$ONLY" = all; then
    echo
    echo "PART 1 - Classic: cockpit in the Classic view, telemetry view showing, hands off the"
    echo "wheel buttons until ttref says done (about 3 minutes)."
    next && ref classic
    echo
    echo "PART 2 - Sport: switch the cockpit to the Sport view (VIEW button), telemetry view showing."
    next && ref sport
fi

# ---------------------------------------------------------------- 3: display manager
part3() {
    echo "===== dmdt (part 3)" >> $M
    say "ttcar: dmdt first, as it is (no pop-up)"
    test -x $D || { say "ttcar: $D not found"; return; }
    dmlog
    dmlog gs
    dmlog gc
    dmlog gd
    hung=0
    for what in "drive select (press it once, leave the pop-up)" \
                "start-stop button (press it once)" \
                "ESC / traction button (short press)" \
                "volume knob (turn it a little)" \
                "anything else that pops up on the cockpit (or Enter for nothing)"; do
        echo
        echo "POP-UP: press Enter, then within 2 s: $what."
        echo "        8 s of screen states follow (one per second)."
        echo "      [Enter] go, s = skip this one, q = stop"
        read a
        case "$a" in q|Q) wrap; exit 0;; s|S) continue;; esac
        echo "===== pop-up: $what" >> $M
        t=$SECONDS
        while test $((SECONDS - t)) -lt 8; do
            if dmlog gs; then
                echo "   $((SECONDS - t)) s: $(awk '{s = s $0 " "} END {print substr(s, 1, 70)}' $G)"
            else
                hung=$((hung + 1)); echo "   $((SECONDS - t)) s: dmdt gs did not answer ($hung)"
                test $hung -ge 4 && break
            fi
            sleep 1
        done
        dmlog gc
        if test $hung -ge 4; then say "ttcar: dmdt gs hung 4 times, no more pop-ups"; break; fi
    done
    say "ttcar: dmdt done ($hung hung calls); log $M"
}
if test "$ONLY" = all || test "$ONLY" = dmdt; then
    echo
    echo "PART 3 - pop-ups: telemetry view showing, engine running. You will press one button at a time."
    if test "$ONLY" = dmdt || next; then part3; fi
fi

# ---------------------------------------------------------------- 4: rpm update rate
part4() {
    rm -f /tmp/tt-tele-rxlog.txt
    echo 20 > /tmp/tt-tele-rxlog
    say "ttcar: rx trace 20 s. Now: idle, then 3-4 gentle blips to about 3000 rpm (no high revs)."
    n=0
    while test $n -lt 30 && ! test -s /tmp/tt-tele-rxlog.txt; do sleep 1; n=$((n + 1)); done
    sleep 1
    if ! test -s /tmp/tt-tele-rxlog.txt; then
        say "ttcar: no trace after 30 s (view on? OpenHaldex board connected?)"
        x=$(grep "tele rxlog" /tmp/tt-dash.log 2>/dev/null | tail -3); say "$x"
        return
    fi
    cp /tmp/tt-tele-rxlog.txt /tmp/tt-ref-rxlog.txt
    say "$(awk 'NR == 1 {print substr($0, 1, 400)}' /tmp/tt-tele-rxlog.txt)"
    # rows: ms board seq gap-ms board-gap delay rpm(x1000 rounded)
    # (2026-12-09: only the frame rows count; the file goes on with the HMI queue samples)
    x=$(awk '($2 == "OH" || $2 == "PT") && $1 + 0 == $1 { if ($1 + 0 > t) t = $1 + 0; if ($2 == "OH") { oh++; if ($7 != "-") r++ } else pt++ }
         END { s = t / 1000; if (s < 1) s = 1;
               printf "ttcar: in %.1f s: OpenHaldex %d frames (%.1f/s), with rpm %d (%.1f/s); powertrain %d (%.1f/s)\n", s, oh, oh / s, r, r / s, pt, pt / s }' \
        /tmp/tt-tele-rxlog.txt); say "$x"
}
if test "$ONLY" = all || test "$ONLY" = rx; then
    echo
    echo "PART 4 - rpm rate: engine running, parked, telemetry view showing."
    if test "$ONLY" = rx || next; then part4; fi
fi

wrap
