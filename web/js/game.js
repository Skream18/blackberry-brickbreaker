import {
    GameEngine, parseSave, clock, POWERS, READY, PLAYING, LEVEL_CLEAR, GAME_OVER,
    ROWS, COLS, STEEL, LEFT, RIGHT, FIELD, PADDLE_W, CELL_X, CELL_Y, PITCH_X, PITCH_Y, BRICK_W, BRICK_H,
} from './engine.js';
import { Pen, INK, MUTED, BLUE, RED, WHITE, STEEL_FACE, DARK, PLAY_RED, PALE, LAMP_ON, LAMP_OFF, HEAVY, PLAIN, mix } from './pen.js';
import { store } from './store.js';

const FIELD_W = 663, FIELD_H = 674, WALL_ASPECT = 2500 / 992;
const THREE = ['Low', 'Normal', 'High'], HIGH = 2, NOTE = '#3a4048';
const HAND_LOST_MS = 1000, HAND_BACK_MS = 700, MOUSE_WINS_MS = 3000, CLEAR_MS = 1600;
const BONES = [[0, 1], [1, 2], [2, 3], [3, 4], [0, 5], [5, 6], [6, 7], [7, 8], [5, 9], [9, 10], [10, 11], [11, 12],
    [9, 13], [13, 14], [14, 15], [15, 16], [13, 17], [17, 18], [18, 19], [19, 20], [0, 17]];

/** Every screen of the laptop version, and all input. Lengths are in virtual units: the window is at least 1180 x 720 of them. */
export class Game {
    constructor(canvas, images, levels, sounds) {
        this.canvas = canvas;
        this.c = canvas.getContext('2d', { alpha: false });
        this.pen = new Pen(this.c);
        this.images = images;
        this.red = [null, images.brick_1, images.brick_2, images.brick_3, images.brick_4];
        this.levels = levels;
        this.sounds = sounds;
        this.engine = new GameEngine();
        this.demo = new GameEngine();                           // the main page plays itself
        this.demoWait = this.demoOffset = 0;
        this.tracker = null;                                    // set by main.js

        this.buttons = [];
        this.screen = 'MENU';
        this.paused = this.pausedByHand = this.won = this.practice = this.confirmNew = this.timesTab = false;
        this.guide = 0;
        this.menuNote = null;
        this.clearNote = '';
        this.lastState = READY;
        this.stateSince = this.guideSince = performance.now();

        this.handMode = this.handPlays = this.pinching = false;
        this.hand = null;
        this.cameraNote = '';
        this.handSeen = this.handBackSince = 0;
        this.lastMouse = -1e9;
        this.mouse = { x: -1, y: -1 };
        this.pressed = null;
        this.firing = false;
        this.keys = new Set();

        this.soundOn = store.get('sound', true);
        this.thumbs = new Map();
        this.applyOptions();
        this.resize();
        this.listen();
        this.enter('MENU');
        this.last = performance.now();
        const loop = now => { this.frame(now); requestAnimationFrame(loop); };
        requestAnimationFrame(loop);
    }

    // ------------------------------------------------------------------ navigation

    practise(number) {
        this.practice = true;
        this.won = false;
        this.engine.newGame(this.levels[number - 1]);
        this.enter('PLAY');
    }

    nextPractice() { this.practise(this.engine.level.number % this.levels.length + 1); }

    /** Starts the main game. number counts on past 34: 35 is level 1 of the second, faster run. */
    play(number) {
        const old = this.saved();
        if (old) this.recordScore(old[1]);                      // the game this one replaces still counts
        store.remove('game');
        this.won = this.practice = false;
        this.engine.newGame(this.levels[(number - 1) % this.levels.length], Math.trunc((number - 1) / this.levels.length) + 1);
        this.enter('PLAY');
    }

    saved() { return parseSave(store.get('game', null)); }
    savedLevel() { return Math.max(1, store.get('level', 1)); }

    /** Keeps the running main game for the Continue button, also when the tab is closed. */
    saveGame() {
        if (this.practice) return;
        const text = this.engine.save();
        if (text === null) store.remove('game'); else store.set('game', text);
    }

    continueGame() {
        this.won = this.practice = false;
        if (this.engine.restore(store.get('game', null), this.levels)) this.enter('PLAY');
    }

    newGame() {
        if (!this.saved() || this.confirmNew) this.play(1); else this.confirmNew = true;
    }

    enter(screen) {
        this.screen = screen;
        this.confirmNew = this.paused = this.pausedByHand = false;
        this.guide = 0;
        this.menuNote = null;
        this.stateSince = performance.now();
        this.lastState = this.engine.state;
        this.firing = false;
        if (screen === 'MENU') {
            this.demo.newGame(this.levels[(this.savedLevel() - 1) % this.levels.length]);
            this.demoWait = 1.2;
        }
    }

    pause() {
        if (this.screen !== 'PLAY') return;
        this.saveGame();
        if (!this.won && this.engine.state !== GAME_OVER) {
            this.paused = true;
            this.pausedByHand = this.firing = false;
        }
    }

    resume() {
        this.paused = this.pausedByHand = false;
        this.handSeen = performance.now();
        this.engine.steerByMouse(this.mouseAcross());           // the paddle waits for the mouse to move
        this.engine.holdPaddle();
    }

    /** Escape: one step back. */
    back() {
        if (this.guide) this.guide = 0;
        else if (this.screen === 'PLAY') {
            if (this.paused) this.resume();
            else if (!this.won && this.engine.state !== GAME_OVER) this.pause();
            else this.quit();
        } else if (this.screen !== 'MENU') this.enter('MENU');
    }

    quit() {
        this.saveGame();
        this.enter(this.practice ? 'LEVELS' : 'MENU');
    }

    nextRun() {
        this.won = false;
        this.engine.nextRun(this.levels[0]);
        this.enter('PLAY');
    }

    /** After game over the main game starts again from level 1 with no points; practice just repeats its level. */
    retry() { if (this.practice) this.practise(this.engine.level.number); else this.play(1); }

