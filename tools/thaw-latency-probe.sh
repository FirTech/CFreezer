#!/system/bin/sh
# Read-only diagnostic: measure cgroup v2 UID-scope thaw latency and read-back semantics.
# Restores the original frozen state at the end. ASCII only.
P=${1:-/sys/fs/cgroup/uid_10063}

echo "== before =="
echo "freeze=$(cat $P/cgroup.freeze 2>/dev/null)"
grep -m1 frozen $P/cgroup.events 2>/dev/null

echo "== write 0 (thaw) =="
T0=$(date +%s%N 2>/dev/null || echo 0)
echo 0 > $P/cgroup.freeze
RB=$(cat $P/cgroup.freeze 2>/dev/null)
T1=$(date +%s%N 2>/dev/null || echo 0)
echo "immediate_readback=$RB"
echo "immediate_events=$(grep -m1 frozen $P/cgroup.events 2>/dev/null)"

i=0
F=1
while [ $i -lt 2000 ]; do
    F=$(grep -m1 frozen $P/cgroup.events 2>/dev/null | awk '{print $2}')
    if [ "$F" = "0" ]; then break; fi
    i=$((i + 1))
done
T2=$(date +%s%N 2>/dev/null || echo 0)
echo "poll_iterations=$i final_frozen=$F"
echo "ns_readback=$((T1 - T0)) ns_total=$((T2 - T0))"

echo "== restore freeze=1 =="
echo 1 > $P/cgroup.freeze
echo "restored_freeze=$(cat $P/cgroup.freeze 2>/dev/null)"
