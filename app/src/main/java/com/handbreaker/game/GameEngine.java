package com.handbreaker.game;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * All game rules, following "BlackBerry Brick Breaker: how it worked". No Android code.
 * Units are pixels of the level pictures. Values the document leaves open are marked "our choice".
 */
public final class GameEngine {
    // Geometry measured from the level pictures
    public static final float LEFT = 27, RIGHT = 635, TOP = 26, BOTTOM = 674;
    public static final float CELL_X = 32, CELL_Y = 29, PITCH_X = 87, PITCH_Y = 42, BRICK_W = 79, BRICK_H = 36;
    public static final float BALL_R = 8.5f, PADDLE_TOP = 641, PADDLE_W = 133;
    public static final float FIELD = RIGHT - LEFT;

    public static final int CAPSULE_POINTS = 50, GUN_POINTS = 50, BALL_POINTS = 10, LASER_POINTS = 5, BOMB_POINTS = 5;
    public static final int MAX_SCORE = 999_999_990;
    /** A volley is two beams, one from each side of the paddle. Two volleys take one stage, so a stage pays 20. */
    public static final int BEAMS_PER_STAGE = 4;
    private static final float BEAM_SIDE = 34;
    /** Paddle hits on a level before the wall starts to descend (8100 manual). */
    public static final int DESCEND_AFTER = 50;
    /** From then on it comes down one row each time this many seconds pass. The manual says "every few seconds". */
    public static final float DESCEND_EVERY = 4;

    private static final float STEP = 1f / 240;
    // our choice: actual speeds, timings and distances
    public static final float SLOW_BALL = 340, FAST_BALL = 500, CAPSULE_SLOW_BALL = 250;
    private static final float CAPSULE_SPEED = 130, SHOT_SPEED = 700, LASER_PAUSE = 0.25f;
    private static final float SLOW_SECONDS = 20, DROP_SPEED = 40, WALL_CLEARANCE = 75;
    private static final float MAX_AIM = 1.05f, DEFAULT_AIM = 0.18f;
    /** Seconds without touching a red brick or the paddle before a looping ball gets deflected. */
    private static final float TRAPPED_AFTER = 4;
    /** Largest nudge for such a ball, in radians: about 7 degrees, so the bounce still looks like a bounce. */
    private static final float NUDGE = 0.12f;
    /** Balls speed up and slow down at this rate instead of jumping to a new speed. */
    private static final float BALL_CHANGE = 400;
    /** A ball never flies flatter than this share of its speed, or it would take forever to come back. */
    private static final float MIN_RISE = 0.2f;
    private static final float SEALED_HELP_EVERY = 10;

    public enum State { READY, PLAYING, LEVEL_CLEAR, GAME_OVER }

    /** Same order as the files in Sounds. */
    public enum Sound { BOUNCE, BRICK, LASER, BOOM, CAPSULE, LIFE, LOSE }
    private int sounds;

    private void sound(Sound s) { sounds |= 1 << s.ordinal(); }

    /** The sounds since the last call, one bit per Sound. */
    public int takeSounds() {
        int out = sounds;
        sounds = 0;
        return out;
    }

    public enum Power {
        LIFE("LIFE", 3, 0xFFAD1457), MULTI("MULTI", 8, 0xFF00707C), CATCH("CATCH", 14, 0xFF1565C0), LASER("LASER", 10, 0xFFC62828),
        GUN("GUN", 5, 0xFF37474F), LONG("LONG", 14, 0xFF2E7D32), SLOW("SLOW", 13, 0xFF6A1B9A), BOMB("BOMB", 9, 0xFF212121),
        WRAP("WRAP", 12, 0xFF8D4B00), FLIP("FLIP", 12, 0xFF5D4037);
        public final String label;
        /** Drop chance in percent; they add up to 100. */
        public final int chance, color;
        Power(String label, int chance, int color) { this.label = label; this.chance = chance; this.color = color; }

        static Power draw(Random random) {
            int n = random.nextInt(100);
            for (Power p : values()) if ((n -= p.chance) < 0) return p;
            throw new IllegalStateException("chances must add up to 100");
        }
    }

