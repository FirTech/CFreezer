package nep.timeline.cfreezer.hook.hooks.android.audio;

import android.media.AudioPlaybackConfiguration;

import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import nep.timeline.cfreezer.hook.entity.AppRecord;
import nep.timeline.cfreezer.hook.framework.AbstractMethodHook;
import nep.timeline.cfreezer.hook.framework.MethodHook;
import nep.timeline.cfreezer.hook.handlers.AudioHandler;
import nep.timeline.cfreezer.hook.services.AppService;
import nep.timeline.cfreezer.hook.threads.Handlers;
import nep.timeline.cfreezer.hook.virtuals.AudioPlaybackConfigurationReflect;

public class AudioStateHook extends MethodHook {
    public AudioStateHook(ClassLoader classLoader) {
        super(classLoader);
    }

    @Override
    public String getTargetClass() {
        return AudioPlaybackConfiguration.class.getTypeName();
    }

    @Override
    public String getTargetMethod() {
        return "handleStateEvent";
    }

    @Override
    public Object[] getTargetParam() {
        return new Object[0];
    }

    @Override
    public boolean shouldHookAllMethods() {
        return true;
    }

    @Override
    public XC_MethodHook getTargetHook() {
        return new AbstractMethodHook() {
            @Override
            protected void afterMethod(MethodHookParam param) {
                if (!(param.getResult() instanceof Boolean) || !((boolean) param.getResult()))
                    return;
                if (param.args == null || param.args.length == 0 || !(param.args[0] instanceof Integer))
                    return;

                int event = (int) param.args[0];
                if (AudioHandler.LISTEN_EVENT.contains(event)) {
                    AudioPlaybackConfigurationReflect reflect = new AudioPlaybackConfigurationReflect((AudioPlaybackConfiguration) param.thisObject);

                    Handlers.audio.post(() -> {
                        AudioHandler.invalidatePlaybackSnapshot();
                        List<AppRecord> appRecords = AppService.getByUid(reflect.getClientUid());
                        if (appRecords == null)
                            return;

                        int interfaceId = reflect.getPlayerInterfaceId();
                        for (AppRecord appRecord : appRecords) {
                            if (appRecord == null)
                                continue;

                            AudioHandler.call(appRecord, event, interfaceId);
                        }
                    });
                }
            }
        };
    }
}
