package nep.timeline.cfreezer.shared.local;

import android.os.SystemClock;

import com.topjohnwu.superuser.Shell;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class RootCommandExecutor {
    static final long ROOT_CACHE_TTL_MS = 30_000L;
    static final long ROOT_SUCCESS_CACHE_TTL_MS = 10 * 60_000L;
    static final long ROOT_FAILURE_CACHE_TTL_MS = 5 * 60_000L;

    private static final Object ROOT_LOCK = new Object();
    private static volatile Backend testBackend;
    private static boolean cachedRoot;
    private static long cachedRootAt = -ROOT_FAILURE_CACHE_TTL_MS;
    private static boolean rootStatusLogged;
    private static boolean lastLoggedRoot;

    private RootCommandExecutor() {
    }

    interface Backend {
        boolean isRoot();

        Result run(String... commands);

        default Result runWithOutput(String command) {
            return run(command);
        }

        long elapsedRealtime();
    }

    static void setBackendForTests(Backend backend) {
        synchronized (ROOT_LOCK) {
            testBackend = backend;
            cachedRoot = false;
            cachedRootAt = -ROOT_FAILURE_CACHE_TTL_MS;
            rootStatusLogged = false;
            lastLoggedRoot = false;
        }
    }

    public static boolean isRootAvailable() {
        Backend backend = backend();
        long now = backend.elapsedRealtime();
        synchronized (ROOT_LOCK) {
            long cacheTtl = cachedRoot ? ROOT_SUCCESS_CACHE_TTL_MS : ROOT_FAILURE_CACHE_TTL_MS;
            if (now - cachedRootAt < cacheTtl) {
                return cachedRoot;
            }
            boolean previousRoot = cachedRoot;
            cachedRoot = backend.isRoot();
            cachedRootAt = now;
            if (!rootStatusLogged || previousRoot != cachedRoot || lastLoggedRoot != cachedRoot) {
                rootStatusLogged = true;
                lastLoggedRoot = cachedRoot;
                OperationLogger.info("Root探测", "root", "result=" + (cachedRoot ? "available" : "unavailable"));
            }
            return cachedRoot;
        }
    }

    public static boolean isRootGrantedOrCached() {
        Boolean granted = Shell.isAppGrantedRoot();
        if (Boolean.TRUE.equals(granted)) {
            return true;
        }
        if (Boolean.FALSE.equals(granted)) {
            return false;
        }
        Shell cachedShell = Shell.getCachedShell();
        return cachedShell != null && cachedShell.isAlive() && cachedShell.isRoot();
    }

    public static Result run(String action, String detail, String... commands) {
        if (isKnownRootUnavailable()) {
            OperationLogger.warn(action, "root", appendResult(detail, "result=skip reason=root_unavailable"));
            return rootUnavailableResult();
        }
        Result result;
        try {
            result = backend().run(commands);
        } catch (Throwable throwable) {
            OperationLogger.error(action, "root", appendResult(detail, "error exception=" + throwable.getClass().getSimpleName()));
            return new Result(false, Collections.emptyList(), Collections.singletonList(throwable.getMessage()));
        }
        String status = result.isSuccess() ? "success" : "failed";
        String errorDetail = result.getErr().isEmpty() ? "" : " err=" + result.getErr();
        OperationLogger.info(action, "root", appendResult(detail, "result=" + status + errorDetail));
        return result;
    }

    public static boolean runSuccess(String action, String detail, String... commands) {
        return run(action, detail, commands).isSuccess();
    }

    public static Result runQuiet(String... commands) {
        if (isKnownRootUnavailable()) {
            return rootUnavailableResult();
        }
        try {
            return backend().run(commands);
        } catch (Throwable throwable) {
            return new Result(false, Collections.emptyList(), Collections.singletonList(throwable.getMessage()));
        }
    }

    static Result runWithOutput(String command) {
        if (isKnownRootUnavailable()) {
            return rootUnavailableResult();
        }
        try {
            return backend().runWithOutput(command);
        } catch (Throwable throwable) {
            return new Result(false, Collections.emptyList(),
                    Collections.singletonList(throwable.getClass().getSimpleName()));
        }
    }

    private static boolean isKnownRootUnavailable() {
        Backend backend = backend();
        long now = backend.elapsedRealtime();
        synchronized (ROOT_LOCK) {
            return !cachedRoot && now - cachedRootAt < ROOT_FAILURE_CACHE_TTL_MS;
        }
    }

    private static Result rootUnavailableResult() {
        return new Result(false, Collections.emptyList(), Collections.singletonList("root_unavailable"));
    }

    private static String appendResult(String detail, String result) {
        if (detail == null || detail.isEmpty()) {
            return result;
        }
        return detail + " " + result;
    }

    private static Backend backend() {
        Backend backend = testBackend;
        return backend != null ? backend : ShellBackend.INSTANCE;
    }

    public static final class Result {
        private final boolean success;
        private final Integer exitCode;
        private final List<String> out;
        private final List<String> err;

        public Result(boolean success, List<String> out, List<String> err) {
            this(success, null, out, err);
        }

        Result(boolean success, Integer exitCode, List<String> out, List<String> err) {
            this.success = success;
            this.exitCode = exitCode;
            this.out = out == null ? Collections.emptyList() : new ArrayList<>(out);
            this.err = err == null ? Collections.emptyList() : new ArrayList<>(err);
        }

        public boolean isSuccess() {
            return success;
        }

        Integer getExitCode() {
            return exitCode;
        }

        public List<String> getOut() {
            return new ArrayList<>(out);
        }

        public List<String> getErr() {
            return new ArrayList<>(err);
        }
    }

    private enum ShellBackend implements Backend {
        INSTANCE;

        @Override
        public boolean isRoot() {
            Boolean granted = Shell.isAppGrantedRoot();
            if (Boolean.FALSE.equals(granted)) {
                return false;
            }
            return Shell.getShell().isRoot();
        }

        @Override
        public Result run(String... commands) {
            Shell.Result result = Shell.cmd(commands).exec();
            return new Result(result.isSuccess(), result.getOut(), result.getErr());
        }

        @Override
        public Result runWithOutput(String command) {
            List<String> out = new ArrayList<>();
            List<String> err = new ArrayList<>();
            Shell.Result result = Shell.cmd(command).to(out, err).exec();
            int code = result.getCode();
            return new Result(result.isSuccess(), code == Shell.Result.JOB_NOT_EXECUTED ? null : code,
                    result.getOut(), result.getErr());
        }

        @Override
        public long elapsedRealtime() {
            return SystemClock.elapsedRealtime();
        }
    }
}
