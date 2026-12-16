package com.handbreaker.game;

import static org.junit.Assert.*;
import com.google.gson.Gson;
import java.nio.file.*;
import java.util.*;
import org.junit.Test;

public class GameTest {
    static class J { int level, yOffset; String[] grid; int[][] capsules; }

    static List<Level> levels() throws Exception {
        String s = new String(Files.readAllBytes(Paths.get("src/main/assets/levels.json")));
        List<Level> out = new ArrayList<>();
        for (J j : new Gson().fromJson(s, J[].class)) out.add(new Level(j.level, j.yOffset, j.grid, j.capsules));
        return out;
    }

    static Level one(String row0, int[][] caps) {
        String[] g = new String[Level.ROWS];
        Arrays.fill(g, ".......");
        g[0] = row0;
        return new Level(1, 0, g, caps);
    }

    static GameEngine.Ball shoot(GameEngine e, float x, float y, float vx, float vy) {
        e.action();
        GameEngine.Ball b = e.balls.get(0);
        b.x = x; b.y = y; b.vx = vx; b.vy = vy;
        b.speed = (float) Math.hypot(vx, vy);
        return b;
    }

    @Test public void printedCapsuleCounts() throws Exception {
        int[] printed = {2,4,3,3,3,3,5,0,7,0,4,5,0,3,2,1,0,8,2,2,7,0,2,14,5,4,0,11,4,2,0,5,0,1};
        List<Level> l = levels();
        assertEquals(34, l.size());
        for (int i = 0; i < 34; i++) {
            assertEquals(printed[i], l.get(i).capsuleCount);
            for (int r = 0; r < Level.ROWS; r++) for (int c = 0; c < Level.COLS; c++)
                if (l.get(i).capsule[r][c]) assertTrue(l.get(i).cells[r][c] >= 1 && l.get(i).cells[r][c] <= 4);
        }
    }

