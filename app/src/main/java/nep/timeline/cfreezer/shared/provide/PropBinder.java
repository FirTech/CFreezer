package nep.timeline.cfreezer.shared.provide;

import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

import nep.timeline.cfreezer.shared.binders.PropInterface;
import nep.timeline.cfreezer.binder.BinderService;

public class PropBinder extends PropInterface.Stub {
    public static PropInterface getInstance() {
        IBinder binder = BinderService.getBinder("Prop");
        if (binder == null)
            return null;
        IInterface localInterface = binder.queryLocalInterface(DESCRIPTOR);
        return !(localInterface instanceof PropInterface) ? new Proxy(binder) : (PropInterface) localInterface;
    }

    @Override
    public String get(String prop) throws RemoteException { throw new UnsupportedOperationException(); }
}
