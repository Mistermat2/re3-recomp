package com.re3thor.game;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;

import java.io.File;

/**
 * Soft reset (or a restart after the window failed to draw), second half: runs in its own process (":restart"), waits for the game's process
 * to be gone, then starts the game again, which comes up at its title screen.
 */
public class RestartActivity extends Activity {
    static final String EXTRA_PID = "pid";

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int pid = getIntent().getIntExtra(EXTRA_PID, -1);
        int tries = getIntent().getIntExtra(GameActivity.EXTRA_TRIES, 0);
        String exe = getIntent().getStringExtra(GameActivity.EXTRA_EXE);
        new Thread(() -> {
            for (int i = 0; i < 50 && pid > 0 && new File("/proc/" + pid).exists(); i++) {
                try { Thread.sleep(100); } catch (InterruptedException e) { break; }
            }
            runOnUiThread(() -> {
                startActivity(new Intent(this, GameActivity.class)
                        .putExtra(GameActivity.EXTRA_TRIES, tries)
                        .putExtra(GameActivity.EXTRA_EXE, exe)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                finish();
                overridePendingTransition(0, 0);
                Process.killProcess(Process.myPid());
            });
        }).start();
    }
}