    public static final class Ball {
        public float x, y, vx, vy, speed = SLOW_BALL, stuckOffset;
        public boolean stuck;
        float sinceProgress;
    }
    public static final class Capsule { public float x, y; public Power power; }
    public static final class Shot { public float x, y; public boolean gun; }
    public static final class Blast { public float x, y, age; }

    public Level level;
    public final int[][] cells = new int[Level.ROWS][Level.COLS];
    public final List<Ball> balls = new ArrayList<>();
    public final List<Capsule> capsules = new ArrayList<>();
    public final List<Shot> shots = new ArrayList<>();
    public final List<Blast> blasts = new ArrayList<>();
    public State state = State.READY;
    public float paddleX = (LEFT + RIGHT) / 2, paddleW = PADDLE_W;
    public int score, lives = 3;
    /** 1 for the first trip through the 34 levels, then 2, 3, ... */
    public int run = 1;
    /**
     * Time played since this game began, over all its levels, and on this level alone. Pauses do not count;
     * the screen calls addTime. levelSeconds is -1 when unknown: a level continued from an older app version.
     */
    public double playSeconds, levelSeconds;

    public void addTime(double seconds) {
        if (state == State.GAME_OVER || state == State.LEVEL_CLEAR) return;
        playSeconds += seconds;
        if (levelSeconds >= 0) levelSeconds += seconds;
    }

    // Power-ups. A new capsule replaces the old one; Multi is the exception.
    public boolean laser, longPaddle, catching, bomb, wrap, flip;
    public int bullets;
    public float slowLeft;
    /** Laser beams each brick has absorbed towards its next stage. */
    private final int[][] beams = new int[Level.ROWS][Level.COLS];

    /** How far the wall has come down, in pixels. */
    public float wallDrop;
    private float wallGoal;
    private int levelHits, cycleHits;
    private float dropWait;
    /** Fastest paddle movement; the "paddle acceleration" option. */
    public float paddleSpeed = 2600;

    private final Random random;
    private float want = 0.5f + DEFAULT_AIM / MAX_AIM / 2, debt, sealedFor, laserWait;

    public GameEngine(Random random) { this.random = random; }

    public void newGame(Level first) { newGame(first, 1); }

    public void newGame(Level first, int firstRun) {
        score = 0;
        lives = 3;
        run = firstRun;
        playSeconds = 0;
        startLevel(first);
    }

    /** All 34 done: start over with the score and lives kept. */
    public void nextRun(Level first) {
        run++;
        startLevel(first);
    }

    /** 1 to 34 on the first run, 35 to 68 on the second, and so on. */
    public int levelNumber() { return (run - 1) * 34 + level.number; }

    private void addPoints(int n) { score = Math.min(MAX_SCORE, score + n); }

    public void startLevel(Level l) {
        level = l;
        for (int[] row : beams) java.util.Arrays.fill(row, 0);
        for (int r = 0; r < Level.ROWS; r++) cells[r] = l.cells[r].clone();
        blasts.clear();
        sealedFor = wallDrop = wallGoal = 0;
        levelSeconds = 0;
        levelHits = 0;
        dropWait = 0;
        serve();
    }

    // ------------------------------------------------------------------ saved game

    /**
     * The game as text: level, score, lives, then the rest. Restoring puts the ball back on the paddle.
     * A level that was just cleared is saved as the start of the next one. null once the game is over.
     */
    public String save() {
        if (level == null || state == State.GAME_OVER) return null;
        if (state == State.LEVEL_CLEAR) return (levelNumber() + 1) + "," + score + "," + lives + "," + (int) playSeconds;
        int flags = 0;
        boolean[] on = {laser, longPaddle, catching, bomb, wrap, flip};
        for (int i = 0; i < on.length; i++) if (on[i]) flags |= 1 << i;
        StringBuilder out = new StringBuilder();
        out.append(levelNumber()).append(',').append(score).append(',').append(lives).append(',').append(Math.round(wallDrop)).append(',')
                .append(levelHits).append(',').append(cycleHits).append(',').append(flags).append(',').append(bullets).append(',')
                .append(0).append(',')      // 0: was the catches left, kept so older saves still load
                .append(Math.round(slowLeft));
        for (int[] row : cells) for (int v : row) out.append(',').append(v);
        return out.append(',').append((int) playSeconds).append(',').append(levelSeconds < 0 ? -1 : (int) (levelSeconds * 1000)).toString();
    }

