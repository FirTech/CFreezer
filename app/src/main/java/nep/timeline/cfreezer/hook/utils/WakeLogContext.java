package nep.timeline.cfreezer.hook.utils;

/** Only immutable, bounded log fields cross from a framework callback to the recovery queue. */
public record WakeLogContext(int uid, int generation, String sourceFields) {
    public record Refreeze(int recoveryGeneration, WakeLogContext wake) {}

    public boolean matches(int targetUid, int freezeGeneration) {
        return uid == targetUid && generation == freezeGeneration;
    }

    public String fields(String stage) {
        return correlationFields(stage) + sourceFields;
    }

    public String correlationFields(String stage) {
        return " wakeId=" + uid + "/" + generation + " wakeStage=" + stage;
    }

    public static String token(String name, String value) {
        if (value == null || value.isBlank()) return " " + name + "=?";
        int length = Math.min(240, value.length());
        StringBuilder field = new StringBuilder(" ").append(name).append('=');
        for (int i = 0; i < length; i++) {
            char c = value.charAt(i);
            field.append(Character.isWhitespace(c) || Character.isISOControl(c) ? '_' : c);
        }
        return field.toString();
    }
}