    applyOptions() {
        this.tracker?.mapper.setSpeed(store.get('paddleSpeed', HIGH));
        this.keySpeed = [480, 720, 1000][store.get('paddleSpeed', HIGH)];
        this.engine.paddleSpeed = [1300, 2600, 6000][store.get('paddleAccel', HIGH)];
    }

    cycle(key) {
        store.set(key, (store.get(key, HIGH) + 1) % 3);
        this.applyOptions();
    }

    scores() { return store.get('scores', []); }

    recordScore(score) {
        if (score) store.set('scores', [...this.scores(), score].sort((a, b) => b - a).slice(0, 10));
    }

    /** Milliseconds per level, 0 when not finished yet. */
    bestTime(level) { return store.get('best' + level, 0); }

    recordTime() {
        this.clearNote = '';
        if (this.engine.levelSeconds < 0) return;
        const level = this.engine.level.number, ms = Math.max(1, Math.trunc(this.engine.levelSeconds * 1000)), old = this.bestTime(level);
        this.clearNote = `Time ${tenths(ms)}${!old ? '' : ms < old ? '. New best!' : `. Best ${tenths(old)}`}`;
        if (!old || ms < old) store.set('best' + level, ms);
    }

    /** Launch, fire, or the next step on a finished screen. */
    primaryAction() {
        if (this.screen !== 'PLAY' || this.paused) return;
        const waited = performance.now() - this.stateSince >= 1200;
        if (this.won || this.engine.state === GAME_OVER) {
            if (waited) this.won ? this.nextRun() : this.retry();
        } else if (this.practice && this.engine.state === LEVEL_CLEAR) {
            if (waited) this.nextPractice();
        } else this.engine.action();
    }

    toggleFullscreen() {
        if (document.fullscreenElement) document.exitFullscreen();
        else document.documentElement.requestFullscreen?.().catch(() => {});
    }

    // ------------------------------------------------------------------ hand control

    /** The main page's switch. The webcam is only asked for, and only on, with hand control. */
    async chooseHand(showGuide = true) {
        if (this.handMode) { if (showGuide) this.openGuide(1); return; }
        if (this.asking) return;
        this.asking = true;
        this.menuNote = 'Allow the webcam in your browser to use your hand.';
        try {
            if (!await this.tracker.start()) return;
            this.handMode = true;
            this.menuNote = null;
            this.cameraNote = 'Loading hand control';
            this.hand = null;
            store.set('hand', true);
            if (showGuide && this.screen === 'MENU') this.openGuide(1);
        } catch (e) {
            this.tracker.stop();
            this.menuNote = e.name === 'NotAllowedError' ? 'The webcam was not allowed, so the mouse stays on.'
                : e.name === 'NotReadableError' ? 'Another program is using the webcam.' : 'No webcam found, so the mouse stays on.';
        } finally { this.asking = false; }
    }

    chooseMouse(note = null) {
        this.tracker.stop();
        this.handMode = this.handPlays = this.pinching = false;
        this.hand = null;
        this.menuNote = note;
        store.set('hand', false);
        if (this.pausedByHand) this.pausedByHand = false;       // stay paused, with the normal pause box
    }

    onTrackerError(message) {
        this.chooseMouse(`${message}. The mouse is on.`);
        this.pause();
    }

    openGuide(step) {
        this.guide = step;
        this.guideSince = performance.now();
    }

    onHandFrame(points, f, pinchStarted, pinching) {
        if (!this.handMode) return;
        const now = performance.now();
        this.cameraNote = '';
        this.hand = points;
        this.pinching = pinching;
        if (!points) { this.handBackSince = 0; return; }
        this.handSeen = now;
        if (!this.handBackSince) this.handBackSince = now;
        if (now - this.lastMouse < MOUSE_WINS_MS) return;
        this.handPlays = true;
        this.engine.steerByHand(f);
        if (this.pausedByHand && now - this.handBackSince > HAND_BACK_MS) this.paused = this.pausedByHand = false;
        else if (pinchStarted) this.primaryAction();
        else if (pinching && this.screen === 'PLAY' && !this.paused) this.engine.holdFire();
    }

    // ------------------------------------------------------------------ mouse and keyboard