    /** 65 -> "1:05", 3665 -> "1:01:05" */
    public static String clock(double seconds) {
        int t = (int) seconds;
        return t < 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d", t / 60, t % 60)
                : String.format(java.util.Locale.ROOT, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60);
    }

    /** @return false, with nothing changed, when the text is not a saved game */
    public boolean restore(String saved, List<Level> levels) {
        int[] v = parse(saved);
        if (v == null) return false;
        newGame(levels.get((v[0] - 1) % levels.size()), (v[0] - 1) / levels.size() + 1);
        score = v[1];
        lives = v[2];
        if (v.length <= 4) {
            if (v.length == 4) playSeconds = v[3];
            return true;
        }
        if (v.length > FULL_SAVE) playSeconds = v[FULL_SAVE];       // older saves lack one or both times
        levelSeconds = v.length > FULL_SAVE + 1 && v[FULL_SAVE + 1] >= 0 ? v[FULL_SAVE + 1] / 1000.0 : -1;
        wallDrop = wallGoal = v[3];
        levelHits = v[4];
        cycleHits = v[5];
        laser = (v[6] & 1) != 0;
        longPaddle = (v[6] & 2) != 0;
        catching = (v[6] & 4) != 0;
        bomb = (v[6] & 8) != 0;
        wrap = (v[6] & 16) != 0;
        flip = (v[6] & 32) != 0;
        bullets = v[7];
        slowLeft = v[9];
        for (int i = 0; i < Level.ROWS * Level.COLS; i++) cells[i / Level.COLS][i % Level.COLS] = v[10 + i];
        return true;
    }

    private static final int FULL_SAVE = 10 + Level.ROWS * Level.COLS;

    /** The numbers of a saved game (level, score, lives, ...) or null. */
    public static int[] parse(String saved) {
        if (saved == null) return null;
        String[] part = saved.split(",");
        int n = part.length;
        if (n != 3 && n != 4 && (n < FULL_SAVE || n > FULL_SAVE + 2)) return null;
        int[] v = new int[part.length];
        try {
            for (int i = 0; i < v.length; i++) v[i] = Integer.parseInt(part[i]);
        } catch (NumberFormatException e) { return null; }
        return v[0] >= 1 && v[2] >= 1 ? v : null;
    }

    private void serve() {
        balls.clear();
        capsules.clear();
        shots.clear();
        clearPowers();
        slowLeft = 0;
        cycleHits = 0;                 // losing a life restarts the speed cycle
        paddleX = (LEFT + RIGHT) / 2;
        paddleW = PADDLE_W;
        want = 0.5f + DEFAULT_AIM / MAX_AIM / 2;
        Ball b = new Ball();
        b.stuck = true;
        b.speed = ballSpeed();
        balls.add(b);
        state = State.READY;
        carryStuckBalls();
    }

    private void clearPowers() {
        laser = longPaddle = catching = bomb = wrap = flip = false;
        bullets = 0;
    }

    // ------------------------------------------------------------------ player input

    /** The player's hand or finger: 0 = far left, 1 = far right. Steers the paddle, or the aim while the ball is held. */
    public void setPaddleTarget(float f) { want = Math.max(0, Math.min(1, f)); }

    /** Go exactly there, whatever the paddle was doing. For computer players. */
    public void steerTo(float f) {
        setPaddleTarget(f);
        synced = true;
    }

    /** A finger lands at f. The paddle waits where it is until the finger slides. */
    public void grab(float f) {
        setPaddleTarget(f);
        finger = true;
        holdPaddle();
    }

    /** The camera steers: more slack for a trembling hand, and a bigger reach because a hand cannot be lifted and put back. */
    public void steerByHand(float f) {
        setPaddleTarget(f);
        finger = false;
    }

