package nep.timeline.cfreezer.shared.provide;

import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

import nep.timeline.cfreezer.shared.binders.LogInterface;
import nep.timeline.cfreezer.binder.BinderService;

public class LogBinder extends LogInterface.Stub {
    public static LogInterface getInstance() {
        IBinder binder = BinderService.getBinder("Log");
        if (binder == null)
           return null;
        IInterface localInterface = binder.queryLocalInterface(DESCRIPTOR);
        return !(localInterface instanceof LogInterface) ? new Proxy(binder) : (LogInterface) localInterface;
    }

    @Override
    public void e(String msg) throws RemoteException { throw new UnsupportedOperationException(); }

    @Override
    public void i(String msg) throws RemoteException { throw new UnsupportedOperationException(); }

    @Override
    public void w(String msg) throws RemoteException { throw new UnsupportedOperationException(); }

    @Override
    public void d(String msg) throws RemoteException { throw new UnsupportedOperationException(); }
}
