package nep.timeline.cfreezer.shared.local;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import nep.timeline.cfreezer.configs.settings.ApplicationSettings;
import nep.timeline.cfreezer.shared.util.AlarmAppProtection;
import nep.timeline.cfreezer.shared.util.DozeWhitelistRestorePolicy;

/** Full-control changes and their pre-existing values, kept across manager restarts. */
final class StandbyTakeover {
    enum Field {
        WHITELIST("off"), RUN_ANY_IN_BACKGROUND("ignore"), RUN_IN_BACKGROUND("ignore"), BUCKET("45");

        final String target;
        Field(String target) { this.target = target; }
    }

    record Entry(String pkg, int user, Field field) {
        String key() { return pkg + "#" + user + "#" + field.name(); }

        static Entry parse(String key) {
            String[] parts = key.split("#", -1);
            if (parts.length != 3 || !AdvancedRuntimePolicy.isSafePackageName(parts[0])
                    || !parts[0].equals(parts[0].trim()))
                return null;
            try {
                int user = Integer.parseInt(parts[1]);
                return user < 0 ? null : new Entry(parts[0], user, Field.valueOf(parts[2]));
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }

        String command(String value) {
            if (value != null && !validValue(field, value))
                throw new IllegalArgumentException("invalid standby value");
            String args = " --user " + user + " " + pkg;
            return switch (field) {
                case WHITELIST -> "cmd deviceidle whitelist " + ("on".equals(value) ? "+" : "-") + pkg;
                case BUCKET -> value == null ? "am get-standby-bucket" + args
                        : "am set-standby-bucket" + args + " " + value;
                default -> "cmd appops " + (value == null ? "get" : "set") + args + " " + field.name()
                        + (value == null ? "" : " " + value);
            };
        }
    }

    static Set<Entry> desired(int mode, ApplicationSettings apps) {
        Set<Entry> result = new LinkedHashSet<>();
        if (mode != 2 || apps == null || apps.idleApps == null)
            return result;
        Set<String> protectedPackages = new LinkedHashSet<>(DozeWhitelistRestorePolicy.packagesFromKeys(apps.whiteApps));
        protectedPackages.addAll(DozeWhitelistRestorePolicy.packagesFromKeys(apps.netReceiveApps));
        for (String key : apps.idleApps) {
            if (key == null)
                continue;
            Entry bucket = Entry.parse((key.contains("#") ? key : key + "#0") + "#BUCKET");
            if (bucket == null || protectedPackages.contains(bucket.pkg) || AlarmAppProtection.isProtected(bucket.pkg))
                continue;
            for (Field field : Field.values())
                result.add(new Entry(bucket.pkg, field == Field.WHITELIST ? 0 : bucket.user, field));
        }
        return result;
    }

    // appops may also print a UID mode. Only the package override may be restored here.
    private static final String MODES = "(allow|ignore|deny|default|foreground)";
    static boolean validValue(Field field, String value) {
        return switch (field) {
            case WHITELIST -> "on".equals(value) || "off".equals(value);
            case BUCKET -> value.matches("5|10|20|30|40|45|50");
            default -> value.matches(MODES);
        };
    }
    static String parseValue(Field field, List<String> lines) {
        for (String raw : lines) {
            String line = raw.trim();
            if (field == Field.BUCKET && line.matches("5|10|20|30|40|45|50"))
                return line;
            String prefix = field.name() + ": ";
            if (line.startsWith(prefix)) {
                String value = line.substring(prefix.length()).split("[; ]", 2)[0];
                return validValue(field, value) ? value : null;
            }
        }
        if (field != Field.BUCKET && lines.stream().anyMatch(line -> line.trim().equals("No operations."))) {
            for (String raw : lines) {
                String line = raw.trim();
                if (line.startsWith("Default mode: ")) {
                    String value = line.substring("Default mode: ".length());
                    return validValue(field, value) ? value : null;
                }
            }
        }
        return null;
    }