    /**
     * While synced, the hand's position is the paddle's position. Every capsule, a new touch and launching a
     * held ball could make that jump, so they call this: the paddle stays, and from here only the hand's movement counts.
     * It moves at least as far as the hand, faster if it needs to so that both edges stay in reach, and locks
     * on again when hand and paddle line up.
     */
    private void holdPaddle() {
        synced = false;
        goal = paddleX;
        handAt = want;
    }

    private static final float HAND_SLACK = 0.012f, FINGER_SLACK = 0.002f, HAND_GAIN = 2.5f, FINGER_GAIN = 1.5f;
    private boolean synced = true, finger;
    private float goal, handAt;

    /** Every ball is held, so the player is choosing an angle rather than moving the paddle. */
    public boolean aiming() {
        if (state != State.READY && state != State.PLAYING) return false;
        for (Ball b : balls) if (!b.stuck) return false;
        return !balls.isEmpty();
    }

    /** Launch angle in radians from straight up, negative to the left. */
    public float aimAngle() { return (want - 0.5f) * 2 * MAX_AIM; }

    /** The space key: releases a held ball, otherwise fires the laser or gun. */
    public void action() {
        if (state != State.READY && state != State.PLAYING) return;
        boolean aimed = aiming(), released = false;
        for (Ball b : balls)
            if (b.stuck) {
                b.stuck = false;
                if (aimed) aim(b, aimAngle()); else bounceOffPaddle(b);
                released = true;
                sound(Sound.BOUNCE);
            }
        state = State.PLAYING;
        if (aimed) holdPaddle();                                // the aiming hand is somewhere else by now
        if (!released) fire();
    }

    /** Called while a pinch is held: the laser keeps firing. */
    public void holdFire() { if (state == State.PLAYING && laser && !aiming()) fire(); }

    private void fire() {
        if (laser && laserWait <= 0) {
            laserWait = LASER_PAUSE;
            sound(Sound.LASER);
        }
        else if (!laser && bullets > 0) bullets--;
        else return;
        for (int side = laser ? -1 : 0; side <= 1; side += 2) {
            Shot z = new Shot();
            z.x = Math.max(LEFT + 4, Math.min(RIGHT - 4, wrapped(paddleX + side * BEAM_SIDE)));
            z.y = PADDLE_TOP;
            z.gun = !laser;
            shots.add(z);
        }
    }

    // ------------------------------------------------------------------ time

    public void update(float seconds) {
        debt = Math.min(debt + seconds, 0.1f);
        while (debt >= STEP) {
            debt -= STEP;
            step();
        }
    }

    private void step() {
        movePaddle();
        carryStuckBalls();
        for (Iterator<Blast> i = blasts.iterator(); i.hasNext(); ) if ((i.next().age += STEP) > 0.35f) i.remove();
        if (state != State.PLAYING) return;

        laserWait -= STEP;
        slowLeft = Math.max(0, slowLeft - STEP);
        float speed = ballSpeed();
        for (Ball b : balls)
            if (b.speed != speed) {
                float next = b.speed + Math.max(-BALL_CHANGE * STEP, Math.min(BALL_CHANGE * STEP, speed - b.speed));
                b.vx *= next / b.speed;
                b.vy *= next / b.speed;
                b.speed = next;
            }
        moveWall();
        moveShots();
        for (Iterator<Ball> i = balls.iterator(); i.hasNext(); ) {
            Ball b = i.next();
            if (!b.stuck) moveBall(b);
            if (b.y - BALL_R > BOTTOM) i.remove();
        }
        moveCapsules();
        helpWithSealedBricks();

        if (redBricksLeft() == 0) {
            state = State.LEVEL_CLEAR;
            capsules.clear();
            shots.clear();
        } else if (balls.isEmpty()) {
            sound(Sound.LOSE);
            if (--lives <= 0) state = State.GAME_OVER; else serve();
        }
    }

