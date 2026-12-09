package com.re3thor.game;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;

import java.io.File;

/**
 * Leaving to the menu (or a restart after the window failed to draw), second half: runs in its own process (":restart"), waits for the game's process
 * to be gone, then starts the game again, which comes up at its title screen. With EXTRA_MENU
 * (Back, then BACK TO THE MENU) it opens the app's menu instead: the app's launcher activity
 * (the start screen, or the Collection's menu).
 */
public class RestartActivity extends Activity {
    static final String EXTRA_PID = "pid", EXTRA_MENU = "menu";

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int pid = getIntent().getIntExtra(EXTRA_PID, -1);
        int tries = getIntent().getIntExtra(GameActivity.EXTRA_TRIES, 0);
        String exe = getIntent().getStringExtra(GameActivity.EXTRA_EXE);
        boolean menu = getIntent().getBooleanExtra(EXTRA_MENU, false);
        new Thread(() -> {
            for (int i = 0; i < 50 && pid > 0 && new File("/proc/" + pid).exists(); i++) {
                try { Thread.sleep(100); } catch (InterruptedException e) { break; }
            }
            runOnUiThread(() -> {
                Intent next = menu ? getPackageManager().getLaunchIntentForPackage(getPackageName()) : null;
                if (next == null) next = new Intent(this, GameActivity.class)
                        .putExtra(GameActivity.EXTRA_TRIES, tries)
                        .putExtra(GameActivity.EXTRA_EXE, exe);
                startActivity(next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                finish();
                overridePendingTransition(0, 0);
                Process.killProcess(Process.myPid());
            });
        }).start();
    }
}
