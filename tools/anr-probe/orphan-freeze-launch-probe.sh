#!/system/bin/sh
# Orphan-freeze launch reproduction probe (read-mostly, restores state at the end).
#
# Reproduces the "stuck on splash" symptom that was observed on ETA / 星野Scene:
#   1. Create a LIVE orphan freeze exactly like the UI local path does (write 1 to
#      /sys/fs/cgroup/apps/uid_<uid>/cgroup.freeze) for a background app that the core
#      believes is protected (e.g. ETA: it is in the accessibility protection list).
#   2. Launch the app: the window never gains focus (mCurrentFocus=null for >=8 s).
#   3. Write 0 to the same file and launch again: the window gains focus in ~3 s.
#
# Usage: orphan-freeze-probe.sh <uid> <component> [rounds]
#   e.g. orphan-freeze-probe.sh 10385 io.github.mangi.eta/.ui.MainActivity 2
# ASCII only.

UID=$1
COMPONENT=$2
ROUNDS=${3:-2}
F=/sys/fs/cgroup/apps/uid_$UID/cgroup.freeze

if [ -z "$UID" ] || [ -z "$COMPONENT" ]; then
  echo "usage: $0 <uid> <component> [rounds]"; exit 1
fi
if [ ! -e "$F" ]; then
  echo "no cgroup.freeze for uid $UID ($F)"; exit 1
fi

ORIG=$(cat "$F")
echo "== uid $UID component $COMPONENT rounds $ROUNDS (original freeze=$ORIG) =="

i=1
while [ $i -le $ROUNDS ]; do
  echo "--- round $i ---"
  input keyevent KEYCODE_HOME
  sleep 1
  echo 1 > "$F"
  echo "freeze set: $(cat "$F")"
  am start -n "$COMPONENT" >/dev/null 2>&1
  for t in 2 5 8; do
    sleep 2
    f=$(dumpsys window 2>/dev/null | grep mCurrentFocus | head -1)
    echo "  [frozen+${t}s] $f"
  done

  input keyevent KEYCODE_HOME
  sleep 1
  echo 0 > "$F"
  echo "freeze cleared: $(cat "$F")"
  am start -n "$COMPONENT" >/dev/null 2>&1
  sleep 3
  f=$(dumpsys window 2>/dev/null | grep mCurrentFocus | head -1)
  echo "  [thawed+3s] $f"
  i=$((i + 1))
done

echo "== restore original freeze=$ORIG =="
echo "$ORIG" > "$F"
echo "final: $(cat "$F")"
echo "== check the core journal: a healthy core would log 启动前解冻 here =="
tail -5 /data/misc/Freezer/log/current.log
