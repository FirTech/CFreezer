package nep.timeline.cfreezer.shared.provide;

import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

import java.util.List;

import nep.timeline.cfreezer.shared.binders.ApplicationInterface;
import nep.timeline.cfreezer.binder.BinderService;

public class ApplicationBinder extends ApplicationInterface.Stub {
    public static ApplicationInterface getInstance() {
        IBinder binder = BinderService.getBinder("Application");
        if (binder == null)
            return null;
        IInterface localInterface = binder.queryLocalInterface(DESCRIPTOR);
        return !(localInterface instanceof ApplicationInterface) ? new Proxy(binder) : (ApplicationInterface) localInterface;
    }

    @Override
    public List<String> getRunningApplication() throws RemoteException { throw new UnsupportedOperationException(); }

    @Override
    public List<String> getRunningApplicationState() throws RemoteException { throw new UnsupportedOperationException(); }

    @Override
    public String getDashboardSnapshot() throws RemoteException { return null; }
}