    listen() {
        const at = e => { this.mouse = { x: e.clientX / this.scale, y: e.clientY / this.scale }; };
        const steering = () => this.screen === 'PLAY' && !this.paused && !this.handPlays;
        addEventListener('resize', () => this.resize());
        addEventListener('pointermove', e => {
            at(e);
            if (!steering() || this.buttonAt()) return;
            if (this.handMode) this.lastMouse = performance.now();
            this.engine.steerByMouse(this.mouseAcross());
        });
        addEventListener('pointerdown', e => {
            this.sounds.unlock();
            at(e);
            if (e.button !== 0) return;
            this.pressed = this.buttonAt();
            if (this.pressed) return;
            this.firing = true;
            this.primaryAction();
        });
        addEventListener('pointerup', e => {
            at(e);
            this.firing = false;
            const b = this.pressed, over = this.buttonAt();
            this.pressed = null;
            if (b && over && over.name === b.name) {
                if (this.soundOn) this.sounds.play(1);
                over.run();
            }
        });
        addEventListener('contextmenu', e => e.preventDefault());
        addEventListener('keydown', e => {
            if (e.ctrlKey || e.metaKey || e.altKey) return;
            const key = e.key.length === 1 ? e.key.toLowerCase() : e.key;
            if ([' ', 'Enter', 'ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(key)) e.preventDefault();
            if (e.repeat) return;
            this.sounds.unlock();
            this.keys.add(key);
            if (key === 'Escape') this.back();
            else if (key === 'p' && this.screen === 'PLAY') this.paused ? this.resume() : this.pause();
            else if (key === 'f') this.toggleFullscreen();
            else if (key === ' ' || key === 'Enter') this.confirmKey();
        });
        addEventListener('keyup', e => this.keys.delete(e.key.length === 1 ? e.key.toLowerCase() : e.key));
        addEventListener('blur', () => { this.keys.clear(); this.firing = false; this.pause(); });
        document.addEventListener('visibilitychange', () => { if (document.hidden) this.pause(); });
        document.addEventListener('fullscreenchange', () => { if (!document.fullscreenElement) this.pause(); });
        addEventListener('pagehide', () => { if (this.screen === 'PLAY') this.saveGame(); });
    }

    /** Space or Enter: the red button, or launch and fire. */
    confirmKey() {
        if (this.guide) this.guide === 1 ? this.openGuide(2) : this.guide = 0;
        else if (this.screen === 'MENU') this.saved() ? this.continueGame() : this.play(this.savedLevel());
        else if (this.screen === 'PLAY' && this.paused) this.resume();
        else this.primaryAction();
    }

    buttonAt() { return this.buttons.find(b => this.mouse.x >= b.x && this.mouse.x < b.x + b.w && this.mouse.y >= b.y && this.mouse.y < b.y + b.h); }

    /** The mouse as a paddle position: 0 = far left, 1 = far right of the field, and a little beyond. */
    mouseAcross() { return ((this.mouse.x - this.fx) / this.fs - LEFT - PADDLE_W / 2) / (FIELD - PADDLE_W); }

    // ------------------------------------------------------------------ frame loop

    resize() {
        const dpr = window.devicePixelRatio || 1, w = Math.max(1, innerWidth), h = Math.max(1, innerHeight);
        this.canvas.width = Math.round(w * dpr);
        this.canvas.height = Math.round(h * dpr);
        this.scale = Math.min(w / 1180, h / 720);
        this.pixels = this.scale * dpr;
        this.w = w / this.scale;
        this.h = h / this.scale;
        this.thumbs.clear();
        this.backdrop = null;
    }

    frame(now) {
        const passed = Math.min(1, Math.max(0, (now - this.last) / 1000)), dt = Math.min(0.05, passed);
        this.last = now;
        this.advance(now, passed, dt);
        const c = this.c;
        c.setTransform(this.pixels, 0, 0, this.pixels, 0, 0);
        c.imageSmoothingQuality = 'high';
        this.buttons = [];
        if (this.screen === 'MENU') this.drawMenu(now);
        else if (this.screen === 'LEVELS') this.drawLevels();
        else if (this.screen === 'OPTIONS') this.drawOptions();
        else if (this.screen === 'SCORES') this.drawScores();
        else this.drawPlay(now);
        const busy = this.screen === 'PLAY' && !this.paused && !this.won && (this.engine.state === PLAYING || this.engine.state === READY);
        this.canvas.style.cursor = this.buttonAt() ? 'pointer' : busy && !this.handPlays ? 'none' : 'default';
    }

    advance(now, passed, dt) {
        if (this.screen === 'MENU') this.advanceDemo(now, dt);
        if (this.screen !== 'PLAY' || this.won) return;
        const e = this.engine;
        if (this.handPlays && !this.paused && e.state === PLAYING && now - this.handSeen > HAND_LOST_MS) this.paused = this.pausedByHand = true;
        if (!this.paused) {
            const dir = (this.keys.has('ArrowRight') || this.keys.has('d') ? 1 : 0) - (this.keys.has('ArrowLeft') || this.keys.has('a') ? 1 : 0);
            if (dir) {
                if (this.handMode) { this.handPlays = false; this.lastMouse = now; }
                e.steerByKeys(dir, this.keySpeed, dt);
            }
            if (this.firing || this.keys.has(' ')) e.holdFire();
            e.addTime(passed);
            e.update(dt);
        }
        const heard = e.takeSounds();
        if (this.soundOn) this.sounds.play(heard);
        if (e.state !== this.lastState) {
            this.lastState = e.state;
            this.stateSince = now;
            if (e.state === GAME_OVER) {
                if (!this.practice) {
                    this.recordScore(e.score);
                    store.set('level', 1);                      // the main page offers level 1 again, not the level that was lost
                }
                this.saveGame();                                // nothing left to continue
            }
            if (e.state === LEVEL_CLEAR) {
                this.recordTime();
                if (!this.practice) store.set('level', e.levelNumber() + 1);
            }
        }
        if (!this.practice && e.state === LEVEL_CLEAR && now - this.stateSince > CLEAR_MS) {
            if (e.level.number === this.levels.length) {
                this.won = true;
                this.stateSince = now;
            } else {
                e.startLevel(this.levels[e.level.number]);
                this.lastState = e.state;
            }
        }
    }

    /** Steers under the lowest ball, a little off centre so the angles vary. It never runs out of lives. */
    advanceDemo(now, dt) {
        const d = this.demo;
        d.lives = 3;
        if (d.state === LEVEL_CLEAR) {
            d.startLevel(this.levels[d.level.number % this.levels.length]);
            this.demoWait = 1.2;
        }
        let low = null;
        for (const b of d.balls) if (!b.stuck && b.vy > 0 && (!low || b.y > low.y)) low = b;
        if (d.aiming()) {
            d.steerTo(0.5 + 0.35 * Math.sin(now / 400));
            if ((this.demoWait -= dt) < 0) { d.action(); this.demoWait = 0.8; }
        } else if (!low) this.demoFalling = null;
        else {
            if (this.demoFalling !== low) {
                this.demoFalling = low;
                this.demoOffset = (Math.random() - 0.5) * 0.8 * d.paddleW;
            }
            const f = (low.x - this.demoOffset - LEFT - d.paddleW / 2) / (FIELD - d.paddleW);
            d.steerTo(d.flip ? 1 - f : f);
            if (d.laser || (d.bullets > 0 && Math.random() < 1 / 60)) d.action();
        }
        d.update(dt);
    }

    // ------------------------------------------------------------------ shared pieces

    button(text, x, y, w, h, face, ink, size, run, lamp = null, name = text) {
        const b = { x, y, w, h, run, name };
        this.buttons.push(b);
        const over = this.mouse.x >= x && this.mouse.x < x + w && this.mouse.y >= y && this.mouse.y < y + h;
        const down = over && this.pressed?.name === name;
        this.pen.plate(x, y, w, h, over ? mix(face, WHITE, .14) : face, down);
        const push = down ? 1.5 : 0, room = w - 20, [big, small] = text.split('\n');
        let mid = y + h / 2 + push;
        if (small) {
            this.pen.text(small, x + w / 2, y + h - 14 + push, 15, ink, PLAIN, 'center', room);
            mid -= 9;
        }
        const lampW = lamp ? 17 : 0, tw = Math.min(room - lampW, this.pen.width(big, size, HEAVY)), tx = x + (w - tw + lampW) / 2;
        if (lamp) this.pen.circle(tx - lampW + 5, mid, 4.5, lamp);
        this.pen.text(big, tx, mid + size * .36, size, ink, HEAVY, 'left', room - lampW);
    }

    /** The metal wall over the whole window, with the striped game field at x, drawn once per layout. */
    room(fieldX, fs) {
        const key = `${fieldX}|${fs}`;
        if (!this.backdrop || this.backdrop.key !== key) {
            const b = document.createElement('canvas');
            b.width = this.canvas.width;
            b.height = this.canvas.height;
            b.key = key;
            const c = b.getContext('2d'), wall = this.images.menu_wall, k = this.w / 900;
            c.scale(this.pixels, this.pixels);
            c.imageSmoothingQuality = 'high';
            c.drawImage(wall, 46, 60, 900, this.h / k, 0, 0, this.w, this.h);
            if (fieldX !== null) {
                const fw = FIELD_W * fs;
                for (const [from, to] of [[fieldX, fieldX - 26], [fieldX + fw, fieldX + fw + 26]]) {
                    const g = c.createLinearGradient(from, 0, to, 0);
                    g.addColorStop(0, 'rgba(0,0,0,.4)');
                    g.addColorStop(1, 'rgba(0,0,0,0)');
                    c.fillStyle = g;
                    c.fillRect(Math.min(from, to), 0, 26, this.h);
                }
                c.drawImage(wall, fieldX, 0, fw, fw * WALL_ASPECT);
            }
            this.backdrop = b;
        }
        this.c.save();
        this.c.setTransform(1, 0, 0, 1, 0, 0);
        this.c.drawImage(this.backdrop, 0, 0);
        this.c.restore();
    }

    inField(engine, shake) {
        const c = this.c;
        c.save();
        c.translate(this.fx, 0);
        c.scale(this.fs, this.fs);
        c.beginPath();
        c.rect(0, 0, FIELD_W, FIELD_H);
        c.clip();
        if (shake && engine.blasts.length) {
            const k = 9 * (1 - engine.blasts[0].age / 0.36);
            c.translate((Math.random() * 2 - 1) * k, (Math.random() * 2 - 1) * k);
        }
        this.drawGame(engine);
        c.restore();
    }

    drawWall(c, level, cells, drop) {
        for (let r = 0; r < ROWS; r++)
            for (let k = 0; k < COLS; k++) {
                const v = cells[r][k];
                if (v) c.drawImage(v === STEEL ? this.images.brick_s : this.red[v], CELL_X + k * PITCH_X, CELL_Y + r * PITCH_Y + level.yOffset + drop, BRICK_W, BRICK_H);
            }
    }

    drawGame(e) {
        const c = this.c, pen = this.pen;
        this.drawWall(c, e.level, e.cells, e.wallDrop);
        for (const z of e.shots) if (z.gun) pen.rect(z.x - 4, e.shotY(z) - 8, 8, 16, INK); else pen.rect(z.x - 2, e.shotY(z) - 14, 4, 28, '#ff2020');
        for (const z of e.blasts) {
            c.globalAlpha = Math.max(0, .9 * (1 - z.age / 0.36));
            pen.circle(z.x, z.y, 40 + z.age * 300, '#ff9800');
            c.globalAlpha = 1;
        }
        for (const k of e.capsules) {
            const y = e.capsuleY(k);
            c.fillStyle = POWERS[k.power].color;
            c.beginPath();
            c.roundRect(k.x - 34, y - 13, 68, 26, 13);
            c.fill();
            pen.text(k.power, k.x, y + 6, 17, WHITE, HEAVY, 'center', 62);
        }
        c.save();
        c.beginPath();
        c.rect(LEFT - 6, 0, RIGHT - LEFT + 12, FIELD_H);
        c.clip();
        for (const side of e.wrap ? [-1, 0, 1] : [0]) {         // Wrap shows the same paddle on both edges
            const x = e.paddleX + side * FIELD, k = e.paddleW / PADDLE_W;
            if (e.laser) for (const g of [-34, 34]) pen.rect(x + g - 4, 628, 8, 16, RED);
            else if (e.bullets > 0) pen.rect(x - 6, 626, 12, 18, INK);
            c.drawImage(this.images.paddle, x - 70 * k, 638, 140 * k, 36);
        }
        c.restore();
        if (e.aiming()) {
            const b = e.balls[0], a = e.aimAngle(), dx = Math.sin(a), dy = -Math.cos(a);
            this.line('#35507a', 2.5, b.x + dx * 11, b.y + dy * 11, b.x + dx * 62, b.y + dy * 62);
        }
        for (const b of e.balls) {
            const [x, y] = e.ballAt(b);
            if (e.bomb) pen.circle(x, y, 13, '#ff6d00');
            c.drawImage(this.images.ball, x - 9.5, y - 9.5, 19, 19);
        }
    }

    line(color, width, x1, y1, x2, y2) {
        const c = this.c;
        c.strokeStyle = color;
        c.lineWidth = width;
        c.beginPath();
        c.moveTo(x1, y1);
        c.lineTo(x2, y2);
        c.stroke();
    }

    // ------------------------------------------------------------------ main page

    drawMenu(now) {
        const col = 400, gap = 40, age = now - this.stateSince, pen = this.pen;
        this.fs = Math.min(this.h / FIELD_H, (this.w - col - gap - 36) / FIELD_W);
        const fw = FIELD_W * this.fs;
        this.fx = (this.w - fw - gap - col) / 2;
        this.room(this.fx, this.fs);
        if (this.h > FIELD_H * this.fs + 6) this.pen.rect(this.fx + 27 * this.fs, FIELD_H * this.fs, 609 * this.fs, 4, RED);
        this.inField(this.demo, false);

        const x = this.fx + fw + gap, mid = x + col / 2, g = 12, game = this.saved();
        let y = Math.max(0, (this.h - 560) / 2);
        this.drawTitle(x, y + 96, col, age);
        const warn = this.menuNote || this.confirmNew;
        const how = this.menuNote ?? (this.confirmNew ? `Ends your level ${game[0]} game. Click New game again.`
            : this.handMode ? 'Move your hand to steer. Pinch to launch.' : 'Move the mouse to steer. Click to launch.');
        pen.text(how, mid, y + 136, 18, warn ? RED : NOTE, PLAIN, 'center', col);

        y += 164;
        const r0 = this.rise(age, 0), r1 = this.rise(age, 1), r2 = this.rise(age, 2), third = (col - 2 * g) / 3, half = (col - g) / 2;
        const mw = game || this.savedLevel() > 1 ? col - 132 - g : col;
        if (game) this.button(`CONTINUE\nLevel ${game[0]}, ${game[1]} points`, x, y + r0, mw, 76, PLAY_RED, WHITE, 25, () => this.continueGame());
        else this.button(`PLAY LEVEL ${this.savedLevel()}`, x, y + r0, mw, 76, PLAY_RED, WHITE, 25, () => this.play(this.savedLevel()));
        this.shine(x, y + r0, mw, 76, age);
        if (mw < col) this.button('New game', x + mw + g, y + r0, 132, 76, STEEL_FACE, INK, 18, () => this.newGame());
        y += 76 + g;
        this.button('Levels', x, y + r1, third, 56, STEEL_FACE, INK, 18, () => this.enter('LEVELS'));
        this.button('Options', x + third + g, y + r1, third, 56, STEEL_FACE, INK, 18, () => this.enter('OPTIONS'));
        this.button('Scores', x + 2 * (third + g), y + r1, third, 56, STEEL_FACE, INK, 18, () => this.enter('SCORES'));
        y += 56 + g;
        const on = this.handMode;
        this.button('Mouse and keys', x, y + r2, half, 56, on ? STEEL_FACE : DARK, on ? INK : WHITE, 17, () => { if (on) this.chooseMouse(); }, on ? LAMP_OFF : LAMP_ON);
        this.button('Hand motion', x + half + g, y + r2, half, 56, on ? DARK : STEEL_FACE, on ? WHITE : INK, 17, () => this.chooseHand(), on ? LAMP_ON : LAMP_OFF);
        y += 56 + g;
        this.button(document.fullscreenElement ? 'Exit full screen' : 'Full screen', x, y + r2, col, 48, STEEL_FACE, INK, 16, () => this.toggleFullscreen(), null, 'full');
        if (on) pen.text('Click Hand motion again to see the guide.', mid, y + r2 + 78, 15, NOTE, PLAIN, 'center', col);
        if (this.guide) this.drawGuide(now);
    }

    /** How far below its place a row still is while the page builds up. */
    rise(age, row) {
        const t = Math.max(0, Math.min(1, (age - 250 - row * 90) / 380));
        return (1 - t) ** 3 * 420;
    }

    /** The letters drop in and bounce once; after that a small wave runs through them every few seconds. */
    drawTitle(x, base, width, age) {
        const t = 'BRICK BREAKER', size = 44 * Math.min(1, width / this.pen.width(t, 44, HEAVY));
        x += (width - this.pen.width(t, size, HEAVY)) / 2;
        [...t].forEach((ch, i) => {
            const fall = Math.max(0, Math.min(1, (age - i * 45) / 420));
            let y = base;
            if (fall < 1) y -= fall < .7 ? (1 - fall * fall / .49) * 300 : Math.sin((fall - .7) / .3 * Math.PI) * 16;
            else {
                const wave = (age % 5000 - 3500 - i * 55) / 260;
                if (wave > 0 && wave < 1) y -= Math.sin(wave * Math.PI) * 9;
            }
            if (fall > 0) {
                this.pen.text(ch, x, y + 3, size, i < 5 ? '#7a0000' : '#8f98a1', HEAVY);
                this.pen.text(ch, x, y, size, i < 5 ? '#e01212' : INK, HEAVY);
            }
            x += this.pen.width(ch, size, HEAVY);
        });
    }

    /** A glint that crosses the play button every few seconds. */
    shine(x, y, w, h, age) {
        const t = (age % 3200 - 1400) / 700, c = this.c, at = x - 60 + t * (w + 90);
        if (t <= 0 || t >= 1) return;
        c.save();
        c.beginPath();
        c.rect(x + 4, y + 4, w - 8, h - 8);
        c.clip();
        this.pen.poly('rgba(255,255,255,.22)', at + 26, y, at + 54, y, at + 28, y + h, at, y + h);
        c.restore();
    }

    // ------------------------------------------------------------------ hand guide

    drawGuide(now) {
        this.buttons = [];                                      // the page behind it is asleep
        const pen = this.pen, c = this.c, w = 460, h = 570, x = (this.w - w) / 2, y = (this.h - h) / 2, t = now - this.guideSince, mid = x + w / 2;
        pen.rect(0, 0, this.w, this.h, 'rgba(16,18,22,.69)');
        pen.plate(x, y, w, h, PALE);
        pen.plate(x + 18, y + 18, w - 36, 52, DARK);
        pen.text('HAND CONTROLS', mid, y + 52, 23, WHITE, HEAVY, 'center');
        const sx = x + 18, sy = y + 84, sw = w - 36, sh = 270;
        c.save();
        c.beginPath();
        c.rect(sx, sy, sw, sh);
        c.clip();
        c.drawImage(this.images.menu_wall, 60, 60, 870, 870 * sh / sw, sx, sy, sw, sh);
        if (this.guide === 1) this.moveScene(sx, sy, sw, sh, t / 1000); else this.pinchScene(sx, sy, sw, sh, t % 2600 / 1000);
        c.restore();
        c.strokeStyle = INK;
        c.lineWidth = 3;
        c.strokeRect(sx, sy, sw, sh);

        const ty = sy + sh, first = this.guide === 1;
        pen.text(`STEP ${this.guide} OF 2`, mid, ty + 30, 15, RED, HEAVY, 'center');
        pen.text(first ? 'Move to control the paddle' : 'Pinch to trigger actions', mid, ty + 62, 24, INK, HEAVY, 'center', sw);
        pen.text(first ? 'Keep your thumb and finger apart,' : 'Touch your thumb and finger together to', mid, ty + 90, 17, NOTE, PLAIN, 'center', sw);
        pen.text(first ? 'then slide your hand left and right.' : 'launch the ball or fire the Laser and Gun.', mid, ty + 112, 17, NOTE, PLAIN, 'center', sw);
        const by = y + h - 74, half = (sw - 12) / 2;
        this.button(first ? 'Skip' : 'Back', sx, by, half, 56, STEEL_FACE, INK, 19, () => first ? this.guide = 0 : this.openGuide(1));
        this.button(first ? 'Next' : 'Got it', sx + half + 12, by, half, 56, PLAY_RED, WHITE, 19, () => first ? this.openGuide(2) : this.guide = 0);
    }

    /** Step 1: the open hand swings left and right and the paddle goes with it. */
    moveScene(x, y, w, h, s) {
        const swing = Math.sin(s * 2.1), way = Math.cos(s * 2.1), hw = 216, cx = x + w / 2 + swing * (w / 2 - 88), img = this.images.hand_open;
        this.arrow(x + 16, y + 203, -1, way < -.15);
        this.arrow(x + w - 16, y + 203, 1, way > .15);
        this.c.drawImage(img, cx - hw / 2, y + 10, hw, hw * img.height / img.width);
        this.c.drawImage(this.images.paddle, cx - 60, y + h - 41, 120, 31);
    }

    /** Step 2: the fingers close, the ball launches and cracks the brick. */
    pinchScene(x, y, w, h, s) {
        const c = this.c, px = x + 84, floor = y + h - 10, hw = 226, hx = x + w - hw + 6, hy = y + 44, pinched = s > .9 && s < 1.75, hit = 1.45;
        const start = floor - 40, top = y + 16 + 44 + 9;
        const f = s < .9 ? 0 : s < hit ? (s - .9) / (hit - .9) : s < 2 ? 1 - (s - hit) / .55 : 0;
        c.drawImage(this.red[s > hit && s < 2.45 ? 3 : 4], px - 48, y + 16, 96, 44);
        c.drawImage(this.images.paddle, px - 60, floor - 31, 120, 31);
        c.drawImage(this.images.ball, px - 9, start + (top - start) * f - 9, 18, 18);
        const img = pinched ? this.images.hand_pinch : this.images.hand_open;
        c.drawImage(img, hx, hy, hw, hw * img.height / img.width);
        if (!pinched) return;
        const r1 = 12 + 17 * Math.min(1, (s - .9) / .18), tx = hx + hw * .075, ty = hy + hw * .312;   // sparks around the fingertips
        for (let i = 0; i < 5; i++) {
            const a = Math.PI + (i - 2) * .5, cs = Math.cos(a), sn = Math.sin(a);
            this.line(RED, 4.5, tx + cs * 12, ty + sn * 12, tx + cs * r1, ty + sn * r1);
        }
    }

    arrow(tip, y, dir, on) {
        const a = 17, d = dir * a;
        this.pen.poly(on ? RED : 'rgba(50,58,66,.35)', tip, y, tip - d, y - a * .8, tip - d, y - a * .3, tip - d * 2.1, y - a * .3,
            tip - d * 2.1, y + a * .3, tip - d, y + a * .3, tip - d, y + a * .8);
    }

    // ------------------------------------------------------------------ levels, options, scores

    /** Title and back button of the simple pages. @return where the content starts */
    header(title, sub) {
        this.room(null, 0);
        this.button('Back', 28, 22, 120, 52, STEEL_FACE, INK, 18, () => this.enter('MENU'));
        this.pen.text(title, this.w / 2, sub ? 48 : 60, 30, INK, HEAVY, 'center');
        if (sub) this.pen.text(sub, this.w / 2, 74, 17, NOTE, PLAIN, 'center');
        return 100;
    }

    drawLevels() {
        const top = this.header('PRACTICE LEVELS', 'Your main game stays saved.'), cols = 9, rows = Math.ceil(this.levels.length / cols);
        const cw = (this.w - 56) / cols, ch = (this.h - top - 8) / rows, pic = Math.min(cw - 14, (ch - 32) * FIELD_W / FIELD_H), ph = pic * FIELD_H / FIELD_W;
        const left = (this.w - cols * cw) / 2;
        this.levels.forEach((level, i) => {
            const x = left + (i % cols) * cw + (cw - pic) / 2, y = top + Math.trunc(i / cols) * ch, b = { x, y, w: pic, h: ph + 26, name: 'level' + (i + 1), run: () => this.practise(i + 1) };
            const over = this.mouse.x >= x && this.mouse.x < x + pic && this.mouse.y >= y && this.mouse.y < y + b.h;
            this.pen.rect(x + 2, y + 3, pic, ph, 'rgba(0,0,0,.3)');
            this.c.drawImage(this.thumb(level, pic), x, y, pic, ph);
            if (over) { this.c.strokeStyle = PLAY_RED; this.c.lineWidth = 3; this.c.strokeRect(x, y, pic, ph); }
            this.pen.text(String(i + 1), x + pic / 2, y + ph + 20, 16, over ? PLAY_RED : INK, HEAVY, 'center');
            this.buttons.push(b);
        });
    }

    /** A level picture, drawn once at the size it is shown. */
    thumb(level, width) {
        let t = this.thumbs.get(level.number);
        if (!t) {
            t = document.createElement('canvas');
            t.width = Math.ceil(width * this.pixels);
            t.height = Math.ceil(t.width * FIELD_H / FIELD_W);
            const c = t.getContext('2d');
            c.imageSmoothingQuality = 'high';
            c.scale(t.width / FIELD_W, t.width / FIELD_W);
            c.drawImage(this.images.field, 0, 0, FIELD_W, FIELD_H);
            this.drawWall(c, level, level.cells, 0);
            this.thumbs.set(level.number, t);
        }
        return t;
    }

    drawOptions() {
        let y = this.header('OPTIONS') + 20;
        const w = 680, x = (this.w - w) / 2;
        const row = (name, help, value, run) => {
            const h = help ? 96 : 80;
            this.pen.plate(x, y, w, h, PALE);
            this.pen.text(name, x + 26, y + (help ? 42 : 48), 21, INK, HEAVY);
            if (help) this.pen.text(help, x + 26, y + 70, 16, NOTE, PLAIN, 'left', w - 210);
            this.button(value, x + w - 156, y + (h - 52) / 2, 130, 52, STEEL_FACE, INK, 19, run, null, name);
            y += h + 18;
        };
        row('Paddle speed', 'How far the paddle goes with the arrow keys or your hand.', THREE[store.get('paddleSpeed', HIGH)], () => this.cycle('paddleSpeed'));
        row('Paddle acceleration', 'How quickly the paddle catches up with you.', THREE[store.get('paddleAccel', HIGH)], () => this.cycle('paddleAccel'));
        row('Sounds', '', this.soundOn ? 'On' : 'Off', () => { this.soundOn = !this.soundOn; store.set('sound', this.soundOn); });
    }

    drawScores() {
        let y = this.header('SCORES');
        const pen = this.pen, mid = this.w / 2, on = this.timesTab;
        this.button('Points', mid - 216, y, 210, 50, on ? STEEL_FACE : DARK, on ? INK : WHITE, 18, () => { this.timesTab = false; });
        this.button('Best times', mid + 6, y, 210, 50, on ? DARK : STEEL_FACE, on ? WHITE : INK, 18, () => { this.timesTab = true; });
        y += 72;
        if (on) {
            const cols = 4, rows = 9, w = Math.min(this.w - 80, 1180), x0 = (this.w - w) / 2, rh = Math.min(54, (this.h - y - 46) / rows), cw = w / cols;
            pen.plate(x0, y, w, rh * rows + 22, PALE);
            this.levels.forEach((_, i) => {
                const x = x0 + Math.trunc(i / rows) * cw + 22, ry = y + 11 + (i % rows) * rh, ms = this.bestTime(i + 1);
                if (i % rows % 2 === 0) pen.rect(x - 8, ry, cw - 28, rh, 'rgba(255,255,255,.45)');
                pen.text(`Level ${i + 1}`, x, ry + rh * .66, 17, NOTE);
                pen.text(ms ? tenths(ms) : '-', x + cw - 44, ry + rh * .66, 17, ms ? INK : MUTED, HEAVY, 'right');
            });
            return;
        }
        const all = this.scores(), h = Math.max(120, all.length * 48 + 28);
        pen.plate(mid - 216, y, 432, h, PALE);
        if (!all.length) pen.text('No scores yet. Finish a game first.', mid, y + 66, 18, NOTE, PLAIN, 'center');
        all.forEach((s, i) => {
            pen.text(`${i + 1}.`, mid - 180, y + 48 + i * 48, 20, NOTE);
            pen.text(String(s), mid + 180, y + 48 + i * 48, 24, INK, HEAVY, 'right');
        });
    }

    // ------------------------------------------------------------------ play

    drawPlay(now) {
        const e = this.engine, pen = this.pen, c = this.c;
        this.fs = Math.min(this.h / FIELD_H, (this.w - 2 * 232) / FIELD_W);
        const fw = FIELD_W * this.fs, side = (this.w - fw) / 2, cw = Math.min(side - 40, 310);
        this.fx = side;
        this.room(this.fx, this.fs);
        if (this.h > FIELD_H * this.fs + 6) pen.rect(this.fx + 27 * this.fs, FIELD_H * this.fs, 609 * this.fs, 4, RED);   // tall window: where the field ends
        this.inField(e, !this.paused);

        // left: score, level, power-up, lives and time
        const x = side - 22 - cw, n = e.levelNumber(), g = 14;
        let y = 26;
        pen.number('SCORE', String(e.score).padStart(5, '0'), x, y, cw, 112, true);
        y += 112 + g;
        pen.number(this.practice ? 'PRACTICE' : e.run > 1 ? `LEVEL, RUN ${e.run}` : 'LEVEL', String(n).padStart(2, '0'), x, y, cw, 112, false);
        y += 112 + g;
        const [name, detail] = power(e);
        pen.plate(x, y, cw, 88, STEEL_FACE);
        pen.text(name ?? 'NO POWER-UP', x + cw / 2, y + (name ? 40 : 52), name ? 24 : 19, name ? '#b00d0d' : MUTED, HEAVY, 'center', cw - 24);
        if (name) pen.text(detail, x + cw / 2, y + 66, 17, INK, PLAIN, 'center', cw - 24);
        y += 88 + g;
        pen.plate(x, y, cw, 104, DARK);
        const shown = Math.min(e.lives, 5);
        for (let i = 0; i < shown; i++) c.drawImage(this.images.ball, x + 16 + i * 30, y + 18, 24, 24);
        if (e.lives > shown) pen.text(`+${e.lives - shown}`, x + 18 + shown * 30, y + 37, 17, WHITE, HEAVY);
        pen.text('TIME', x + 16, y + 80, 14, '#9fb0be', HEAVY);
        pen.text(clock(e.playSeconds), x + cw - 16, y + 83, 24, WHITE, HEAVY, 'right');
        y += 104 + 22;
        const bw = (cw - 12) / 3, bh = bw * 36 / 79;            // a little pile of bricks in the corner
        [4, 3, 2, 1, STEEL, 4].forEach((v, i) => {
            const by = this.h - 24 - bh - (i < 3 ? bh + 6 : 0);
            if (this.h - 24 - 2 * bh > y) c.drawImage(v === STEEL ? this.images.brick_s : this.red[v], x + (i % 3) * (bw + 6), by, bw, bh);
        });

        // right: buttons, then the webcam or the controls
        const rx = side + fw + 22, half = (cw - 10) / 2, over = this.won || e.state === GAME_OVER;
        if (!this.paused && !over) this.button('Pause', rx, 26, half, 50, DARK, WHITE, 16, () => this.pause());
        this.button(document.fullscreenElement ? 'Window' : 'Full screen', rx + half + 10, 26, half, 50, STEEL_FACE, INK, 16, () => this.toggleFullscreen(), null, 'full');
        if (this.handMode) this.drawCamera(rx, 26 + 50 + g, cw);
        else this.drawKeys(rx, 26 + 50 + g, cw);

        if (this.won) this.overlay('ALL 34 LEVELS DONE', `Score ${e.score}. The ball gets faster now.`, `Go to level ${n + 1}`, () => this.nextRun(), 'Menu');
        else if (e.state === GAME_OVER) this.overlay('GAME OVER', `Score ${e.score}. ${this.handMode ? 'Pinch or click' : 'Click or press Space'} to retry.`,
            this.practice ? `Try level ${e.level.number} again` : 'Start again from level 1', () => this.retry(), this.practice ? 'Levels' : 'Menu');
        else if (this.pausedByHand) this.overlay('HAND LOST', 'Show your hand to carry on.', 'Continue with the mouse', () => {
            this.handPlays = false;
            this.lastMouse = now;
            this.resume();
        }, this.practice ? 'Levels' : 'Menu');
        else if (this.paused) this.overlay('PAUSED', `${this.practice ? 'Practice, level' : 'Level'} ${n}, time ${clock(e.playSeconds)}`, 'Resume', () => this.resume(), this.practice ? 'Levels' : 'Menu');
        else if (e.state === LEVEL_CLEAR) {
            if (this.practice) this.overlay('LEVEL CLEAR', this.clearNote, `Level ${e.level.number % this.levels.length + 1}`, () => this.nextPractice(), 'Levels');
            else this.overlay('LEVEL CLEAR', this.clearNote);
        }
    }

    hint() {
        const e = this.engine, pinch = this.handMode;
        if (pinch && !this.cameraNote && !this.hand) return 'No hand in view';
        if (e.aiming()) return pinch ? 'Pinch to launch' : 'Click to launch';
        if (e.laser) return pinch ? 'Pinch and hold to fire' : 'Hold to fire';
        if (e.bullets > 0) return pinch ? 'Pinch to fire' : 'Click to fire';
        return null;
    }

    drawKeys(x, y, w) {
        const pen = this.pen, rows = [['MOVE', 'Mouse or arrow keys'], ['LAUNCH AND FIRE', 'Click or Space'], ['PAUSE', 'P or Esc']];
        pen.plate(x, y, w, 214, STEEL_FACE);
        rows.forEach(([name, keys], i) => {
            pen.text(name, x + 18, y + 34 + i * 62, 13, '#4a535c', HEAVY);
            pen.text(keys, x + 18, y + 58 + i * 62, 18, INK, PLAIN, 'left', w - 36);
        });
        this.drawHint(x, y + 228, w);
    }

    drawHint(x, y, w) {
        const hint = this.hint();
        if (!hint) return;
        this.pen.plate(x, y, w, 56, DARK);
        this.pen.text(hint, x + w / 2, y + 35, 18, '#ffd35c', HEAVY, 'center', w - 24);
    }

    drawCamera(x, y, w) {
        const h = w * 3 / 4, c = this.c, pen = this.pen, v = this.tracker.video;
        pen.plate(x, y, w, h, DARK);
        const ix = x + 4, iy = y + 4, iw = w - 8, ih = h - 8;
        c.save();
        c.beginPath();
        c.rect(ix, iy, iw, ih);
        c.clip();
        if (v.readyState >= 2) {
            const k = Math.max(iw / v.videoWidth, ih / v.videoHeight), pw = v.videoWidth * k, ph = v.videoHeight * k, px = ix + (iw - pw) / 2, py = iy + (ih - ph) / 2;
            c.save();
            c.translate(px + pw, py);
            c.scale(-1, 1);                                     // like a mirror
            c.drawImage(v, 0, 0, pw, ph);
            c.restore();
            if (this.hand) for (const [a, b] of BONES)
                this.line(this.pinching ? '#ffc400' : BLUE, 3, px + this.hand[a][0] * pw, py + this.hand[a][1] * ph, px + this.hand[b][0] * pw, py + this.hand[b][1] * ph);
        }
        if (this.cameraNote) {
            pen.rect(ix, iy + ih - 34, iw, 34, 'rgba(0,0,0,.7)');
            pen.text(this.cameraNote, x + w / 2, iy + ih - 12, 15, WHITE, PLAIN, 'center', iw - 12);
        }
        c.restore();
        this.drawHint(x, y + h + 14, w);
    }

    overlay(title, sub, first = null, run = null, second = null) {
        const w = 380, h = first ? 268 : 122, x = this.fx + FIELD_W * this.fs / 2 - w / 2, y = FIELD_H * this.fs / 2 - h / 2, mid = x + w / 2, pen = this.pen;
        pen.plate(x, y, w, h, PALE);
        pen.text(title, mid, y + 54, 30, INK, HEAVY, 'center', w - 40);
        pen.text(sub, mid, y + 86, 17, NOTE, PLAIN, 'center', w - 40);
        if (!first) return;
        this.button(first, x + 26, y + 110, w - 52, 60, PLAY_RED, WHITE, 20, run, null, 'first');
        this.button(second, x + 26, y + 184, w - 52, 56, STEEL_FACE, INK, 19, () => this.quit(), null, 'second');
    }
}

const tenths = ms => `${clock(ms / 1000)}.${Math.trunc(ms / 100) % 10}`;

/** The active power-up's name and what it does right now. */
function power(e) {
    if (e.laser) return ['LASER', 'No limit'];
    if (e.bullets > 0) return ['GUN', `${e.bullets} bullet${e.bullets === 1 ? '' : 's'} left`];
    if (e.longPaddle) return ['LONG', 'Wide paddle'];
    if (e.catching) return ['CATCH', 'No limit'];
    if (e.bomb) return ['BOMB', 'Next hit explodes'];
    if (e.wrap) return e.flip ? ['WRAP + FLIP', 'Edges open, reversed'] : ['WRAP', 'Edges open'];
    if (e.flip) return ['FLIP', 'Paddle reversed'];
    if (e.slowLeft > 0) return ['SLOW', `${Math.ceil(e.slowLeft)} s left`];
    return [null, ''];
}
