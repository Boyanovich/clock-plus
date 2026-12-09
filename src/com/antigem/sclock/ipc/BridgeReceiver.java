package com.antigem.sclock.ipc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BridgeReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!BridgeDispatcher.isValid(intent)) return;
        PendingResult pending = goAsync();
        BridgeDispatcher.dispatch(context, intent, pending::finish);
    }
}
