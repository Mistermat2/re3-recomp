package com.re3thor.setup;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.DocumentsContract;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.re3thor.game.BuildConfig;
import com.re3thor.game.GameActivity;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The app's front door. With the game files in place (the app's external files folder) it goes
 * straight to the game, making the tracker's map files first if they're missing. Otherwise it
 * asks for the user's own GOG Resident Evil 3 folder (copied to the device), checks it holds
 * the ResidentEvil3.exe this build was made from, copies the game files over and makes the map
 * files from them (MapExport). Saves already in the app are never replaced.
 *
 * Only the GOG release: the Steam one's exe is wrapped in copy protection (Enigma Protector)
 * that this project doesn't remove.
 */
public final class SetupActivity extends Activity {
    /** Start with this extra set to show the setup screen even when the game is in place. */
    public static final String EXTRA_SETUP = "setup";
    private static final String TAG = "re3setup";
    private static final int PICK = 1;
    private static final int ROFS = 15;
    /** The GOG exe's PE SizeOfImage (as tools/lift.py checks), when the build has no exe hash. */
    private static final int GOG_SIZE_OF_IMAGE = 0x667000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private File gameDir;
    private TextView body, status;
    private Button choose;
    private ProgressBar bar;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        gameDir = getExternalFilesDir(null);
        boolean force = getIntent().getBooleanExtra(EXTRA_SETUP, false);
        if (!force && gameReady(gameDir)) {
            if (mapsReady(gameDir)) { startGame(); return; }
            buildUi();
            body.setText("Making the tracker's map from your game files…");
            choose.setVisibility(View.GONE);
            run(() -> { makeMaps(); return null; });
            return;
        }
        buildUi();
    }

    // ---------------------------------------------------------------- screens

    private void buildUi() {
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFF101114);
        int pad = (int) (48 * dp);
        root.setPadding(pad, pad / 2, pad, pad / 2);

        TextView title = text(26, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("Resident Evil 3: set up");
        root.addView(title);

        body = text(17, 0xFFCFCFD4);
        body.setText("Choose the folder of your GOG copy of Resident Evil 3: the one with "
                + "ResidentEvil3.exe and Rofs1.dat in it. Copy it from your PC to this device first, "
                + "for example into Download/RE3.\n\nThe game files are copied into the app "
                + "(about 360 MB) and the tracker's map is made from them. The Steam release "
                + "can't be used: its game program is copy-protected.");
        body.setPadding(0, (int) (16 * dp), 0, (int) (20 * dp));
        root.addView(body);

        choose = new Button(this);
        choose.setText("Choose folder");
        choose.setAllCaps(false);
        choose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        choose.setOnClickListener(v -> pick());
        root.addView(choose, new LinearLayout.LayoutParams((int) (260 * dp), LinearLayout.LayoutParams.WRAP_CONTENT));

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setVisibility(View.GONE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (int) (12 * dp));
        lp.topMargin = (int) (20 * dp);
        root.addView(bar, lp);

        status = text(15, 0xFF8A8A90);
        status.setPadding(0, (int) (10 * dp), 0, 0);
        root.addView(status);

        setContentView(root);
        hideBars();
        choose.requestFocus();
    }

    private TextView text(int sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private void hideBars() {
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.hide(WindowInsets.Type.systemBars());
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    private void pick() {
        if (busy) return;
        // Start in Download: the picker can't use the storage root or Download itself,
        // so the game folder is one tap away from here.
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents", "primary:Download"));
        startActivityForResult(i, PICK);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        choose.setEnabled(false);
        bar.setVisibility(View.VISIBLE);
        bar.setProgress(0);
        run(() -> { importFrom(tree); makeMaps(); return null; });
    }

    /** Runs the work off the UI thread; on success starts the game, on failure says why. */
    private void run(Work w) {
        busy = true;
        new Thread(() -> {
            try {
                w.run();
                ui.post(this::startGame);
            } catch (Exception e) {
                Log.w(TAG, "setup failed", e);
                String msg = e instanceof SetupException ? e.getMessage() : "Something went wrong: " + e;
                ui.post(() -> {
                    busy = false;
                    if (status != null) { status.setTextColor(0xFFFF6B6B); status.setText(msg); }
                    if (choose != null) { choose.setVisibility(View.VISIBLE); choose.setEnabled(true); choose.requestFocus(); }
                    if (bar != null) bar.setVisibility(View.GONE);
                });
            }
        }, "setup").start();
    }

    private interface Work { Object run() throws Exception; }

    private static final class SetupException extends Exception {
        SetupException(String m) { super(m); }
    }

    private void say(String s) { ui.post(() -> { status.setTextColor(0xFF8A8A90); status.setText(s); }); }

    private void progress(long done, long total) {
        int p = total > 0 ? (int) (done * 1000 / total) : 0;
        ui.post(() -> bar.setProgress(p));
    }

    private void startGame() {
        startActivity(new Intent(this, GameActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
        overridePendingTransition(0, 0);
    }

    // ---------------------------------------------------------------- checks

    private static boolean gameReady(File dir) {
        if (!new File(dir, "ResidentEvil3.exe").isFile()) return false;
        for (int i = 1; i <= ROFS; i++) if (!new File(dir, "Rofs" + i + ".dat").isFile()) return false;
        File[] movies = new File(dir, "zmovie").listFiles();
        return movies != null && movies.length > 0;
    }

    private static boolean mapsReady(File dir) {
        File items = new File(dir, "items");
        String[] pics = items.list();
        return new File(dir, "mapdata.json").isFile() && gamemapCurrent(new File(dir, "gamemap.json"))
                && pics != null && pics.length > 0;
    }

    /** gamemap.json is there and made by this version of MapExport (or a later one). */
    private static boolean gamemapCurrent(File f) {
        if (!f.isFile()) return false;
        try {
            JSONObject o = new JSONObject(new String(MapExport.readFile(f), StandardCharsets.UTF_8));
            return o.optInt("version") >= MapExport.GAMEMAP_VERSION;
        } catch (Exception e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- import

    /** A file or folder in the chosen tree. */
    private static final class Doc {
        final String id, name; final boolean dir; final long size;
        Doc(String id, String name, boolean dir, long size) { this.id = id; this.name = name; this.dir = dir; this.size = size; }
    }

    private List<Doc> list(Uri tree, String parentId) {
        List<Doc> out = new ArrayList<>();
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        String[] cols = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE};
        try (Cursor c = getContentResolver().query(kids, cols, null, null, null)) {
            while (c != null && c.moveToNext())
                out.add(new Doc(c.getString(0), c.getString(1),
                        DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2)), c.isNull(3) ? -1 : c.getLong(3)));
        }
        return out;
    }

    private static Doc find(List<Doc> docs, String name) {
        for (Doc d : docs) if (d.name != null && d.name.equalsIgnoreCase(name)) return d;
        return null;
    }

    private void importFrom(Uri tree) throws Exception {
        say("Looking at the folder…");
        String rootId = DocumentsContract.getTreeDocumentId(tree);
        List<Doc> top = list(tree, rootId);
        Doc exe = find(top, "ResidentEvil3.exe");
        if (exe == null)                                    // the folder above the game's?
            for (Doc d : top)
                if (d.dir) {
                    List<Doc> sub = list(tree, d.id);
                    if (find(sub, "ResidentEvil3.exe") != null) { top = sub; exe = find(sub, "ResidentEvil3.exe"); break; }
                }
        if (exe == null)
            throw new SetupException("No ResidentEvil3.exe in that folder. Choose the folder of your GOG "
                    + "Resident Evil 3 (the one with ResidentEvil3.exe and Rofs1.dat).");
        checkExe(readAll(tree, exe));

        // what to copy: the exe, Rofs1-15, bio3.ini, zmovie/*, and saves/* when the app has none
        Map<String, Doc> copy = new LinkedHashMap<>();
        copy.put("ResidentEvil3.exe", exe);
        for (int i = 1; i <= ROFS; i++) {
            Doc r = find(top, "Rofs" + i + ".dat");
            if (r == null) throw new SetupException("Rofs" + i + ".dat is missing from that folder: the copy isn't complete.");
            copy.put("Rofs" + i + ".dat", r);
        }
        Doc ini = find(top, "bio3.ini");
        if (ini != null) copy.put("bio3.ini", ini);
        Doc zm = find(top, "zmovie");
        if (zm == null || !zm.dir) throw new SetupException("The zmovie folder (the game's movies) is missing from that folder.");
        for (Doc m : list(tree, zm.id)) if (!m.dir) copy.put("zmovie/" + m.name.toLowerCase(Locale.ROOT), m);
        Doc sv = find(top, "saves");
        boolean haveSaves = hasSaves(new File(gameDir, "saves"));
        if (sv != null && sv.dir && !haveSaves)
            for (Doc s : list(tree, sv.id)) if (!s.dir) copy.put("saves/" + s.name.toLowerCase(Locale.ROOT), s);

        long total = 0;
        for (Doc d : copy.values()) total += Math.max(d.size, 0);
        long free = new StatFs(gameDir.getPath()).getAvailableBytes();
        if (free < total + (50L << 20))
            throw new SetupException(String.format(Locale.ROOT, "Not enough space: %d MB needed, %d MB free.",
                    (total >> 20) + 50, free >> 20));

        long done = 0;
        for (Map.Entry<String, Doc> e : copy.entrySet()) {
            File dst = new File(gameDir, e.getKey());
            Doc d = e.getValue();
            say("Copying " + e.getKey() + "…");
            if (dst.isFile() && d.size >= 0 && dst.length() == d.size && !e.getKey().equals("ResidentEvil3.exe")) {
                done += d.size;                              // already here (an earlier, interrupted setup)
                progress(done, total);
                continue;
            }
            final long base = done;
            final long all = total;
            copyDoc(tree, d, dst, n -> progress(base + n, all));
            done += Math.max(d.size, 0);
            progress(done, total);
        }
        if (ini == null) writeDefaultIni(new File(gameDir, "bio3.ini"));
        new File(gameDir, "saves").mkdirs();
        say("Game files copied.");
        Log.i(TAG, "imported " + copy.size() + " files, " + (total >> 20) + " MB");
    }

    private static boolean hasSaves(File dir) {
        String[] names = dir.list();
        if (names != null) for (String n : names) if (n.toLowerCase(Locale.ROOT).endsWith(".sav")) return true;
        return false;
    }

    /** Only the exe this build was made from (its libmain.so is that exe, recompiled). */
    private static void checkExe(byte[] exe) throws Exception {
        String want = BuildConfig.GAME_EXE_SHA256;
        if (!want.isEmpty()) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest(exe)) hex.append(String.format("%02x", b));
            if (hex.toString().equals(want)) return;
        } else if (sizeOfImage(exe) == GOG_SIZE_OF_IMAGE) {
            return;
        }
        throw new SetupException("That ResidentEvil3.exe isn't the GOG one this app was built from. "
                + (sizeOfImage(exe) == GOG_SIZE_OF_IMAGE ? "It may be a different version or patched."
                : "The Steam release can't be used: its game program is copy-protected."));
    }

    private static int sizeOfImage(byte[] d) {
        if (d.length < 0x40) return -1;
        int pe = Le.s32(d, 0x3C);
        return pe > 0 && pe + 0x54 <= d.length ? Le.s32(d, pe + 0x50) : -1;
    }

    private interface Progress { void at(long bytes); }

    private void copyDoc(Uri tree, Doc d, File dst, Progress p) throws IOException {
        dst.getParentFile().mkdirs();
        File tmp = new File(dst.getPath() + ".part");
        ContentResolver cr = getContentResolver();
        try (InputStream in = cr.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, d.id));
             OutputStream out = new FileOutputStream(tmp)) {
            if (in == null) throw new IOException("can't open " + d.name);
            byte[] buf = new byte[1 << 20];
            long n = 0, shown = 0;
            for (int r; (r = in.read(buf)) > 0; ) {
                out.write(buf, 0, r);
                n += r;
                if (n - shown >= (4 << 20)) { p.at(n); shown = n; }
            }
        }
        if (dst.exists() && !dst.delete()) throw new IOException("can't replace " + dst);
        if (!tmp.renameTo(dst)) throw new IOException("can't write " + dst);
    }

    private byte[] readAll(Uri tree, Doc d) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, d.id))) {
            if (in == null) throw new IOException("can't open " + d.name);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            for (int r; (r = in.read(buf)) > 0; ) out.write(buf, 0, r);
            return out.toByteArray();
        }
    }

    /** Only the paths the game needs, as the GOG install has them, when the copy had no bio3.ini. */
    private static void writeDefaultIni(File f) throws IOException {
        StringBuilder s = new StringBuilder("[General]\r\nSave=.\\saves\r\nRegist=.\\regist.txt\r\nMovie=.\\zmovie\r\n");
        for (int i = 1; i <= ROFS; i++) s.append("Rofs").append(i).append("=.\\rofs").append(i).append(".dat\r\n");
        try (OutputStream o = new FileOutputStream(f)) { o.write(s.toString().getBytes(StandardCharsets.US_ASCII)); }
    }

    // ---------------------------------------------------------------- map files

    /** The tracker's map files from the game files now in the app, keeping any room names. */
    private void makeMaps() throws Exception {
        say("Making the tracker's map…");
        Map<String, Object> names = null;
        File gm = new File(gameDir, "gamemap.json");
        if (gm.isFile()) {
            try {
                JSONObject old = new JSONObject(new String(MapExport.readFile(gm), StandardCharsets.UTF_8));
                JSONObject n = old.optJSONObject("names");
                if (n != null) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    for (java.util.Iterator<String> it = n.keys(); it.hasNext(); ) {
                        String k = it.next();
                        m.put(k, n.getString(k));
                    }
                    names = new LinkedHashMap<>();
                    names.put("names", m);
                    if (old.has("names_source")) names.put("names_source", old.getString("names_source"));
                }
            } catch (Exception e) {
                Log.w(TAG, "old gamemap.json unreadable; no room names kept", e);
            }
        }
        long t0 = System.currentTimeMillis();
        MapExport.exportAll(gameDir, gameDir, names);
        Log.i(TAG, "map files made in " + (System.currentTimeMillis() - t0) + " ms" + (names != null ? ", room names kept" : ""));
    }
}
