package com.re3thor.game;

import android.content.Context;

import java.io.File;

/** Where the game's files and settings are. In this app that is the app's external files folder
 *  itself. When the game is built as part of a collection, which holds several games in one app,
 *  BuildConfig.GAME_SUBDIR names the game's own subfolder there. Its settings then get their own
 *  name too. */
public final class GameFiles {
    /** The environment variable that tells the native side (re3_main.c) the folder. */
    public static final String ENV_DIR = "RE3_DIR";

    private GameFiles() {}

    public static File dir(Context c) {
        File d = c.getExternalFilesDir(null);
        if (d == null || BuildConfig.GAME_SUBDIR.isEmpty()) return d;
        File sub = new File(d, BuildConfig.GAME_SUBDIR);
        sub.mkdirs();
        return sub;
    }

    /** The name for a SharedPreferences file of this game. */
    public static String prefs(String name) {
        return BuildConfig.GAME_SUBDIR.isEmpty() ? name : BuildConfig.GAME_SUBDIR + "." + name;
    }
}
