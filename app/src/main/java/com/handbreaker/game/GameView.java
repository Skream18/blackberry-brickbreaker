package com.handbreaker.game;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Draws every screen and feeds input into the engine. Runs on the main thread. */
@SuppressLint("ViewConstructor")
final class GameView extends View {
    private enum Screen { MENU, LEVELS, OPTIONS, SCORES, PLAY }
    private static final String[] THREE = {"Low", "Normal", "High"};
    private static final int HIGH = 2;                         // the default for both paddle options
    private static final float FIELD_W = 663, FIELD_H = 674;
    private static final int INK = 0xFF15181C, MUTED = 0xFF5B626B, BLUE = 0xFF3399FF, RED = 0xFFC1121F;
    private static final long HAND_LOST_MS = 1000, HAND_BACK_MS = 700, TOUCH_WINS_MS = 3000, CLEAR_MS = 1600;
    private static final int[][] BONES = {{0,1},{1,2},{2,3},{3,4},{0,5},{5,6},{6,7},{7,8},{5,9},{9,10},{10,11},{11,12},
            {9,13},{13,14},{14,15},{15,16},{13,17},{17,18},{18,19},{19,20},{0,17}};

    /** The main page's control choice. The activity deals with the permission and the camera. */
    interface Controls { void choose(boolean hand, boolean frontCamera); }

    private static final class Button { final RectF box = new RectF(); Runnable run; }

    private final List<Level> levels;
    private final GameEngine engine = new GameEngine(new Random());
    private final SharedPreferences prefs;
    private final Controls controls;
    private final Sounds sounds;
    /** The main page plays itself: a second game with a computer player. */
    private final GameEngine demo = new GameEngine(new Random());
    private final Random random = new Random();
    private float demoOffset, demoWait;
    /** New game was tapped once while a saved game exists; the second tap ends it. */
    private boolean confirmNew;
    /**
     * A level picked from the Levels page. Practice never touches the main game: not its save, its level or the
     * high scores. Only the best time of a level counts in both.
     */
    private boolean practice;
    private boolean timesTab;
    /** The hand guide on the main page: 0 = closed, else the step. wantGuide waits for the camera permission. */
    private int guide;
    private boolean wantGuide;
    private long guideSince;
    /** The thumb message under the paddle fades out while a finger slides. */
    private float hintAlpha = 1;
    private long lastSlide;
    private String clearNote = "";
    private GameEngine.Ball demoFalling;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Typeface heavy = Typeface.create("sans-serif-black", Typeface.NORMAL);
    private final Bitmap field, menuWall, handOpen, handPinch, paddle, ball, steel;
    private final Bitmap[] red = new Bitmap[5];
    private final List<Button> buttons = new ArrayList<>();
    private final RectF box = new RectF();
    private final Path path = new Path();
    private final float dp = getResources().getDisplayMetrics().density;

    private Screen screen = Screen.MENU;
    private boolean paused, pausedByHand, won, soundOn;
    private long lastNanos, stateSince;
    private GameEngine.State lastState = GameEngine.State.READY;
    private float insetTop, insetBottom;

    private Bitmap preview;
    private float[] hand;
    private boolean pinching, handPlays;
    private String cameraNote = "", menuNote;
    private boolean handMode, frontCamera = true, fingerDown, fingerOnButton, downAiming, newTouch;
    private long handSeen, handBackSince, lastTouch;

    private int steering;
    private float downX, downY;
    private long downAt;
    private boolean dragged, downOnButton;

    GameView(Context c, List<Level> levels, SharedPreferences prefs, Sounds sounds, Controls controls) {
        super(c);
        this.levels = levels;
        this.prefs = prefs;
        this.controls = controls;
        this.sounds = sounds;
        soundOn = prefs.getBoolean("sound", true);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        field = BitmapFactory.decodeResource(getResources(), R.drawable.field, o);
        handOpen = BitmapFactory.decodeResource(getResources(), R.drawable.hand_open, o);
        handPinch = BitmapFactory.decodeResource(getResources(), R.drawable.hand_pinch, o);
        menuWall = BitmapFactory.decodeResource(getResources(), R.drawable.menu_wall, o);
        paddle = BitmapFactory.decodeResource(getResources(), R.drawable.paddle, o);
        ball = BitmapFactory.decodeResource(getResources(), R.drawable.ball, o);
        steel = BitmapFactory.decodeResource(getResources(), R.drawable.brick_s, o);
        int[] ids = {0, R.drawable.brick_1, R.drawable.brick_2, R.drawable.brick_3, R.drawable.brick_4};
        for (int i = 1; i < 5; i++) red[i] = BitmapFactory.decodeResource(getResources(), ids[i], o);
        for (Bitmap b : new Bitmap[]{field, menuWall, handOpen, handPinch, paddle, ball, steel, red[1], red[2], red[3], red[4]}) b.setHasMipMap(true);  // sharp when shrunk
        setBackgroundColor(Color.WHITE);
        applyOptions();
        setOnApplyWindowInsetsListener((v, in) -> {
            insetTop = in.getSystemWindowInsetTop();
            insetBottom = in.getSystemWindowInsetBottom();
            if (android.os.Build.VERSION.SDK_INT >= 28 && in.getDisplayCutout() != null)
                insetTop = Math.max(insetTop, in.getDisplayCutout().getSafeInsetTop());
            return in;
        });
        enter(Screen.MENU);
    }

    // ------------------------------------------------------------------ navigation

    private void practise(int number) {
        practice = true;
        won = false;
        engine.newGame(levels.get(number - 1));
        enter(Screen.PLAY);
    }

    private void nextPractice() { practise(engine.level.number % levels.size() + 1); }

    /** Starts the main game. number counts on past 34: 35 is level 1 of the second, faster run. */
    void play(int number) {
        int[] old = saved();
        if (old != null) recordScore(old[1]);                    // the game this one replaces still counts
        prefs.edit().remove("game").apply();
        won = practice = false;
        engine.newGame(levels.get((number - 1) % levels.size()), (number - 1) / levels.size() + 1);
        enter(Screen.PLAY);
    }

    private int[] saved() { return GameEngine.parse(prefs.getString("game", null)); }

    /** Keeps the running game for the Continue button, also when Android closes the app. */
    private void saveGame() {
        if (practice) return;
        String text = engine.save();
        if (text == null) prefs.edit().remove("game").apply(); else prefs.edit().putString("game", text).apply();
    }

    private void continueGame() {
        won = practice = false;
        if (engine.restore(prefs.getString("game", null), levels)) enter(Screen.PLAY);
    }

    private void newGame() {
        if (saved() == null || confirmNew) play(1); else confirmNew = true;
    }

    private void enter(Screen s) {
        screen = s;
        confirmNew = false;
        guide = 0;
        menuNote = null;
        paused = pausedByHand = false;
        stateSince = SystemClock.uptimeMillis();
        lastState = engine.state;
        setKeepScreenOn(s == Screen.PLAY);
        if (s == Screen.MENU) {
            demo.newGame(levels.get((savedLevel() - 1) % levels.size()));
            demoWait = 1.2f;
        }
    }

    void pause() {
        if (screen == Screen.PLAY) saveGame();
        if (screen == Screen.PLAY && !won && engine.state != GameEngine.State.GAME_OVER) {
            paused = true;
            pausedByHand = false;
        }
    }

    /** @return false when the app should close */
    boolean back() {
        if (guide > 0) {
            guide = 0;
            return true;
        }
        if (screen == Screen.MENU) return false;
        if (screen == Screen.PLAY && !paused && !won && engine.state != GameEngine.State.GAME_OVER) pause();
        else if (screen == Screen.PLAY) quitToMenu();
        else enter(Screen.MENU);
        return true;
    }

    /** The original's two paddle options, translated to hand control. */
    private void applyOptions() {
        HandMapper.setSpeed(prefs.getInt("paddleSpeed", HIGH));
        engine.paddleSpeed = new float[]{1300, 2600, 6000}[prefs.getInt("paddleAccel", HIGH)];
    }

