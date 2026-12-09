package com.antigem.sclock.ipc;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;

/**
 * Invisible transparent Activity used as an automatic wake fallback when
 * background broadcasts to {@link BridgeReceiver} are deferred by Android/One UI.
 * Keeps the process alive just long enough for the bridge reply POST to finish.
 */
public class BridgeWakeActivity extends Activity {
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable timeoutFinish = this::finishSilent;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        );
        View v = new View(this);
        v.setBackgroundColor(0x00000000);
        setContentView(v);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        mainHandler.removeCallbacks(timeoutFinish);
        mainHandler.postDelayed(timeoutFinish, 5000L);
        BridgeDispatcher.dispatch(this, intent, () -> mainHandler.post(this::finishSilent));
    }

    private void finishSilent() {
        mainHandler.removeCallbacks(timeoutFinish);
        if (!isFinishing()) {
            finish();
            overridePendingTransition(0, 0);
        }
    }
}