    private static String read(Entry entry, Set<String> userWhitelist) {
        if (entry.field == Field.WHITELIST)
            return userWhitelist == null ? null : userWhitelist.contains(entry.pkg) ? "on" : "off";
        RootCommandExecutor.Result result = RootCommandExecutor.runQuiet(entry.command(null));
        return result.isSuccess() ? parseValue(entry.field, result.getOut()) : null;
    }

    private static Set<String> userWhitelist() {
        RootCommandExecutor.Result list = RootCommandExecutor.runQuiet("cmd deviceidle whitelist");
        Set<String> whitelist = null;
        if (list.isSuccess() && list.getOut().stream().anyMatch(line -> line.startsWith("system,") || line.startsWith("user,"))) {
            whitelist = new LinkedHashSet<>();
            for (String line : list.getOut()) {
                String[] parts = line.split(",", -1);
                if (parts.length >= 2 && parts[0].equals("user"))
                    whitelist.add(parts[1]);
            }
        }
        return whitelist;
    }

    static void reconcile(Context context, int mode, ApplicationSettings apps) {
        if (context == null || apps == null)
            return;
        SharedPreferences prefs = context.getSharedPreferences("standby_takeover", Context.MODE_PRIVATE);
        reconcile(prefs, desired(mode, apps));
    }

    static void reconcile(SharedPreferences prefs, Set<Entry> wanted) {
        Map<String, ?> journal = prefs.getAll();
        Set<Entry> entries = new LinkedHashSet<>(wanted);
        for (String key : journal.keySet()) {
            Entry entry = Entry.parse(key);
            if (entry != null)
                entries.add(entry);
        }
        if (entries.isEmpty())
            return;
        Set<String> whitelist = userWhitelist();
        // Capture all baselines first. Changing background AppOps can itself move a standby bucket.
        Map<Entry, String> snapshot = new LinkedHashMap<>();
        for (Entry entry : entries)
            snapshot.put(entry, read(entry, whitelist));
        // Save every affected baseline before issuing any write, including on partial failures.
        SharedPreferences.Editor edit = prefs.edit();
        boolean dirty = false;
        for (Entry entry : wanted) {
            String current = snapshot.get(entry);
            if (current != null && !current.equals(entry.field.target) && !journal.containsKey(entry.key())
                    && !(entry.field == Field.BUCKET && current.equals("5"))) {
                edit.putString(entry.key(), current);
                dirty = true;
            }
        }
        if (dirty && !edit.commit())
            return;

        // SharedPreferences supplies its keys in arbitrary order. Releasing an AppOp can
        // change the standby bucket, so restore buckets last, after both AppOps.
        List<Entry> ordered = new ArrayList<>(entries);
        ordered.sort(Comparator.comparing(Entry::field));
        List<Entry> restored = new ArrayList<>();
        for (Entry entry : ordered) {
            String current = snapshot.get(entry);
            if (current == null)
                continue;
            String key = entry.key();
            boolean apply = wanted.contains(entry);
            if (apply && entry.field == Field.BUCKET && current.equals("5")) {
                // EXEMPTED is a computed view (e.g. a Doze whitelist entry), not a bucket
                // that shell can restore. Read the underlying bucket after removing that exemption.
                current = read(entry, null);
                if (current == null || current.equals("5"))
                    continue;
                if (!current.equals(entry.field.target) && !prefs.contains(key)
                        && !prefs.edit().putString(key, current).commit())
                    continue;
            }
            if (apply && current.equals(entry.field.target))
                continue;
            if (!apply && !current.equals(entry.field.target)) {
                prefs.edit().remove(key).commit();
                continue;
            }
            String target = apply ? entry.field.target : prefs.getString(key, null);
            if (target == null || !validValue(entry.field, target))
                continue;
            RootCommandExecutor.Result write = RootCommandExecutor.run("待机接管", key, entry.command(target));
            if (!apply && write.isSuccess())
                restored.add(entry);
        }
        // Verify only after every related setting has been applied.
        for (Entry entry : restored) {
            String target = prefs.getString(entry.key(), null);
            if (target != null && target.equals(read(entry, entry.field == Field.WHITELIST ? userWhitelist() : null)))
                prefs.edit().remove(entry.key()).commit();
        }
    }

    private StandbyTakeover() {}
}
