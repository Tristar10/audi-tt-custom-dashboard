#!/bin/sh
# ttovl.sh: run the native overlay test (ttovl) on top of the cockpit, then put the screen back.
#   sh /tmp/ttovl.sh [SECONDS] [ALPHA]     default 60 s, alpha 1 (0 = stock dmminimal config)
# Puts displayable 61 (ttovl's window) on top of the HMI (16) and the stock map (19) in test layer
# list 905, shows it, runs ttovl, then returns to the HMI's own list (dmdt sb 0). Ctrl-C stops early.
# iPhone unplugged (CarPlay off), parked.
export LD_LIBRARY_PATH=/eso/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib
export IPL_CONFIG_DIR=/etc/eso/production
D=/eso/bin/apps/dmdt
B=$(dirname "$0")/ttovl
test -x "$B" || chmod +x "$B" 2>/dev/null
SEC=${1:-60}
A=${2:-1}
echo "== ttovl $SEC s, alpha $A ($(date))" >> /tmp/ttovl.log
"$B" -t "$SEC" -a "$A" &
P=$!
trap 'kill $P 2>/dev/null' INT TERM
sleep 2
$D dc 905 61 16 19 && $D sc 0 905 && echo "ttovl: layer list 905 = 61 16 19 shown"
wait $P
wait $P 2>/dev/null
$D sb 0 && echo "ttovl: back to the HMI's own layer list"
trap - INT TERM
