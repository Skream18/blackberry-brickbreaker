// node --test web/test/game.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import * as X from '../js/engine.js';
import { HandMapper } from '../js/hand.js';

const phone = new URL('../../app/src/main/', import.meta.url), web = new URL('../', import.meta.url);
const levels = JSON.parse(readFileSync(new URL('assets/levels.json', web))).map(X.makeLevel);
const seeded = s => () => (s = s * 48271 % 2147483647) / 2147483647;
const one = row => X.makeLevel({ level: 1, yOffset: 0, grid: [row, ...Array(10).fill('.......')], capsules: [] });
const start = row => { const e = new X.GameEngine(seeded(1)); e.newGame(one(row)); e.action(); return e; };
/** Lets time pass without the ball getting in the way. */
const idle = (e, seconds) => {
    for (let t = 0; t < seconds; t += 0.02) {
        Object.assign(e.balls[0], { x: 300, y: 300, vx: 0, vy: 60 });
        e.update(0.02);
    }
};

test('levels, pictures and sounds are the same files as in the phone app', () => {
    const same = (a, b) => assert.ok(readFileSync(new URL(a, phone)).equals(readFileSync(new URL(b, web))), b);
    same('assets/levels.json', 'assets/levels.json');
    for (const n of X.SOUNDS) same(`res/raw/${n}.wav`, `assets/snd/${n}.wav`);
    for (const n of ['menu_wall', 'field', 'paddle', 'ball', 'brick_1', 'brick_2', 'brick_3', 'brick_4', 'brick_s', 'hand_open', 'hand_pinch'])
        same(`res/drawable-nodpi/${n}.png`, `assets/img/${n}.png`);
});

test('drop chances', () => {
    const want = { LONG: 14, CATCH: 14, SLOW: 13, WRAP: 12, FLIP: 12, LASER: 10, BOMB: 9, MULTI: 8, GUN: 5, LIFE: 3 }, got = {}, random = seeded(5);
    for (let i = 0; i < 1e6; i++) { const p = X.drawPower(random); got[p] = (got[p] ?? 0) + 1; }
    for (const p in want) assert.ok(Math.abs(got[p] / 1e4 - want[p]) < 0.2, `${p} ${got[p] / 1e4}`);
});

test('a saved game comes back as it was', () => {
    const e = new X.GameEngine(seeded(3)), n = new X.GameEngine();
    e.newGame(levels[5], 2);
    e.action();
    e.score = 3000;
    e.lives = 2;
    e.cells[0][0] = 0;
    e.apply('GUN');
    e.addTime(754.5);
    assert.ok(n.restore(e.save(), levels));
    assert.equal(n.save(), e.save());
    assert.deepEqual([n.levelNumber(), n.score, n.lives, n.bullets, n.state], [40, 3050, 2, 3, X.READY]);
    for (const bad of [null, '', 'x,y,z', '1,2', '0,5,3', '3,5,0']) assert.equal(n.restore(bad, levels), false);
});

test('no capsule moves the paddle under a resting mouse', () => {
    for (const f of [0.12, 0.5, 0.9])
        for (const a in X.POWERS) for (const b in X.POWERS) {
            const e = start('......1');
            e.steerTo(f);
            idle(e, 0.4);
            e.steerByMouse(f);
            for (const p of [a, b]) {
                const before = e.paddleX;
                e.apply(p);
                for (let i = 0; i < 20; i++) { e.steerByMouse(f); idle(e, 0.02); }
                assert.ok(Math.abs(e.paddleX - before) < 2, `${a} then ${b} at ${f}`);
            }
        }
});

test('with Flip the mouse is reversed and still reaches both edges', () => {
    for (const from of [0, 0.5, 1]) {
        const e = start('......1');
        e.steerTo(from);
        idle(e, 1);
        e.apply('FLIP');
        const glide = (a, b) => { for (let i = 0; i <= 60; i++) { e.steerByMouse(a + (b - a) * i / 60); idle(e, 0.02); } };
        glide(from, 1.4);
        assert.ok(e.paddleX < X.LEFT + e.paddleW / 2 + 5, `left edge from ${from}: ${e.paddleX}`);
        glide(1.4, -0.4);
        assert.ok(e.paddleX > X.RIGHT - e.paddleW / 2 - 5, `right edge from ${from}: ${e.paddleX}`);
    }
});

