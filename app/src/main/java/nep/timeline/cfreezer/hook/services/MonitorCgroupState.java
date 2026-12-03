package nep.timeline.cfreezer.hook.services;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import nep.timeline.cfreezer.hook.utils.FrozenPathPolicy;

/** One reconciliation pass. An effective cgroup state says nothing about who requested it. */
final class MonitorCgroupState {
    private final Function<String, String> read;
    private final Map<String, Boolean> groups = new HashMap<>();

    MonitorCgroupState(Function<String, String> read) {
        this.read = read;
    }

    Boolean frozen(int uid, int pid) {
        String membership = read.apply("/proc/" + pid + "/cgroup");
        if (membership == null)
            return null;
        Boolean effective = null;
        for (String line : membership.split("\n")) {
            String[] fields = line.split(":", 3);
            if (fields.length != 3 || !fields[2].startsWith("/") || fields[2].contains(".."))
                continue;
            String group = fields[2];
            if (fields[1].equals("freezer") && FrozenPathPolicy.isFrozenMembership(group))
                return true;
            if (!fields[0].equals("0") || !fields[1].isEmpty())
                continue;
            String path = FrozenPathPolicy.CGROUP_V2 + group;
            if (path.endsWith("/uid_" + uid + "/pid_" + pid)
                    && Boolean.TRUE.equals(groupFrozen(path.substring(0, path.lastIndexOf('/')))))
                return true;
            effective = groupFrozen(path);
        }
        return effective;
    }

    private Boolean groupFrozen(String path) {
        if (!groups.containsKey(path)) {
            String events = read.apply(path + "/cgroup.events");
            groups.put(path, FrozenPathPolicy.frozenEventState(events));
        }
        return groups.get(path);
    }
}
