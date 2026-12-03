package nep.timeline.cfreezer.hook.hooks.android.oom;

final class ProcStatusUidParser {
    private ProcStatusUidParser() {
    }

    static int parseUid(String status) {
        if (status == null || status.isEmpty()) {
            return -1;
        }
        String[] lines = status.split("\\n");
        for (String line : lines) {
            if (!line.startsWith("Uid:")) {
                continue;
            }
            String[] values = line.substring("Uid:".length()).trim().split("\\s+");
            if (values.length == 0) {
                return -1;
            }
            try {
                return Integer.parseInt(values[0]);
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }
        return -1;
    }
}