    /**
     * Slow, fast after 50 paddle hits, slow again after 100. Every finished trip through the 34 levels
     * makes all of it faster: a big step for the second run, smaller ones after that.
     */
    private float ballSpeed() {
        float base = slowLeft > 0 ? CAPSULE_SLOW_BALL : cycleHits >= 50 && cycleHits < 100 ? FAST_BALL : SLOW_BALL;
        return base * runSpeed(run);
    }

    /** Our numbers: x1, x1.35, then +0.1 a run. Levels off at x2.25 so the ball stays returnable. */
    public static float runSpeed(int run) { return run <= 1 ? 1 : Math.min(2.25f, 1.35f + 0.1f * (run - 2)); }

    private void movePaddle() {
        float wantW = longPaddle ? PADDLE_W * 1.5f : PADDLE_W;
        paddleW += Math.max(-300 * STEP, Math.min(300 * STEP, wantW - paddleW));
        if (aiming()) return;                                   // the hand sets the angle, the paddle stays put
        // with Wrap the paddle can leave one side completely and come in on the other
        float lo = wrap ? LEFT - paddleW / 2 : LEFT + paddleW / 2, hi = wrap ? RIGHT + paddleW / 2 : RIGHT - paddleW / 2;
        float span = hi - lo, direct = lo + (flip ? 1 - want : want) * span;
        if (!synced) {
            float d = want - handAt, slack = finger ? FINGER_SLACK : HAND_SLACK;
            d = d > slack ? d - slack : d < -slack ? d + slack : 0;
            if (d != 0) {
                float at = flip ? 1 - handAt : handAt, u = flip ? -d : d;
                float reach = u > 0 ? (hi - goal) / Math.max(0.001f, 1 - at) : (goal - lo) / Math.max(0.001f, at);
                goal += u * Math.max(span, Math.min((finger ? FINGER_GAIN : HAND_GAIN) * span, reach));
                handAt += d;
                goal = Math.max(lo, Math.min(hi, goal));
                if (Math.abs(goal - direct) < 4) synced = true;
            }
        }
        float dx = (synced ? direct : goal) - paddleX, max = paddleSpeed * STEP;
        paddleX = Math.max(lo, Math.min(hi, paddleX + Math.max(-max, Math.min(max, dx))));
    }

    private static float wrapped(float x) { return x < LEFT ? x + FIELD : x > RIGHT ? x - FIELD : x; }

    /** Distance from the paddle's centre, counting the part that has wrapped round to the other side. */
    private float fromPaddle(float x) {
        float d = x - paddleX;
        if (wrap) {
            if (Math.abs(d - FIELD) < Math.abs(d)) return d - FIELD;
            if (Math.abs(d + FIELD) < Math.abs(d)) return d + FIELD;
        }
        return d;
    }

    private void moveWall() {
        if (slowLeft > 0) return;                               // Slow also pauses the descent
        int from = run == 2 ? DESCEND_AFTER / 2 : DESCEND_AFTER; // second run: the bricks come down early
        if (levelHits >= from && (dropWait += STEP) >= DESCEND_EVERY) {
            dropWait = 0;
            int lowest = 0;
            for (int r = 0; r < Level.ROWS; r++) for (int v : cells[r]) if (v != 0) lowest = r;
            float room = PADDLE_TOP - WALL_CLEARANCE - (CELL_Y + lowest * PITCH_Y + level.yOffset + BRICK_H);
            wallGoal = Math.max(wallDrop, Math.min(wallGoal + PITCH_Y, room));
        }
        if (wallDrop < wallGoal) wallDrop = Math.min(wallGoal, wallDrop + DROP_SPEED * STEP);
    }

    private void paddleHit() {
        levelHits++;
        cycleHits++;
    }

    public int redBricksLeft() {
        int n = 0;
        for (int[] row : cells) for (int v : row) if (v > 0 && v != Level.STEEL) n++;
        return n;
    }

    // ------------------------------------------------------------------ sealed bricks

