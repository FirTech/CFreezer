#!/system/bin/sh
# Read-only scan: compare UID-scope vs PID-scope cgroup v2 freeze values.
for root in /sys/fs/cgroup /sys/fs/cgroup/apps /sys/fs/cgroup/system; do
  [ -d "$root" ] || continue
  for d in "$root"/uid_*; do
    [ -d "$d" ] || continue
    u=$(cat "$d/cgroup.freeze" 2>/dev/null)
    pids=$(ls -d "$d"/pid_* 2>/dev/null)
    if [ -n "$pids" ]; then
      for p in $pids; do
        pv=$(cat "$p/cgroup.freeze" 2>/dev/null)
        echo "$root/$(basename $d) uid_freeze=${u:-none} $(basename $p) pid_freeze=${pv:-none}"
      done
    else
      echo "$root/$(basename $d) uid_freeze=${u:-none} (no pid dirs)"
    fi
  done
done
