package com.re3thor.hud;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bottom-screen status display: live map on top, room plate + health + weapon box below. */
final class HudView extends View {
    private static final int BG = 0xFF101114, PANEL = 0xFF1C1D22, TEXT = 0xFFEDEDED, DIM = 0xFF8A8A90;
    private static final int CLEARED = 0xFF2E8B57, ITEMS_LEFT = 0xFFB23A3A, UNEXPLORED = 0x335F5F66;
    private static final int CURRENT = 0xFFF0A030, PLAYER = 0xFFFFD27A;
    /** Doors: red while locked, yellow when they open (no lock, or unlocked; the game's map
     *  draws its doors in this orange-yellow). */
    private static final int DOOR_LOCKED = 0xFFFF4040, DOOR_UNLOCKED = 0xFFF2B03A, DOOR_EDGE = 0xFF101114;
    /** One room's door markers this close on the game's map (its pixels) are the same doorway. */
    private static final float DOOR_SAME_PX = 10f;
    /** A doorway takes the shape of the game's door icon this close to it (map pixels). */
    private static final float DOOR_ICON_PX = 6f;
    private static final int FINE = 0xFF4CAF50, CAUTION = 0xFFD8C040, CAUTION_LOW = 0xFFE08030,
            DANGER = 0xFFD84040, POISON = 0xFFA070D8;