    /**
     * True when some red brick is walled in by steel (level 24's top corners): the gaps between blocks are
     * narrower than the ball, so it can only travel through cells that are not steel, starting from below.
     */
    public boolean hasSealedBrick() {
        boolean[][] seen = new boolean[Level.ROWS][Level.COLS];
        for (int c = 0; c < Level.COLS; c++) reach(seen, Level.ROWS - 1, c);
        for (int r = 0; r < Level.ROWS; r++)
            for (int c = 0; c < Level.COLS; c++)
                if (cells[r][c] > 0 && cells[r][c] != Level.STEEL && !seen[r][c]) return true;
        return false;
    }

    private void reach(boolean[][] seen, int r, int c) {
        if (r < 0 || c < 0 || r >= Level.ROWS || c >= Level.COLS || seen[r][c] || cells[r][c] == Level.STEEL) return;
        seen[r][c] = true;
        reach(seen, r - 1, c);
        reach(seen, r + 1, c);
        reach(seen, r, c - 1);
        reach(seen, r, c + 1);
    }

    /** Our addition: only the Gun breaks steel, so offer one until the way to a sealed brick is free. */
    private void helpWithSealedBricks() {
        sealedFor += STEP;
        if (sealedFor < SEALED_HELP_EVERY) return;
        sealedFor = 0;
        if (bullets > 0 || !capsules.isEmpty() || !hasSealedBrick()) return;
        Capsule k = new Capsule();
        k.x = LEFT + 60 + random.nextFloat() * (FIELD - 120);
        k.y = TOP + 14;
        k.power = Power.GUN;
        capsules.add(k);
    }

    // ------------------------------------------------------------------ ball

    private void carryStuckBalls() {
        for (Ball b : balls)
            if (b.stuck) {
                b.x = Math.max(LEFT + BALL_R, Math.min(RIGHT - BALL_R, wrapped(paddleX + b.stuckOffset)));
                b.y = PADDLE_TOP - BALL_R;
            }
    }

    private void aim(Ball b, float radiansFromUp) {
        b.vx = (float) Math.sin(radiansFromUp) * b.speed;
        b.vy = (float) -Math.cos(radiansFromUp) * b.speed;
    }

    private void bounceOffPaddle(Ball b) {
        aim(b, Math.max(-1, Math.min(1, fromPaddle(b.x) / (paddleW / 2 + BALL_R))) * MAX_AIM);
    }

    private void moveBall(Ball b) {
        b.x += b.vx * STEP;
        b.y += b.vy * STEP;
        b.sinceProgress += STEP;
        boolean bounced = false;
        if (b.x < LEFT + BALL_R && b.vx < 0) { b.x = LEFT + BALL_R; b.vx = -b.vx; bounced = true; }
        if (b.x > RIGHT - BALL_R && b.vx > 0) { b.x = RIGHT - BALL_R; b.vx = -b.vx; bounced = true; }
        if (b.y < TOP + BALL_R && b.vy < 0) { b.y = TOP + BALL_R; b.vy = -b.vy; bounced = true; }

        if (b.vy > 0 && b.y + BALL_R >= PADDLE_TOP && b.y < PADDLE_TOP + 12 && Math.abs(fromPaddle(b.x)) <= paddleW / 2 + BALL_R) {
            b.y = PADDLE_TOP - BALL_R;
            b.sinceProgress = 0;
            paddleHit();
            sound(Sound.BOUNCE);
            if (catching) {
                b.stuck = true;
                b.stuckOffset = fromPaddle(b.x);
            } else bounceOffPaddle(b);
            return;
        }
        if (bounced) sound(Sound.BOUNCE);
        bounced |= hitBricks(b);
        if (bounced && b.sinceProgress > TRAPPED_AFTER) {
            rotate(b, (random.nextFloat() - 0.5f) * 2 * NUDGE);
            b.sinceProgress = 0;
        }
    }

    private static void rotate(Ball b, float a) {
        float c = (float) Math.cos(a), s = (float) Math.sin(a), x = b.vx * c - b.vy * s;
        b.vy = b.vx * s + b.vy * c;
        b.vx = x;
        float min = b.speed * MIN_RISE;                         // walls and bricks only mirror a ball, so it stays steep enough
        if (Math.abs(b.vy) < min) {
            b.vy = b.vy < 0 ? -min : min;
            b.vx = Math.signum(b.vx) * (float) Math.sqrt(b.speed * b.speed - min * min);
        }
    }

