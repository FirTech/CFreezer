package nep.timeline.cfreezer.hook.utils;

public final class UserIdResolver {
    private UserIdResolver() {
    }

    public static int resolve(int userId, int currentUserId) {
        return userId < 0 ? currentUserId : userId;
    }
}