    private void cycle(String key) {
        prefs.edit().putInt(key, (prefs.getInt(key, HIGH) + 1) % 3).apply();
        applyOptions();
    }

    /** Adds the finished game to the ten best scores on this phone. */
    private void recordScore(int score) {
        if (score == 0) return;
        List<Integer> all = scores();
        all.add(score);
        java.util.Collections.sort(all, java.util.Collections.reverseOrder());
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < Math.min(10, all.size()); i++) out.append(i == 0 ? "" : ",").append(all.get(i));
        prefs.edit().putString("scores", out.toString()).apply();
    }

    /** Keeps the fastest time for each of the 34 levels; level 35 counts as level 1 again. */
    private void recordTime() {
        clearNote = "";
        if (engine.levelSeconds < 0) return;
        int ms = Math.max(1, (int) (engine.levelSeconds * 1000)), old = bestTime(engine.level.number);
        clearNote = "Time " + tenths(ms) + (old == 0 ? "" : ms < old ? ". New best!" : ". Best " + tenths(old));
        if (old == 0 || ms < old) prefs.edit().putInt("best" + engine.level.number, ms).apply();
    }

    /** Milliseconds, 0 when the level has not been finished yet. */
    private int bestTime(int level) { return prefs.getInt("best" + level, 0); }

    private static String tenths(int ms) { return GameEngine.clock(ms / 1000) + "." + ms / 100 % 10; }

    private List<Integer> scores() {
        List<Integer> all = new ArrayList<>();
        for (String v : prefs.getString("scores", "").split(",")) if (!v.isEmpty()) all.add(Integer.parseInt(v));
        return all;
    }

    private void nextRun() {
        won = false;
        engine.nextRun(levels.get(0));
        enter(Screen.PLAY);
    }

    private void quitToMenu() {
        saveGame();
        enter(practice ? Screen.LEVELS : Screen.MENU);          // practice goes back to where it was picked
    }

    private int savedLevel() { return Math.max(1, prefs.getInt("level", 1)); }

    /** After game over the main game starts again from level 1 with no points; practice just repeats its level. */
    private void retry() { if (practice) practise(engine.level.number); else play(1); }

    private void primaryAction() {
        if (screen != Screen.PLAY || paused) return;
        if (won || engine.state == GameEngine.State.GAME_OVER) {
            if (SystemClock.uptimeMillis() - stateSince < 1200) return;
            if (won) nextRun(); else retry();
        } else if (practice && engine.state == GameEngine.State.LEVEL_CLEAR) {
            if (SystemClock.uptimeMillis() - stateSince >= 1200) nextPractice();
        } else engine.action();
    }

    // ------------------------------------------------------------------ hand input

    /** Called by the activity once the choice is settled. note shows up in the camera box. */
    void setControls(boolean hand, boolean front, String note) {
        handMode = hand;
        frontCamera = front;
        cameraNote = note;
        menuNote = null;
        if (wantGuide && hand) openGuide(1);
        wantGuide = false;
        preview = null;
        this.hand = null;
        handPlays = pinching = false;
        handBackSince = 0;
        if (pausedByHand) pausedByHand = false;                 // stay paused, with the normal pause box
    }

    /** One line under the title of the main page. */
    void menuNote(String note) {
        menuNote = note;
        wantGuide = false;
    }

    private void openGuide(int step) {
        guide = step;
        guideSince = SystemClock.uptimeMillis();
    }

    void cameraNote(String note) {
        cameraNote = note;
        preview = null;
        hand = null;
    }

    void onHandFrame(Bitmap frame, float[] points, float f, boolean pinchStarted, boolean pinchHeld) {
        if (!handMode) return;                                  // a last frame after switching to touch
        long now = SystemClock.uptimeMillis();
        preview = frame;
        hand = points;
        pinching = pinchHeld;
        if (points == null) { handBackSince = 0; return; }
        handSeen = now;
        if (handBackSince == 0) handBackSince = now;
        if (now - lastTouch < TOUCH_WINS_MS) return;
        handPlays = true;
        engine.steerByHand(f);
        if (pausedByHand && now - handBackSince > HAND_BACK_MS) paused = pausedByHand = false;
        else if (pinchStarted) primaryAction();
        else if (pinchHeld && screen == Screen.PLAY && !paused) engine.holdFire();
    }

    // ------------------------------------------------------------------ touch input

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        // always the same finger, also while a second one taps to fire
        int at = e.getActionMasked() == MotionEvent.ACTION_DOWN ? 0 : Math.max(0, e.findPointerIndex(steering));
        float x = e.getX(at), y = e.getY(at);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                steering = e.getPointerId(0);
                downX = x;
                downY = y;
                downAt = e.getEventTime();
                dragged = false;
                newTouch = true;
                downOnButton = buttonAt(x, y) != null;
                downAiming = screen == Screen.PLAY && !paused && engine.aiming();
                fingerDown = !downOnButton;
                fingerOnButton = downOnButton;
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:               // steer with one finger, tap with another
                if (!downOnButton) primaryAction();
                return true;
            case MotionEvent.ACTION_POINTER_UP:                 // the steering finger left: the other one takes over
                if (e.getPointerId(e.getActionIndex()) == steering) {
                    steering = e.getPointerId(e.getActionIndex() == 0 ? 1 : 0);
                    newTouch = true;
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                fingerDown = fingerOnButton = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.hypot(x - downX, y - downY) > 10 * dp) dragged = true;
                if (dragged && !downOnButton && screen == Screen.PLAY && !paused) {
                    lastTouch = SystemClock.uptimeMillis();
                    handPlays = false;
                    float s = scale(), left = (getWidth() - FIELD_W * s) / 2 + GameEngine.LEFT * s;
                    float half = GameEngine.PADDLE_W / 2 * s, width = (GameEngine.RIGHT - GameEngine.LEFT) * s;
                    float f = (x - left - half) / (width - 2 * half);
                    if (newTouch) engine.grab(f); else engine.setPaddleTarget(f);
                    newTouch = false;
                }
                return true;
            case MotionEvent.ACTION_UP:
                fingerDown = fingerOnButton = false;
                if (dragged && downAiming && !downOnButton && engine.aiming()) {   // drag to aim, lift to launch
                    primaryAction();
                    return true;
                }
                if (dragged || e.getEventTime() - downAt > 600) return true;
                Button b = buttonAt(x, y);
                if (b != null) {
                    if (soundOn) sounds.play(1 << GameEngine.Sound.BOUNCE.ordinal());
                    b.run.run();
                }
                else if (!downOnButton) primaryAction();
                return true;
        }
        return true;
    }

    private Button buttonAt(float x, float y) {
        for (Button b : buttons) if (b.box.contains(x, y)) return b;
        return null;
    }

    // ------------------------------------------------------------------ frame loop

    private void advance() {
        long nanos = frameNanos != 0 ? frameNanos : System.nanoTime(), now = SystemClock.uptimeMillis();
        double passed = lastNanos == 0 ? 0 : Math.max(0, Math.min(1, (nanos - lastNanos) / 1e9));   // at most 1 s, so time in the background is not counted
        float dt = (float) Math.min(0.05, passed);
        lastNanos = nanos;
        if (fingerDown && dragged) lastSlide = now;
        boolean sliding = lastSlide != 0 && now - lastSlide < 2000;     // comes back 2 s after the last slide
        hintAlpha = Math.max(0, Math.min(1, hintAlpha + (sliding ? -dt * 5 : dt * 2)));
        if (screen == Screen.MENU) advanceDemo(dt);
        if (screen != Screen.PLAY || won) return;
        if (handPlays && !paused && engine.state == GameEngine.State.PLAYING && now - handSeen > HAND_LOST_MS)
            paused = pausedByHand = true;
        if (!paused && fingerDown) engine.holdFire();            // the laser keeps firing under a finger
        if (!paused) engine.addTime(passed);
        if (!paused) engine.update(dt);
        int heard = engine.takeSounds();
        if (soundOn) sounds.play(heard);
        if (engine.state != lastState) {
            lastState = engine.state;
            stateSince = now;
            if (engine.state == GameEngine.State.GAME_OVER) {
                if (!practice) {
                    recordScore(engine.score);
                    prefs.edit().putInt("level", 1).apply();    // the main page offers level 1 again, not the level that was lost
                }
                saveGame();                                     // nothing left to continue
            }
            if (engine.state == GameEngine.State.LEVEL_CLEAR) recordTime();
            if (engine.state == GameEngine.State.LEVEL_CLEAR && !practice)
                prefs.edit().putInt("level", engine.levelNumber() + 1).apply();
        }
        if (!practice && engine.state == GameEngine.State.LEVEL_CLEAR && now - stateSince > CLEAR_MS) {
            if (engine.level.number == levels.size()) {
                won = true;
                stateSince = now;
            } else {
                engine.startLevel(levels.get(engine.level.number));
                lastState = engine.state;
            }
        }
    }

    /** Steers under the lowest ball, a little off centre so the angles vary. It never runs out of lives. */
    private void advanceDemo(float dt) {
        demo.lives = 3;
        if (demo.state == GameEngine.State.LEVEL_CLEAR) {
            demo.startLevel(levels.get(demo.level.number % levels.size()));
            demoWait = 1.2f;
        }
        GameEngine.Ball low = null;
        for (GameEngine.Ball b : demo.balls) if (!b.stuck && b.vy > 0 && (low == null || b.y > low.y)) low = b;
        if (demo.aiming()) {
            demo.steerTo(0.5f + 0.35f * (float) Math.sin(SystemClock.uptimeMillis() / 400.0));
            if ((demoWait -= dt) < 0) { demo.action(); demoWait = 0.8f; }
        } else if (low == null) demoFalling = null;
        else {
            if (demoFalling != low) {
                demoFalling = low;
                demoOffset = (random.nextFloat() - 0.5f) * 0.8f * demo.paddleW;
            }
            float f = (low.x - demoOffset - GameEngine.LEFT - demo.paddleW / 2) / (GameEngine.FIELD - demo.paddleW);
            demo.steerTo(demo.flip ? 1 - f : f);
            if (demo.laser || demo.bullets > 0 && random.nextInt(60) == 0) demo.action();
        }
        demo.update(dt);
    }

    private float scale() {
        float room = getHeight() - insetTop - insetBottom - 56 * dp - (handMode ? 206 : 180) * dp;
        return Math.min(getWidth() / FIELD_W, room / FIELD_H);
    }

    /** The moment the screen shows the next picture. Steadier than asking the clock while drawing. */
    private long frameNanos;
    private final Choreographer.FrameCallback nextFrame = nanos -> {
        frameNanos = nanos;
        invalidate();
    };

    @Override protected void onDraw(Canvas c) {
        advance();
        buttons.clear();
        if (screen == Screen.MENU) drawMenu(c);
        else if (screen == Screen.LEVELS) drawLevels(c);
        else if (screen == Screen.OPTIONS) drawOptions(c);
        else if (screen == Screen.SCORES) drawScores(c);
        else drawPlay(c);
        Choreographer.getInstance().postFrameCallback(nextFrame);
    }

    // ------------------------------------------------------------------ screens

    /** One wall from top to bottom: the game plays itself above, the title and buttons are bricks below. */
    private void drawMenu(Canvas c) {
        float w = getWidth(), h = getHeight(), below = 286 * dp;
        float s = Math.min(w / FIELD_W, (h - insetTop - insetBottom - below) / FIELD_H), left = (w - FIELD_W * s) / 2, top = insetTop;
        long now = SystemClock.uptimeMillis(), age = now - stateSince;
        c.drawColor(INK);
        box.set(left, top, left + FIELD_W * s, top + FIELD_W * s * menuWall.getHeight() / menuWall.getWidth());
        p.setAlpha(255);
        c.drawBitmap(menuWall, null, box, p);
        c.save();
        c.translate(left, top);
        c.scale(s, s);
        c.clipRect(0, 0, FIELD_W, FIELD_H);
        drawGame(c, demo);
        c.restore();

        float y = top + FIELD_H * s, inL = left + 27 * s, inR = left + 636 * s;
        rect(c, inL, y, inR, y + 3 * dp, RED);
        y += (h - insetBottom - y - below) * 0.35f;              // tall phones: share out the spare room
        drawTitle(c, w / 2, y + 50 * dp, Math.min(1, (inR - inL) / (316 * dp)), age);

        int[] game = saved();
        boolean warn = menuNote != null || confirmNew;
        String how = menuNote != null ? menuNote : confirmNew ? "Ends your level " + game[0] + " game. Tap New game again." : handMode ? "Move your hand to steer. Pinch to launch." : "Drag your finger to steer. Tap to launch.";
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(15 * dp);
        text(c, how, w / 2, y + 77 * dp, 15 * Math.min(1, (inR - inL - 12 * dp) / p.measureText(how)), warn ? RED : 0xFF3A4048, Typeface.DEFAULT, Paint.Align.CENTER);

        float bw = Math.min(inR - inL - 20 * dp, 360 * dp), x = (w - bw) / 2, by = y + 94 * dp, gap = 9 * dp;
        float py = by + rise(age, 0), nw = 112 * dp, mw = game != null || savedLevel() > 1 ? bw - nw - gap : bw;
        if (game != null) brick(c, "CONTINUE\nLevel " + game[0] + ", " + game[1] + " points", x, py, mw, 58 * dp, 0xFFD50F0F, Color.WHITE, 20, 0, this::continueGame);
        else brick(c, "PLAY LEVEL " + savedLevel(), x, py, mw, 58 * dp, 0xFFD50F0F, Color.WHITE, 21, 0, () -> play(savedLevel()));
        shine(c, x, py, mw, 58 * dp, age);
        if (mw < bw) brick(c, "New game", x + mw + gap, py, nw, 58 * dp, STEEL, INK, 16, 0, this::newGame);
        by += 58 * dp + gap;
        float third = (bw - 2 * gap) / 3, half = (bw - gap) / 2, bh = 48 * dp;
        brick(c, "Levels", x, by + rise(age, 1), third, bh, STEEL, INK, 16, 0, () -> enter(Screen.LEVELS));
        brick(c, "Options", x + third + gap, by + rise(age, 1), third, bh, STEEL, INK, 16, 0, () -> enter(Screen.OPTIONS));
        brick(c, "Scores", x + 2 * (third + gap), by + rise(age, 1), third, bh, STEEL, INK, 16, 0, () -> enter(Screen.SCORES));
        by += bh + gap;
        float r2 = rise(age, 2);
        float cw = handMode ? third : half;
        Runnable touch = () -> controls.choose(false, frontCamera), motion = () -> {
            if (handMode) { openGuide(1); return; }             // already on: show the guide again
            wantGuide = true;
            controls.choose(true, frontCamera);
        };
        brick(c, handMode ? "Touch" : "Touch screen", x, by + r2, cw, bh, handMode ? STEEL : DARK, handMode ? INK : Color.WHITE, 16, handMode ? OFF : ON, touch);
        brick(c, handMode ? "Hand" : "Hand motion", x + cw + gap, by + r2, cw, bh, handMode ? DARK : STEEL, handMode ? Color.WHITE : INK, 16, handMode ? ON : OFF, motion);
        if (handMode) brick(c, frontCamera ? "Flip: front" : "Flip: back", x + 2 * (cw + gap), by + r2, cw, bh, STEEL, INK, 16, 0, this::flipCamera);
        if (guide > 0) drawGuide(c);
    }

    // ------------------------------------------------------------------ hand guide

    private void drawGuide(Canvas c) {
        buttons.clear();                                        // the page behind it is asleep
        float w = getWidth(), h = getHeight(), bw = Math.min(w - 36 * dp, 350 * dp), bh = 456 * dp, x = (w - bw) / 2, y = insetTop + (h - insetTop - insetBottom - bh) / 2;
        long t = SystemClock.uptimeMillis() - guideSince;
        rect(c, 0, 0, w, h, 0xB0101216);
        plate(c, x, y, bw, bh, 0xFFD3DBE0, false);
        // title strip
        plate(c, x + 14 * dp, y + 14 * dp, bw - 28 * dp, 44 * dp, DARK, false);
        centered(c, "HAND CONTROLS", x + bw / 2, y + 43 * dp, bw - 60 * dp, 19, Color.WHITE, heavy);

        float sx = x + 14 * dp, sy = y + 70 * dp, sw = bw - 28 * dp, sh = 210 * dp;
        c.save();
        c.clipRect(sx, sy, sx + sw, sy + sh);
        float k = sw / (FIELD_W - 60);
        box.set(sx - 30 * k, sy - 60 * k, sx - 30 * k + FIELD_W * k, sy - 60 * k + FIELD_W * k * menuWall.getHeight() / menuWall.getWidth());
        p.setAlpha(255);
        c.drawBitmap(menuWall, null, box, p);
        if (guide == 1) moveScene(c, sx, sy, sw, sh, t); else pinchScene(c, sx, sy, sw, sh, t);
        c.restore();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3 * dp);
        p.setColor(INK);
        c.drawRect(sx, sy, sx + sw, sy + sh, p);
        p.setStyle(Paint.Style.FILL);

        float ty = sy + sh;
        centered(c, "STEP " + guide + " OF 2", x + bw / 2, ty + 25 * dp, sw, 13, RED, heavy);
        centered(c, guide == 1 ? "Move to control the paddle" : "Pinch to trigger actions", x + bw / 2, ty + 51 * dp, sw, 20, INK, heavy);
        centered(c, guide == 1 ? "Keep your thumb and finger apart," : "Touch your thumb and finger together to", x + bw / 2, ty + 75 * dp, sw, 15, 0xFF3A4048, Typeface.DEFAULT);
        centered(c, guide == 1 ? "then slide your hand left and right." : "launch the ball or fire the Laser and Gun.", x + bw / 2, ty + 95 * dp, sw, 15, 0xFF3A4048, Typeface.DEFAULT);

        float by = y + bh - 64 * dp, half = (sw - 10 * dp) / 2;
        if (guide == 1) {
            brick(c, "Skip", sx, by, half, 48 * dp, STEEL, INK, 17, 0, () -> guide = 0);
            brick(c, "Next", sx + half + 10 * dp, by, half, 48 * dp, 0xFFD50F0F, Color.WHITE, 17, 0, () -> openGuide(2));
        } else {
            brick(c, "Back", sx, by, half, 48 * dp, STEEL, INK, 17, 0, () -> openGuide(1));
            brick(c, "Got it", sx + half + 10 * dp, by, half, 48 * dp, 0xFFD50F0F, Color.WHITE, 17, 0, () -> guide = 0);
        }
    }

    private void hand(Canvas c, Bitmap b, float x, float y, float width) {
        box.set(x, y, x + width, y + width * b.getHeight() / b.getWidth());
        p.setAlpha(255);
        c.drawBitmap(b, null, box, p);
    }

    /** Step 1: the open hand swings left and right and the paddle goes with it. */
    private void moveScene(Canvas c, float x, float y, float w, float h, long t) {
        float swing = (float) Math.sin(t / 1000.0 * 2.1), way = (float) Math.cos(t / 1000.0 * 2.1), hw = 168 * dp, reach = w / 2 - 66 * dp;
        float cx = x + w / 2 + swing * reach;
        arrow(c, x + 12 * dp, y + 158 * dp, -1, way < -.15f);
        arrow(c, x + w - 12 * dp, y + 158 * dp, 1, way > .15f);
        hand(c, handOpen, cx - hw * .5f, y + 8 * dp, hw);
        float pw = 92 * dp, ph = pw * 36 / 140;
        box.set(cx - pw / 2, y + h - ph - 8 * dp, cx + pw / 2, y + h - 8 * dp);
        c.drawBitmap(paddle, null, box, p);
    }

    /** Step 2: the fingers close, the ball launches and cracks the brick. */
    private void pinchScene(Canvas c, float x, float y, float w, float h, long t) {
        float s = t % 2600 / 1000f, px = x + 62 * dp, pw = 92 * dp, ph = pw * 36 / 140, floor = y + h - 8 * dp, hw = 176 * dp, hx = x + w - hw + 6 * dp, hy = y + 34 * dp;
        boolean pinched = s > .9f && s < 1.75f;
        float bw = 74 * dp, bh = bw * 36 / 79, start = floor - ph - 7 * dp, top = y + 12 * dp + bh + 7 * dp, hit = 1.45f;
        float f = s < .9f ? 0 : s < hit ? (s - .9f) / (hit - .9f) : s < 2 ? 1 - (s - hit) / .55f : 0;
        box.set(px - bw / 2, y + 12 * dp, px + bw / 2, y + 12 * dp + bh);
        p.setAlpha(255);
        c.drawBitmap(red[s > hit && s < 2.45f ? 3 : 4], null, box, p);
        box.set(px - pw / 2, floor - ph, px + pw / 2, floor);
        c.drawBitmap(paddle, null, box, p);
        float by = start + (top - start) * f, br = 7 * dp;
        box.set(px - br, by - br, px + br, by + br);
        c.drawBitmap(ball, null, box, p);
        hand(c, pinched ? handPinch : handOpen, hx, hy, hw);
        if (pinched) {                                          // sparks around the fingertips
            float grow = Math.min(1, (s - .9f) / .18f), tx = hx + hw * .075f, ty = hy + hw * .78f * .40f;
            p.setColor(RED);
            p.setStrokeWidth(3.5f * dp);
            for (int i = 0; i < 5; i++) {
                double a = Math.PI + (i - 2) * .5;
                float cs = (float) Math.cos(a), sn = (float) Math.sin(a), r0 = 9 * dp, r1 = (9 + 13 * grow) * dp;
                c.drawLine(tx + cs * r0, ty + sn * r0, tx + cs * r1, ty + sn * r1, p);
            }
        }
    }

    private void arrow(Canvas c, float tip, float y, int dir, boolean on) {
        float a = 13 * dp;
        side(c, on ? RED : 0x59323A42, tip, y, tip - dir * a, y - a * .8f, tip - dir * a, y - a * .3f, tip - dir * a * 2.1f, y - a * .3f,
                tip - dir * a * 2.1f, y + a * .3f, tip - dir * a, y + a * .3f, tip - dir * a, y + a * .8f);
    }

    private static final int STEEL = 0xFFB4C0C9, DARK = 0xFF2B333C, ON = 0xFF3DDC5A, OFF = 0xFF7B8791;

    private void flipCamera() { controls.choose(true, !frontCamera); }

    /** How far below its place a row still is while the page builds up. */
    private float rise(long age, int row) {
        float t = Math.max(0, Math.min(1, (age - 250 - row * 90) / 380f));
        return (1 - t) * (1 - t) * (1 - t) * 320 * dp;
    }

    /** The letters drop in and bounce once; after that a small wave runs through them every few seconds. */
    private void drawTitle(Canvas c, float cx, float base, float k, long age) {
        String t = "BRICK BREAKER";
        float size = 34 * k;
        p.setTypeface(heavy);
        p.setTextSize(size * dp);
        float x = cx - p.measureText(t) / 2;
        for (int i = 0; i < t.length(); i++) {
            String ch = t.substring(i, i + 1);
            float fall = Math.max(0, Math.min(1, (age - i * 45) / 420f)), y = base;
            if (fall < 1) y -= fall < .7f ? (1 - fall * fall / .49f) * 260 * dp : (float) Math.sin((fall - .7f) / .3f * Math.PI) * 14 * dp;
            else {
                float wave = (age % 5000 - 3500 - i * 55) / 260f;
                if (wave > 0 && wave < 1) y -= (float) Math.sin(wave * Math.PI) * 7 * dp;
            }
            if (fall > 0) {
                text(c, ch, x, y + 2.5f * dp, size, i < 5 ? 0xFF7A0000 : 0xFF8F98A1, heavy, Paint.Align.LEFT);
                text(c, ch, x, y, size, i < 5 ? 0xFFE01212 : INK, heavy, Paint.Align.LEFT);
            }
            p.setTextSize(size * dp);
            x += p.measureText(ch);
        }
    }

    /** A button that looks like a brick: bevelled edges, and it sinks in while pressed. lamp = 0 for none. */
    private void brick(Canvas c, String t, float x, float y, float w, float h, int face, int ink, float size, int lamp, Runnable run) {
        Button b = new Button();
        b.box.set(x, y, x + w, y + h);
        b.run = run;
        buttons.add(b);
        boolean down = fingerOnButton && !dragged && b.box.contains(downX, downY);
        plate(c, x, y, w, h, face, down);
        float e = 4 * dp;
        float push = down ? 1.5f * dp : 0, room = w - 2 * e - 10 * dp, lampW = lamp == 0 ? 0 : 15 * dp;
        int cut = t.indexOf('\n');
        if (cut >= 0) {                                         // big word with a small line under it
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(14 * dp);
            String small = t.substring(cut + 1);
            text(c, small, x + w / 2, y + h - 12 * dp + push, 14 * Math.min(1, room / p.measureText(small)), ink, Typeface.DEFAULT, Paint.Align.CENTER);
            t = t.substring(0, cut);
            y -= 8 * dp;
        }
        p.setTypeface(heavy);
        p.setTextSize(size * dp);
        float k = Math.min(1, (room - lampW) / p.measureText(t)), tw = p.measureText(t) * k, tx = x + (w - tw + lampW) / 2;
        if (lamp != 0) {
            p.setColor(lamp);
            c.drawCircle(tx - lampW + 4 * dp, y + h / 2 + push, 4 * dp, p);
        }
        text(c, t, tx, y + h / 2 + size * k * .36f * dp + push, size * k, ink, heavy, Paint.Align.LEFT);
    }

    /** A bevelled metal plate, the base of all bricks and buttons. */
    private void plate(Canvas c, float x, float y, float w, float h, int face, boolean down) {
        float e = 4 * dp;
        int light = mix(face, Color.WHITE, .45f), dark = mix(face, Color.BLACK, .42f);
        rect(c, x + 2 * dp, y + 3 * dp, x + w + 2 * dp, y + h + 3 * dp, 0x40000000);
        side(c, down ? dark : light, x, y, x + w, y, x + w - e, y + e, x + e, y + e);
        side(c, down ? dark : mix(face, Color.WHITE, .25f), x, y, x + e, y + e, x + e, y + h - e, x, y + h);
        side(c, down ? light : mix(face, Color.BLACK, .28f), x + w, y, x + w, y + h, x + w - e, y + h - e, x + w - e, y + e);
        side(c, down ? light : dark, x, y + h, x + e, y + h - e, x + w - e, y + h - e, x + w, y + h);
        rect(c, x + e, y + e, x + w - e, y + h - e, down ? mix(face, Color.BLACK, .12f) : face);
    }

    private void side(Canvas c, int color, float... q) {
        p.setColor(color);
        path.reset();
        path.moveTo(q[0], q[1]);
        for (int i = 2; i < q.length; i += 2) path.lineTo(q[i], q[i + 1]);
        path.close();
        c.drawPath(path, p);
    }

    /** A glint that crosses the play button every few seconds. */
    private void shine(Canvas c, float x, float y, float w, float h, long age) {
        float t = (age % 3200 - 1400) / 700f;
        if (t <= 0 || t >= 1) return;
        float e = 4 * dp, at = x - 60 * dp + t * (w + 90 * dp);
        c.save();
        c.clipRect(x + e, y + e, x + w - e, y + h - e);
        side(c, 0x38FFFFFF, at + 22 * dp, y, at + 46 * dp, y, at + 24 * dp, y + h, at, y + h);
        c.restore();
    }

    private static int mix(int a, int b, float t) {
        int out = 0xFF;
        for (int i = 16; i >= 0; i -= 8) out = out << 8 | Math.round((a >> i & 255) * (1 - t) + (b >> i & 255) * t);
        return out;
    }

    private float header(Canvas c, String title) {
        float top = insetTop + 12 * dp;
        button(c, "Back", 14 * dp, top, 84 * dp, 48 * dp, false, () -> enter(Screen.MENU));
        text(c, title, getWidth() / 2f, top + 33 * dp, 24, INK, heavy, Paint.Align.CENTER);
        return top + 80 * dp;
    }

    private void drawOptions(Canvas c) {
        float y = header(c, "OPTIONS"), w = getWidth();
        y = option(c, y, "Paddle speed", "Hand motion: High moves the paddle further for the same movement.",
                THREE[prefs.getInt("paddleSpeed", HIGH)], () -> cycle("paddleSpeed"));
        y = option(c, y, "Paddle acceleration", "How quickly the paddle catches up with your hand or finger.",
                THREE[prefs.getInt("paddleAccel", HIGH)], () -> cycle("paddleAccel"));
        option(c, y, "Sounds", "", soundOn ? "On" : "Off", () -> {
            soundOn = !soundOn;
            prefs.edit().putBoolean("sound", soundOn).apply();
        });
    }

    private float option(Canvas c, float y, String name, String help, String value, Runnable run) {
        float w = getWidth(), side = 20 * dp, bw = 104 * dp;
        fit(c, name, side, y + 18 * dp, w - bw - 3 * side, 18, INK, heavy);
        fit(c, help, side, y + 78 * dp, w - 2 * side, 14, MUTED, Typeface.DEFAULT);
        button(c, value, w - side - bw, y - 12 * dp, bw, 48 * dp, false, run);
        float line = y + (help.isEmpty() ? 56 : 98) * dp;
        rect(c, side, line, w - side, line + dp, 0xFFDADDE2);
        return line + 32 * dp;
    }

    private void drawScores(Canvas c) {
        float y = header(c, "SCORES") - 8 * dp, w = getWidth(), side = 20 * dp, half = (w - 2 * side - 10 * dp) / 2;
        button(c, "Points", side, y, half, 46 * dp, timesTab ? 0xFFE6E8EC : INK, timesTab ? INK : Color.WHITE, () -> timesTab = false);
        button(c, "Best times", side + half + 10 * dp, y, half, 46 * dp, timesTab ? INK : 0xFFE6E8EC, timesTab ? Color.WHITE : INK, () -> timesTab = true);
        y += 62 * dp;
        if (timesTab) {
            drawTimes(c, y);
            return;
        }
        List<Integer> all = scores();
        if (all.isEmpty()) wrapped(c, "No scores yet. Finish a game and it shows up here.", w / 2, y + 60 * dp, w - 80 * dp, 16, MUTED);
        for (int i = 0; i < all.size(); i++) {
            text(c, (i + 1) + ".", w / 2 - 90 * dp, y + 24 * dp, 20, MUTED, Typeface.DEFAULT, Paint.Align.LEFT);
            text(c, String.valueOf(all.get(i)), w / 2 + 90 * dp, y + 24 * dp, 22, INK, heavy, Paint.Align.RIGHT);
            y += 44 * dp;
        }
    }

    /** All 34 levels in two columns. */
    private void drawTimes(Canvas c, float top) {
        int rows = (levels.size() + 1) / 2;
        float w = getWidth(), side = 20 * dp, gap = 28 * dp, cw = (w - 2 * side - gap) / 2;
        float rh = Math.min(40 * dp, (getHeight() - insetBottom - top - 10 * dp) / rows), size = Math.min(15, rh / dp * .55f);
        for (int i = 0; i < levels.size(); i++) {
            float x = side + (i / rows) * (cw + gap), y = top + (i % rows) * rh;
            int ms = bestTime(i + 1);
            if (i % rows % 2 == 0) rect(c, x - 8 * dp, y, x + cw + 8 * dp, y + rh, 0xFFF1F3F5);
            text(c, "Level " + (i + 1), x, y + rh * .68f, size, MUTED, Typeface.DEFAULT, Paint.Align.LEFT);
            text(c, ms == 0 ? "-" : tenths(ms), x + cw, y + rh * .68f, size, ms == 0 ? MUTED : INK, heavy, Paint.Align.RIGHT);
        }
    }

    private void drawLevels(Canvas c) {
        float w = getWidth(), top = insetTop + 12 * dp, gap = 8 * dp, side = 14 * dp;
        button(c, "Back", side, top, 84 * dp, 48 * dp, false, () -> enter(Screen.MENU));
        float mid = (side + 84 * dp + w) / 2;
        centered(c, "PRACTICE LEVELS", mid, top + 22 * dp, w - side - 112 * dp, 20, INK, heavy);
        centered(c, "Your main game stays saved.", mid, top + 42 * dp, w - side - 112 * dp, 14, MUTED, Typeface.DEFAULT);
        top += 62 * dp;
        int cols = 5, rows = (levels.size() + cols - 1) / cols;
        float room = getHeight() - insetBottom - top - 10 * dp, label = 20 * dp;
        float cw = (w - 2 * side - (cols - 1) * gap) / cols, pic = Math.min(cw * FIELD_H / FIELD_W, room / rows - gap - label);
        float s = pic / FIELD_H;
        for (int i = 0; i < levels.size(); i++) {
            float x = side + (i % cols) * (cw + gap) + (cw - FIELD_W * s) / 2, y = top + (i / cols) * (pic + label + gap);
            c.save();
            c.translate(x, y);
            c.scale(s, s);
            p.setAlpha(255);
            drawBackground(c);
            drawWall(c, levels.get(i), null, 0);
            c.restore();
            text(c, String.valueOf(i + 1), x + FIELD_W * s / 2, y + pic + 15 * dp, 14, INK, heavy, Paint.Align.CENTER);
            Button b = new Button();
            b.box.set(x, y, x + FIELD_W * s, y + pic + label);
            final int n = i + 1;
            b.run = () -> practise(n);
            buttons.add(b);
        }
    }

    private void drawPlay(Canvas c) {
        float w = getWidth(), s = scale(), x0 = (w - FIELD_W * s) / 2, hud = insetTop + 56 * dp, side = 16 * dp;
        c.drawColor(0xFF22272D);
        box.set(x0, hud, x0 + FIELD_W * s, hud + FIELD_W * s * menuWall.getHeight() / menuWall.getWidth());
        p.setAlpha(255);
        c.drawBitmap(menuWall, null, box, p);                   // one wall behind the game and the panel
        int shown = Math.min(engine.lives, 4);
        for (int i = 0; i < shown; i++) {
            float l = side + i * 27 * dp;
            box.set(l, hud - 38 * dp, l + 20 * dp, hud - 18 * dp);
            c.drawBitmap(ball, null, box, p);
        }
        if (engine.lives > shown) text(c, "+" + (engine.lives - shown), side + shown * 27 * dp, hud - 22 * dp, 16, Color.WHITE, heavy, Paint.Align.LEFT);
        text(c, GameEngine.clock(engine.playSeconds), w / 2 + 14 * dp, hud - 21 * dp, 20, Color.WHITE, heavy, Paint.Align.CENTER);
        if (!paused && !won && engine.state != GameEngine.State.GAME_OVER)
            brick(c, "Pause", w - side - 84 * dp, hud - 50 * dp, 84 * dp, 44 * dp, DARK, Color.WHITE, 16, 0, this::pause);

        c.save();
        c.translate(x0, hud);
        c.scale(s, s);
        c.clipRect(0, 0, FIELD_W, FIELD_H);
        if (!engine.blasts.isEmpty() && !paused) {
            float k = 9 * (1 - engine.blasts.get(0).age / 0.36f);
            c.translate((float) (Math.random() * 2 - 1) * k, (float) (Math.random() * 2 - 1) * k);
        }
        drawBackground(c);
        drawGame(c, engine);
        c.restore();
        float y = hud + FIELD_H * s;
        for (int i = 0; i < 8; i++) rect(c, x0, y + i * 2.5f * dp, x0 + FIELD_W * s, y + (i + 1) * 2.5f * dp, (0x58 - i * 11) << 24);   // the field's shadow
        drawPanel(c, y, x0 + 27 * s, x0 + 636 * s);

        if (won) overlay(c, hud, s, "ALL 34 LEVELS DONE", "Score " + engine.score + ". The ball gets faster now.", "Go to level " + (engine.levelNumber() + 1),
                this::nextRun, "Menu", this::quitToMenu);
        else if (engine.state == GameEngine.State.GAME_OVER)
            overlay(c, hud, s, "GAME OVER", "Score " + engine.score + (handMode ? ". Pinch or tap to retry." : ". Tap to retry."), practice ? "Try level " + engine.level.number + " again" : "Start again from level 1",
                    this::retry, practice ? "Levels" : "Menu", this::quitToMenu);
        else if (pausedByHand) overlay(c, hud, s, "HAND LOST", "Show your hand to carry on.", "Continue with touch", () -> {
            handPlays = false;
            lastTouch = SystemClock.uptimeMillis();
            paused = pausedByHand = false;
        }, "Menu", this::quitToMenu);
        else if (paused) overlay(c, hud, s, "PAUSED", (practice ? "Practice, level " : "Level ") + engine.levelNumber() + ", time " + GameEngine.clock(engine.playSeconds), "Resume", () -> {
            handSeen = SystemClock.uptimeMillis();
            paused = false;
        }, practice ? "Levels" : "Menu", this::quitToMenu);
        else if (practice && engine.state == GameEngine.State.LEVEL_CLEAR)
            overlay(c, hud, s, "LEVEL CLEAR", clearNote, "Level " + (engine.level.number % levels.size() + 1), this::nextPractice, "Levels", this::quitToMenu);
        else if (engine.state == GameEngine.State.LEVEL_CLEAR) overlay(c, hud, s, "LEVEL CLEAR", clearNote, null, null, null, null);
    }

    /** Everything that moves, for the real game or the main page's demo. */
    private void drawGame(Canvas c, GameEngine e) {
        p.setAlpha(255);
        drawWall(c, e.level, e.cells, e.wallDrop);
        for (GameEngine.Shot z : e.shots) {
            float y = e.drawY(z);
            if (z.gun) rect(c, z.x - 4, y - 8, z.x + 4, y + 8, INK); else rect(c, z.x - 2, y - 14, z.x + 2, y + 14, 0xFFFF2020);
        }
        for (GameEngine.Blast z : e.blasts) {
            p.setColor(0xFFFF9800);
            p.setAlpha((int) (230 * (1 - z.age / 0.36f)));
            c.drawCircle(z.x, z.y, 40 + z.age * 300, p);
            p.setAlpha(255);
        }
        for (GameEngine.Capsule k : e.capsules) {
            float y = e.drawY(k);
            box.set(k.x - 34, y - 13, k.x + 34, y + 13);
            p.setColor(k.power.color);
            c.drawRoundRect(box, 13, 13, p);
            p.setColor(Color.WHITE);
            p.setTextSize(17);
            p.setTypeface(heavy);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText(k.power.label, k.x, y + 6, p);
        }
        p.setColor(Color.BLACK);
        c.save();
        c.clipRect(GameEngine.LEFT - 6, 0, GameEngine.RIGHT + 6, FIELD_H);
        for (int side = -1; side <= 1; side++) {                    // Wrap shows the same paddle on both edges
            if (side != 0 && !e.wrap) continue;
            float x = e.paddleX + side * GameEngine.FIELD, k = e.paddleW / GameEngine.PADDLE_W;
            if (e.laser) for (int g = -34; g <= 34; g += 68) rect(c, x + g - 4, 628, x + g + 4, 644, RED);   // one barrel per side
            else if (e.bullets > 0) rect(c, x - 6, 626, x + 6, 644, INK);
            drawPaddle(c, x, k);
        }
        c.restore();
        if (e.aiming()) {
            GameEngine.Ball b = e.balls.get(0);
            float a = e.aimAngle(), dx = (float) Math.sin(a), dy = (float) -Math.cos(a);
            p.setColor(0xFF35507A);
            p.setStrokeWidth(2.5f);
            c.drawLine(b.x + dx * 11, b.y + dy * 11, b.x + dx * 62, b.y + dy * 62, p);   // the aim line from the pictures
        }
        for (GameEngine.Ball b : e.balls) {
            float x = e.drawX(b), y = e.drawY(b);
            if (e.bomb) { p.setColor(0xFFFF6D00); c.drawCircle(x, y, 13, p); }
            drawBall(c, x, y);
        }
    }

    private void drawBackground(Canvas c) {
        box.set(0, 0, FIELD_W, FIELD_H);
        c.drawBitmap(field, null, box, p);
    }

    private void drawPaddle(Canvas c, float x, float stretch) {
        box.set(x - 70 * stretch, 638, x + 70 * stretch, 674);
        p.setAlpha(255);
        c.drawBitmap(paddle, null, box, p);
    }

    private void drawBall(Canvas c, float x, float y) {
        box.set(x - 9.5f, y - 9.5f, x + 9.5f, y + 9.5f);
        p.setAlpha(255);
        c.drawBitmap(ball, null, box, p);
    }

    /** cells == null draws the untouched level. Coordinates are the PDF's own pixels. */
    private void drawWall(Canvas c, Level l, int[][] cells, float drop) {
        if (cells == null) cells = l.cells;
        for (int r = 0; r < Level.ROWS; r++)
            for (int k = 0; k < Level.COLS; k++) {
                int v = cells[r][k];
                if (v == 0) continue;
                float x = GameEngine.CELL_X + k * GameEngine.PITCH_X, y = GameEngine.CELL_Y + r * GameEngine.PITCH_Y + l.yOffset + drop;
                box.set(x, y, x + GameEngine.BRICK_W, y + GameEngine.BRICK_H);
                c.drawBitmap(v == Level.STEEL ? steel : red[v], null, box, p);
            }
    }

    /** The plates under the paddle, between the two striped borders: score, level and power-up. */
    private void drawPanel(Canvas c, float top, float l, float r) {
        float bottom = getHeight() - insetBottom, room = bottom - top, gap = 8 * dp;
        l += gap;
        r -= gap;
        String level = engine.levelNumber() < 10 ? "0" + engine.levelNumber() : String.valueOf(engine.levelNumber());
        String levelName = practice ? "PRACTICE" : engine.run > 1 ? "LEVEL, RUN " + engine.run : "LEVEL", score = String.valueOf(engine.score);
        while (score.length() < 5) score = "0" + score;

        if (handMode) {
            float ph = Math.min(room - 2 * gap - 4 * dp, 260 * dp), pw = Math.min(ph * 3 / 4, (r - l) * .48f);
            ph = Math.min(ph, pw * 4 / 3);
            float y = top + gap + 4 * dp, cw = r - l - pw - gap, each = (ph - 2 * gap) / 3;
            drawCamera(c, r - pw, y, pw, ph);
            number(c, "SCORE", score, l, y, cw, each, true);
            number(c, levelName, level, l, y + each + gap, cw, each, false);
            drawPower(c, l, y + 2 * (each + gap), cw, each, true);
            brickRow(c, l, r, y + ph, bottom);
            return;
        }
        float y = top + 14 * dp, h1 = Math.min(92 * dp, room * .42f), h2 = Math.min(52 * dp, room * .25f), wide = (r - l - gap) * .62f;
        number(c, "SCORE", score, l, y, wide, h1, true);
        number(c, levelName, level, l + wide + gap, y, r - l - wide - gap, h1, false);
        y += h1 + gap;
        drawPower(c, l, y, r - l, h2, false);
        y += h2 + gap;

        float end = brickRow(c, l, r, y, bottom);
        String hint = engine.aiming() ? "Drag to aim, lift to launch" : engine.laser ? "Hold to fire" : engine.bullets > 0 ? "Tap to fire" : "Slide your thumb here";
        float middle = (y + end) / 2;
        if (hintAlpha > 0) centered(c, hint, (l + r) / 2, middle + 5 * dp, r - l - 10 * dp, 16, (int) (255 * hintAlpha) << 24 | 0x3A4048, heavy);
    }

    /** The row of bricks along the bottom, when there is room for it. @return where the free space above it ends */
    private float brickRow(Canvas c, float l, float r, float from, float bottom) {
        float gap = 6 * dp, bw = (r - l - 5 * gap) / 6, bh = bw * 36 / 79, y = bottom - bh - 12 * dp;
        if (y - from <= 40 * dp) return bottom;
        for (int i = 0; i < 6; i++) {
            box.set(l + i * (bw + gap), y, l + i * (bw + gap) + bw, y + bh);
            p.setAlpha(255);
            c.drawBitmap(i == 4 ? steel : red[i == 5 ? 4 : 4 - i], null, box, p);
        }
        return y;
    }

    /** A plate with a small name and big dot-matrix digits. */
    private void number(Canvas c, String name, String digits, float x, float y, float w, float h, boolean lit) {
        plate(c, x, y, w, h, lit ? DARK : STEEL, false);
        float pad = 12 * dp, small = Math.min(11, h / dp * .2f), from = y + 6 * dp + small * 1.35f * dp;
        fit(c, name, x + pad, from - small * .25f * dp, w - 2 * pad, small, lit ? 0xFF9FB0BE : INK, heavy);
        float q = Math.min((w - 2 * pad) / (6 * digits.length() - 1), (y + h - 9 * dp - from - 3 * dp) / 7);
        float dy = from + 3 * dp + (y + h - 9 * dp - from - 3 * dp - 7 * q) / 2, dot = q * .88f;
        for (int i = 0; i < digits.length(); i++) {
            String shape = DIGITS[digits.charAt(i) - '0'];
            for (int k = 0; k < 35; k++) {
                float dx = x + pad + (i * 6 + k % 5) * q, ky = dy + k / 5 * q;
                boolean on = shape.charAt(k) == '#';
                rect(c, dx, ky, dx + dot, ky + dot, on ? (lit ? 0xFFFF3B30 : INK) : lit ? 0xFF39424C : 0xFFA5B2BC);
            }
        }
    }

    /** 5 x 7 dots per digit, row by row. */
    private static final String[] DIGITS = {
            " ### #   ##  ### # ###  ##   # ### ", "  #   ##    #    #    #    #   ### ", " ### #   #    #   #   #   #   #####",
            "#####   #   #     #     ##   # ### ", "   #   ##  # # #  # #####   #    # ", "######    ####     #    ##   # ### ",
            "  ##  #   #    #### #   ##   # ### ", "#####    #   #   #   #    #    #   ", " ### #   ##   # ### #   ##   # ### ",
            " ### #   ##   # ####    #   #  ##  "};

    private void drawPower(Canvas c, float x, float y, float w, float h, boolean stacked) {
        plate(c, x, y, w, h, STEEL, false);
        String name = engine.laser ? "LASER" : engine.bullets > 0 ? "GUN" : engine.longPaddle ? "LONG" : engine.catching ? "CATCH" : engine.bomb ? "BOMB"
                : engine.wrap ? (engine.flip ? "WRAP + FLIP" : "WRAP") : engine.flip ? "FLIP" : engine.slowLeft > 0 ? "SLOW" : null;
        String detail = engine.laser ? "No limit" : engine.bullets > 0 ? engine.bullets + (engine.bullets == 1 ? " bullet left" : " bullets left")
                : engine.longPaddle ? "Wide paddle" : engine.catching ? "No limit" : engine.bomb ? "Next hit explodes"
                : engine.wrap ? (engine.flip ? "Edges open, reversed" : "Edges open") : engine.flip ? "Paddle reversed" : engine.slowLeft > 0 ? (int) Math.ceil(engine.slowLeft) + " s left" : "";
        if (stacked) {                                          // narrow: the hint for the hand goes on the second line
            String hint = preview != null && hand == null ? "No hand in view" : engine.aiming() ? "Pinch to launch" : engine.laser || engine.bullets > 0 ? detail + ", pinch" : detail;
            if (name == null && hint.isEmpty()) hint = "Move your hand";
            centered(c, name == null ? "NO POWER-UP" : name, x + w / 2, y + h * .46f, w - 20 * dp, Math.min(17, h / dp * .34f), name == null ? MUTED : 0xFFB00D0D, heavy);
            centered(c, hint, x + w / 2, y + h * .80f, w - 20 * dp, Math.min(14, h / dp * .27f), INK, Typeface.DEFAULT);
            return;
        }
        float mid = y + h / 2 + 6.5f * dp;
        if (name == null) {
            centered(c, "NO POWER-UP", x + w / 2, mid, w - 30 * dp, 16, MUTED, heavy);
            return;
        }
        fit(c, name, x + 16 * dp, mid, w * .45f, 20, 0xFFB00D0D, heavy);
        p.setTypeface(heavy);
        p.setTextSize(15 * dp);
        text(c, detail, x + w - 16 * dp, mid, 15 * Math.min(1, w * .48f / p.measureText(detail)), INK, heavy, Paint.Align.RIGHT);
    }

    private void drawCamera(Canvas c, float px, float py, float pw, float ph) {
        plate(c, px, py, pw, ph, DARK, false);
        float e = 4 * dp;
        px += e;
        py += e;
        pw -= 2 * e;
        ph -= 2 * e;
        c.save();
        c.clipRect(px, py, px + pw, py + ph);
        if (preview != null) {
            float k = Math.max(pw / preview.getWidth(), ph / preview.getHeight());
            float iw = preview.getWidth() * k, ih = preview.getHeight() * k, ix = px + (pw - iw) / 2, iy = py + (ph - ih) / 2;
            box.set(ix, iy, ix + iw, iy + ih);
            p.setAlpha(255);
            c.drawBitmap(preview, null, box, p);
            if (hand != null) {
                p.setColor(pinching ? 0xFFFFC400 : BLUE);
                p.setStrokeWidth(3 * dp);
                for (int[] b : BONES)
                    c.drawLine(ix + hand[2 * b[0]] * iw, iy + hand[2 * b[0] + 1] * ih, ix + hand[2 * b[1]] * iw, iy + hand[2 * b[1] + 1] * ih, p);
            }
        } else wrapped(c, cameraNote, px + pw / 2, py + ph / 2 - 10 * dp, pw - 16 * dp, 13, 0xFFC6D0D8);
        rect(c, px, py + ph - 24 * dp, px + pw, py + ph, 0xB0000000);
        text(c, "Flip camera", px + pw / 2, py + ph - 8 * dp, 13, Color.WHITE, heavy, Paint.Align.CENTER);
        c.restore();
        Button b = new Button();
        b.box.set(px, py + ph - 48 * dp, px + pw, py + ph);
        b.run = this::flipCamera;
        buttons.add(b);
    }

    private void overlay(Canvas c, float top, float s, String title, String sub, String b1, Runnable r1, String b2, Runnable r2) {
        float w = getWidth(), cy = top + FIELD_H * s / 2, bw = Math.min(w - 80 * dp, 280 * dp);
        float hh = (b2 != null ? 119 : b1 != null ? 88 : sub.isEmpty() ? 45 : 58) * dp;
        plate(c, (w - bw) / 2 - 20 * dp, cy - hh, bw + 40 * dp, 2 * hh, 0xFFD3DBE0, false);
        float y = cy - hh + (b1 == null && sub.isEmpty() ? 55 : b1 == null ? 52 : 46) * dp;
        centered(c, title, w / 2, y, bw + 10 * dp, 26, INK, heavy);
        if (!sub.isEmpty()) centered(c, sub, w / 2, y + 28 * dp, bw + 10 * dp, 15, 0xFF3A4048, Typeface.DEFAULT);
        if (b1 != null) brick(c, b1, (w - bw) / 2, y + 48 * dp, bw, 50 * dp, 0xFFD50F0F, Color.WHITE, 17, 0, r1);
        if (b2 != null) brick(c, b2, (w - bw) / 2, y + 108 * dp, bw, 50 * dp, STEEL, INK, 17, 0, r2);
    }

    // ------------------------------------------------------------------ drawing helpers

    private void rect(Canvas c, float l, float t, float r, float b, int color) {
        p.setColor(color);
        c.drawRect(l, t, r, b, p);
    }

    private void text(Canvas c, String t, float x, float y, float size, int color, Typeface f, Paint.Align a) {
        p.setColor(color);
        p.setTypeface(f);
        p.setTextSize(size * dp);
        p.setTextAlign(a);
        c.drawText(t, x, y, p);
    }

    private void fit(Canvas c, String t, float x, float y, float width, float size, int color, Typeface f) {
        p.setTypeface(f);
        p.setTextSize(size * dp);
        float m = p.measureText(t);
        text(c, t, x, y, m > width ? size * width / m : size, color, f, Paint.Align.LEFT);
    }

    private void centered(Canvas c, String t, float cx, float y, float width, float size, int color, Typeface f) {
        p.setTypeface(f);
        p.setTextSize(size * dp);
        text(c, t, cx, y, size * Math.min(1, width / Math.max(1, p.measureText(t))), color, f, Paint.Align.CENTER);
    }

    private void wrapped(Canvas c, String t, float cx, float cy, float width, float size, int color) {
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(size * dp);
        List<String> lines = new ArrayList<>();
        String line = "";
        for (String word : t.split(" ")) {
            String next = line.isEmpty() ? word : line + " " + word;
            if (p.measureText(next) > width && !line.isEmpty()) {
                lines.add(line);
                line = word;
            } else line = next;
        }
        lines.add(line);
        float lh = size * 1.35f * dp, y = cy - (lines.size() - 1) * lh / 2 + size * 0.35f * dp;
        for (String l : lines) {
            text(c, l, cx, y, size, color, Typeface.DEFAULT, Paint.Align.CENTER);
            y += lh;
        }
    }

    private void button(Canvas c, String t, float x, float y, float w, float h, boolean strong, Runnable run) {
        button(c, t, x, y, w, h, strong ? 0xFF0B2A8A : 0xFFE6E8EC, strong ? Color.WHITE : INK, run);
    }

    private void button(Canvas c, String t, float x, float y, float w, float h, int fill, int ink, Runnable run) {
        Button b = new Button();
        b.box.set(x, y, x + w, y + h);
        b.run = run;
        buttons.add(b);
        p.setColor(fill);
        c.drawRoundRect(b.box, 12 * dp, 12 * dp, p);
        p.setTypeface(heavy);
        p.setTextSize(17 * dp);
        text(c, t, x + w / 2, y + h / 2 + 6 * dp, 17 * Math.min(1, (w - 16 * dp) / p.measureText(t)), ink, heavy, Paint.Align.CENTER);
    }
}
