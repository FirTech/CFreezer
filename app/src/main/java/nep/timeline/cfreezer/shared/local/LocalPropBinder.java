package nep.timeline.cfreezer.shared.local;

import android.os.RemoteException;

import java.util.List;

import nep.timeline.cfreezer.shared.binders.PropInterface;

public class LocalPropBinder extends PropInterface.Stub {
    @Override
    public String get(String prop) throws RemoteException {
        List<String> out = RootCommandExecutor.runQuiet("getprop " + LocalFileBinder.quote(prop)).getOut();
        return out.isEmpty() ? "" : out.get(0);
    }
}