    /**
     * Time that has passed but is not yet a full step. Pictures are drawn this far ahead; otherwise things
     * would move 1, 2 or 3 steps per picture and look faster and slower in turn.
     */
    public float ahead() { return state == State.PLAYING ? debt : 0; }
    public float drawX(Ball b) { return b.stuck ? b.x : Math.max(LEFT + BALL_R, Math.min(RIGHT - BALL_R, b.x + b.vx * ahead())); }
    public float drawY(Ball b) { return b.stuck ? b.y : Math.max(TOP + BALL_R, b.y + b.vy * ahead()); }
    public float drawY(Capsule k) { return k.y + CAPSULE_SPEED * ahead(); }
    public float drawY(Shot z) { return z.y - SHOT_SPEED * ahead(); }

    public float brickX(int c) { return CELL_X + c * PITCH_X; }
    public float brickY(int r) { return CELL_Y + r * PITCH_Y + level.yOffset + wallDrop; }
    private boolean solid(int r, int c) { return r >= 0 && c >= 0 && r < Level.ROWS && c < Level.COLS && cells[r][c] != 0; }

    private boolean hitBricks(Ball b) {
        int br = -1, bc = -1;
        float best = BALL_R * BALL_R, bx = 0, by = 0;
        for (int r = 0; r < Level.ROWS; r++)
            for (int c = 0; c < Level.COLS; c++) {
                if (cells[r][c] == 0) continue;
                float x = brickX(c), y = brickY(r);
                float dx = b.x - Math.max(x, Math.min(x + BRICK_W, b.x)), dy = b.y - Math.max(y, Math.min(y + BRICK_H, b.y));
                float d = dx * dx + dy * dy;
                if (d < best) { best = d; br = r; bc = c; bx = dx; by = dy; }
            }
        if (br < 0) return false;
        boolean side;
        if (bx == 0 && by == 0) side = Math.abs(b.vx) > Math.abs(b.vy);
        else side = Math.abs(bx) > Math.abs(by);
        // A corner between two touching bricks is really a flat wall.
        if (bx != 0 && by != 0) {
            if (side && solid(br, bc + (bx > 0 ? 1 : -1))) side = false;
            else if (!side && solid(br + (by > 0 ? 1 : -1), bc)) side = true;
        }
        float x = brickX(bc), y = brickY(br);
        boolean approaching;
        if (side) {
            boolean fromRight = bx != 0 ? bx > 0 : b.vx < 0;
            approaching = fromRight ? b.vx < 0 : b.vx > 0;
            if (approaching) { b.vx = -b.vx; b.x = fromRight ? x + BRICK_W + BALL_R : x - BALL_R; }
        } else {
            boolean fromBelow = by != 0 ? by > 0 : b.vy < 0;
            approaching = fromBelow ? b.vy < 0 : b.vy > 0;
            if (approaching) { b.vy = -b.vy; b.y = fromBelow ? y + BRICK_H + BALL_R : y - BALL_R; }
        }
        if (!approaching) return false;
        sound(bomb ? Sound.BOOM : Sound.BRICK);
        if (bomb) {
            bomb = false;
            b.sinceProgress = 0;
            explode(br, bc);
        } else if (cells[br][bc] != Level.STEEL) {
            b.sinceProgress = 0;
            damage(br, bc, 1, BALL_POINTS);
        }
        return true;
    }

    // ------------------------------------------------------------------ bricks

    private void damage(int r, int c, int stages, int points) {
        addPoints(points);
        cells[r][c] = cells[r][c] == Level.STEEL ? 0 : Math.max(0, cells[r][c] - stages);
        if (cells[r][c] != 0 || !level.capsule[r][c]) return;
        Capsule k = new Capsule();
        k.x = brickX(c) + BRICK_W / 2;
        k.y = brickY(r) + BRICK_H / 2;
        k.power = Power.draw(random);   // same bricks every time, new type
        capsules.add(k);
    }

