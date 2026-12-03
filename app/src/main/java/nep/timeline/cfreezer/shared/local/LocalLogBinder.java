package nep.timeline.cfreezer.shared.local;

import android.os.RemoteException;
import nep.timeline.cfreezer.shared.binders.LogInterface;

public class LocalLogBinder extends LogInterface.Stub {
    @Override
    public void i(String msg) throws RemoteException {
        OperationLogger.info("日志", "LogBinder", msg);
    }

    @Override
    public void e(String msg) throws RemoteException {
        OperationLogger.error("日志", "LogBinder", msg);
    }

    @Override
    public void d(String msg) throws RemoteException {
        OperationLogger.info("调试日志", "LogBinder", msg);
    }

    @Override
    public void w(String msg) throws RemoteException {
        OperationLogger.warn("日志", "LogBinder", msg);
    }
}