test('arrow keys move the paddle, stop at the edge and aim a held ball', () => {
    const e = start('......1'), press = (dir, seconds) => { for (let t = 0; t < seconds; t += 0.02) { e.steerByKeys(dir, 720, 0.02); idle(e, 0.02); } };
    const x = e.paddleX;
    press(1, 0.2);
    assert.ok(e.paddleX > x + 100);
    press(1, 2);
    assert.equal(Math.round(e.paddleX), Math.round(X.RIGHT - e.paddleW / 2));
    press(-1, 0.1);
    assert.ok(e.paddleX < X.RIGHT - e.paddleW / 2 - 50, 'comes straight back from the edge');
    const a = new X.GameEngine();
    a.newGame(one('......1'));
    for (let i = 0; i < 100; i++) a.steerByKeys(-1, 720, 0.02);
    assert.ok(a.aimAngle() < -1);
});

test('a computer player can finish every level', () => {
    for (const level of levels) {
        const random = seeded(level.number * 7 + 1), e = new X.GameEngine(random);
        let t = 0, goal = null, offset = 0;
        e.newGame(level);
        while (e.state !== X.LEVEL_CLEAR && t < 3600) {
            e.lives = 9;
            let low = null;
            for (const b of e.balls) if (!b.stuck && b.vy > 0 && (!low || b.y > low.y)) low = b;
            if (e.laser || (e.bullets > 0 && random() < 0.03)) e.action();
            if (low) {
                if (goal !== low || random() < 0.002) { goal = low; offset = (random() * 2 - 1) * 0.45 * e.paddleW; }
                e.steerTo((e.flip ? 1 : 0) + (e.flip ? -1 : 1) * (low.x - offset - X.LEFT - e.paddleW / 2) / (X.FIELD - e.paddleW));
            } else {
                goal = null;
                if (e.aiming()) { e.steerTo(random()); e.action(); }
            }
            e.update(1 / 60);
            t += 1 / 60;
        }
        assert.ok(t < 3600, `level ${level.number}`);
    }
});

test('the ball looks equally fast in every direction at any refresh rate', () => {
    for (const hz of [60, 90, 120, 144, 165]) for (let deg = 0; deg < 360; deg += 15) {
        const e = start('......1'), b = e.balls[0], a = deg * Math.PI / 180;
        Object.assign(b, { x: 330, y: 350, vx: Math.cos(a) * 340, vy: Math.sin(a) * 340 });
        let [x, y] = e.ballAt(b);
        for (let i = 0; i < hz / 2; i++) {
            e.update(1 / hz);
            const [nx, ny] = e.ballAt(b);
            assert.ok(Math.abs(Math.hypot(nx - x, ny - y) * hz - 340) < 0.01, `${hz} Hz, ${deg} degrees`);
            [x, y] = [nx, ny];
        }
    }
});

test('after 50 paddle hits the bricks come down one row every 4 seconds', () => {
    const e = start('S.....1');
    e.levelHits = 49;
    idle(e, 10);
    assert.equal(e.wallDrop, 0);
    e.levelHits = 50;
    idle(e, 5.5);
    assert.ok(Math.abs(e.wallDrop - 42) < 0.01);
    idle(e, 4);
    assert.ok(Math.abs(e.wallDrop - 84) < 0.01);
    e.apply('SLOW');
    idle(e, 19);
    assert.ok(Math.abs(e.wallDrop - 84) < 0.01);
});

test('hand mapping', () => {
    const m = new HandMapper();
    assert.equal(m.toPaddle(0.2), 0);
    assert.equal(m.toPaddle(0.8), 1);
    assert.ok(Math.abs(m.toPaddle(0.5) - 0.5) < 1e-9);
    assert.deepEqual([0.6, 0.2, 0.2, 0.35, 0.5, 0.2].map(g => m.pinchStarted(g)), [false, true, false, false, false, true]);
});
