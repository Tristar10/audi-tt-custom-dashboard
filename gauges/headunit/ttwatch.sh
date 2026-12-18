#!/bin/sh
# ttwatch.sh: prints the head unit's system log and our own logs as they grow, until Ctrl-C.
# Run it in an ssh window that the laptop records (ssh ... | tee FILE): a forced MMI restart wipes
# /tmp, the laptop's copy stays. Writes nothing on the head unit.
F="/tmp/tt-dash.log /tmp/ttvlive.log /tmp/mu1438-cluster-runtime.log /tmp/mu1462-supervisor.log"
trap 'kill $W 2>/dev/null; exit 0' INT TERM HUP
sloginfo -w &
W=$!
a=0; b=0; c=0; d=0; first=1
while :; do
    i=0
    for f in $F; do
        i=$((i + 1))
        case $i in 1) o=$a;; 2) o=$b;; 3) o=$c;; *) o=$d;; esac
        n=0
        test -f $f && n=$(wc -l < $f)
        n=$((n + 0))
        test $n -lt $o && o=0
        if test $first = 1; then
            echo "[ttwatch] $f: $n lines so far"
        elif test $n -gt $o; then
            sed -n "$((o + 1)),${n}p" $f | sed "s#^#[${f##*/}] #"
        fi
        case $i in 1) a=$n;; 2) b=$n;; 3) c=$n;; *) d=$n;; esac
    done
    first=0
    sleep 1
done