    @Test public void eachHitWeakensByOneAndCapsuleDropsAtTheEnd() {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("..2...1", new int[][]{{0, 2}}));
        shoot(e, e.brickX(2) + 40, 120, 0, -340);
        for (int i = 0; i < 3; i++) e.update(0.08f);
        assertEquals(1, e.cells[0][2]);
        assertTrue(e.capsules.isEmpty());
        GameEngine.Ball b = e.balls.get(0);
        assertTrue("ball came back down", b.vy > 0);
        b.y = 120; b.vy = -340;
        for (int i = 0; i < 3; i++) e.update(0.08f);
        assertEquals(0, e.cells[0][2]);
        assertEquals(1, e.capsules.size());
    }

    @Test public void onlyTheGunBreaksSteel() {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("..S...1", new int[0][]));
        GameEngine.Ball b = shoot(e, e.brickX(2) + 40, 120, 0, -340);
        for (int i = 0; i < 3; i++) e.update(0.08f);
        assertTrue(b.vy > 0);
        assertEquals(Level.STEEL, e.cells[0][2]);
        e.apply(GameEngine.Power.BOMB);
        b.y = 120; b.vy = -340;
        for (int i = 0; i < 3; i++) e.update(0.08f);
        assertFalse("bomb used", e.bomb);
        assertEquals(Level.STEEL, e.cells[0][2]);
        b.x = 600; b.y = 300; b.vx = 0; b.vy = -1;
        for (GameEngine.Power p : new GameEngine.Power[]{GameEngine.Power.LASER, GameEngine.Power.GUN}) {
            e.apply(p);
            e.paddleX = e.brickX(2) + 40;
            e.steerTo((e.paddleX - GameEngine.LEFT - e.paddleW / 2) / (GameEngine.FIELD - e.paddleW));
            int before = e.score;
            b.x = 450; b.y = 300; b.vx = 0; b.vy = 60;
            e.action();
            for (int i = 0; i < 10; i++) { b.y = 300; e.update(0.1f); }
            assertEquals(p == GameEngine.Power.GUN ? 0 : Level.STEEL, e.cells[0][2]);
            assertEquals(p == GameEngine.Power.GUN ? 50 : 0, e.score - before);
        }
        assertEquals(2, e.bullets);
    }

    @Test public void bombDestroysTheHitBrickAndDamagesNeighbours() {
        String[] g = new String[Level.ROWS];
        Arrays.fill(g, ".......");
        g[0] = ".444...";
        g[1] = ".S43...";
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(new Level(1, 0, g, new int[0][]));
        shoot(e, e.brickX(2) + 40, 150, 0, -340);
        e.apply(GameEngine.Power.BOMB);
        int before = e.score;
        e.update(0.1f);
        e.update(0.03f);
        assertEquals(0, e.cells[1][2]);
        assertEquals(Level.STEEL, e.cells[1][1]);
        assertEquals(2, e.cells[1][3]);
        for (int c = 1; c <= 3; c++) assertEquals(3, e.cells[0][c]);
        assertEquals(10 + 4 * 5, e.score - before);
    }

    @Test public void capsuleEffectsReplaceEachOtherExceptMulti() {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("......1", new int[0][]));
        e.action();
        for (GameEngine.Power keep : new GameEngine.Power[]{GameEngine.Power.LASER, GameEngine.Power.GUN, GameEngine.Power.LONG}) {
            e.apply(keep);
            e.apply(GameEngine.Power.MULTI);
            assertEquals(4, e.balls.size());
            assertEquals(keep == GameEngine.Power.LASER, e.laser);
            assertEquals(keep == GameEngine.Power.GUN ? 3 : 0, e.bullets);
            assertEquals(keep == GameEngine.Power.LONG, e.longPaddle);
        }
        e.apply(GameEngine.Power.CATCH);
        assertFalse(e.longPaddle);
        e.apply(GameEngine.Power.MULTI);
        assertFalse("Multi ends Catch", e.catching);
        e.apply(GameEngine.Power.LASER);
        e.apply(GameEngine.Power.LIFE);
        assertFalse("Life removes the others", e.laser);
        assertEquals(4, e.lives);
    }

    @Test public void laserPaysTwentyPerStageAndNeedsTwoVolleys() {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("..S2..1", new int[0][]));
        GameEngine.Ball b = shoot(e, 600, 300, 0, 60);
        e.apply(GameEngine.Power.LASER);
        e.steerTo(0.5f);                                  // centred under column 3
        int before = e.score;
        for (int volley = 1; volley <= 4; volley++) {
            e.action();
            for (int i = 0; i < 10; i++) { b.y = 300; b.x = 600; e.update(0.1f); }
            assertEquals(10 * volley, e.score - before);
            assertEquals(2 - volley / 2, e.cells[0][3]);
        }
    }

    @Test public void catchHasNoLimitAndEndsWithTheNextCapsule() {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("S.....1", new int[0][]));
        e.steerTo(0.5f);
        e.action();
        e.apply(GameEngine.Power.CATCH);
        for (int i = 1; i <= 40; i++) {
            GameEngine.Ball b = e.balls.get(0);
            b.x = e.paddleX; b.y = 625; b.vx = 0; b.vy = b.speed;
            e.update(0.05f);
            assertEquals("catch " + i, true, b.stuck);
            assertTrue(e.catching);
            e.action();
        }
        e.apply(GameEngine.Power.LONG);
        assertFalse(e.catching);
    }

    @Test public void flipLastsUntilAnyCapsuleButWrap() {
        for (GameEngine.Power p : GameEngine.Power.values()) {
            GameEngine e = new GameEngine(new Random(1));
            e.newGame(one("......1", new int[0][]));
            GameEngine.Ball b = shoot(e, 300, 300, 0, 60);
            e.apply(GameEngine.Power.FLIP);
            for (int i = 0; i < 400; i++) { b.y = 300; e.update(0.1f); }
            assertTrue("no time limit", e.flip);
            e.apply(p);
            assertEquals(p.label, p == GameEngine.Power.WRAP || p == GameEngine.Power.FLIP, e.flip);
            assertEquals(p == GameEngine.Power.WRAP, e.wrap);
        }
    }

    static void heard(GameEngine e, GameEngine.Sound... want) {
        int mask = 0;
        for (GameEngine.Sound s : want) mask |= 1 << s.ordinal();
        assertEquals(Arrays.toString(want), mask, e.takeSounds());
    }

    @Test public void savedGameComesBackAsItWas() throws Exception {
        List<Level> all = levels();
        GameEngine e = new GameEngine(new Random(3));
        e.newGame(all.get(5), 2);
        Random rnd = new Random(4);
        for (int i = 0; i < 60 * 40; i++) { aimBot(e, rnd, 0.9f); e.update(1 / 60f); }
        e.apply(GameEngine.Power.GUN);
        e.lives = 2;
        GameEngine n = new GameEngine(new Random(9));
        assertTrue(n.restore(e.save(), all));
        assertTrue(e.score > 0);
        assertEquals(e.score, n.score);
        assertEquals(40, n.levelNumber());
        assertEquals(2, n.lives);
        assertEquals(3, n.bullets);
        assertEquals(GameEngine.State.READY, n.state);
        assertArrayEquals(e.cells, n.cells);
        assertEquals(e.save(), n.save());
        String old = e.save();
        e.playSeconds = 754.6;
        assertTrue(n.restore(e.save(), all));
        assertEquals(754, n.playSeconds, 0);
        assertTrue("a game saved before the clock existed", n.restore(old.substring(0, old.lastIndexOf(',', old.lastIndexOf(',') - 1)), all));
        assertEquals("unknown, so it cannot become a record", -1, n.levelSeconds, 0);
        assertEquals(0, n.playSeconds, 0);
        assertEquals(e.score, n.score);
        e.state = GameEngine.State.LEVEL_CLEAR;
        assertTrue(n.restore(e.save(), all));
        assertEquals("runs on through the levels", 754, n.playSeconds, 0);
        assertEquals("0:05 12:34 1:01:05", GameEngine.clock(5) + " " + GameEngine.clock(754.6) + " " + GameEngine.clock(3665));

        e.state = GameEngine.State.LEVEL_CLEAR;                    // left on the "level clear" screen
        assertTrue(n.restore(e.save(), all));
        assertEquals(41, n.levelNumber());
        assertArrayEquals(all.get(6).cells, n.cells);
        e.state = GameEngine.State.GAME_OVER;
        assertNull(e.save());
        for (String bad : new String[]{null, "", "x,y,z", "1,2", "0,5,3", "3,5,0"}) assertFalse(n.restore(bad, all));
    }

    /** Plays on without the ball getting in the way. */
    static void idle(GameEngine e, float seconds) {
        for (float t = 0; t < seconds; t += 0.02f) {
            GameEngine.Ball b = e.balls.get(0);
            b.x = 300; b.y = 300; b.vx = 0; b.vy = 60;
            e.update(0.02f);
        }
    }

    @Test public void noCapsuleMovesThePaddle() {
        for (boolean finger : new boolean[]{true, false})
            for (float hand : new float[]{0.12f, 0.3f, 0.5f, 0.8f, 0.9f})
                for (GameEngine.Power first : GameEngine.Power.values())
                    for (GameEngine.Power second : GameEngine.Power.values()) {
                        GameEngine e = new GameEngine(new Random(1));
                        e.newGame(one("......1", new int[0][]));
                        e.action();
                        if (finger) e.grab(hand);
                        e.steerTo(hand);
                        idle(e, 0.4f);
                        Random shake = new Random(2);
                        for (GameEngine.Power p : new GameEngine.Power[]{first, second}) {
                            float before = e.paddleX;
                            e.apply(p);
                            for (int i = 0; i < 30; i++) {         // a resting hand trembles, a finger hardly does
                                e.setPaddleTarget(hand + (shake.nextFloat() - 0.5f) * (finger ? 0.002f : 0.01f));
                                idle(e, 0.02f);
                            }
                            assertEquals(first + " then " + second + " at " + hand, before, e.paddleX, finger ? 2 : 7);
                        }
                    }
    }

    @Test public void aTapNeverMovesThePaddleAndSlidingDoes() {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("......1", new int[0][]));
        e.action();
        e.steerTo(0.5f);
        idle(e, 1);
        e.apply(GameEngine.Power.GUN);
        float x = e.paddleX;
        for (float tap : new float[]{0.05f, 0.95f, 0.4f}) {        // firing with taps all over the screen
            e.grab(tap);
            e.action();
            idle(e, 0.3f);
            assertEquals(x, e.paddleX, 0.5);
        }
        assertEquals(0, e.bullets);
        e.setPaddleTarget(0.5f);
        idle(e, 0.3f);
        assertTrue("slides with the finger", e.paddleX > x + 40);
    }

    @Test public void flipReversesMovementAndBothEdgesStayInReach() {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("......1", new int[0][]));
        e.action();
        e.steerTo(0.7f);
        idle(e, 1);
        e.steerByHand(0.7f);
        e.apply(GameEngine.Power.FLIP);
        float x = e.paddleX;
        e.setPaddleTarget(0.8f);
        idle(e, 0.5f);
        assertTrue("hand right, paddle left", e.paddleX < x - 30);
        x = e.paddleX;
        e.setPaddleTarget(0.6f);
        idle(e, 0.5f);
        assertTrue("hand left, paddle right", e.paddleX > x + 30);
        for (float f = 0.6f; f > 0; f -= 0.02f) { e.setPaddleTarget(f); idle(e, 0.02f); }
        idle(e, 0.3f);
        assertEquals(GameEngine.RIGHT - e.paddleW / 2, e.paddleX, 10);
        for (float f = 0; f < 1; f += 0.02f) { e.setPaddleTarget(f); idle(e, 0.02f); }
        idle(e, 0.3f);
        assertEquals(GameEngine.LEFT + e.paddleW / 2, e.paddleX, 16);
        x = e.paddleX;
        e.grab(0.5f);                                              // lift the finger and put it down elsewhere
        idle(e, 0.5f);
        assertEquals("waits for the finger to move", x, e.paddleX, 1);
    }

    @Test public void levelTimeStartsOverOnEachLevelAndSurvivesSaving() throws Exception {
        List<Level> all = levels();
        GameEngine e = new GameEngine(new Random(1)), n = new GameEngine(new Random(1));
        e.newGame(all.get(0));
        e.addTime(61.25);
        e.startLevel(all.get(1));
        e.addTime(10.5);
        assertEquals(71.75, e.playSeconds, 1e-6);
        assertEquals(10.5, e.levelSeconds, 1e-6);
        assertTrue(n.restore(e.save(), all));
        assertEquals(10.5, n.levelSeconds, 1e-3);
        e.state = GameEngine.State.LEVEL_CLEAR;
        e.addTime(1);
        assertEquals("stops once the level is clear", 10.5, e.levelSeconds, 1e-6);
        assertTrue(n.restore(e.save(), all));
        assertEquals("next level from zero", 0, n.levelSeconds, 0);
        String version34 = n.save().substring(0, n.save().lastIndexOf(','));
        assertTrue(n.restore(version34, all));
        n.addTime(5);
        assertEquals(-1, n.levelSeconds, 0);
        assertTrue(n.restore(n.save(), all));
        assertEquals(-1, n.levelSeconds, 0);
    }

    @Test public void dropChances() {
        String[] names = {"LONG", "CATCH", "SLOW", "WRAP", "FLIP", "LASER", "BOMB", "MULTI", "GUN", "LIFE"};
        int[] want = {14, 14, 13, 12, 12, 10, 9, 8, 5, 3}, got = new int[GameEngine.Power.values().length];
        Random random = new Random(5);
        for (int i = 0; i < 1_000_000; i++) got[GameEngine.Power.draw(random).ordinal()]++;
        for (int i = 0; i < names.length; i++)
            assertEquals(names[i], want[i], got[GameEngine.Power.valueOf(names[i]).ordinal()] / 10_000.0, 0.2);
    }

    @Test public void everyEventHasItsSound() {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("..4...1", new int[0][]));
        GameEngine.Ball b = shoot(e, GameEngine.RIGHT - 12, 300, 340, 0);
        heard(e, GameEngine.Sound.BOUNCE);                        // launch
        e.update(0.05f);
        heard(e, GameEngine.Sound.BOUNCE);                        // wall
        b.x = e.paddleX; b.y = 625; b.vx = 0; b.vy = 340;
        e.update(0.05f);
        heard(e, GameEngine.Sound.BOUNCE);                        // paddle
        for (boolean bomb : new boolean[]{false, true}) {
            if (bomb) { e.apply(GameEngine.Power.BOMB); heard(e, GameEngine.Sound.CAPSULE); }
            b.x = e.brickX(2) + 40; b.y = e.brickY(0) + 50; b.vx = 0; b.vy = -340;
            e.update(0.05f);
            heard(e, bomb ? GameEngine.Sound.BOOM : GameEngine.Sound.BRICK);
        }
        e.apply(GameEngine.Power.LIFE);
        heard(e, GameEngine.Sound.LIFE);
        e.apply(GameEngine.Power.LASER);
        e.takeSounds();
        b.x = 300; b.y = 300; b.vx = 0; b.vy = 60;
        e.action();
        heard(e, GameEngine.Sound.LASER);
        b.y = 690;
        e.update(0.01f);
        heard(e, GameEngine.Sound.LOSE);
    }

    @Test public void scoreStopsAtTheCapAndLevelsCountOn() throws Exception {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(levels().get(0), 2);
        assertEquals(35, e.levelNumber());
        e.score = GameEngine.MAX_SCORE - 20;
        e.apply(GameEngine.Power.LONG);
        assertEquals(999_999_990, e.score);
    }

    @Test public void serveGoesWhereThePlayerAims() {
        for (float f : new float[]{0.1f, 0.5f, 0.9f}) {
            GameEngine e = new GameEngine(new Random(1));
            e.newGame(one("......1", new int[0][]));
            e.steerTo(f);
            e.update(0.1f);
            assertEquals("paddle waits in the middle", 331, e.paddleX, 1);
            e.action();
            assertEquals(Math.signum(f - 0.5f), Math.signum(Math.round(e.balls.get(0).vx)), 0);
        }
    }

    @Test public void flipAndWrap() {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("S.....1", new int[0][]));
        GameEngine.Ball b = shoot(e, 300, 300, 0, 60);
        e.apply(GameEngine.Power.FLIP);
        e.steerTo(0);
        for (int i = 0; i < 10; i++) { b.y = 300; e.update(0.1f); }
        assertTrue("reversed", e.paddleX > 500);
        e.apply(GameEngine.Power.LONG);                           // ends Flip, which Wrap would keep
        e.apply(GameEngine.Power.WRAP);
        e.steerTo(0.1f);
        for (int i = 0; i < 10; i++) { b.y = 300; e.update(0.1f); }
        assertTrue("hangs over the left edge", e.paddleX - e.paddleW / 2 < GameEngine.LEFT);
        b.x = GameEngine.RIGHT - 15; b.y = 600; b.vx = 0; b.vy = 340;
        e.update(0.1f);
        e.update(0.1f);
        assertTrue("the wrapped part on the right still hits the ball", b.vy < 0);
    }

    /** Returns the ball straight up and down an empty lane to count paddle hits. */
    static GameEngine rally(int run, int hits) {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("S.....1", new int[0][]));
        for (int i = 1; i < run; i++) e.nextRun(e.level);
        e.steerTo(0.5f);
        e.action();
        for (int i = 0; i < hits; i++) {
            GameEngine.Ball b = e.balls.get(0);
            b.x = e.paddleX; b.y = 625; b.vx = 0; b.vy = b.speed;
            e.update(0.05f);
            assertTrue(b.vy < 0);
        }
        e.update(0.01f);
        return e;
    }

    @Test public void speedPhasesAndDescendingWall() {
        assertEquals(GameEngine.SLOW_BALL, rally(1, 49).balls.get(0).speed, 0);
        assertEquals(GameEngine.FAST_BALL, rally(1, 70).balls.get(0).speed, 0);
        assertEquals(GameEngine.SLOW_BALL, rally(1, 115).balls.get(0).speed, 0);
        assertEquals(GameEngine.SLOW_BALL * 1.35f, rally(2, 1).balls.get(0).speed, .1f);
        for (int n = 1; n < 10; n++) assertTrue("run " + (n + 1) + " is faster", rally(n + 1, 1).balls.get(0).speed > rally(n, 1).balls.get(0).speed);
    }

    /** At any refresh rate and in any direction the ball on screen covers the same distance per second. */
    @Test public void ballLooksEquallyFastInEveryDirection() {
        for (int hz : new int[]{60, 90, 120, 144, 165})
            for (int degrees = 0; degrees < 360; degrees += 15) {
                GameEngine e = new GameEngine(new Random(1));
                e.newGame(one("......1", new int[0][]));
                e.action();
                GameEngine.Ball b = e.balls.get(0);
                double a = Math.toRadians(degrees);
                b.x = 330; b.y = 350; b.vx = (float) Math.cos(a) * 340; b.vy = (float) Math.sin(a) * 340;
                float x = e.drawX(b), y = e.drawY(b);
                for (int i = 0; i < hz / 2; i++) {
                    e.update(1f / hz);
                    float nx = e.drawX(b), ny = e.drawY(b);
                    assertEquals(hz + " Hz, " + degrees + " degrees", 340, Math.hypot(nx - x, ny - y) * hz, 2);
                    x = nx;
                    y = ny;
                }
            }
    }

    @Test public void wallsMirrorTheBallExactly() {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("......1", new int[0][]));
        GameEngine.Ball b = shoot(e, 600, 400, 300, -160);
        for (int i = 0; i < 30; i++) e.update(0.02f);
        assertEquals(-300, b.vx, .01);
        assertEquals(-160, b.vy, .01);
        assertEquals(340, b.speed, .01);
    }

    @Test public void bricksComeDownOneRowEveryFourSecondsAfterFiftyPaddleHits() {
        GameEngine e = rally(1, 49);
        idle(e, 20);
        assertEquals("49 hits: nothing yet", 0, e.wallDrop, 0);
        e = rally(1, 50);
        idle(e, 3);
        assertEquals("not at once", 0, e.wallDrop, 0);
        idle(e, 2.5f);
        assertEquals("one row", 42, e.wallDrop, .01);
        idle(e, 4);
        assertEquals("without touching the paddle again", 84, e.wallDrop, .01);
        e.apply(GameEngine.Power.SLOW);
        idle(e, 19);
        assertEquals("Slow holds them", 84, e.wallDrop, .01);
        idle(e, 6);
        assertTrue("then they go on", e.wallDrop > 100);
        idle(e, 120);
        assertTrue("never reaches the paddle", e.brickY(0) + GameEngine.BRICK_H <= GameEngine.PADDLE_TOP - 74);
        e = rally(2, 25);
        idle(e, 5.5f);
        assertEquals("25 hits are enough on the second run", 42, e.wallDrop, .01);
    }

    @Test public void losingEveryLifeEndsTheGame() {
        GameEngine e = new GameEngine(new Random(1));
        e.newGame(one("......1", new int[0][]));
        for (int life = 3; life > 0; life--) {
            assertEquals(life, e.lives);
            assertEquals(GameEngine.State.READY, e.state);
            shoot(e, 100, 660, 0, 340);
            e.update(0.1f);
            e.update(0.1f);
        }
        assertEquals(GameEngine.State.GAME_OVER, e.state);
    }

    /** At top speed a ball may never sit inside a brick or outside the walls. */
    @Test public void noTunnelling() throws Exception {
        for (Level l : levels()) {
            GameEngine e = new GameEngine(new Random(l.number));
            e.newGame(l);
            e.newGame(l, 12);                          // the fastest ball there is
            e.lives = 99;
            Random rnd = new Random(7);
            e.action();
            for (int i = 0; i < 60 * 120 && e.state != GameEngine.State.LEVEL_CLEAR; i++) {
                if (e.state == GameEngine.State.READY) e.action();
                aimBot(e, rnd, 0.6f);
                e.update(1 / 60f);
                for (GameEngine.Ball b : e.balls) {
                    assertTrue(b.x > GameEngine.LEFT && b.x < GameEngine.RIGHT && b.y > GameEngine.TOP);
                    for (int r = 0; r < Level.ROWS; r++) for (int c = 0; c < Level.COLS; c++)
                        if (e.cells[r][c] != 0)
                            assertFalse("level " + l.number + " ball inside r" + r + "c" + c,
                                    b.x > e.brickX(c) + 3 && b.x < e.brickX(c) + GameEngine.BRICK_W - 3
                                    && b.y > e.brickY(r) + 3 && b.y < e.brickY(r) + GameEngine.BRICK_H - 3);
                }
            }
        }
    }

    @Test public void onlyLevel24StartsWithSealedBricks() throws Exception {
        for (Level l : levels()) {
            GameEngine e = new GameEngine(new Random(1));
            e.newGame(l);
            assertEquals("level " + l.number, l.number == 24, e.hasSealedBrick());
        }
    }

    static float offset;
    static GameEngine.Ball falling;

    static void aimBot(GameEngine e, Random rnd, float spread) {
        if (e.laser || (e.bullets > 0 && rnd.nextInt(40) == 0)) e.action();
        GameEngine.Ball low = null;
        for (GameEngine.Ball b : e.balls) if (!b.stuck && b.vy > 0 && (low == null || b.y > low.y)) low = b;
        if (low == null) {
            falling = null;
            if (e.aiming()) {
                e.steerTo(rnd.nextFloat());
                e.action();
            }
            return;
        }
        if (falling != low) {                                      // a new angle for every ball it goes after
            falling = low;
            offset = (rnd.nextFloat() * 2 - 1) * spread * e.paddleW / 2;
        }
        e.steerTo((low.x - offset - GameEngine.LEFT - e.paddleW / 2) / (GameEngine.RIGHT - GameEngine.LEFT - e.paddleW));
    }

    /** A player who returns the ball at random angles, with no aiming at all, must be able to finish every level. */
    @Test public void everyLevelCanBeFinished() throws Exception {
        StringBuilder report = new StringBuilder();
        boolean ok = true;
        for (Level l : levels()) {
            float[] t = new float[25];
            for (int run = 0; run < t.length; run++) {
                GameEngine e = new GameEngine(new Random(run));
                e.newGame(l);
                e.lives = 9999;
                Random rnd = new Random(100 + run);
                while (e.state != GameEngine.State.LEVEL_CLEAR && t[run] < 3600) {
                    aimBot(e, rnd, 0.9f);
                    e.update(1 / 60f);
                    t[run] += 1 / 60f;
                }
            }
            Arrays.sort(t);
            ok &= t[t.length - 1] < 3600;
            report.append(String.format("L%d median %.0fs worst %.0fs%n", l.number, t[t.length / 2], t[t.length - 1]));
        }
        Files.createDirectories(Paths.get("build"));
        Files.write(Paths.get("build/winnable.txt"), report.toString().getBytes());
        assertTrue(report.toString(), ok);
    }

    @Test public void handMapping() {
        assertEquals(0f, HandMapper.toPaddle(0.10f), 0);
        assertEquals(1f, HandMapper.toPaddle(0.90f), 0);
        assertEquals(.5f, HandMapper.toPaddle(0.50f), 1e-5);
        HandMapper m = new HandMapper();
        Random r = new Random(3);
        float lo = 1, hi = 0;
        for (int i = 0; i < 90; i++) {                                    // resting hand with 2% jitter
            float v = m.smooth(.5f + (r.nextFloat() - .5f) * .02f, 1000 + i * 33L);
            if (i > 10) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
        }
        assertTrue("steady at rest " + (hi - lo), hi - lo < .014f);
        float v = 0;
        for (int i = 0; i < 6; i++) v = m.smooth(.9f, 1000 + (90 + i) * 33L);   // fast move settles within 0.2 s
        assertTrue("quick when moving " + v, v > .85f);
        assertFalse(m.pinchStarted(.6f));
        assertTrue(m.pinchStarted(.2f));
        assertFalse("fires once", m.pinchStarted(.2f));
        assertFalse("hysteresis", m.pinchStarted(.35f));
        assertFalse(m.pinchStarted(.5f));
        assertTrue(m.pinchStarted(.2f));
    }
}