    private final Progress progress;
    private MapData map;
    private GameMap gameMap;
    /** Room ids sharing each game-map entry (alternate versions of a room share one). */
    private final Map<GameMap.Entry, List<String>> entryRooms = new HashMap<>();
    private GameState state;
    private boolean connected;
    private String message;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG);
    /** Item pictures from tools/export_items.py (files/items/<id>.png); null = not loaded. */
    private File itemDir;
    private final Map<Integer, Bitmap> pictures = new HashMap<>();
    private final Map<String, Path> roomPaths = new HashMap<>();
    private final Matrix m = new Matrix();
    private final RectF tmp = new RectF();

    HudView(Context ctx, Progress progress) { this(ctx, progress, false); }

    /** mini: the mini-map over the game (MiniMap), the map alone in a corner. */
    HudView(Context ctx, Progress progress, boolean mini) {
        super(ctx);
        this.progress = progress;
        this.mini = mini;
        setFocusable(false);
        stroke.setStyle(Paint.Style.STROKE);
        dashed.setStyle(Paint.Style.STROKE);
        dashed.setColor(0xFF6B6B70);
        text.setColor(TEXT);
        text.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        gestures = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (!pinch.isInProgress() && !items) pan(dx, dy);
                return true;
            }
            @Override public boolean onSingleTapUp(MotionEvent e) { button(e); return true; }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (!button(e) && !(statusLayout && items)) { big = !big; invalidate(); }
                return true;
            }
            @Override public void onLongPress(MotionEvent e) {
                if (items) showName(e.getX(), e.getY());
                else performLongClick();
            }
        });
        pinch = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                if (!items) zoomBy(d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        slop = ViewConfiguration.get(ctx).getScaledTouchSlop();
    }

    // ---------------------------------------------------------------- touch
    // Drag moves the map, pinch zooms it, double-tap (or the corner button) makes it fill the
    // whole screen. After a drag the map stays put until the follow button is tapped or Jill
    // goes through a door. Long-press stays the clear-explored-rooms gesture. On the Items page
    // a tap uses a slot, a drag from one slot onto another combines them (or swaps them when
    // they don't combine, or moves the item to an empty slot), a long-press shows the item's
    // name and the button beside the full-screen one sorts the slots.

    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private boolean big;                          // map over the whole screen, status strip hidden
    private boolean items;                        // the inventory page instead of the map
    /** Inventory cells as last drawn, by slot; a tap on a weapon asks the game to equip it. */
    private final List<RectF> cells = new ArrayList<>();
    private int askSlot = -1, askSeq = -1;        // the equip request waiting for the game
    private long askTime, refusedTime;            // when it was sent; when the game said not now
    private int refusedSlot = -1;
    private String refusedText;
    private static final long ASK_MS = 1500, REFUSED_MS = 1200;
    private final float slop;
    private int dragSlot = -1;                    // the slot under the finger since it went down
    private boolean dragging;                     // ... and it has moved: the item follows it
    private float downX, downY, dragX, dragY;
    private int askFrom = -1;                     // the dragged slot of the waiting combine
    private int doneSlot = -1, doneFrom = -1;     // the slots of the last action the game carried out
    private long doneTime;
    private static final long DONE_MS = 700;
    private int nameSlot = -1, nameId;            // the long-pressed slot, its item and name
    private String nameText;
    private long nameTime;
    private static final long NAME_MS = 2500;
    /** The game asked which rounds to make (gunpowder with the reloading tool): the two slots,
     *  what was in them, the two choices and where they were drawn. */
    private int chooseFrom = -1, chooseTo = -1, chooseIdFrom, chooseIdTo;
    private final int[] chooseItems = new int[2];
    private final RectF[] chooseRects = { new RectF(), new RectF() };
    private boolean follow = true;                // centred on Jill
    private float zoom = 1;                       // times the automatic scale
    private float viewX, viewY;                   // map centre (map units) while not following
    private float drawnScale = 1, drawnX, drawnY; // the last frame's transform
    private boolean flipY;                        // room-outline map: z grows upward
    private String lastRoom;
    private final RectF mapArea = new RectF(), bigButton = new RectF(), followButton = new RectF(),
            itemsButton = new RectF(), sortButton = new RectF();
    private boolean askSort;                      // a sort request waiting for the game
    private boolean doneAll;                      // ... done: every slot flashes
    private long sortRefusedTime;
    private String sortRefusedText;

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (mini) return miniTouch(e);
        if (items && dragTouch(e)) return true;
        pinch.onTouchEvent(e);
        gestures.onTouchEvent(e);
        return true;
    }

    /** Dragging an item on the Items page; true while it is the drag's (the other gestures
     *  then see a cancel, so a drag is never also a tap). */
    private boolean dragTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                int i = slotAt(x, y);
                GameState s = state;
                dragSlot = chooseFrom < 0 && s != null && i >= 0 && i < s.slots.length && s.slots[i][0] != 0 ? i : -1;
                dragging = false;
                downX = x;
                downY = y;
                return false;
            }
            case MotionEvent.ACTION_MOVE:
                if (dragSlot < 0) return false;
                if (!dragging && Math.hypot(x - downX, y - downY) > slop) {
                    dragging = true;
                    MotionEvent c = MotionEvent.obtain(e);
                    c.setAction(MotionEvent.ACTION_CANCEL);
                    gestures.onTouchEvent(c);
                    pinch.onTouchEvent(c);
                    c.recycle();
                }
                if (dragging) { dragX = x; dragY = y; invalidate(); }
                return dragging;
            case MotionEvent.ACTION_UP: {
                boolean was = dragging;
                int from = dragSlot, to = slotAt(x, y);
                dragging = false;
                dragSlot = -1;
                if (was) {
                    if (to >= 0 && to != from) combineSlots(from, to, 0);
                    invalidate();
                }
                return was;
            }
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN: {
                boolean was = dragging;
                dragging = false;
                dragSlot = -1;
                invalidate();
                return was;
            }
            default:
                return dragging;
        }
    }

    private int slotAt(float x, float y) {
        for (int i = 0; i < cells.size(); i++) if (cells.get(i).contains(x, y)) return i;
        return -1;
    }

    /** Runs the button under the tap, if there is one. */
    private boolean button(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        if (bigButton.contains(x, y)) { big = !big; invalidate(); return true; }
        if (items && chooseFrom >= 0) {                  // the rounds chooser takes every tap
            for (int k = 0; k < 2; k++)
                if (chooseRects[k].contains(x, y)) { combineSlots(chooseFrom, chooseTo, k + 1); break; }
            chooseFrom = -1;
            invalidate();
            return true;
        }
        if (itemsButton.contains(x, y)) { items = !items; chooseFrom = -1; invalidate(); return true; }
        if (items && sortButton.contains(x, y)) { sortSlots(); return true; }
        if (statusLayout && items) {
            if (equipButton.contains(x, y)) { if (canEquip()) tapSlot(selSlot); return true; }
            if (useButton.contains(x, y)) { if (canUse()) tapSlot(selSlot); return true; }
            if (combineButton.contains(x, y)) {
                if (chosenId() != 0) combineMode = !combineMode;
                invalidate();
                return true;
            }
        }
        if (items) for (int i = 0; i < cells.size(); i++)
            if (cells.get(i).contains(x, y)) {
                if (statusLayout) chooseSlot(i); else tapSlot(i);
                return true;
            }
        if (followButton.contains(x, y)) { follow = true; invalidate(); return true; }
        return false;
    }

    private void pan(float dx, float dy) {
        if (follow) { follow = false; viewX = drawnX; viewY = drawnY; }
        viewX += dx / drawnScale;
        viewY += (flipY ? -dy : dy) / drawnScale;
        invalidate();
    }

    private void zoomBy(float f, float fx, float fy) {
        float old = drawnScale, now = old * f;
        zoom = Math.max(0.2f, Math.min(8f, zoom * f));
        if (!follow) {                            // keep the spot under the fingers where it is
            float ox = fx - mapArea.centerX(), oy = fy - mapArea.centerY();
            viewX += ox / old - ox / now;
            viewY += (flipY ? -1 : 1) * (oy / old - oy / now);
        }
        invalidate();
    }

    private void drawButtons(Canvas c, RectF area, float u) {
        float s = 7 * u, gap = 1.5f * u;
        bigButton.set(area.right - gap - s, area.top + gap, area.right - gap, area.top + gap + s);
        buttonBack(c, bigButton);
        stroke.setColor(TEXT);
        stroke.setStrokeWidth(0.5f * u);
        float d = s * 0.28f, k = s * 0.16f;
        for (int sx = -1; sx <= 1; sx += 2) for (int sy = -1; sy <= 1; sy += 2) {
            if (!big) {                           // enlarge: corners pointing out
                float x = bigButton.centerX() + sx * d, y = bigButton.centerY() + sy * d;
                c.drawLine(x, y, x - sx * k, y, stroke);
                c.drawLine(x, y, x, y - sy * k, stroke);
            } else {                              // shrink: corners pointing in
                float x = bigButton.centerX() + sx * (d - k), y = bigButton.centerY() + sy * (d - k);
                c.drawLine(x, y, x + sx * k, y, stroke);
                c.drawLine(x, y, x, y + sy * k, stroke);
            }
        }
        drawItemsButton(c, area, u);
        drawSortButton(c, u);
        if (follow || items) { followButton.setEmpty(); return; }
        followButton.set(bigButton.left - gap - s, bigButton.top, bigButton.left - gap, bigButton.bottom);
        buttonBack(c, followButton);
        float cx = followButton.centerX(), cy = followButton.centerY(), r = s * 0.2f;
        stroke.setColor(PLAYER);
        c.drawCircle(cx, cy, r, stroke);
        c.drawLine(cx - r * 1.6f, cy, cx - r * 0.6f, cy, stroke);
        c.drawLine(cx + r * 0.6f, cy, cx + r * 1.6f, cy, stroke);
        c.drawLine(cx, cy - r * 1.6f, cx, cy - r * 0.6f, stroke);
        c.drawLine(cx, cy + r * 0.6f, cx, cy + r * 1.6f, stroke);
        fill.setColor(PLAYER);
        c.drawCircle(cx, cy, r * 0.35f, fill);
    }

    /** Top-left corner: switches between the map and the inventory. Shows the page it opens:
     *  four item cells on the map page, a folded map on the inventory page. */
    private void drawItemsButton(Canvas c, RectF area, float u) {
        if (state == null || !state.inPlay()) { itemsButton.setEmpty(); return; }
        float s = 7 * u, gap = 1.5f * u;
        itemsButton.set(area.left + gap, area.top + gap, area.left + gap + s, area.top + gap + s);
        buttonBack(c, itemsButton);
        stroke.setColor(TEXT);
        stroke.setStrokeWidth(0.5f * u);
        float cx = itemsButton.centerX(), cy = itemsButton.centerY(), d = s * 0.27f;
        if (!items) {
            float k = d * 0.85f, g = d * 0.15f;
            for (int sx = -1; sx <= 1; sx += 2) for (int sy = -1; sy <= 1; sy += 2) {
                float x0 = sx < 0 ? cx - g - k : cx + g, y0 = sy < 0 ? cy - g - k : cy + g;
                c.drawRoundRect(x0, y0, x0 + k, y0 + k, 0.4f * u, 0.4f * u, stroke);
            }
        } else {
            Path p = new Path();
            float t = d * 0.75f;
            p.moveTo(cx - d, cy - t); p.lineTo(cx - d / 3, cy - d); p.lineTo(cx + d / 3, cy - t);
            p.lineTo(cx + d, cy - d); p.lineTo(cx + d, cy + t); p.lineTo(cx + d / 3, cy + d);
            p.lineTo(cx - d / 3, cy + t); p.lineTo(cx - d, cy + d); p.close();
            c.drawPath(p, stroke);
            c.drawLine(cx - d / 3, cy - d, cx - d / 3, cy + t, stroke);
            c.drawLine(cx + d / 3, cy - t, cx + d / 3, cy + d, stroke);
        }
    }

    /** Items page, left of the full-screen button: sorts the slots. Three bars, longest first;
     *  a refusal shows beside it for a moment. */
    private void drawSortButton(Canvas c, float u) {
        if (!items || state == null || !state.inPlay() || state.slots.length == 0) { sortButton.setEmpty(); return; }
        float s = bigButton.width(), gap = 1.5f * u;
        sortButton.set(bigButton.left - gap - s, bigButton.top, bigButton.left - gap, bigButton.bottom);
        buttonBack(c, sortButton);
        long now = SystemClock.uptimeMillis();
        boolean refused = now - sortRefusedTime < REFUSED_MS;
        stroke.setColor(askSort ? PLAYER : refused ? DANGER : TEXT);
        stroke.setStrokeWidth(0.6f * u);
        float x0 = sortButton.left + s * 0.25f, w = s * 0.5f, cy = sortButton.centerY(), dy = s * 0.18f;
        for (int k = 0; k < 3; k++) c.drawLine(x0, cy + (k - 1) * dy, x0 + w * (1 - k * 0.3f), cy + (k - 1) * dy, stroke);
        if (refused) {
            text.setTextSize(3.6f * u);
            float tw = text.measureText(sortRefusedText), th = text.getTextSize();
            tmp.set(sortButton.left - gap - tw - 2 * u, sortButton.centerY() - th * 0.5f - 1.2f * u,
                    sortButton.left - gap, sortButton.centerY() + th * 0.5f + 1.2f * u);
            fill.setColor(0xD0000000);
            c.drawRoundRect(tmp, 0.8f * u, 0.8f * u, fill);
            text.setColor(DANGER);
            c.drawText(sortRefusedText, tmp.left + u, sortButton.centerY() + th * 0.35f, text);
        }
    }

    /** The sort button: weapons, ammo, healing, gunpowder, the rest (re3_hud.c sort_now). */
    private void sortSlots() {
        if (askSlot >= 0 || askSort || chooseFrom >= 0) return;
        askSeq = NativeState.requestSort();
        askSort = askSeq >= 0;
        askTime = SystemClock.uptimeMillis();
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
        invalidate();
    }

    private void buttonBack(Canvas c, RectF r) {
        fill.setColor(PANEL);
        fill.setAlpha(220);
        c.drawRoundRect(r, r.width() * 0.2f, r.width() * 0.2f, fill);
        fill.setAlpha(255);
    }

    void setItemDir(File dir) { itemDir = dir; pictures.clear(); invalidate(); }

    /** The game's picture of an item, or null when it wasn't exported to the device. */
    private Bitmap picture(int id) {
        if (itemDir == null) return null;
        if (!pictures.containsKey(id)) {
            File f = new File(itemDir, String.format("%02x.png", id));
            pictures.put(id, f.isFile() ? BitmapFactory.decodeFile(f.getPath()) : null);
        }
        return pictures.get(id);
    }

    void setMap(MapData map) { this.map = map; roomPaths.clear(); invalidate(); }
    void setGameMap(GameMap g) {
        gameMap = g;
        entryRooms.clear();
        if (g != null) for (Map.Entry<String, GameMap.Link> e : g.links.entrySet())
            entryRooms.computeIfAbsent(e.getValue().entry, k -> new ArrayList<>()).add(e.getKey());
        invalidate();
    }
    void setState(GameState s) { state = s; invalidate(); }
    void setConnected(boolean c) { connected = c; invalidate(); }
    void setMessage(String msg) { message = msg; invalidate(); }
    boolean hasMap() { return map != null; }

    // ---------------------------------------------------------------- mini-map
    // Over the game, in its top-left corner: the map around the player and the room's name on a
    // dark glass panel, only while in play (not with the game's own map or menu open). A tap on
    // it makes it bigger, another smaller again. The view covers the whole game; touches outside
    // the panel go through to what's below.

    private final boolean mini;
    private boolean miniLarge;
    private final RectF miniRect = new RectF();
    private float miniDownX, miniDownY;

    private boolean miniTouch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!miniRect.contains(e.getX(), e.getY())) return false;
                miniDownX = e.getX();
                miniDownY = e.getY();
                return true;
            case MotionEvent.ACTION_UP:
                if (Math.hypot(e.getX() - miniDownX, e.getY() - miniDownY) < 3 * slop) {
                    miniLarge = !miniLarge;
                    invalidate();
                }
                return true;
            default:
                return true;
        }
    }

    private void drawMini(Canvas c) {
        int w = getWidth(), h = getHeight();
        GameState s = state;
        miniRect.setEmpty();
        if (map == null || s == null || !s.inPlay() || s.menuOpen()) { postInvalidateDelayed(250); return; }
        // large stays above the touch stick (its top at 0.47 of the height)
        float rw = w * (miniLarge ? 0.42f : 0.25f), rh = h * (miniLarge ? 0.44f : 0.36f);
        miniRect.set(w * 0.012f, h * 0.02f, w * 0.012f + rw, h * 0.02f + rh);
        float u = rh / 60f;
        fill.setColor(0xC8101114);
        c.drawRoundRect(miniRect, 2 * u, 2 * u, fill);
        float title = 7 * u;
        RectF area = new RectF(miniRect.left + u, miniRect.top + u, miniRect.right - u, miniRect.bottom - title - u);
        c.save();
        c.clipRect(area);
        if (gameMap != null && gameMap.links.containsKey(s.roomId())) drawGameMap(c, area, u);
        else drawMap(c, area, u);
        c.restore();
        text.setColor(TEXT);
        String room = roomTitle(s);
        fitText(room, miniRect.width() - 4 * u, title * 0.62f);
        c.drawText(room, miniRect.left + 2 * u, miniRect.bottom - u - title * 0.3f, text);
        stroke.setColor(0x55FFFFFF);
        stroke.setStrokeWidth(Math.max(1f, 0.3f * u));
        c.drawRoundRect(miniRect, 2 * u, 2 * u, stroke);
        postInvalidateDelayed(66);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (mini) { drawMini(c); return; }
        int w = getWidth(), h = getHeight();
        float u = Math.min(w, h) / 100f;                    // layout unit: 1% of the short side
        c.drawColor(BG);
        float mapBottom = big ? h - 2 * u : h * 0.66f;
        RectF mapRect = new RectF(2 * u, 2 * u, w - 2 * u, mapBottom);
        mapArea.set(mapRect);
        bigButton.setEmpty();
        followButton.setEmpty();
        itemsButton.setEmpty();
        sortButton.setEmpty();
        if (state != null && state.inPlay() && !state.roomId().equals(lastRoom)) {
            lastRoom = state.roomId();                       // through a door: follow Jill again
            follow = true;
        }
        if (map != null && state != null && state.inPlay() && statusLayout && items) {
            drawStatusPage(c, w, h, u);
            postInvalidateDelayed(33);
            return;
        }

        if (map == null) {
            centered(c, message != null ? message : "Tap to load mapdata.json", mapRect, 4.5f * u, TEXT);
        } else if (state == null || !state.inPlay()) {
            centered(c, connected ? "Waiting for gameplay…" : "Waiting for the game…", mapRect, 4.5f * u, DIM);
        } else if (items) {
            drawInventory(c, mapRect, u, 0, 10 * u);              // under the corner buttons
        } else if (gameMap != null && gameMap.links.containsKey(state.roomId())) {
            drawGameMap(c, mapRect, u);
        } else {
            drawMap(c, mapRect, u);
        }
        if (map != null && message != null)                 // a prompt over the map (new-game reset)
            centered(c, message, new RectF(mapRect.left, mapRect.top, mapRect.right, mapRect.top + 10 * u), 3.5f * u, TEXT);
        if (map != null) drawButtons(c, mapRect, u);
        if (!big) drawStatusStrip(c, new RectF(2 * u, mapBottom + 2 * u, w - 2 * u, h - 2 * u), u);
        postInvalidateDelayed(33);                          // heartbeat line and player pulse
    }

    // ---------------------------------------------------------------- map

    private void drawMap(Canvas c, RectF area, float u) {
        GameState s = state;
        MapData.Room cur = map.rooms.get(s.roomId());
        if (cur == null) {
            centered(c, "Room " + s.roomId() + " isn't in the map data", area, 4 * u, DIM);
            return;
        }
        // Rooms to show: visited rooms in this layout group, plus unvisited rooms they lead to.
        Set<MapData.Room> visited = new LinkedHashSet<>(), seen = new LinkedHashSet<>();
        for (String id : progress.visited) {
            MapData.Room r = map.rooms.get(id);
            if (r != null && r.group == cur.group) visited.add(r);
        }
        visited.add(cur);
        for (MapData.Room r : visited)
            for (MapData.Door d : r.doors) {
                MapData.Room t = map.rooms.get(d.target);
                if (t != null && t.group == cur.group && !visited.contains(t)) seen.add(t);
            }

        // World bounds -> screen transform (z grows upward, so flip it).
        RectF world = new RectF();
        boolean any = false;
        List<MapData.Room> all = new ArrayList<>(visited);
        all.addAll(seen);
        for (MapData.Room r : all) {
            RectF b = roomBounds(r);
            if (b == null) continue;
            if (any) world.union(b); else { world.set(b); any = true; }
        }
        world.union(s.x + cur.offX, s.z + cur.offZ);
        float pad = 6 * u;
        float scale = Math.min((area.width() - 2 * pad) / Math.max(world.width(), 1),
                               (area.height() - 2 * pad) / Math.max(world.height(), 1));
        RectF cb = roomBounds(cur);
        float cx = world.centerX(), cz = world.centerY();
        if (cb != null) {                                    // keep the current room readable
            float minScale = 0.3f * Math.min(area.width() / Math.max(cb.width(), 1), area.height() / Math.max(cb.height(), 1));
            if (scale < minScale) { scale = minScale; cx = s.x + cur.offX; cz = s.z + cur.offZ; }
        }
        scale *= zoom;
        if (zoom > 1.01f) { cx = s.x + cur.offX; cz = s.z + cur.offZ; }   // zoomed in: on Jill
        if (!follow) { cx = viewX; cz = viewY; }
        drawnScale = scale; drawnX = cx; drawnY = cz; flipY = true;
        m.reset();
        m.postTranslate(-cx, -cz);
        m.postScale(scale, -scale);
        m.postTranslate(area.centerX(), area.centerY());

        c.save();
        c.clipRect(area);
        float trailCell = Progress.CELL * scale;
        for (MapData.Room r : seen) {
            fill.setColor(UNEXPLORED);
            drawRoom(c, r, fill);
        }
        dashed.setStrokeWidth(0.3f * u);
        dashed.setPathEffect(new DashPathEffect(new float[]{1.2f * u, 0.8f * u}, 0));
        for (MapData.Room r : seen) drawRoom(c, r, dashed);
        for (MapData.Room r : visited) {
            fill.setColor(MapData.itemsLeft(r, s) > 0 ? ITEMS_LEFT : CLEARED);
            drawRoom(c, r, fill);
            Set<Long> cells = progress.trail.get(r.id);
            if (cells != null) for (long cell : cells) {
                float[] p = {Progress.cellX(cell) * (float) Progress.CELL + r.offX, Progress.cellZ(cell) * (float) Progress.CELL + r.offZ};
                m.mapPoints(p);
                c.drawRect(p[0], p[1] - trailCell, p[0] + trailCell, p[1], fill);
            }
        }
        stroke.setColor(DOOR_EDGE);
        stroke.setStrokeWidth(0.3f * u);
        for (MapData.Room r : visited)
            for (MapData.Door d : r.doors) {
                int st = MapData.doorState(d, s);
                if (st == MapData.DOOR_ABSENT) continue;
                tmp.set(d.rect[0] + r.offX, d.rect[1] + r.offZ, d.rect[2] + r.offX, d.rect[3] + r.offZ);
                m.mapRect(tmp);
                // a bar across the doorway, along the door area's longer side, as on the game's map
                float cxd = tmp.centerX(), cyd = tmp.centerY(), thin = 0.9f * u;
                if (tmp.width() >= tmp.height()) tmp.set(cxd - Math.max(tmp.width(), 3 * thin) / 2, cyd - thin / 2, cxd + Math.max(tmp.width(), 3 * thin) / 2, cyd + thin / 2);
                else tmp.set(cxd - thin / 2, cyd - Math.max(tmp.height(), 3 * thin) / 2, cxd + thin / 2, cyd + Math.max(tmp.height(), 3 * thin) / 2);
                fill.setColor(st == MapData.DOOR_LOCKED ? DOOR_LOCKED : DOOR_UNLOCKED);
                c.drawRect(tmp, fill);
                c.drawRect(tmp, stroke);
            }
        stroke.setColor(CURRENT);
        stroke.setStrokeWidth(0.7f * u);
        drawRoom(c, cur, stroke);

        float[] p = {s.x + cur.offX, s.z + cur.offZ};
        m.mapPoints(p);
        float pulse = (SystemClock.uptimeMillis() % 1000) / 1000f;
        fill.setColor(PLAYER);
        fill.setAlpha((int) (120 * (1 - pulse)));
        c.drawCircle(p[0], p[1], 1.5f * u + 2.5f * u * pulse, fill);
        fill.setAlpha(255);
        c.drawCircle(p[0], p[1], 1.5f * u, fill);
        c.restore();
    }

    /** Map pixels shown across the map area's width when zoomed in on the player. */
    private static final float VIEW_WIDTH = 190f;
    private static final int BACKDROP = 0xFF2A2D33, UNVISITED = 0xFF1E2126;

    /** The game's own map for the current area, rooms coloured by what's been found. */
    private void drawGameMap(Canvas c, RectF area, float u) {
        GameState s = state;
        GameMap.Link here = gameMap.links.get(s.roomId());
        GameMap.Set set = here.set;
        float[] p = GameMap.toMap(here, s.x, s.z);
        float fit = Math.min(area.width() / set.bounds.width(), area.height() / set.bounds.height());
        float auto = Math.max(area.width() / VIEW_WIDTH, fit);
        // pinched: from a little smaller than the whole area up to 8 times closer
        float scale = Math.max(Math.min(fit * 0.9f, auto), Math.min(auto * 8, auto * zoom));
        zoom = scale / auto;
        float cx = p != null ? p[0] : here.entry.bounds.centerX();
        float cy = p != null ? p[1] : here.entry.bounds.centerY();
        if (!follow) { cx = viewX; cy = viewY; }
        // keep the view inside the map where possible
        float halfW = area.width() / scale / 2, halfH = area.height() / scale / 2;
        cx = clamp(cx, set.bounds.left + halfW, set.bounds.right - halfW, set.bounds.centerX());
        cy = clamp(cy, set.bounds.top + halfH, set.bounds.bottom - halfH, set.bounds.centerY());
        if (!follow) { viewX = cx; viewY = cy; }
        drawnScale = scale; drawnX = cx; drawnY = cy; flipY = false;
        m.reset();
        m.postTranslate(-cx, -cy);
        m.postScale(scale, scale);
        m.postTranslate(area.centerX(), area.centerY());

        c.save();
        c.clipRect(area);
        c.concat(m);
        fill.setColor(BACKDROP);
        c.drawPath(set.backdrop, fill);
        // Bigger rooms first, so a room inside another (R100 inside R101) isn't painted over.
        for (GameMap.Entry en : set.drawOrder) {
            if (en.level != here.entry.level) continue;         // another floor of the building
            List<String> ids = entryRooms.get(en);
            boolean seen = false;
            int left = 0;
            if (ids != null) for (String id : ids) {
                if (progress.visited.contains(id)) {
                    seen = true;
                    MapData.Room r = map.rooms.get(id);
                    if (r != null) left = Math.max(left, MapData.itemsLeft(r, s));
                }
            }
            int base = !seen ? UNVISITED : left > 0 ? ITEMS_LEFT : CLEARED;
            boolean current = en == here.entry;
            fill.setColor(shade(base, 0.55f));
            c.drawPath(en.edge, fill);
            fill.setColor(current ? lighten(base, 0.25f) : base);
            c.drawPath(en.floor, fill);
            fill.setColor(seen ? lighten(base, 0.6f) : 0xFF3A3F46);
            c.drawPath(en.detail, fill);
        }
        c.restore();
        // doors and the dot stay inside the map area too, off the status panel beside it
        c.save();
        c.clipRect(area);
        drawDoors(c, set, here.entry.level, u);

        if (p != null) {
            float[] q = {p[0], p[1]};
            m.mapPoints(q);
            float pulse = (SystemClock.uptimeMillis() % 1000) / 1000f;
            fill.setColor(PLAYER);
            fill.setAlpha((int) (120 * (1 - pulse)));
            c.drawCircle(q[0], q[1], 1.5f * u + 2.5f * u * pulse, fill);
            fill.setAlpha(255);
            c.drawCircle(q[0], q[1], 1.5f * u, fill);
        }
        c.restore();
    }

    /** On the game's map: each doorway of the explored rooms in the shape of the game's own
     *  door icon (a bar across it), red while locked, yellow when it opens (no lock, or
     *  unlocked). A doorway is in the door lists of both rooms it joins, and some rooms list one
     *  more than once (set under different conditions): those become one, locked if any of
     *  them is. A doorway the game's map has no icon for gets a bar along the door's area. */
    private void drawDoors(Canvas c, GameMap.Set set, int level, float u) {
        GameState s = state;
        // Per pair of rooms, per room: its markers {x, y, locked, wide}, duplicates merged.
        Map<String, Map<String, java.util.List<float[]>>> pairs = new java.util.HashMap<>();
        for (Map.Entry<String, GameMap.Link> e : gameMap.links.entrySet()) {
            GameMap.Link l = e.getValue();
            if (l.set != set || l.entry.level != level || !progress.visited.contains(e.getKey())) continue;
            MapData.Room room = map.rooms.get(e.getKey());
            if (room == null) continue;
            for (MapData.Door d : room.doors) {
                int st = MapData.doorState(d, s);
                if (st == MapData.DOOR_ABSENT) continue;
                float[] q = GameMap.toMap(l, (d.rect[0] + d.rect[2]) / 2, (d.rect[1] + d.rect[3]) / 2);
                if (q == null) continue;
                String a = room.id, b = d.target == null ? "" : d.target;
                java.util.List<float[]> mine = pairs.computeIfAbsent(a.compareTo(b) < 0 ? a + ">" + b : b + ">" + a,
                        k -> new java.util.HashMap<>()).computeIfAbsent(a, k -> new java.util.ArrayList<>());
                float[] k = {q[0], q[1], st == MapData.DOOR_LOCKED ? 1 : 0,
                        Math.abs(d.rect[2] - d.rect[0]) >= Math.abs(d.rect[3] - d.rect[1]) ? 1 : 0};
                float[] near = nearest(mine, k, DOOR_SAME_PX);
                if (near != null) near[2] = Math.max(near[2], k[2]);
                else mine.add(k);
            }
        }
        // Each doorway once, then onto the game's icon for it.
        Map<GameMap.DoorIcon, Boolean> icons = new java.util.LinkedHashMap<>();
        java.util.List<float[]> bars = new java.util.ArrayList<>();
        for (Map<String, java.util.List<float[]>> sides : pairs.values()) {
            java.util.Iterator<java.util.List<float[]>> it = sides.values().iterator();
            java.util.List<float[]> one = it.next(), other = it.hasNext() ? new java.util.ArrayList<>(it.next()) : null;
            java.util.List<float[]> doorways = new java.util.ArrayList<>();
            for (float[] k : one) {
                // The same doorway seen from the other room: its nearest marker there.
                float[] o = other == null ? null : nearest(other, k, Float.MAX_VALUE);
                if (o != null) {
                    other.remove(o);
                    k = new float[]{(k[0] + o[0]) / 2, (k[1] + o[1]) / 2, Math.max(k[2], o[2]), k[3]};
                }
                doorways.add(k);
            }
            if (other != null) doorways.addAll(other);
            for (float[] k : doorways) {
                GameMap.DoorIcon icon = nearestIcon(set, level, k[0], k[1]);
                if (icon == null) { bars.add(k); continue; }
                Boolean locked = icons.get(icon);
                icons.put(icon, (locked != null && locked) || k[2] > 0);
            }
        }
        float scale = m.mapRadius(1);                       // screen pixels per map pixel
        // at least about a finger-tip line thick, however far out the map is
        float grow = Math.max(1, 0.9f * u / (2 * scale));
        c.save();
        c.concat(m);
        stroke.setColor(DOOR_EDGE);
        stroke.setStrokeWidth(0.6f * u / scale / grow);
        for (Map.Entry<GameMap.DoorIcon, Boolean> e : icons.entrySet()) {
            RectF b = e.getKey().bounds;
            c.save();
            c.scale(grow, grow, b.centerX(), b.centerY());
            fill.setColor(e.getValue() ? DOOR_LOCKED : DOOR_UNLOCKED);
            c.drawPath(e.getKey().path, stroke);            // its outer half stays as an outline
            c.drawPath(e.getKey().path, fill);
            c.restore();
        }
        for (float[] k : bars) {
            float hw = k[3] > 0 ? 2 : 1, hh = k[3] > 0 ? 1 : 2;  // 4 x 2 map pixels, like the game's
            c.save();
            c.scale(grow, grow, k[0], k[1]);
            tmp.set(k[0] - hw, k[1] - hh, k[0] + hw, k[1] + hh);
            fill.setColor(k[2] > 0 ? DOOR_LOCKED : DOOR_UNLOCKED);
            c.drawRect(tmp, stroke);
            c.drawRect(tmp, fill);
            c.restore();
        }
        c.restore();
    }

    private static GameMap.DoorIcon nearestIcon(GameMap.Set set, int level, float x, float y) {
        GameMap.DoorIcon best = null;
        double bd = DOOR_ICON_PX;
        for (GameMap.DoorIcon d : set.doorIcons) {
            if (d.level != level) continue;
            double dist = Math.hypot(d.bounds.centerX() - x, d.bounds.centerY() - y);
            if (dist <= bd) { bd = dist; best = d; }
        }
        return best;
    }

    /** The marker in the list nearest to k, if within max map pixels. */
    private static float[] nearest(java.util.List<float[]> list, float[] k, float max) {
        float[] best = null;
        double bd = max;
        for (float[] o : list) {
            double d = Math.hypot(o[0] - k[0], o[1] - k[1]);
            if (d <= bd) { bd = d; best = o; }
        }
        return best;
    }

    private static float clamp(float v, float lo, float hi, float mid) {
        return lo > hi ? mid : Math.max(lo, Math.min(hi, v));
    }

    private static int shade(int col, float f) {
        return Color.argb(Color.alpha(col), (int) (Color.red(col) * f), (int) (Color.green(col) * f), (int) (Color.blue(col) * f));
    }

    private static int lighten(int col, float f) {
        return Color.argb(Color.alpha(col), (int) (Color.red(col) + (255 - Color.red(col)) * f),
                (int) (Color.green(col) + (255 - Color.green(col)) * f), (int) (Color.blue(col) + (255 - Color.blue(col)) * f));
    }

    private RectF roomBounds(MapData.Room r) {
        RectF b = null;
        if (r.hasBounds()) b = new RectF(r.minX + r.offX, r.minZ + r.offZ, r.maxX + r.offX, r.maxZ + r.offZ);
        Set<Long> cells = progress.trail.get(r.id);
        if (cells != null) for (long cell : cells) {
            float x = Progress.cellX(cell) * (float) Progress.CELL + r.offX, z = Progress.cellZ(cell) * (float) Progress.CELL + r.offZ;
            if (b == null) b = new RectF(x, z, x + Progress.CELL, z + Progress.CELL);
            else b.union(x, z, x + Progress.CELL, z + Progress.CELL);
        }
        return b;
    }

    /** The room's floor as one outline (rectangles merged), in world units, drawn through the map transform. */
    private void drawRoom(Canvas c, MapData.Room r, Paint paint) {
        Path local = roomPaths.get(r.id);
        if (local == null) {
            local = new Path();
            for (int[] f : r.floor) {
                Path p = new Path();
                p.addRect(f[0], f[1], f[2], f[3], Path.Direction.CW);
                local.op(p, Path.Op.UNION);
            }
            roomPaths.put(r.id, local);
        }
        Path world = new Path(local);
        Matrix mm = new Matrix(m);
        mm.preTranslate(r.offX, r.offZ);
        world.transform(mm);
        c.drawPath(world, paint);
    }

    // ---------------------------------------------------------------- status strip

    private void drawStatusStrip(Canvas c, RectF area, float u) {
        GameState s = state != null && state.inPlay() ? state : null;
        float split = area.left + area.width() * 0.58f;

        // Room plate
        RectF plate = new RectF(area.left, area.top, split - 2 * u, area.top + area.height() * 0.42f);
        fill.setColor(PANEL);
        c.drawRoundRect(plate, 1.5f * u, 1.5f * u, fill);
        text.setColor(TEXT);
        String room = s == null ? "—" : roomTitle(s);
        fitText(room, plate.width() - 5 * u, plate.height() * 0.42f);
        c.drawText(room, plate.left + 2.5f * u, plate.centerY() + text.getTextSize() * 0.35f, text);

        // Health: status pill + heartbeat line
        RectF hr = new RectF(area.left, plate.bottom + 2 * u, split - 2 * u, area.bottom);
        int status = s == null ? -1 : s.status();
        int col = conditionColour(status);
        String label = conditionLabel(status);
        float pillH = Math.min(hr.height() * 0.6f, 9 * u);
        RectF pill = new RectF(hr.left, hr.centerY() - pillH / 2, hr.left + pillH * 3f, hr.centerY() + pillH / 2);
        fill.setColor(col);
        fill.setAlpha(60);
        c.drawRoundRect(pill, pillH / 2, pillH / 2, fill);
        fill.setAlpha(255);
        text.setTextSize(pillH * 0.5f);
        text.setColor(col);
        float tw = text.measureText(label);
        c.drawText(label, pill.centerX() - tw / 2, pill.centerY() + text.getTextSize() * 0.35f, text);
        drawHeartbeat(c, new RectF(pill.right + 2 * u, hr.top, hr.right, hr.bottom), status, u);

        drawWeaponBox(c, new RectF(split, area.top, area.right, area.bottom), u, s);
    }

    /** The condition's name and colour, in the game's own bands (>100, >40, >20, poison,
     *  virus); -1: out of play. */
    private static String conditionLabel(int status) {
        switch (status) {
            case -1: return "—";
            case GameState.FINE: return "Fine";
            case GameState.CAUTION: case GameState.CAUTION_LOW: return "Caution";
            case GameState.POISON: return "Poison";
            case GameState.VIRUS: return "Virus";
            default: return "Danger";
        }
    }

    private int conditionColour(int status) {
        if (status < 0) return DIM;
        if (ecg != null) return ecgColour(status, 0);
        switch (status) {
            case GameState.FINE: return FINE;
            case GameState.CAUTION: return CAUTION;
            case GameState.CAUTION_LOW: return CAUTION_LOW;
            case GameState.POISON: case GameState.VIRUS: return POISON;
            default: return DANGER;
        }
    }

    /** The weapon in hand: its name, its picture, its rounds and the spare ammo for it, and the
     *  link to the game as a dot in the corner. s: null out of play. */
    private void drawWeaponBox(Canvas c, RectF box, float u, GameState s) {
        fill.setColor(PANEL);
        c.drawRoundRect(box, 1.5f * u, 1.5f * u, fill);
        int[] weapon = null;
        if (s != null) weapon = s.weapon();
        text.setColor(DIM);
        String wn = weapon == null ? "No weapon" : Weapons.name(weapon[0]);
        fitText(wn, box.width() - 9 * u, box.height() * 0.15f);
        c.drawText(wn, box.left + 2.5f * u, box.top + box.height() * 0.24f, text);
        float countW = 0;
        if (weapon != null && Weapons.showsCount(weapon[0])) {
            text.setTextSize(box.height() * 0.42f);
            countW = text.measureText(Integer.toString(weapon[1]));
        }
        Bitmap pic = weapon == null ? null : picture(weapon[0]);
        if (pic != null) {
            // Left part of the box, under the name; keeps the picture's shape.
            RectF space = new RectF(box.left + 2.5f * u, box.top + box.height() * 0.32f,
                    box.right - 4.5f * u - countW, box.bottom - 2.5f * u);
            float k = Math.min(space.width() / pic.getWidth(), space.height() / pic.getHeight());
            float pw = pic.getWidth() * k, ph = pic.getHeight() * k;
            RectF dst = new RectF(space.left, space.centerY() - ph / 2, space.left + pw, space.centerY() + ph / 2);
            c.drawBitmap(pic, null, dst, picture);
        }
        if (weapon != null && Weapons.showsCount(weapon[0])) {
            String n = Integer.toString(weapon[1]);
            text.setColor(TEXT);
            text.setTextSize(box.height() * 0.42f);
            c.drawText(n, box.right - 2.5f * u - text.measureText(n), box.top + box.height() * 0.68f, text);
            int ammo = Weapons.ammoFor(weapon[0]);
            if (ammo >= 0) {
                int spare = 0;
                for (int[] slot : s.slots) if (slot[0] == ammo) spare += slot[1];
                String sp = spare + " spare";
                text.setColor(DIM);
                text.setTextSize(box.height() * 0.13f);
                c.drawText(sp, box.right - 2.5f * u - text.measureText(sp), box.bottom - 2 * u, text);
            }
        }
        // Connection status: small dot in the weapon box's top-right corner (red + label when down)
        fill.setColor(connected ? FINE : DANGER);
        float r = 1.1f * u;
        c.drawCircle(box.right - 2.5f * u, box.top + 2.5f * u, r, fill);
        if (!connected) {
            text.setTextSize(2.6f * u);
            text.setColor(DANGER);
            String st = "no link";
            c.drawText(st, box.right - 4.5f * u - text.measureText(st), box.top + 3.4f * u, text);
        }
    }

    // ---------------------------------------------------------------- status page
    // TRACKER STATUS: the bottom screen laid out as the game's status screen. Across the top
    // Jill's face (the status screen's own, exported to items/face_jill.png), the condition with
    // its heartbeat and the weapon in hand; then the slots; then EQUIP, USE, COMBINE and SORT for
    // the chosen slot; at the bottom the chosen item's name (the room's when none is chosen) and
    // MAP, which turns the page to the map (its corner button turns it back). A tap chooses a
    // slot; with COMBINE on, the next slot tapped is combined with it (or swapped, as a drag
    // does). Dragging one item onto another works here too.

    private boolean statusLayout;
    private int selSlot = -1;
    private boolean combineMode;
    private Bitmap face;
    private final Paint facePaint = new Paint();
    private final RectF equipButton = new RectF(), useButton = new RectF(), combineButton = new RectF();

    /** Opens on the status page instead of the map (TRACKER STATUS). */
    void setStatusLayout(boolean on) {
        statusLayout = on;
        items = on;
        invalidate();
    }

    /** The face for the status page (a PNG), or null for none. */
    void setFace(File png) {
        face = png != null && png.isFile() ? BitmapFactory.decodeFile(png.getPath()) : null;
        facePaint.setFilterBitmap(false);
        invalidate();
    }

    private int chosenId() {
        GameState s = state;
        return s != null && selSlot >= 0 && selSlot < s.slots.length ? s.slots[selSlot][0] : 0;
    }

    private boolean canEquip() {
        int id = chosenId();
        return Weapons.isWeapon(id) && !(selSlot == state.equipSlot && id == state.equipId);
    }

    private boolean canUse() {
        int id = chosenId();
        return id >= 0x20 && id <= 0x2A;                   // the healing items, as tapSlot uses them
    }

    /** A tap on a slot: chooses it, or with COMBINE on combines the chosen item with it. */
    private void chooseSlot(int i) {
        if (combineMode && i != selSlot && chosenId() != 0) {
            combineMode = false;
            combineSlots(selSlot, i, 0);
        } else {
            combineMode = false;
            selSlot = i;
            performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
        }
        invalidate();
    }

    /** What the game calls an item. */
    private static String itemName(int id) {
        String name = NativeState.nameOf(id);
        if (name == null || name.isEmpty()) name = Weapons.isWeapon(id) ? Weapons.name(id) : String.format("#%02X", id);
        return name;
    }

    private void drawStatusPage(Canvas c, int w, int h, float u) {
        GameState s = state;
        float pad = 2.5f * u;
        if (selSlot >= s.slots.length) { selSlot = -1; combineMode = false; }
        if (chosenId() == 0) combineMode = false;
        c.drawColor(ST_BG);

        // the top: face, condition with its heartbeat across, the weapon in hand
        float headH = h * 0.25f;
        RectF fr = new RectF(pad, pad, pad + headH * 40 / 46f, pad + headH);
        box(c, fr, u);
        Bitmap f = face;
        if (f != null) {
            tmp.set(fr);
            tmp.inset(0.8f * u, 0.8f * u);
            c.drawBitmap(f, null, tmp, facePaint);
        }
        float ws = headH * 0.72f;
        RectF wbox = new RectF(w - pad - ws * 1.25f, pad, w - pad, pad + ws);
        box(c, wbox, u);
        int[] weapon = s.weapon();
        Bitmap wp = weapon == null ? null : picture(weapon[0]);
        if (wp != null) fitPicture(c, wp, wbox, 0.8f * u);
        text.setTypeface(ST_FONT);
        if (weapon != null && Weapons.showsCount(weapon[0])) {    // its rounds under it, as the status screen shows them
            String n = Integer.toString(weapon[1]);
            int ammo = Weapons.ammoFor(weapon[0]), spare = 0;
            if (ammo >= 0) for (int[] slot : s.slots) if (slot[0] == ammo) spare += slot[1];
            text.setTextSize(headH * 0.17f);
            text.setColor(ST_GREEN);
            c.drawText(n, wbox.right - text.measureText(n), pad + headH * 0.97f, text);
            if (ammo >= 0 && spare > 0) {
                String sp = spare + " spare";
                float nw = text.measureText(n);
                text.setTextSize(headH * 0.1f);
                text.setColor(ST_DIM);
                c.drawText(sp, wbox.right - nw - 1.5f * u - text.measureText(sp), pad + headH * 0.97f, text);
            }
        }
        fill.setColor(connected ? ST_GREEN : DANGER);              // the link to the game
        c.drawCircle(wbox.left - 2 * u, wbox.top + 1.2f * u, 0.8f * u, fill);
        float x = fr.right + 3 * u;
        int status = s.status();
        text.setTextSize(headH * 0.12f);
        text.setColor(ST_TEXT);
        c.drawText("CONDITION", x, pad + headH * 0.16f, text);
        text.setColor(conditionColour(status));
        c.drawText(conditionLabel(status).toUpperCase(java.util.Locale.ROOT), x, pad + headH * 0.34f, text);
        drawHeartbeatLine(c, new RectF(x, pad + headH * 0.4f, wbox.left - 3 * u, pad + headH * 0.98f), status);

        // the bottom: the name bar with MAP, and over it the four commands
        float barH = 8.5f * u, gap = 1.5f * u;
        RectF bar = new RectF(pad, h - pad - barH, w - pad, h - pad);
        RectF buttons = new RectF(pad, bar.top - gap - barH * 0.95f, w - pad, bar.top - gap);
        float bw = (buttons.width() - 3 * gap) / 4;
        equipButton.set(buttons.left, buttons.top, buttons.left + bw, buttons.bottom);
        useButton.set(equipButton.right + gap, buttons.top, equipButton.right + gap + bw, buttons.bottom);
        combineButton.set(useButton.right + gap, buttons.top, useButton.right + gap + bw, buttons.bottom);
        sortButton.set(combineButton.right + gap, buttons.top, buttons.right, buttons.bottom);
        drawPageButton(c, equipButton, "EQUIP", canEquip(), false, u);
        drawPageButton(c, useButton, "USE", canUse(), false, u);
        drawPageButton(c, combineButton, "COMBINE", chosenId() != 0, combineMode, u);
        drawPageButton(c, sortButton, "SORT", s.slots.length > 0, askSort, u);

        // the slots between
        RectF grid = new RectF(pad + 2 * u, pad + headH + 3 * u, w - pad - 2 * u, buttons.top - 3 * u);
        int n = s.slots.length;
        drawInventory(c, grid, u, n > 8 ? (n + 1) / 2 : 4, 0);

        // the name bar: what is chosen (or what COMBINE waits for, or a refusal), else the room
        itemsButton.set(bar.right - barH * 2.4f, bar.top, bar.right, bar.bottom);
        RectF name = new RectF(bar.left, bar.top, itemsButton.left - gap, bar.bottom);
        box(c, name, u);
        drawPageButton(c, itemsButton, "MAP", true, false, u);
        long now = SystemClock.uptimeMillis();
        int id = chosenId();
        String line;
        int tc = ST_TEXT;
        if (now - sortRefusedTime < REFUSED_MS) { line = sortRefusedText; tc = DANGER; }
        else if (combineMode) { line = "Combine " + itemName(id) + " with?"; tc = ST_GREEN; }
        else if (id != 0) line = itemName(id);
        else { line = roomTitle(s); tc = ST_DIM; }
        text.setTypeface(ST_FONT);
        text.setColor(tc);
        fitText(line, name.width() - 4 * u, name.height() * 0.5f);
        c.drawText(line, name.left + 2 * u, name.centerY() + text.getTextSize() * 0.36f, text);
        text.setTypeface(SANS);
    }

    private static final Typeface SANS = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL);
    /** The status page's look: the game's status screen as a handheld shows it, black with thin
     *  grey boxes, a blocky font, green for the condition, the heartbeat and the chosen slot. */
    private static final Typeface ST_FONT = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
    private static final int ST_BG = 0xFF000000, ST_EDGE = 0xFF6B7180, ST_EDGE_DIM = 0xFF2E323A,
            ST_TEXT = 0xFFD6DCE8, ST_DIM = 0xFF7C8290, ST_GREEN = 0xFF4CD964, ST_BUTTON = 0xFF0C1424;

    /** A thin grey box, square-cornered. */
    private void box(Canvas c, RectF r, float u) {
        stroke.setColor(ST_EDGE);
        stroke.setStrokeWidth(Math.max(2f, 0.25f * u));
        c.drawRect(r, stroke);
    }

    /** A slot on the status page: an empty square with a thin edge, the item filling it. */
    private void slotBack(Canvas c, RectF r, boolean empty, float u) {
        stroke.setColor(empty ? ST_EDGE_DIM : ST_EDGE);
        stroke.setStrokeWidth(Math.max(2f, 0.25f * u));
        c.drawRect(r, stroke);
    }

    /** A picture fitted into a box, its shape kept, `inset` in from the edge. */
    private void fitPicture(Canvas c, Bitmap pic, RectF r, float inset) {
        float aw = r.width() - 2 * inset, ah = r.height() - 2 * inset;
        float k = Math.min(aw / pic.getWidth(), ah / pic.getHeight());
        float pw = pic.getWidth() * k, ph = pic.getHeight() * k;
        tmp.set(r.centerX() - pw / 2, r.centerY() - ph / 2, r.centerX() + pw / 2, r.centerY() + ph / 2);
        c.drawBitmap(pic, null, tmp, picture);
    }

    /** One of the status page's commands: a boxed word; greyed when it can't act, green while it
     *  is on (COMBINE waiting for its second item, SORT waiting for the game). */
    private void drawPageButton(Canvas c, RectF r, String label, boolean enabled, boolean on, float u) {
        fill.setColor(on ? 0xFF0E2A16 : ST_BUTTON);
        c.drawRect(r, fill);
        stroke.setColor(on ? ST_GREEN : enabled ? ST_EDGE : ST_EDGE_DIM);
        stroke.setStrokeWidth(Math.max(2f, 0.25f * u));
        c.drawRect(r, stroke);
        text.setTypeface(ST_FONT);
        text.setColor(on ? ST_GREEN : enabled ? ST_TEXT : 0xFF454A55);
        fitText(label, r.width() - 3 * u, r.height() * 0.5f);
        c.drawText(label, r.centerX() - text.measureText(label) / 2, r.centerY() + text.getTextSize() * 0.36f, text);
        text.setTypeface(SANS);
    }

    /** The heartbeat as the status screen draws it, without the monitor behind it: the trail
     *  stretched to fill `r` (see drawHeartbeat). */
    private void drawHeartbeatLine(Canvas c, RectF r, int status) {
        if (ecg == null || status < 0 || status > 5) return;
        float pxX = r.width() / ECG_COLUMNS, pxY = r.height() / ECG_ROWS;
        int cycle = ECG_END - ECG_START + 1;
        int pen = ECG_START + (int) ((SystemClock.uptimeMillis() / ECG_FRAME_MS) % cycle);
        int wave = 36 + status * ECG_COLUMNS * 2;
        float thick = Math.max(pxY, 2.5f);
        fill.setColor(ecgColour(status, 0));                 // the whole wave, faint, under the pen's trail
        fill.setAlpha(70);
        for (int col = 0; col < ECG_COLUMNS; col++) {
            int y = ecg[wave + col * 2] & 0xFF, len = ecg[wave + col * 2 + 1] & 0xFF;
            c.drawRect(r.left + col * pxX, r.top + y * pxY, r.left + (col + 1) * pxX + 0.5f,
                    r.top + y * pxY + Math.max((len + 1) * pxY, thick), fill);
        }
        fill.setAlpha(255);
        for (int i = 0; i < ECG_TRAIL; i++) {
            int col = pen + i;
            if (col < 0 || col >= ECG_COLUMNS) continue;
            int y = ecg[wave + col * 2] & 0xFF, len = ecg[wave + col * 2 + 1] & 0xFF;
            fill.setColor(ecgColour(status, ECG_TRAIL - 1 - i));
            c.drawRect(r.left + col * pxX, r.top + y * pxY, r.left + (col + 1) * pxX + 0.5f,
                    r.top + y * pxY + Math.max((len + 1) * pxY, thick), fill);
        }
    }

    /** The chosen slot on the status page: a green edge (pulsing while COMBINE waits). */
    private void chosenEdge(Canvas c, RectF cell, float u, long now) {
        float k = combineMode ? 0.5f + 0.5f * (float) Math.sin(now / 120.0) : 1;
        stroke.setColor(ST_GREEN);
        stroke.setAlpha((int) (110 + 145 * k));
        stroke.setStrokeWidth(Math.max(3f, 0.55f * u));
        c.drawRect(cell, stroke);
        stroke.setAlpha(255);
    }

    private String roomTitle(GameState s) {
        MapData.Room r = map != null ? map.rooms.get(s.roomId()) : null;
        GameMap.Link l = gameMap != null ? gameMap.links.get(s.roomId()) : null;
        String t = l != null && l.name != null ? l.name : "Room " + s.roomId();
        if (r != null) {
            int left = MapData.itemsLeft(r, s);
            if (left > 0) t += "  ·  " + left + (left == 1 ? " item" : " items");
        }
        return t;
    }

    // ---------------------------------------------------------------- inventory
    // Jill's slots as the game holds them (8 at first, 10 with the side pack), read-only: the
    // item's picture, its count where the game keeps one, the equipped weapon outlined.

    /** The slots in `area`, two rows of them (cols 0), or `cols` to a row; `topPad` keeps the
     *  top clear (of the corner buttons). */
    private void drawInventory(Canvas c, RectF area, float u, int cols, float topPad) {
        int[][] slots = state.slots;
        int n = slots.length;
        cells.clear();
        followAsk();
        if (n == 0) { centered(c, "No inventory", area, 4.5f * u, DIM); return; }
        if (cols <= 0) cols = (n + 1) / 2;
        int rows = (n + cols - 1) / cols;
        float gap = 1.5f * u, top = area.top + topPad;
        float cw = (area.width() - gap * (cols - 1)) / cols;
        float ch = Math.min((area.bottom - top - gap * (rows - 1)) / rows, cw * 0.9f);
        float y0 = top + (area.bottom - top - (ch * rows + gap * (rows - 1))) / 2;
        long now = SystemClock.uptimeMillis();
        for (int i = 0; i < n; i++) {
            int col = i % cols, row = i / cols;
            RectF cell = new RectF(area.left + col * (cw + gap), y0 + row * (ch + gap), 0, 0);
            cell.right = cell.left + cw;
            cell.bottom = cell.top + ch;
            cells.add(cell);
            int id = slots[i][0], count = slots[i][1];
            if (statusLayout) slotBack(c, cell, id == 0, u);
            else {
                fill.setColor(PANEL);
                if (id == 0) fill.setAlpha(110);
                c.drawRoundRect(cell, 1.5f * u, 1.5f * u, fill);
                fill.setAlpha(255);
            }
            if (dragging && i != dragSlot && i == slotAt(dragX, dragY)) {   // where it would drop
                stroke.setColor(PLAYER);
                stroke.setStrokeWidth(0.6f * u);
                tmp.set(cell);
                tmp.inset(0.3f * u, 0.3f * u);
                c.drawRoundRect(tmp, 1.3f * u, 1.3f * u, stroke);
            }
            if ((doneAll ? id != 0 : i == doneSlot || i == doneFrom) && now - doneTime < DONE_MS) {   // done: a green flash
                float k = 1 - (now - doneTime) / (float) DONE_MS;
                fill.setColor(FINE);
                fill.setAlpha((int) (70 * k));
                c.drawRoundRect(cell, 1.5f * u, 1.5f * u, fill);
                fill.setAlpha(255);
                stroke.setColor(FINE);
                stroke.setAlpha((int) (255 * k));
                stroke.setStrokeWidth(0.8f * u);
                tmp.set(cell);
                tmp.inset(0.4f * u, 0.4f * u);
                c.drawRoundRect(tmp, 1.3f * u, 1.3f * u, stroke);
                stroke.setAlpha(255);
            }
            if (id == 0) {
                if (statusLayout && i == selSlot) chosenEdge(c, cell, u, now);
                continue;
            }
            if (!statusLayout && i == state.equipSlot && id == state.equipId) {   // (the status page shows it at the top)
                stroke.setColor(CURRENT);
                stroke.setStrokeWidth(0.6f * u);
                tmp.set(cell);
                tmp.inset(0.3f * u, 0.3f * u);
                c.drawRoundRect(tmp, 1.3f * u, 1.3f * u, stroke);
            }
            boolean lifted = dragging && i == dragSlot;
            Bitmap pic = picture(id);
            if (pic != null) {
                RectF space = statusLayout                    // the status page: the picture fills its slot
                        ? new RectF(cell.left + 0.9f * u, cell.top + 0.9f * u, cell.right - 0.9f * u, cell.bottom - 0.9f * u)
                        : new RectF(cell.left + 2 * u, cell.top + 2 * u, cell.right - 2 * u, cell.bottom - ch * 0.28f);
                float k = Math.min(space.width() / pic.getWidth(), space.height() / pic.getHeight());
                float pw = pic.getWidth() * k, ph = pic.getHeight() * k;
                tmp.set(space.centerX() - pw / 2, space.centerY() - ph / 2, space.centerX() + pw / 2, space.centerY() + ph / 2);
                if (lifted) picture.setAlpha(70);
                c.drawBitmap(pic, null, tmp, picture);
                picture.setAlpha(255);
            } else {
                text.setColor(DIM);
                text.setTextSize(ch * 0.16f);
                String hex = String.format("#%02X", id);
                c.drawText(hex, cell.centerX() - text.measureText(hex) / 2, cell.centerY(), text);
            }
            if (i == askSlot) {                              // waiting for the game: pulse
                float k = 0.5f + 0.5f * (float) Math.sin(now / 90.0);
                stroke.setColor(PLAYER);
                stroke.setAlpha((int) (90 + 165 * k));
                stroke.setStrokeWidth(0.6f * u);
                tmp.set(cell);
                tmp.inset(0.3f * u, 0.3f * u);
                c.drawRoundRect(tmp, 1.3f * u, 1.3f * u, stroke);
                stroke.setAlpha(255);
            } else if (i == refusedSlot && now - refusedTime < REFUSED_MS) {   // Jill is busy
                stroke.setColor(DANGER);
                stroke.setStrokeWidth(0.6f * u);
                tmp.set(cell);
                tmp.inset(0.3f * u, 0.3f * u);
                c.drawRoundRect(tmp, 1.3f * u, 1.3f * u, stroke);
                text.setTextSize(ch * 0.14f);                       // fitted to the cell, on a dark band
                float room = cell.width() - 4 * u, tw = text.measureText(refusedText);
                if (tw > room) { text.setTextSize(text.getTextSize() * room / tw); tw = room; }
                float th = text.getTextSize();
                tmp.set(cell.left + 1.2f * u, cell.top + 1.2f * u, cell.left + 2.8f * u + tw, cell.top + 2.6f * u + th);
                fill.setColor(0xD0000000);
                c.drawRoundRect(tmp, 0.8f * u, 0.8f * u, fill);
                text.setColor(DANGER);
                c.drawText(refusedText, cell.left + 2 * u, cell.top + 1.6f * u + th, text);
            }
            if (showsCount(id, count)) {
                String cs = Integer.toString(count);
                text.setColor(TEXT);
                text.setTextSize(ch * 0.22f);
                if (statusLayout) {
                    text.setTypeface(ST_FONT);
                    text.setShadowLayer(0.5f * u, 0.2f * u, 0.2f * u, 0xFF000000);
                }
                c.drawText(cs, cell.right - 2 * u - text.measureText(cs), cell.bottom - 2 * u, text);
                text.clearShadowLayer();
                text.setTypeface(SANS);
            }
            if (statusLayout && i == selSlot) chosenEdge(c, cell, u, now);
        }
        if (dragging && dragSlot < n) {                      // the dragged item under the finger
            Bitmap pic = picture(slots[dragSlot][0]);
            if (pic != null) {
                float k = Math.min(cw * 0.8f / pic.getWidth(), ch * 0.6f / pic.getHeight());
                float pw = pic.getWidth() * k, ph = pic.getHeight() * k;
                tmp.set(dragX - pw / 2, dragY - ph / 2, dragX + pw / 2, dragY + ph / 2);
                picture.setAlpha(220);
                c.drawBitmap(pic, null, tmp, picture);
                picture.setAlpha(255);
            }
        }
        if (!dragging && nameSlot >= 0 && nameSlot < n && slots[nameSlot][0] == nameId && now - nameTime < NAME_MS)
            drawName(c, area, u, cells.get(nameSlot));
        if (chooseFrom >= 0) drawChooser(c, area, u, slots);
    }

    /** The long-pressed item's name, on a label over its slot (under it on the top row). */
    private void drawName(Canvas c, RectF area, float u, RectF cell) {
        text.setTextSize(4.2f * u);
        float tw = text.measureText(nameText), th = text.getTextSize(), pad = 1.8f * u;
        float w = tw + 2 * pad, h = th + 2 * pad;
        float x = Math.max(area.left, Math.min(cell.centerX() - w / 2, area.right - w));
        float y = cell.top - h - 1 * u;
        if (y < area.top) y = cell.bottom + 1 * u;
        tmp.set(x, y, x + w, y + h);
        fill.setColor(0xF0101014);
        c.drawRoundRect(tmp, 1.2f * u, 1.2f * u, fill);
        stroke.setColor(DIM);
        stroke.setStrokeWidth(0.3f * u);
        c.drawRoundRect(tmp, 1.2f * u, 1.2f * u, stroke);
        text.setColor(TEXT);
        c.drawText(nameText, x + pad, y + pad + th * 0.85f, text);
    }

    /** Long-press on a slot: what the game calls the item in it. */
    private void showName(float x, float y) {
        GameState s = state;
        int i = slotAt(x, y);
        if (s == null || chooseFrom >= 0 || i < 0 || i >= s.slots.length || s.slots[i][0] == 0) return;
        int id = s.slots[i][0];
        String name = NativeState.nameOf(id);
        if (name == null || name.isEmpty()) name = Weapons.isWeapon(id) ? Weapons.name(id) : String.format("#%02X", id);
        nameSlot = i;
        nameId = id;
        nameText = name;
        nameTime = SystemClock.uptimeMillis();
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        invalidate();
    }

    /** "Make which rounds?": the two the game offers, side by side over the slots. Closes by
     *  itself if the slots change underneath (the game menu, a pickup). */
    private void drawChooser(Canvas c, RectF area, float u, int[][] slots) {
        if (chooseFrom >= slots.length || chooseTo >= slots.length
                || slots[chooseFrom][0] != chooseIdFrom || slots[chooseTo][0] != chooseIdTo) {
            chooseFrom = -1;
            return;
        }
        fill.setColor(0xD8101014);
        c.drawRect(area, fill);
        float top = area.top + 10 * u;
        text.setColor(TEXT);
        text.setTextSize(4.5f * u);
        String title = "Make which rounds?";
        c.drawText(title, area.centerX() - text.measureText(title) / 2, top + 4.5f * u, text);
        float gap = 3 * u, w = Math.min((area.width() - 3 * gap) / 2, 46 * u), h = Math.min(w * 0.85f, area.bottom - top - 12 * u);
        float x0 = area.centerX() - w - gap / 2, y0 = top + 9 * u;
        String[] names = { "Normal", "Enhanced" };
        for (int k = 0; k < 2; k++) {
            RectF r = chooseRects[k];
            r.set(x0 + k * (w + gap), y0, x0 + k * (w + gap) + w, y0 + h);
            fill.setColor(PANEL);
            c.drawRoundRect(r, 1.5f * u, 1.5f * u, fill);
            stroke.setColor(k == 1 ? CURRENT : DIM);
            stroke.setStrokeWidth(0.5f * u);
            c.drawRoundRect(r, 1.5f * u, 1.5f * u, stroke);
            Bitmap pic = picture(chooseItems[k]);
            if (pic != null) {
                float kk = Math.min((w - 6 * u) / pic.getWidth(), (h * 0.62f) / pic.getHeight());
                float pw = pic.getWidth() * kk, ph = pic.getHeight() * kk;
                tmp.set(r.centerX() - pw / 2, r.top + 3 * u, r.centerX() + pw / 2, r.top + 3 * u + ph);
                c.drawBitmap(pic, null, tmp, picture);
            }
            text.setColor(TEXT);
            text.setTextSize(4 * u);
            c.drawText(names[k], r.centerX() - text.measureText(names[k]) / 2, r.bottom - 3 * u, text);
        }
    }

    /** A tap on a slot: a weapon not already in hand is equipped, a healing item used (the game
     *  does it between frames, only while Jill is free to); other items do nothing for now.
     *  Taps while a request is out are ignored, so a double tap can't use two herbs. */
    private void tapSlot(int i) {
        GameState s = state;
        if (s == null || i >= s.slots.length || askSlot >= 0 || askSort) return;
        int id = s.slots[i][0];
        boolean weapon = Weapons.isWeapon(id), heal = id >= 0x20 && id <= 0x2A;
        if (!(weapon || heal) || (weapon && i == s.equipSlot && id == s.equipId)) return;
        askSeq = NativeState.requestUse(i);
        askSlot = askSeq < 0 ? -1 : i;
        askFrom = -1;
        askTime = SystemClock.uptimeMillis();
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
        invalidate();
    }

    /** An item dragged onto another: the game combines them as the item menu's Combine does
     *  (reload, merge ammo, mix herbs or parts), or says why not on the slot dropped on. Onto an
     *  empty slot, or an item it doesn't combine with, the two slots swap. */
    private void combineSlots(int from, int to, int choice) {
        GameState s = state;
        if (s == null || askSlot >= 0 || askSort || from >= s.slots.length || to >= s.slots.length) return;
        if (s.slots[from][0] == 0) return;
        askSeq = NativeState.requestCombine(from, to, choice);
        askSlot = askSeq < 0 ? -1 : to;
        askFrom = from;
        askTime = SystemClock.uptimeMillis();
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
    }

    /** Follows the game's answer to the waiting request. */
    private void followAsk() {
        if (askSlot < 0 && !askSort) return;
        long now = SystemClock.uptimeMillis();
        if (askSort) {
            if (state != null && state.actSeq == askSeq) {
                int r = state.actResult;
                if (r == GameState.ACT_DONE) { doneAll = true; doneTime = now; }
                else {
                    sortRefusedText = r == GameState.ACT_NONEED ? "Already sorted" : refusal(r);
                    if (sortRefusedText != null) sortRefusedTime = now;
                }
                askSort = false;
            } else if (now - askTime > ASK_MS) askSort = false;
            return;
        }
        if (state != null && state.actSeq == askSeq) {
            int r = state.actResult;
            if (r == GameState.ACT_CHOOSE && askFrom >= 0 && askFrom < state.slots.length && askSlot < state.slots.length) {
                chooseFrom = askFrom;                        // ask which rounds, on top of the slots
                chooseTo = askSlot;
                chooseIdFrom = state.slots[askFrom][0];
                chooseIdTo = state.slots[askSlot][0];
                chooseItems[0] = state.actOption1;
                chooseItems[1] = state.actOption2;
            }
            if (r == GameState.ACT_DONE) {
                doneAll = false;
                doneSlot = askSlot;
                doneFrom = askFrom;
                doneTime = now;
            }
            String why = refusal(r);
            if (why != null) {
                refusedSlot = askSlot;
                refusedTime = now;
                refusedText = why;
            }
            askSlot = -1;
        } else if (now - askTime > ASK_MS) {
            askSlot = -1;                                    // no answer: let it go
        }
    }

    private static String refusal(int r) {
        switch (r) {
            case GameState.ACT_BUSY: return "Not now";
            case GameState.ACT_NONEED: return "No need";
            case GameState.ACT_BAD: return "Can't use";
            case GameState.ACT_FULL: return "Full";
            case GameState.ACT_MENU: return "Use menu";
            case GameState.ACT_LOADED: return "Still loaded";
            case GameState.ACT_NOMIX: return "Can't combine";
            case GameState.ACT_MINES: return "Mines out";
            default: return null;
        }
    }

    /** Weapons with ammo and the ammo itself always show their count; other items when they stack. */
    private static boolean showsCount(int id, int count) {
        if (Weapons.isWeapon(id)) return Weapons.showsCount(id);
        return (id >= 0x15 && id <= 0x1F) || count > 1;
    }

    // ---------------------------------------------------------------- heartbeat
    // As the status screen draws it (0x4DE470): a monitor 74 columns wide; a pen moves one
    // column a game frame from -32 to 80 and starts again; behind it a trail of 32 columns,
    // each a vertical line <y, height> from the condition's waveform, the newest in the
    // condition's colour and each older one darker by its fade step (byte arithmetic, as
    // the game does it). The tables come from the running game (NativeState.heartbeat).

    private static final int ECG_COLUMNS = 74, ECG_TRAIL = 32, ECG_ROWS = 36;
    private static final int ECG_START = -32, ECG_END = 80;
    private static final float ECG_FRAME_MS = 1000f / 30f;
    private static final int MONITOR = 0xFF000000, MONITOR_LINE = 0xFF0A2A10;
    private byte[] ecg;

    boolean hasHeartbeat() { return ecg != null; }
    void setHeartbeat(byte[] b) { if (b != null && b.length == 36 + 6 * ECG_COLUMNS * 2) ecg = b; }

    /** The condition's colour `k` columns behind the pen. */
    private int ecgColour(int status, int k) {
        int o = status * 6;
        int r = (ecg[o] & 0xFF) - (ecg[o + 3] & 0xFF) * k;
        int g = (ecg[o + 1] & 0xFF) - (ecg[o + 4] & 0xFF) * k;
        int b = (ecg[o + 2] & 0xFF) - (ecg[o + 5] & 0xFF) * k;
        return 0xFF000000 | (r & 0xFF) << 16 | (g & 0xFF) << 8 | (b & 0xFF);
    }

    private void drawHeartbeat(Canvas c, RectF r, int status, float u) {
        float px = Math.min(r.width() / ECG_COLUMNS, r.height() / ECG_ROWS);
        float w = ECG_COLUMNS * px, h = ECG_ROWS * px;
        RectF box = new RectF(r.centerX() - w / 2, r.centerY() - h / 2, r.centerX() + w / 2, r.centerY() + h / 2);
        fill.setColor(MONITOR);
        c.drawRect(box, fill);
        fill.setColor(MONITOR_LINE);                         // the monitor's scan lines
        for (int y = 1; y < ECG_ROWS; y += 2)
            c.drawRect(box.left, box.top + y * px, box.right, box.top + y * px + px * 0.5f, fill);
        if (ecg == null || status < 0 || status > 5) return;
        int cycle = ECG_END - ECG_START + 1;
        int pen = ECG_START + (int) ((SystemClock.uptimeMillis() / ECG_FRAME_MS) % cycle);
        int wave = 36 + status * ECG_COLUMNS * 2;
        for (int i = 0; i < ECG_TRAIL; i++) {
            int col = pen + i;
            if (col < 0 || col >= ECG_COLUMNS) continue;
            int y = ecg[wave + col * 2] & 0xFF, len = ecg[wave + col * 2 + 1] & 0xFF;
            fill.setColor(ecgColour(status, ECG_TRAIL - 1 - i));
            c.drawRect(box.left + col * px, box.top + y * px, box.left + (col + 1) * px,
                    box.top + (y + len + 1) * px, fill);
        }
    }

    /** Sets the text size to `max`, or smaller so `s` fits in `width`. */
    private void fitText(String s, float width, float max) {
        text.setTextSize(max);
        float w = text.measureText(s);
        if (w > width) text.setTextSize(max * width / w);
    }

    private void centered(Canvas c, String s, RectF r, float size, int color) {
        text.setTextSize(size);
        text.setColor(color);
        c.drawText(s, r.centerX() - text.measureText(s) / 2, r.centerY(), text);
    }
}