    /** Destroys the brick that was hit and damages its neighbours. Steel survives: only the Gun breaks it. */
    private void explode(int row, int col) {
        Blast z = new Blast();
        z.x = brickX(col) + BRICK_W / 2;
        z.y = brickY(row) + BRICK_H / 2;
        blasts.add(z);
        for (int r = Math.max(0, row - 1); r <= Math.min(Level.ROWS - 1, row + 1); r++)
            for (int c = Math.max(0, col - 1); c <= Math.min(Level.COLS - 1, col + 1); c++) {
                if (cells[r][c] == 0 || cells[r][c] == Level.STEEL) continue;
                boolean centre = r == row && c == col;
                damage(r, c, centre ? 4 : 1, centre ? BALL_POINTS : BOMB_POINTS);
            }
    }

    private void moveShots() {
        for (Iterator<Shot> i = shots.iterator(); i.hasNext(); ) {
            Shot z = i.next();
            z.y -= SHOT_SPEED * STEP;
            boolean gone = z.y < TOP;
            for (int r = 0; r < Level.ROWS && !gone; r++)
                for (int c = 0; c < Level.COLS && !gone; c++)
                    if (cells[r][c] != 0 && z.x >= brickX(c) - 4 && z.x <= brickX(c) + BRICK_W + 4
                            && z.y >= brickY(r) && z.y <= brickY(r) + BRICK_H) {
                        sound(z.gun ? Sound.BOOM : Sound.BRICK);
                        if (z.gun) damage(r, c, 4, GUN_POINTS);
                        else if (cells[r][c] != Level.STEEL) {
                            boolean stage = ++beams[r][c] >= BEAMS_PER_STAGE;
                            if (stage) beams[r][c] = 0;
                            damage(r, c, stage ? 1 : 0, LASER_POINTS);
                        }
                        gone = true;
                    }
            if (gone) i.remove();
        }
    }

    // ------------------------------------------------------------------ capsules

    private void moveCapsules() {
        List<Capsule> caught = new ArrayList<>();
        for (Iterator<Capsule> i = capsules.iterator(); i.hasNext(); ) {
            Capsule k = i.next();
            k.y += CAPSULE_SPEED * STEP;
            if (k.y > PADDLE_TOP - 10 && k.y < BOTTOM && Math.abs(fromPaddle(k.x)) < paddleW / 2 + 22) {
                caught.add(k);
                i.remove();
            } else if (k.y > BOTTOM + 12) i.remove();
        }
        for (Capsule k : caught) apply(k.power);
    }

    void apply(Power p) {
        take(p);
        holdPaddle();                                           // no capsule may move the paddle
    }

    private void take(Power p) {
        addPoints(CAPSULE_POINTS);
        sound(p == Power.LIFE ? Sound.LIFE : Sound.CAPSULE);
        if (p == Power.MULTI) {
            multiply();
            return;
        }
        boolean stayFlipped = flip && p == Power.WRAP;         // Wrap is the one capsule that does not end Flip
        clearPowers();
        slowLeft = 0;
        switch (p) {
            case LIFE: lives++; break;
            case CATCH: catching = true; break;
            case LASER: laser = true; break;
            case GUN: bullets = 3; break;
            case LONG: longPaddle = true; break;
            case BOMB: bomb = true; break;
            case SLOW: slowLeft = SLOW_SECONDS; break;
            case WRAP: wrap = true; flip = stayFlipped; break;
            case FLIP: flip = true; break;
            default: break;
        }
    }

    /** Four balls in play. Keeps Laser, Gun and Long, but ends Catch and Flip. */
    private void multiply() {
        catching = flip = false;
        for (Ball b : balls) if (b.stuck) { b.stuck = false; bounceOffPaddle(b); }
        for (int i = 0; balls.size() < 4 && !balls.isEmpty(); i++) {
            Ball a = balls.get(0), n = new Ball();
            n.x = a.x;
            n.y = a.y;
            n.vx = a.vx;
            n.vy = a.vy;
            n.speed = a.speed;
            rotate(n, new float[]{-0.35f, 0.35f, 0.7f}[i % 3]);
            balls.add(n);
        }
    }
}
