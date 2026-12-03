package nep.timeline.cfreezer.hook.services;

import org.junit.*;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public class DashboardEventRegressionTest {
    private static Path root;
    private static URLClassLoader loader;

    @BeforeClass public static void compileProductionEventChain() throws Exception {
        root = Files.createTempDirectory("dashboard-events");
        try {
            Map<String, String> sources = new LinkedHashMap<>();
            sources.put("android/os/IBinder.java", "package android.os; public interface IBinder {} ");
            sources.put("android/os/SystemClock.java", "package android.os; public class SystemClock { public static long now=10000; public static long elapsedRealtime(){return now;} public static long uptimeMillis(){return now;} }");
            sources.put("android/net/TrafficStats.java", """
                    package android.net;
                    public class TrafficStats {
                        public static long rxBytes;
                        public static long getUidRxBytes(int uid) { return rxBytes; }
                        public static long getUidTxBytes(int uid) { return 0; }
                    }
                    """);
            sources.put("android/os/Handler.java", "package android.os; public class Handler { public Handler(){} public Handler(Object looper){} public boolean post(Runnable r){return true;} public boolean postDelayed(Runnable r,long d){return true;} public void removeCallbacks(Runnable r){} }");
            sources.put("android/os/HandlerThread.java", "package android.os; public class HandlerThread { public HandlerThread(String n){} public void start(){} public Object getLooper(){return null;} }");
            sources.put("android/content/pm/ApplicationInfo.java", "package android.content.pm; public class ApplicationInfo { public int uid=10001; public String packageName=\"com.example.app\"; }");
            sources.put("android/content/Context.java", "package android.content; public class Context { public Object getContentResolver(){return null;} }");
            sources.put("android/provider/Settings.java", "package android.provider; public class Settings { public static class Global {public static boolean putString(Object r,String k,String v){return true;}} }");
            sources.put("de/robv/android/xposed/XposedHelpers.java", "package de.robv.android.xposed; public class XposedHelpers { public static Object callMethod(Object o,String n,Object... a){if(n.equals(\"size\"))return 0;throw new AssertionError(n);} public static Object callStaticMethod(Class<?> c,String n,Object... a){return null;} public static int getIntField(Object o,String n){return 0;} public static Object getObjectField(Object o,String n){return null;} }");
            sources.put("nep/timeline/cfreezer/hook/entity/AppRecord.java", """
                package nep.timeline.cfreezer.hook.entity;
                public class AppRecord {
                    private boolean frozen; private final AppState state=new AppState(this);
                    private final nep.timeline.cfreezer.hook.utils.RecoveryHold hold=new nep.timeline.cfreezer.hook.utils.RecoveryHold();
                    public nep.timeline.cfreezer.hook.utils.RecoveryHold recoveryHold(){return hold;}
                    private Object change;
                    public Object getFreezeMethodChange(){return change;}
                    public void setFreezeMethodChange(Object c){change=c;}
                    public boolean completeFreezeMethodChange(Object c){if(change!=c)return false;change=null;return true;}
                    private final java.util.List<nep.timeline.cfreezer.hook.virtuals.ProcessRecord> processes=new java.util.ArrayList<>();
                    public String getPackageName(){return "com.example.app";} public int getUserId(){return 0;} public int getUid(){return 10001;}
                    public AppState getAppState(){return state;} public boolean isFrozen(){return frozen;} public void setFrozen(boolean f){frozen=f;}
                    public String getLogTarget(){return "app";} public String getPackageNameWithUser(){return getPackageName();}
                    public android.content.pm.ApplicationInfo getApplicationInfo(){return new android.content.pm.ApplicationInfo();}
                    public String protection;
                    public String protectedReason(){return protection;}
                    public int changeExemptionReason(String reason){return 0;}
                    public void setWaitingForServiceCompletion(boolean waiting){}
                    private nep.timeline.cfreezer.hook.utils.UnfreezeTicket.ConfirmedThaw lastJobRelatedThaw;
                    public void setLastJobRelatedThaw(nep.timeline.cfreezer.hook.utils.UnfreezeTicket.ConfirmedThaw thaw){
                        lastJobRelatedThaw=thaw;
                    }
                    public nep.timeline.cfreezer.hook.utils.UnfreezeTicket.ConfirmedThaw getLastJobRelatedThaw(){
                        return lastJobRelatedThaw;
                    }
                    public void markMechanicalWake(){} public boolean consumeMechanicalWake(){return false;}
                    public boolean isMechanicalWake(){return false;}
                    private int generation;
                    public int freezeGeneration(){return generation;} public int bumpFreezeGeneration(){return ++generation;} public void forgetFrozen(){frozen=false;}
                    public java.util.List<nep.timeline.cfreezer.hook.virtuals.ProcessRecord> getProcessRecords(){return processes;}
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/entity/AppState.java", """
                package nep.timeline.cfreezer.hook.entity;
                public class AppState {
                    public AppState(AppRecord a){} private boolean network;
                    public boolean isAccountSyncActive(){return false;}
                    private boolean freezeVerificationFailed;
                    public boolean isFreezeVerificationFailed(){return freezeVerificationFailed;}
                    public void setFreezeVerificationFailed(boolean failed){freezeVerificationFailed=failed;}
                    public void rememberWake(nep.timeline.cfreezer.hook.utils.WakeLogContext wake,int generation){}
                    public String takeRefreezeLog(int generation){return "";}
                    public record NetworkSample(long rxBytes,long txBytes,long atMs,boolean measured,
                        nep.timeline.cfreezer.hook.utils.NetworkSpeedPolicy.TransferHold hold){
                        public boolean countersAvailable(){return rxBytes>=0 && txBytes>=0;}
                    }
                    private NetworkSample sample;
                    public NetworkSample getNetworkSample(){return sample;}
                    public void updateNetworkSample(NetworkSample expected,NetworkSample next){
                        if(!visible && sample==expected){sample=next;network=next.hold().isActive(android.os.SystemClock.now);}
                    }
                    public boolean clearNetworkSample(){boolean changed=network;sample=null;network=false;return changed;}
                    public boolean isNetworkActive(){return network;}
                    public long taskProtectionRemainingMs(){return 0L;}
                    private final nep.timeline.cfreezer.hook.utils.BroadcastRefreezeWindow broadcastWindow = new nep.timeline.cfreezer.hook.utils.BroadcastRefreezeWindow();
                    public nep.timeline.cfreezer.hook.utils.BroadcastRefreezeWindow getBroadcastWindow(){return broadcastWindow;}
                    private long idleServiceCleanupUntil;
                    public long getIdleServiceCleanupUntil(){return idleServiceCleanupUntil;}
                    public boolean beginIdleServiceCleanupGrace(long until){
                        if(visible || idleServiceCleanupUntil!=0L)return false;idleServiceCleanupUntil=until;return true;
                    }
                    private boolean visible; public boolean isVisible(){return visible;}
                    public boolean setVisible(boolean v){boolean c=visible!=v;visible=v;if(c && v)idleServiceCleanupUntil=0L;return c;}
                    public boolean isLocation(){return false;} public boolean isAudio(){return false;}
                    public java.util.Set<Integer> getInterfaceIds(){return java.util.Set.of();}
                    public long getLastPlaybackStartUptime(){return -1L;}
                    public long getLastPlaybackEvidenceUptime(){return -1L;}
                    public void setLastPlaybackEvidenceUptime(long v){}
                    public boolean setAudio(boolean v){return false;}
                    public boolean isCamera(){return false;} public boolean isRecording(){return false;} public boolean isVpn(){return false;}
                    public boolean isOverlay(){return false;}
                    public boolean setWaitingNotification(boolean b){return false;} public boolean isWaitingNotification(){return false;}
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/utils/WakeTargetSnapshot.java", """
                package nep.timeline.cfreezer.hook.utils;
                public class WakeTargetSnapshot {
                    public record Decision(String protectionReason,String temporaryReason){}
                    public static Decision cached(nep.timeline.cfreezer.hook.entity.AppRecord a){return null;}
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/virtuals/ProcessRecord.java", """
                package nep.timeline.cfreezer.hook.virtuals;
                import nep.timeline.cfreezer.hook.utils.*;
                public class ProcessRecord {
                    private boolean frozen; public int pid=12345; public long startTime=10L;
                    public FrozenRW.Method frozenMethod; public String frozenPath;
                    public int getPid(){return pid;} public int getLastKnownPid(){return pid;} public int recordedPid(){return pid;} public long recordedStartTime(){return startTime;}
                    public long getStartTime(){return startTime;} public int getRunningUid(){return 10001;} public int getUserId(){return 0;}
                    public String getPackageName(){return "com.example.app";} public String getProcessName(){return getPackageName();}
                    public Object getInstance(){return this;} public Object getSystemInstance(){return this;}
                    public boolean isDeathProcess(){return false;} public boolean isFrozen(){return frozen;} public void setFrozen(boolean b){frozen=b;}
                    public FrozenRW.Method getFrozenMethod(){return frozenMethod;} public String getFrozenPath(){return frozenPath;}
                    public void reconcileFrozenState(boolean b,FrozenRW.Method m,String p){frozen=b;}
                    public void markFrozen(FreezeVerificationResult r){frozen=r.verified();}
                    public Boolean foregroundServiceState(){return false;} public boolean hasOverlayUi(){return false;} public boolean hasForegroundServices(){return false;}
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/utils/FrozenRW.java", """
                package nep.timeline.cfreezer.hook.utils;
                public class FrozenRW {
                    public enum Method {V2,V1,SIGSTOP,UNVERIFIABLE}
                    public static boolean actual, uidFrozen, clearUidOnWrite; public static int freezeCalls;
                    public static boolean releaseCompletes, confirmWithoutWrite;
                    public static final java.util.Set<Integer> writes=new java.util.HashSet<>();
                    public static boolean isActuallyFrozen(int u,int p){return actual;}
                    public static ObservedFrozen observeFrozen(int u,int p){return new ObservedFrozen(actual?Method.V2:null,actual?"/sys/fs/cgroup/uid_"+u+"/cgroup.freeze":null);}
                    public static final class ObservedFrozen { private final Method m; private final String p; ObservedFrozen(Method m,String p){this.m=m;this.p=p;} public boolean frozen(){return m!=null;} public Method method(){return m;} public String path(){return p;} }
                    public static FreezeVerificationResult result=FreezeVerificationResult.notFrozen(Method.V2,null);
                    public static FreezeVerificationResult freezeAndVerify(int u,int p,boolean s){freezeCalls++;return result;}
                    public static FreezeVerificationResult freezeV2AndVerify(int u,int p,boolean s){return freezeAndVerify(u,p,s);}
                    public static boolean isUidScoped(Method m,String p){return false;}
                    public static Method lastThawMethod; public static String lastThawPath;
                    public static boolean thaw(int u,int p,Method m,String path){
                        writes.add(p); lastThawMethod=m; lastThawPath=path; return true;
                    }
                    public static boolean thawV2ForObservation(String path){
                        return !confirmWithoutWrite && thaw(10001,12345,Method.V2,path);
                    }
                    public static boolean thawUidScopeForObservation(int uid){return thawUidScope(uid);}
                    public static boolean isRecordedThawConfirmed(int u,int p,Method m,String path){
                        return releaseCompletes && (confirmWithoutWrite || writes.contains(p));
                    }
                    public static boolean supportsProcessScopedWhiteList(){return true;}
                    public static boolean isV1Selected(){return false;} public static boolean thawMembershipPid(int p){return true;}
                    public static boolean isUidScopeFrozen(int u){return uidFrozen;}
                    public static boolean thawUidScope(int u){if(clearUidOnWrite)uidFrozen=false;return true;}
                    public static boolean isSystemApplicationFreezeSupported(){return true;}
                    public static boolean resumeStopped(int pid){return true;}
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/utils/ProcessIdentity.java", """
                package nep.timeline.cfreezer.hook.utils;
                public class ProcessIdentity {
                    public static final long UNKNOWN=-1L;
                    public static long current=10L;
                    public static long startTime(int pid){return current;}
                    public static boolean isAlive(int pid){return current!=UNKNOWN;}
                    public static boolean matches(int pid,long expected){return isAlive(pid)&&expected==current;}
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/threads/CFreezerHandler.java", """
                package nep.timeline.cfreezer.hook.threads;
                import nep.timeline.cfreezer.hook.entity.AppRecord;
                public class CFreezerHandler {
                    public static int freezes,cleared,completed,releaseRetries,verificationRetries,retryGeneration; public static long delay;
                    public static boolean shouldDeferFreezeUntilDeadline(AppRecord a,boolean requeue){return false;}
                    public static boolean sendV2VerificationRetry(AppRecord a,long d,int generation){
                        verificationRetries++;
                        retryGeneration=generation;
                        delay=d;
                        return true;
                    }
                    public static void sendFreezeMessage(AppRecord a,long d){freezes++;delay=d;}
                    public static void sendFreezeMessageIgnoreMessages(AppRecord a,long d){freezes++;delay=d;}
                    public static void completeFreezeVerificationCheck(AppRecord a){completed++;}
                    public static void clearFreezeVerification(AppRecord a){cleared++;}
                    public static void removeIntervalUnfreezeMessage(AppRecord a){}
                    public static void recheckPendingFreezeMethodChange(AppRecord a){}
                    public static void removeAllAppMessages(AppRecord a){} public static void startFreezeVerification(AppRecord a){}
                    public static void sendIntervalUnfreezeMessage(AppRecord a,long d){} public static void scheduleRefreezeAtLeast(AppRecord a,long d){}
                    public static void schedulePushRefreeze(AppRecord a,long d){}
                    public static void sendLaunchRecoveryMessage(AppRecord a){}
                    public static boolean hasPendingFreeze(AppRecord a){return false;}
                    public static void retryEmptyFreezeRelease(AppRecord a,Runnable retry,long d){releaseRetries++;}
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/handlers/AudioHandler.java", "package nep.timeline.cfreezer.hook.handlers; public class AudioHandler {public static long prepareForFreeze(nep.timeline.cfreezer.hook.entity.AppRecord a){return 0L;}}");
            sources.put("nep/timeline/cfreezer/hook/threads/Handlers.java", "package nep.timeline.cfreezer.hook.threads; public class Handlers {public static final android.os.Handler network=new android.os.Handler(),alarms=new android.os.Handler();}");
            sources.put("nep/timeline/cfreezer/hook/log/Log.java", """
                package nep.timeline.cfreezer.hook.log;
                public class Log {
                    public static String lastInfo,lastActual;
                    public static int confirmedOnlyReceipts,visibleSuccesses;
                    public static void i(String s) {
                        lastInfo=s;
                        if(s.contains("ticketStage=actual ")) lastActual=s;
                        if(s.contains("ticketStage=receipt ") && s.contains("result=confirmed_without_attributed_write "))
                            confirmedOnlyReceipts++;
                        if(s.contains("decision=thaw ") || s.contains("decision=recover ")) visibleSuccesses++;
                    }
                    public static void d(String s){} public static void e(String s){}
                    public static void w(String s){} public static void w(String s,Throwable t){}
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/services/ActivityManagerService.java", "package nep.timeline.cfreezer.hook.services; public class ActivityManagerService { public static android.content.Context getContext(){return null;} public static String[] getPackagesForUid(int u){return null;} public static Object getPidsSelfLocked(){throw new AssertionError(\"unexpected reconcile\");} }");
            sources.put("nep/timeline/cfreezer/hook/utils/FreezeEligibility.java", "package nep.timeline.cfreezer.hook.utils; public class FreezeEligibility {public enum Reason {CONTROL_APPLICATION,ELIGIBLE} public record Decision(boolean eligible,Reason reason){public boolean exclusiveUid(){return false;}} public static Decision forRecord(nep.timeline.cfreezer.hook.entity.AppRecord a){return new Decision(true,Reason.ELIGIBLE);} public static boolean isControlApplication(String p){return false;} }");
            sources.put("nep/timeline/cfreezer/hook/utils/PKGUtils.java", "package nep.timeline.cfreezer.hook.utils; public class PKGUtils {public static boolean isSystemApp(android.content.pm.ApplicationInfo i){return false;} }");
            sources.put("nep/timeline/cfreezer/hook/utils/InputMethodData.java", "package nep.timeline.cfreezer.hook.utils; public class InputMethodData {public static boolean isCurrentInputMethod(String p,int u){return false;} }");
            sources.put("nep/timeline/cfreezer/hook/utils/LaunchFreezeGuard.java", "package nep.timeline.cfreezer.hook.utils; public class LaunchFreezeGuard {public static long remainingMs(String p,long n){return 0;} }");
            sources.put("nep/timeline/cfreezer/hook/utils/StartupFreezeGuard.java", "package nep.timeline.cfreezer.hook.utils; public class StartupFreezeGuard {public static long remainingBlockMs(){return 0;} }");
            sources.put("nep/timeline/cfreezer/hook/utils/BroadcastReceiverState.java", "package nep.timeline.cfreezer.hook.utils; public class BroadcastReceiverState {public static boolean hasAnyActiveReceivers(java.util.List<Object> l){return false;} public static java.util.List<String> recognizedReceiverFieldPaths(Object o){return java.util.List.of();} public static java.util.List<String> receiverLikeFieldNames(Object o){return java.util.List.of();} }");
            sources.put("nep/timeline/cfreezer/hook/hooks/android/oom/OomAdjustmentHook.java", """
                package nep.timeline.cfreezer.hook.hooks.android.oom;
                public class OomAdjustmentHook {
                    public static void applyForFrozenAppAsync(nep.timeline.cfreezer.hook.entity.AppRecord a) {}
                    public static void revokeForAppAsync(nep.timeline.cfreezer.hook.entity.AppRecord a) {}
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/services/PostFreezeMemoryMaintenance.java", "package nep.timeline.cfreezer.hook.services; public class PostFreezeMemoryMaintenance {public static boolean requestPreFreezeTrim(nep.timeline.cfreezer.hook.entity.AppRecord a,boolean s,boolean m){return false;} public static long preFreezeSettleDelayMs(){return 0;} public static void scheduleCompaction(nep.timeline.cfreezer.hook.entity.AppRecord a,java.util.List<nep.timeline.cfreezer.hook.virtuals.ProcessRecord> p,boolean s,boolean m){} }");
            sources.put("nep/timeline/cfreezer/hook/utils/FrameworkFreezeState.java", "package nep.timeline.cfreezer.hook.utils; public class FrameworkFreezeState {public static int mirrored; public static void mirrorFrozen(java.util.List<nep.timeline.cfreezer.hook.virtuals.ProcessRecord> p,boolean f){mirrored++;} public static void reportUidFrozen(int u,boolean f){} public static boolean isReceiverStart(int reason){return reason==3;} public static boolean isActivityReevaluation(int reason,String trigger){return false;} public static String activityContext(nep.timeline.cfreezer.hook.entity.AppRecord a,int reason){return \"\";} public static String describeUnfreezeReason(int reason){return \"amsReason=\"+reason;} }");
            sources.put("nep/timeline/cfreezer/hook/hooks/android/job/JobSchedulerWakeDeferral.java", """
                package nep.timeline.cfreezer.hook.hooks.android.job;
                import nep.timeline.cfreezer.hook.entity.AppRecord;
                public class JobSchedulerWakeDeferral {
                    public static boolean isExecutionProtected(AppRecord app){return false;}
                    public static void onRefrozen(AppRecord app){}
                }
                """);
            sources.put("nep/timeline/cfreezer/hook/services/EventHarness.java", """
                package nep.timeline.cfreezer.hook.services;
                import nep.timeline.cfreezer.hook.entity.*;
                import nep.timeline.cfreezer.hook.virtuals.ProcessRecord;
                import nep.timeline.cfreezer.hook.utils.*;
                import nep.timeline.cfreezer.hook.threads.CFreezerHandler;
                import nep.timeline.cfreezer.hook.GlobalVars;
                import nep.timeline.cfreezer.hook.configs.settings.*;
                import nep.timeline.cfreezer.shared.util.DashboardSnapshot;
                public class EventHarness {
                    static {
                        // The fixture pid (12345) does not exist in /proc; the live-process check is
                        // replaced so the projection contract is what the test measures.
                        nep.timeline.cfreezer.hook.services.SystemMonitorSnapshot.setLiveProcessCheckForTests(p -> true);
                    }
                    static AppRecord app(){
                        CFreezerService.setLifecycleReady(true);
                        GlobalVars.globalSettings=new GlobalSettings(); GlobalVars.globalSettings.networkSpeedCheck=true;
                        GlobalVars.applicationSettings=new ApplicationSettings();
                        AppRecord a=new AppRecord(); a.getProcessRecords().add(new ProcessRecord()); return a;
                    }
                    static void check(boolean b,String message){if(!b)throw new AssertionError(message);}
                    static DashboardSnapshot.RuntimeSummary summary(){return SystemMonitorSnapshot.dashboardSummary(CoreMonitorNotifier.activeReasonsSnapshot());}
                    public static void shareAndParallelThawAccounting() {
                        AppRecord a=app();
                        ProcessRecord process=a.getProcessRecords().get(0);
                        process.frozenMethod=FrozenRW.Method.V2;
                        process.frozenPath="/sys/fs/cgroup/uid_10001/pid_12345/cgroup.freeze";
                        FrozenRW.releaseCompletes=true;
                        FrozenRW.actual=true;
                        a.setFrozen(true);
                        process.setFrozen(true);
                        var share=UnfreezeTicket.authorize(a,UnfreezeTicket.Authorization.SHARESHEET_SELECTION);
                        check(share!=null && CFreezerService.recoverWithAuthorization(a,"启动前解冻",null,share),
                                "share did not resume the frozen target");
                        var snapshot=FreezeObservability.dashboardSnapshotInMemory();
                        check(snapshot.recoveries==1 && snapshot.thaws==0,"share did not record the only actual recovery");
                        var log=nep.timeline.cfreezer.hook.log.Log.lastActual;
                        check(log!=null && log.contains("requestId="+share.requestId()),"share did not own the write");

                        // Replay contenders that had seen the old frozen state, after the writer cleared the knob.
                        FrozenRW.confirmWithoutWrite=true;
                        a.setFrozen(true);
                        process.setFrozen(true);
                        var window=UnfreezeTicket.authorize(a,UnfreezeTicket.Authorization.VISIBLE_WINDOW);
                        CFreezerService.thawWithAuthorization(a,window);
                        a.setFrozen(true);
                        process.setFrozen(true);
                        CFreezerService.thaw(a,UnfreezeTicket.KernelThawSource.SYNC_BINDER_TRANSACTION);
                        a.setFrozen(true);
                        process.setFrozen(true);
                        var lateShare=UnfreezeTicket.authorize(a,UnfreezeTicket.Authorization.SHARESHEET_SELECTION);
                        check(CFreezerService.recoverWithAuthorization(a,"启动前解冻",null,lateShare),
                                "a confirmation-only launch must still complete recovery");

                        snapshot=FreezeObservability.dashboardSnapshotInMemory();
                        check(snapshot.recoveries==1 && snapshot.thaws==0 && snapshot.timeline.size()==1,
                                "confirmation-only contenders doubled dashboard accounting");
                        check(nep.timeline.cfreezer.hook.log.Log.confirmedOnlyReceipts==3,
                                "contender shadow receipts disappeared");
                        check(nep.timeline.cfreezer.hook.log.Log.visibleSuccesses==1
                                && log.equals(nep.timeline.cfreezer.hook.log.Log.lastActual),
                                "a confirmation-only contender was counted as another write");
                        check(!a.isFrozen(),"confirmation-only path did not reconcile state");
                    }
                    public static void configThawSource() {
                        AppRecord a=app();
                        ProcessRecord p=a.getProcessRecords().get(0);
                        a.setFrozen(true);
                        p.setFrozen(true);
                        p.startTime=10L;
                        p.frozenMethod=FrozenRW.Method.V2;
                        p.frozenPath="/sys/fs/cgroup/uid_10001/pid_12345/cgroup.freeze";

                        CFreezerService.thawAfterConfigReload(a);
                        check(a.getLastJobRelatedThaw()==null,"unconfirmed write was linked to a Job");
                        check(nep.timeline.cfreezer.hook.log.Log.lastActual==null,"unconfirmed write was logged as actual");
                        FrozenRW.releaseCompletes=true;
                        int generation=a.freezeGeneration();
                        CFreezerService.thawAfterConfigReload(a);
                        var confirmed=a.getLastJobRelatedThaw();
                        check(confirmed!=null && confirmed.source()==UnfreezeTicket.KernelThawSource.CONFIG_RELOAD,
                                "configuration thaw lost its actual executor source");
                        check(confirmed.matchesGeneration(a.getUid(),generation,a.freezeGeneration()),
                                "confirmed request belongs to the wrong UID or freeze generation");
                        String actual=nep.timeline.cfreezer.hook.log.Log.lastActual;
                        check(actual!=null && actual.contains("requestId="+confirmed.ticket().requestId()+" ")
                                && actual.contains("kernelThawSource=CONFIG_RELOAD"),
                                "actual write receipt did not carry the configuration request ID and source");
                        CFreezerService.thawForScheduledJob(a);
                        check(a.getLastJobRelatedThaw()==confirmed,"a no-op Job recheck replaced the confirmed write");
                    }
                    static void modeChange(FrozenRW.Method method,String path) {
                        AppRecord a=app();
                        ProcessRecord p=a.getProcessRecords().get(0);
                        p.setFrozen(true); p.startTime=10L; a.setFrozen(true);
                        p.frozenMethod=method; p.frozenPath=path;
                        Object request=new Object();
                        a.setFreezeMethodChange(request);
                        FrozenRW.releaseCompletes=false;
                        check(!CFreezerService.releaseForFreezeMethodChange(a),"unconfirmed release was accepted");
                        check(FrozenRW.lastThawMethod==method && java.util.Objects.equals(FrozenRW.lastThawPath,path),
                                "thaw did not use the mechanism and path stored at freeze time");
                        check(a.isFrozen()&&p.isFrozen(),"old claim must survive an unconfirmed release");
                        check(CFreezerHandler.freezes==0,"refreeze was queued before old release");
                        FrozenRW.releaseCompletes=true;
                        check(CFreezerService.releaseForFreezeMethodChange(a),"confirmed release failed");
                        check(!a.isFrozen()&&!p.isFrozen(),"confirmed release should clear the old state");
                        CFreezerService.completeFreezeMethodChange(java.util.List.of(a),new Object());
                        check(a.getFreezeMethodChange()==request&&CFreezerHandler.freezes==0,"stale request was accepted");
                        CFreezerService.completeFreezeMethodChange(java.util.List.of(a),request);
                        check(a.getFreezeMethodChange()==null&&CFreezerHandler.freezes==1,"eligible app was not requeued");
                    }
                    public static void modeChangeV2() {
                        modeChange(FrozenRW.Method.V2,"/sys/fs/cgroup/uid_10001/pid_12345/cgroup.freeze");
                    }
                    public static void modeChangeSigstop() { modeChange(FrozenRW.Method.SIGSTOP,null); }
                    public static void recycledPid() {
                        AppRecord a=app();
                        ProcessRecord p=a.getProcessRecords().get(0);
                        p.setFrozen(true); p.startTime=99L; a.setFrozen(true);
                        check(CFreezerService.releaseForFreezeMethodChange(a),"obsolete process claim survived");
                        check(FrozenRW.writes.isEmpty(),"thaw targeted a reused pid");
                    }
                    public static void network() {
                        AppRecord a=app();
                        GlobalVars.applicationSettings.networkCheckApps.add("com.example.app#0");
                        FrozenRW.actual=true;
                        CFreezerService.freezer(a);
                        check(FrozenRW.freezeCalls==0,"freeze ran before the first complete network sample");
                        check(CFreezerHandler.delay==2000L,"freeze did not schedule the second reading");
                        android.os.SystemClock.now+=1000;
                        CFreezerService.freezer(a);
                        check(FrozenRW.freezeCalls==0,"an early freeze request bypassed the sampling window");
                        check(CFreezerHandler.delay==1000L,"early retry restarted the window");
                        android.net.TrafficStats.rxBytes=1024*1024;
                        android.os.SystemClock.now+=1000;
                        CFreezerService.freezer(a);
                        check(a.getAppState().isNetworkActive(),"transfer did not activate protection");
                        check(FrozenRW.freezeCalls==0,"app froze while transferring data");
                        check(CFreezerHandler.delay==5000L,"active transfer was not scheduled for a timely retry");
                        check("NETWORK".equals(summary().activeReasons.get("com.example.app#0")),"network fixture was not published");
                        android.os.SystemClock.now+=5000;
                        CFreezerService.freezer(a);
                        check(FrozenRW.freezeCalls==0,"first idle sample interrupted the transfer");
                        android.os.SystemClock.now+=5000;
                        CFreezerService.freezer(a);
                        check(FrozenRW.freezeCalls==0,"second idle sample interrupted the transfer");
                        android.os.SystemClock.now+=5000;
                        CFreezerService.freezer(a);
                        check(FrozenRW.freezeCalls==1,"idle app was not frozen after the hold expired");
                        check(!a.getAppState().isNetworkActive(),"sample did not end network activity");
                        check(!"NETWORK".equals(summary().activeReasons.get("com.example.app#0")),"expired NETWORK still published");
                    }
                    public static void rollback() throws Exception {
                        AppRecord a=app(); a.setFrozen(true); a.getProcessRecords().get(0).setFrozen(true);
                        CoreMonitorNotifier.notifyAppStateChanged(a,"freeze");
                        java.lang.reflect.Method rollback=CFreezerService.class.getDeclaredMethod("rollbackVerifiedProcesses",AppRecord.class,java.util.List.class,java.util.List.class);
                        rollback.setAccessible(true); rollback.invoke(null,a,a.getProcessRecords(),java.util.List.of());
                        check(!a.isFrozen()&&!a.getProcessRecords().get(0).isFrozen(),"rollback did not clear records");
                        check(summary().frozenProcesses==0,"rollback did not synchronize process projection");
                        check(CFreezerHandler.freezes==0,"synchronization scheduled new policy work");
                    }
                    public static void frameworkBroadcastRecovery() {
                        AppRecord a=app();
                        ProcessRecord process=a.getProcessRecords().get(0);
                        process.frozenMethod=FrozenRW.Method.V2;
                        process.frozenPath="/sys/fs/cgroup/uid_10001/cgroup.freeze";
                        process.setFrozen(true);
                        a.setFrozen(true);
                        FrozenRW.actual=true;
                        FrozenRW.releaseCompletes=true;
                        var ticket=nep.timeline.cfreezer.hook.utils.UnfreezeTicket.issue(a.getUid(),a.freezeGeneration(),
                                nep.timeline.cfreezer.hook.utils.UnfreezeTicket.Origin.AMS_HANDOFF);
                        CFreezerService.recoverFromFramework(a,process.pid,3,"AMS",ticket);

                        check(!a.isFrozen() && !process.isFrozen(),"framework receiver did not thaw");
                        check(a.recoveryHold().remainingMs(android.os.SystemClock.now)==0L,
                                "broadcast thaw incorrectly started the exponential framework hold");
                        check(a.getAppState().getBroadcastWindow().active() && CFreezerHandler.delay==15000L,
                                "framework receiver did not schedule a bounded broadcast window");
                    }

                    public static void verificationRetry() {
                        AppRecord a=app();
                        CFreezerService.freezer(a);
                        check(FrozenRW.freezeCalls==1 && !a.isFrozen(),"first failed verification was published as frozen");
                        check("FREEZE_VERIFY_FAILED".equals(CFreezerService.monitorReasonCode(a)),
                                "failed freeze was reported as ordinary running");
                        check(CFreezerHandler.verificationRetries==1 && CFreezerHandler.delay==1000L,
                                "successful rollback did not schedule exactly one delayed retry");
                        CFreezerService.retryV2Verification(a,CFreezerHandler.retryGeneration);
                        check(FrozenRW.freezeCalls==2 && !a.isFrozen(),"retry did not attempt to freeze exactly once");
                        check(CFreezerHandler.verificationRetries==1 && CFreezerHandler.freezes==0,
                                "failed retry started another freeze cycle");
                        check("FREEZE_VERIFY_FAILED".equals(CoreMonitorNotifier.activeReasonsSnapshot().get("com.example.app#0")),
                                "failed verification was missing from the monitor");
                        check(nep.timeline.cfreezer.hook.log.Log.lastInfo.contains("结果=失败")
                                    && nep.timeline.cfreezer.hook.log.Log.lastInfo.contains("NOT_FROZEN"),
                                "retry log did not retain the failure reason");
                    }

                    public static void verificationRetrySuccess() {
                        AppRecord a=app();
                        CFreezerService.freezer(a);
                        FrozenRW.result=new nep.timeline.cfreezer.hook.utils.FreezeVerificationResult(
                                FrozenRW.Method.V2, nep.timeline.cfreezer.hook.utils.FreezeVerificationResult.Status.VERIFIED,
                                true, "/sys/fs/cgroup/uid_10001/cgroup.freeze");
                        CFreezerService.retryV2Verification(a,CFreezerHandler.retryGeneration);
                        check(FrozenRW.freezeCalls==2 && a.isFrozen() && a.getProcessRecords().get(0).isFrozen(),
                                "verified retry did not update the frozen state");
                        check(!a.getAppState().isFreezeVerificationFailed(),
                                "verified retry retained the active failure tag");
                        check(nep.timeline.cfreezer.hook.log.Log.lastInfo.contains("结果=成功"),
                                "verified retry was not logged as successful");
                    }

                    public static void verificationRetrySkipped() {
                        AppRecord a=app();
                        CFreezerService.freezer(a);
                        a.protection="新豁免";
                        CFreezerService.retryV2Verification(a,CFreezerHandler.retryGeneration);
                        check(FrozenRW.freezeCalls==1 && CFreezerHandler.freezes==0,
                                "retry bypassed the new exemption or created another check");
                        check(nep.timeline.cfreezer.hook.log.Log.lastInfo.contains("结果=跳过"),
                                "retry skip was not visible in the log");
                        a.protection=null;
                        a.bumpFreezeGeneration();
                        CFreezerService.retryV2Verification(a,CFreezerHandler.retryGeneration);
                        check(FrozenRW.freezeCalls==1,"a stale retry wrote to the freezer");
                    }

                    public static void orphanRecovery() {
                        AppRecord a=app();
                        a.getProcessRecords().clear();
                        a.setFrozen(true);
                        FrozenRW.uidFrozen=true;
                        CFreezerService.releaseFreezeForEmptyRecord(a);
                        check(a.isFrozen() && CFreezerHandler.releaseRetries==1,
                                "a successful write did not confirm that the UID actually thawed");
                        check(!CFreezerService.recoverFrozenApp(a,"启动前解冻"),
                                "launch recovery reported an unconfirmed thaw");
                        FrozenRW.clearUidOnWrite=true;
                        check(CFreezerService.recoverFrozenApp(a,"启动前解冻"),
                                "cold start did not recover the residual UID freeze");
                        check(!FrozenRW.uidFrozen && !a.isFrozen(), "successful recovery did not clear state");
                    }
                    public static void refreeze() throws Exception {
                        AppRecord a=app(); a.setFrozen(true); a.getProcessRecords().get(0).setFrozen(true);
                        CoreMonitorNotifier.notifyAppStateChanged(a,"freeze");
                        check(summary().frozenApplications==1,"frozen fixture was not published");
                        FrozenRW.actual=false;
                        CFreezerService.verifyFrozenOrRefreeze(a);
                        check(!a.isFrozen()&&!a.getProcessRecords().get(0).isFrozen(),"policy did not confirm thaw and failed freeze");
                        check(FrozenRW.freezeCalls==1,"refreeze count changed");
                        check(CFreezerHandler.cleared==1,"verification policy changed");
                        DashboardSnapshot.RuntimeSummary value=summary();
                        check(value.frozenApplications==0&&value.frozenProcesses==0,"confirmed external thaw remained frozen in dashboard");
                        check("FREEZE_VERIFY_FAILED".equals(value.activeReasons.get("com.example.app#0")),
                                "failed repair lost the verification failure in the monitor");
                    }
                }
                """);
            List<String> args = new ArrayList<>();
            String production = Paths.get(SystemMonitorSnapshot.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
            String android = Paths.get(android.os.IBinder.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
            args.addAll(List.of(Paths.get(System.getProperty("java.home"), "bin", "javac").toString(), "-cp", production + java.io.File.pathSeparator + android, "-d", root.toString()));
            for (Map.Entry<String, String> entry : sources.entrySet()) {
                Path file = root.resolve(entry.getKey()); Files.createDirectories(file.getParent()); Files.writeString(file, entry.getValue()); args.add(file.toString());
            }
            Path main = Paths.get("src/main/java"); if (!Files.exists(main)) main = Paths.get("app/src/main/java");
            for (String source : List.of("services/CFreezerService", "services/NetworkSpeedMonitor", "services/SystemMonitorSnapshot", "utils/CoreMonitorNotifier", "utils/UidFreezeFollowerPolicy"))
                args.add(main.resolve("nep/timeline/cfreezer/hook/" + source + ".java").toString());
            Process compiler = new ProcessBuilder(args).redirectErrorStream(true).start();
            String output = new String(compiler.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(output, 0, compiler.waitFor());
            loader = new URLClassLoader(new java.net.URL[] {root.toUri().toURL(), Paths.get(production).toUri().toURL(), Paths.get(android).toUri().toURL()}, null);
        } catch (Throwable failure) {
            try { cleanup(); } catch (Exception cleanupFailure) { failure.addSuppressed(cleanupFailure); }
            throw failure;
        }
    }

    @AfterClass public static void cleanup() throws Exception {
        if (loader != null) {
            loader.close();
            loader = null;
        }
        if (root != null && Files.exists(root)) {
            try (java.util.stream.Stream<Path> paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        root = null;
    }

    private void run(String method) throws Exception {
        try (URLClassLoader isolated = new URLClassLoader(loader.getURLs(), null)) {
            isolated.loadClass("nep.timeline.cfreezer.hook.services.EventHarness").getMethod(method).invoke(null);
        }
    }
    @Test public void automatedFreezeWaitsForNetworkSampleAndRetriesAfterTransfer() throws Exception { run("network"); }
    @Test public void confirmedExternalThawAndFailedRefreezeUpdateProcessProjection() throws Exception { run("refreeze"); }
    @Test public void rollbackSynchronizesWithoutSchedulingPolicyWork() throws Exception { run("rollback"); }
    @Test public void frameworkReceiverThawRefreezesThroughBroadcastPolicy() throws Exception { run("frameworkBroadcastRecovery"); }
    @Test public void failedV2VerificationSchedulesOneRetryWithoutLooping() throws Exception { run("verificationRetry"); }
    @Test public void successfulV2RetryPublishesFrozenState() throws Exception { run("verificationRetrySuccess"); }
    @Test public void v2RetryRechecksProtectionAndGeneration() throws Exception { run("verificationRetrySkipped"); }
    @Test public void coldLaunchWaitsForKernelConfirmedUidThaw() throws Exception { run("orphanRecovery"); }
    @Test public void methodChangeRetainsOldV2ClaimUntilConfirmedAndRejectsStaleRequests() throws Exception { run("modeChangeV2"); }
    @Test public void methodChangeResumesTheRecordedSigstopClaimBeforeRequeueing() throws Exception { run("modeChangeSigstop"); }
    @Test public void methodChangeDoesNotThawRecycledPid() throws Exception { run("recycledPid"); }
    @Test public void shareWindowAndBinderOnlyCountTheRecoveryThatWroteToTheKernel() throws Exception {
        run("shareAndParallelThawAccounting");
    }
    @Test public void configurationThawIsLinkedOnlyAfterTheExecutorConfirmsTheWrite() throws Exception {
        run("configThawSource");
    }
}
