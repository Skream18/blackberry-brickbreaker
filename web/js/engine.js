/**
 * All game rules. A line-by-line port of the phone app's GameEngine.java, checked against it move by move.
 * Change a rule in both places. Only steerByMouse and steerByKeys exist here alone.
 * Units are pixels of the level pictures.
 */
export const ROWS = 11, COLS = 7, STEEL = 9;
export const LEFT = 27, RIGHT = 635, TOP = 26, BOTTOM = 674, FIELD = RIGHT - LEFT;
export const CELL_X = 32, CELL_Y = 29, PITCH_X = 87, PITCH_Y = 42, BRICK_W = 79, BRICK_H = 36;
export const BALL_R = 8.5, PADDLE_TOP = 641, PADDLE_W = 133;
export const MAX_SCORE = 999999990, BEAMS_PER_STAGE = 4, DESCEND_AFTER = 50, DESCEND_EVERY = 4;
export const SLOW_BALL = 340, FAST_BALL = 500, CAPSULE_SLOW_BALL = 250;

const CAPSULE_POINTS = 50, GUN_POINTS = 50, BALL_POINTS = 10, LASER_POINTS = 5, BOMB_POINTS = 5;
const STEP = 1 / 240, BEAM_SIDE = 34;
const CAPSULE_SPEED = 130, SHOT_SPEED = 700, LASER_PAUSE = 0.25;
const SLOW_SECONDS = 20, DROP_SPEED = 40, WALL_CLEARANCE = 75;
const MAX_AIM = 1.05, DEFAULT_AIM = 0.18, TRAPPED_AFTER = 4, SEALED_HELP_EVERY = 10;
const NUDGE = 0.12, BALL_CHANGE = 400, MIN_RISE = 0.2;
const HAND_SLACK = 0.012, FINGER_SLACK = 0.002, HAND_GAIN = 2.5, FINGER_GAIN = 1.5;
const FULL_SAVE = 10 + ROWS * COLS;

export const READY = 'READY', PLAYING = 'PLAYING', LEVEL_CLEAR = 'LEVEL_CLEAR', GAME_OVER = 'GAME_OVER';
export const SOUNDS = ['bounce', 'brick', 'laser', 'boom', 'capsule', 'life', 'lose'];
const [BOUNCE, BRICK, LASER, BOOM, CAPSULE, LIFE, LOSE] = SOUNDS.map((_, i) => i);

/** Drop chances in percent; they add up to 100. The order matters for draw(). */
export const POWERS = {
    LIFE: { chance: 3, color: '#AD1457' }, MULTI: { chance: 8, color: '#00707C' }, CATCH: { chance: 14, color: '#1565C0' },
    LASER: { chance: 10, color: '#C62828' }, GUN: { chance: 5, color: '#37474F' }, LONG: { chance: 14, color: '#2E7D32' },
    SLOW: { chance: 13, color: '#6A1B9A' }, BOMB: { chance: 9, color: '#212121' }, WRAP: { chance: 12, color: '#8D4B00' },
    FLIP: { chance: 12, color: '#5D4037' },
};

export function drawPower(random) {
    let n = Math.floor(random() * 100);
    for (const name in POWERS) if ((n -= POWERS[name].chance) < 0) return name;
    throw new Error('chances must add up to 100');
}

const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));
const grid = v => Array.from({ length: ROWS }, () => new Array(COLS).fill(v));

/** Turns one entry of levels.json into a level. Cells: 0 empty, 1-4 hits left, STEEL. */
export function makeLevel({ level, yOffset, grid: rows, capsules }) {
    const cells = rows.map(row => [...row].map(ch => ch === '.' ? 0 : ch === 'S' ? STEEL : +ch));
    const capsule = grid(false);
    for (const [r, c] of capsules) capsule[r][c] = true;
    return { number: level, yOffset, cells, capsule, capsuleCount: capsules.length };
}

/** x1, x1.35, then +0.1 a run, up to x2.25. */
export const runSpeed = run => run <= 1 ? 1 : Math.min(2.25, 1.35 + 0.1 * (run - 2));

/** 65 -> "1:05", 3665 -> "1:01:05" */
export function clock(seconds) {
    const t = Math.trunc(seconds), two = v => String(v).padStart(2, '0');
    return t < 3600 ? `${Math.trunc(t / 60)}:${two(t % 60)}` : `${Math.trunc(t / 3600)}:${two(Math.trunc(t / 60) % 60)}:${two(t % 60)}`;
}

/** The numbers of a saved game (level, score, lives, ...) or null. */
export function parseSave(text) {
    if (typeof text !== 'string') return null;
    const part = text.split(','), n = part.length;
    if (n !== 3 && n !== 4 && (n < FULL_SAVE || n > FULL_SAVE + 2)) return null;
    if (!part.every(p => /^-?\d+$/.test(p))) return null;
    const v = part.map(Number);
    return v[0] >= 1 && v[2] >= 1 ? v : null;
}

export class GameEngine {
    constructor(random = Math.random) {
        this.random = random;
        this.level = null;
        this.cells = grid(0);
        this.beams = grid(0);
        this.balls = [];
        this.capsules = [];
        this.shots = [];
        this.blasts = [];
        this.state = READY;
        this.paddleX = (LEFT + RIGHT) / 2;
        this.paddleW = PADDLE_W;
        this.paddleSpeed = 2600;
        this.score = 0;
        this.lives = 3;
        this.run = 1;
        this.playSeconds = this.levelSeconds = 0;
        this.slowLeft = this.wallDrop = this.wallGoal = this.levelHits = this.cycleHits = 0;
        this.want = 0.5 + DEFAULT_AIM / MAX_AIM / 2;
        this.debt = this.sealedFor = this.laserWait = 0;
        this.synced = true;
        this.slack = HAND_SLACK;
        this.gain = HAND_GAIN;
        this.goal = this.handAt = 0;
        this.sounds = 0;
        this.clearPowers();
    }

    sound(s) { this.sounds |= 1 << s; }

    /** The sounds since the last call, one bit per entry of SOUNDS. */
    takeSounds() {
        const out = this.sounds;
        this.sounds = 0;
        return out;
    }

    addTime(seconds) {
        if (this.state === GAME_OVER || this.state === LEVEL_CLEAR) return;
        this.playSeconds += seconds;
        if (this.levelSeconds >= 0) this.levelSeconds += seconds;
    }

    newGame(first, run = 1) {
        this.score = 0;
        this.lives = 3;
        this.run = run;
        this.playSeconds = 0;
        this.startLevel(first);
    }

    /** All 34 done: start over with the score and lives kept. */
    nextRun(first) {
        this.run++;
        this.startLevel(first);
    }

    /** 1 to 34 on the first run, 35 to 68 on the second, and so on. */
    levelNumber() { return (this.run - 1) * 34 + this.level.number; }

    addPoints(n) { this.score = Math.min(MAX_SCORE, this.score + n); }

    startLevel(level) {
        this.level = level;
        this.beams = grid(0);
        this.cells = level.cells.map(row => [...row]);
        this.blasts = [];
        this.sealedFor = this.wallDrop = this.wallGoal = 0;
        this.levelSeconds = 0;
        this.levelHits = 0;
        this.dropWait = 0;
        this.serve();
    }

    // ------------------------------------------------------------------ saved game

    /** The game as text, in the phone app's format. null once the game is over. */
    save() {
        if (!this.level || this.state === GAME_OVER) return null;
        if (this.state === LEVEL_CLEAR) return [this.levelNumber() + 1, this.score, this.lives, Math.trunc(this.playSeconds)].join();
        let flags = 0;
        [this.laser, this.longPaddle, this.catching, this.bomb, this.wrap, this.flip].forEach((on, i) => { if (on) flags |= 1 << i; });
        return [this.levelNumber(), this.score, this.lives, Math.round(this.wallDrop), this.levelHits, this.cycleHits, flags, this.bullets, 0,
            Math.round(this.slowLeft), ...this.cells.flat(), Math.trunc(this.playSeconds),
            this.levelSeconds < 0 ? -1 : Math.trunc(this.levelSeconds * 1000)].join();
    }

    /** @return false, with nothing changed, when the text is not a saved game */
    restore(text, levels) {
        const v = parseSave(text);
        if (!v) return false;
        this.newGame(levels[(v[0] - 1) % levels.length], Math.trunc((v[0] - 1) / levels.length) + 1);
        this.score = v[1];
        this.lives = v[2];
        if (v.length <= 4) {
            if (v.length === 4) this.playSeconds = v[3];
            return true;
        }
        if (v.length > FULL_SAVE) this.playSeconds = v[FULL_SAVE];
        this.levelSeconds = v.length > FULL_SAVE + 1 && v[FULL_SAVE + 1] >= 0 ? v[FULL_SAVE + 1] / 1000 : -1;
        this.wallDrop = this.wallGoal = v[3];
        this.levelHits = v[4];
        this.cycleHits = v[5];
        [this.laser, this.longPaddle, this.catching, this.bomb, this.wrap, this.flip] = [1, 2, 4, 8, 16, 32].map(bit => (v[6] & bit) !== 0);
        this.bullets = v[7];
        this.slowLeft = v[9];
        for (let i = 0; i < ROWS * COLS; i++) this.cells[Math.trunc(i / COLS)][i % COLS] = v[10 + i];
        return true;
    }

    serve() {
        this.capsules = [];
        this.shots = [];
        this.clearPowers();
        this.slowLeft = 0;
        this.cycleHits = 0;                // losing a life restarts the speed cycle
        this.paddleX = (LEFT + RIGHT) / 2;
        this.paddleW = PADDLE_W;
        this.want = 0.5 + DEFAULT_AIM / MAX_AIM / 2;
        this.balls = [{ x: 0, y: 0, vx: 0, vy: 0, speed: this.ballSpeed(), stuck: true, stuckOffset: 0, sinceProgress: 0 }];
        this.state = READY;
        this.carryStuckBalls();
    }

    clearPowers() {
        this.laser = this.longPaddle = this.catching = this.bomb = this.wrap = this.flip = false;
        this.bullets = 0;
    }

    // ------------------------------------------------------------------ player input

    /** 0 = far left, 1 = far right. Steers the paddle, or the aim while the ball is held. */
    setPaddleTarget(f) { this.want = clamp(f, 0, 1); }

    /** Go exactly there. For computer players. */
    steerTo(f) {
        this.setPaddleTarget(f);
        this.synced = true;
    }

    /** A finger lands: the paddle waits until it slides. */
    grab(f) {
        this.setPaddleTarget(f);
        this.slack = FINGER_SLACK;
        this.gain = FINGER_GAIN;
        this.holdPaddle();
    }

    steerByHand(f) {
        this.setPaddleTarget(f);
        this.slack = HAND_SLACK;
        this.gain = HAND_GAIN;
    }

    /** Laptop only. The mouse may go past the field, so that a reversed paddle can still reach both edges. */
    steerByMouse(f) {
        this.want = clamp(f, -0.4, 1.4);
        this.slack = FINGER_SLACK;
        this.gain = HAND_GAIN;
    }

    /** Laptop only. dir is -1 or 1, for as long as the key is down. */
    steerByKeys(dir, speed, seconds) {
        if (this.aiming()) {
            this.setPaddleTarget(clamp(this.want, 0, 1) + dir * 0.75 * seconds);
            return;
        }
        if (this.synced) this.holdPaddle();
        const half = this.paddleW / 2, lo = this.wrap ? LEFT - half : LEFT + half, hi = this.wrap ? RIGHT + half : RIGHT - half;
        this.goal = clamp(this.goal + (this.flip ? -dir : dir) * speed * seconds, lo, hi);
        this.handAt = this.want;
    }

    /** Nothing but the player's own movement may move the paddle: from here only the change of position counts. */
    holdPaddle() {
        this.synced = false;
        this.goal = this.paddleX;
        this.handAt = this.want;
    }

    /** Every ball is held, so the player is choosing an angle rather than moving the paddle. */
    aiming() {
        if (this.state !== READY && this.state !== PLAYING) return false;
        return this.balls.length > 0 && this.balls.every(b => b.stuck);
    }

    /** Launch angle in radians from straight up, negative to the left. */
    aimAngle() { return (clamp(this.want, 0, 1) - 0.5) * 2 * MAX_AIM; }

    /** Releases a held ball, otherwise fires the laser or gun. */
    action() {
        if (this.state !== READY && this.state !== PLAYING) return;
        const aimed = this.aiming();
        let released = false;
        for (const b of this.balls)
            if (b.stuck) {
                b.stuck = false;
                if (aimed) this.aim(b, this.aimAngle()); else this.bounceOffPaddle(b);
                released = true;
                this.sound(BOUNCE);
            }
        this.state = PLAYING;
        if (aimed) this.holdPaddle();
        if (!released) this.fire();
    }

    /** While the button is held the laser keeps firing. */
    holdFire() { if (this.state === PLAYING && this.laser && !this.aiming()) this.fire(); }

    fire() {
        if (this.laser && this.laserWait <= 0) {
            this.laserWait = LASER_PAUSE;
            this.sound(LASER);
        } else if (!this.laser && this.bullets > 0) this.bullets--;
        else return;
        for (let side = this.laser ? -1 : 0; side <= 1; side += 2)
            this.shots.push({ x: clamp(wrapped(this.paddleX + side * BEAM_SIDE), LEFT + 4, RIGHT - 4), y: PADDLE_TOP, gun: !this.laser });
    }

    // ------------------------------------------------------------------ time

    update(seconds) {
        this.debt = Math.min(this.debt + seconds, 0.1);
        while (this.debt >= STEP) {
            this.debt -= STEP;
            this.step();
        }
    }

    step() {
        this.movePaddle();
        this.carryStuckBalls();
        for (const z of this.blasts) z.age += STEP;
        this.blasts = this.blasts.filter(z => z.age <= 0.35);
        if (this.state !== PLAYING) return;

        this.laserWait -= STEP;
        this.slowLeft = Math.max(0, this.slowLeft - STEP);
        const speed = this.ballSpeed();
        for (const b of this.balls)
            if (b.speed !== speed) {
                const next = b.speed + clamp(speed - b.speed, -BALL_CHANGE * STEP, BALL_CHANGE * STEP);   // no sudden jumps
                b.vx *= next / b.speed;
                b.vy *= next / b.speed;
                b.speed = next;
            }
        this.moveWall();
        this.moveShots();
        for (let i = 0; i < this.balls.length; i++) {
            const b = this.balls[i];
            if (!b.stuck) this.moveBall(b);
            if (b.y - BALL_R > BOTTOM) this.balls.splice(i--, 1);
        }
        this.moveCapsules();
        this.helpWithSealedBricks();

        if (this.redBricksLeft() === 0) {
            this.state = LEVEL_CLEAR;
            this.capsules = [];
            this.shots = [];
        } else if (this.balls.length === 0) {
            this.sound(LOSE);
            if (--this.lives <= 0) this.state = GAME_OVER; else this.serve();
        }
    }

    /** Slow, fast after 50 paddle hits, slow again after 100. Every finished run makes all of it faster. */
    ballSpeed() {
        const base = this.slowLeft > 0 ? CAPSULE_SLOW_BALL : this.cycleHits >= 50 && this.cycleHits < 100 ? FAST_BALL : SLOW_BALL;
        return base * runSpeed(this.run);
    }

    movePaddle() {
        const wantW = this.longPaddle ? PADDLE_W * 1.5 : PADDLE_W;
        this.paddleW += clamp(wantW - this.paddleW, -300 * STEP, 300 * STEP);
        if (this.aiming()) return;                              // the hand sets the angle, the paddle stays put
        // with Wrap the paddle can leave one side completely and come in on the other
        const lo = this.wrap ? LEFT - this.paddleW / 2 : LEFT + this.paddleW / 2, hi = this.wrap ? RIGHT + this.paddleW / 2 : RIGHT - this.paddleW / 2;
        const span = hi - lo, inside = clamp(this.want, 0, 1), direct = lo + (this.flip ? 1 - inside : inside) * span;
        if (!this.synced) {
            let d = this.want - this.handAt;
            d = d > this.slack ? d - this.slack : d < -this.slack ? d + this.slack : 0;
            if (d !== 0) {
                const at = this.flip ? 1 - this.handAt : this.handAt, u = this.flip ? -d : d;
                const reach = u > 0 ? (hi - this.goal) / Math.max(0.001, 1 - at) : (this.goal - lo) / Math.max(0.001, at);
                this.goal += u * Math.max(span, Math.min(this.gain * span, reach));
                this.handAt += d;
                this.goal = clamp(this.goal, lo, hi);
                if (Math.abs(this.goal - direct) < 4) this.synced = true;
            }
        }
        const dx = (this.synced ? direct : this.goal) - this.paddleX, max = this.paddleSpeed * STEP;
        this.paddleX = clamp(this.paddleX + clamp(dx, -max, max), lo, hi);
    }

    /** Distance from the paddle's centre, counting the part that has wrapped round to the other side. */
    fromPaddle(x) {
        const d = x - this.paddleX;
        if (this.wrap) {
            if (Math.abs(d - FIELD) < Math.abs(d)) return d - FIELD;
            if (Math.abs(d + FIELD) < Math.abs(d)) return d + FIELD;
        }
        return d;
    }

    moveWall() {
        if (this.slowLeft > 0) return;                          // Slow also pauses the descent
        const from = this.run === 2 ? DESCEND_AFTER / 2 : DESCEND_AFTER;   // second run: the bricks come down early
        if (this.levelHits >= from && (this.dropWait += STEP) >= DESCEND_EVERY) {
            this.dropWait = 0;
            let lowest = 0;
            this.cells.forEach((row, r) => { if (row.some(v => v !== 0)) lowest = r; });
            const room = PADDLE_TOP - WALL_CLEARANCE - (CELL_Y + lowest * PITCH_Y + this.level.yOffset + BRICK_H);
            this.wallGoal = Math.max(this.wallDrop, Math.min(this.wallGoal + PITCH_Y, room));
        }
        if (this.wallDrop < this.wallGoal) this.wallDrop = Math.min(this.wallGoal, this.wallDrop + DROP_SPEED * STEP);
    }

    paddleHit() {
        this.levelHits++;
        this.cycleHits++;
    }

    redBricksLeft() {
        let n = 0;
        for (const row of this.cells) for (const v of row) if (v > 0 && v !== STEEL) n++;
        return n;
    }

    // ------------------------------------------------------------------ sealed bricks

    /** True when some red brick is walled in by steel, such as level 24's top corners. */
    hasSealedBrick() {
        const seen = grid(false);
        const reach = (r, c) => {
            if (r < 0 || c < 0 || r >= ROWS || c >= COLS || seen[r][c] || this.cells[r][c] === STEEL) return;
            seen[r][c] = true;
            reach(r - 1, c);
            reach(r + 1, c);
            reach(r, c - 1);
            reach(r, c + 1);
        };
        for (let c = 0; c < COLS; c++) reach(ROWS - 1, c);
        return this.cells.some((row, r) => row.some((v, c) => v > 0 && v !== STEEL && !seen[r][c]));
    }

    /** Only the Gun breaks steel, so offer one until the way to a sealed brick is free. */
    helpWithSealedBricks() {
        this.sealedFor += STEP;
        if (this.sealedFor < SEALED_HELP_EVERY) return;
        this.sealedFor = 0;
        if (this.bullets > 0 || this.capsules.length || !this.hasSealedBrick()) return;
        this.capsules.push({ x: LEFT + 60 + this.random() * (FIELD - 120), y: TOP + 14, power: 'GUN' });
    }

    // ------------------------------------------------------------------ ball

    carryStuckBalls() {
        for (const b of this.balls)
            if (b.stuck) {
                b.x = clamp(wrapped(this.paddleX + b.stuckOffset), LEFT + BALL_R, RIGHT - BALL_R);
                b.y = PADDLE_TOP - BALL_R;
            }
    }

    aim(b, radiansFromUp) {
        b.vx = Math.sin(radiansFromUp) * b.speed;
        b.vy = -Math.cos(radiansFromUp) * b.speed;
    }

    bounceOffPaddle(b) { this.aim(b, clamp(this.fromPaddle(b.x) / (this.paddleW / 2 + BALL_R), -1, 1) * MAX_AIM); }

    moveBall(b) {
        b.x += b.vx * STEP;
        b.y += b.vy * STEP;
        b.sinceProgress += STEP;
        let bounced = false;
        if (b.x < LEFT + BALL_R && b.vx < 0) { b.x = LEFT + BALL_R; b.vx = -b.vx; bounced = true; }
        if (b.x > RIGHT - BALL_R && b.vx > 0) { b.x = RIGHT - BALL_R; b.vx = -b.vx; bounced = true; }
        if (b.y < TOP + BALL_R && b.vy < 0) { b.y = TOP + BALL_R; b.vy = -b.vy; bounced = true; }

        if (b.vy > 0 && b.y + BALL_R >= PADDLE_TOP && b.y < PADDLE_TOP + 12 && Math.abs(this.fromPaddle(b.x)) <= this.paddleW / 2 + BALL_R) {
            b.y = PADDLE_TOP - BALL_R;
            b.sinceProgress = 0;
            this.paddleHit();
            this.sound(BOUNCE);
            if (this.catching) {
                b.stuck = true;
                b.stuckOffset = this.fromPaddle(b.x);
            } else this.bounceOffPaddle(b);
            return;
        }
        if (bounced) this.sound(BOUNCE);
        if (this.hitBricks(b)) bounced = true;
        if (bounced && b.sinceProgress > TRAPPED_AFTER) {
            rotate(b, (this.random() - 0.5) * 2 * NUDGE);
            b.sinceProgress = 0;
        }
    }

    /**
     * Time that has passed but is not yet a full step. Pictures are drawn this far ahead; otherwise things
     * would move 1, 2 or 3 steps per picture and look faster and slower in turn.
     */
    ahead() { return this.state === PLAYING ? this.debt : 0; }
    ballAt(b) {
        if (b.stuck) return [b.x, b.y];
        return [clamp(b.x + b.vx * this.ahead(), LEFT + BALL_R, RIGHT - BALL_R), Math.max(TOP + BALL_R, b.y + b.vy * this.ahead())];
    }
    capsuleY(k) { return k.y + CAPSULE_SPEED * this.ahead(); }
    shotY(z) { return z.y - SHOT_SPEED * this.ahead(); }

    brickX(c) { return CELL_X + c * PITCH_X; }
    brickY(r) { return CELL_Y + r * PITCH_Y + this.level.yOffset + this.wallDrop; }
    solid(r, c) { return r >= 0 && c >= 0 && r < ROWS && c < COLS && this.cells[r][c] !== 0; }

    hitBricks(b) {
        let br = -1, bc = -1, best = BALL_R * BALL_R, bx = 0, by = 0;
        for (let r = 0; r < ROWS; r++)
            for (let c = 0; c < COLS; c++) {
                if (this.cells[r][c] === 0) continue;
                const x = this.brickX(c), y = this.brickY(r);
                const dx = b.x - Math.max(x, Math.min(x + BRICK_W, b.x)), dy = b.y - Math.max(y, Math.min(y + BRICK_H, b.y));
                const d = dx * dx + dy * dy;
                if (d < best) { best = d; br = r; bc = c; bx = dx; by = dy; }
            }
        if (br < 0) return false;
        let side = bx === 0 && by === 0 ? Math.abs(b.vx) > Math.abs(b.vy) : Math.abs(bx) > Math.abs(by);
        // A corner between two touching bricks is really a flat wall.
        if (bx !== 0 && by !== 0) {
            if (side && this.solid(br, bc + (bx > 0 ? 1 : -1))) side = false;
            else if (!side && this.solid(br + (by > 0 ? 1 : -1), bc)) side = true;
        }
        const x = this.brickX(bc), y = this.brickY(br);
        let approaching;
        if (side) {
            const fromRight = bx !== 0 ? bx > 0 : b.vx < 0;
            approaching = fromRight ? b.vx < 0 : b.vx > 0;
            if (approaching) { b.vx = -b.vx; b.x = fromRight ? x + BRICK_W + BALL_R : x - BALL_R; }
        } else {
            const fromBelow = by !== 0 ? by > 0 : b.vy < 0;
            approaching = fromBelow ? b.vy < 0 : b.vy > 0;
            if (approaching) { b.vy = -b.vy; b.y = fromBelow ? y + BRICK_H + BALL_R : y - BALL_R; }
        }
        if (!approaching) return false;
        this.sound(this.bomb ? BOOM : BRICK);
        if (this.bomb) {
            this.bomb = false;
            b.sinceProgress = 0;
            this.explode(br, bc);
        } else if (this.cells[br][bc] !== STEEL) {
            b.sinceProgress = 0;
            this.damage(br, bc, 1, BALL_POINTS);
        }
        return true;
    }

    // ------------------------------------------------------------------ bricks

    damage(r, c, stages, points) {
        this.addPoints(points);
        this.cells[r][c] = this.cells[r][c] === STEEL ? 0 : Math.max(0, this.cells[r][c] - stages);
        if (this.cells[r][c] !== 0 || !this.level.capsule[r][c]) return;
        this.capsules.push({ x: this.brickX(c) + BRICK_W / 2, y: this.brickY(r) + BRICK_H / 2, power: drawPower(this.random) });
    }

    /** Destroys the brick that was hit and damages its neighbours. Steel survives. */
    explode(row, col) {
        this.blasts.push({ x: this.brickX(col) + BRICK_W / 2, y: this.brickY(row) + BRICK_H / 2, age: 0 });
        for (let r = Math.max(0, row - 1); r <= Math.min(ROWS - 1, row + 1); r++)
            for (let c = Math.max(0, col - 1); c <= Math.min(COLS - 1, col + 1); c++) {
                if (this.cells[r][c] === 0 || this.cells[r][c] === STEEL) continue;
                const centre = r === row && c === col;
                this.damage(r, c, centre ? 4 : 1, centre ? BALL_POINTS : BOMB_POINTS);
            }
    }

    moveShots() {
        this.shots = this.shots.filter(z => {
            z.y -= SHOT_SPEED * STEP;
            if (z.y < TOP) return false;
            for (let r = 0; r < ROWS; r++)
                for (let c = 0; c < COLS; c++)
                    if (this.cells[r][c] !== 0 && z.x >= this.brickX(c) - 4 && z.x <= this.brickX(c) + BRICK_W + 4
                            && z.y >= this.brickY(r) && z.y <= this.brickY(r) + BRICK_H) {
                        this.sound(z.gun ? BOOM : BRICK);
                        if (z.gun) this.damage(r, c, 4, GUN_POINTS);
                        else if (this.cells[r][c] !== STEEL) {
                            const stage = ++this.beams[r][c] >= BEAMS_PER_STAGE;
                            if (stage) this.beams[r][c] = 0;
                            this.damage(r, c, stage ? 1 : 0, LASER_POINTS);
                        }
                        return false;
                    }
            return true;
        });
    }

    // ------------------------------------------------------------------ capsules

    moveCapsules() {
        const caught = [];
        this.capsules = this.capsules.filter(k => {
            k.y += CAPSULE_SPEED * STEP;
            if (k.y > PADDLE_TOP - 10 && k.y < BOTTOM && Math.abs(this.fromPaddle(k.x)) < this.paddleW / 2 + 22) {
                caught.push(k);
                return false;
            }
            return k.y <= BOTTOM + 12;
        });
        for (const k of caught) this.apply(k.power);
    }

    apply(power) {
        this.take(power);
        this.holdPaddle();                                      // no capsule may move the paddle
    }

    take(p) {
        this.addPoints(CAPSULE_POINTS);
        this.sound(p === 'LIFE' ? LIFE : CAPSULE);
        if (p === 'MULTI') {
            this.multiply();
            return;
        }
        const stayFlipped = this.flip && p === 'WRAP';          // Wrap is the one capsule that does not end Flip
        this.clearPowers();
        this.slowLeft = 0;
        switch (p) {
            case 'LIFE': this.lives++; break;
            case 'CATCH': this.catching = true; break;
            case 'LASER': this.laser = true; break;
            case 'GUN': this.bullets = 3; break;
            case 'LONG': this.longPaddle = true; break;
            case 'BOMB': this.bomb = true; break;
            case 'SLOW': this.slowLeft = SLOW_SECONDS; break;
            case 'WRAP': this.wrap = true; this.flip = stayFlipped; break;
            case 'FLIP': this.flip = true; break;
        }
    }

    /** Four balls in play. Keeps Laser, Gun and Long, but ends Catch and Flip. */
    multiply() {
        this.catching = this.flip = false;
        for (const b of this.balls) if (b.stuck) { b.stuck = false; this.bounceOffPaddle(b); }
        for (let i = 0; this.balls.length < 4 && this.balls.length; i++) {
            const a = this.balls[0], n = { ...a, stuck: false, stuckOffset: 0, sinceProgress: 0 };
            rotate(n, [-0.35, 0.35, 0.7][i % 3]);
            this.balls.push(n);
        }
    }
}

const wrapped = x => x < LEFT ? x + FIELD : x > RIGHT ? x - FIELD : x;

function rotate(b, a) {
    const c = Math.cos(a), s = Math.sin(a), x = b.vx * c - b.vy * s;
    b.vy = b.vx * s + b.vy * c;
    b.vx = x;
    const min = b.speed * MIN_RISE;                             // walls and bricks only mirror a ball, so it stays steep enough
    if (Math.abs(b.vy) < min) {
        b.vy = b.vy < 0 ? -min : min;
        b.vx = Math.sign(b.vx) * Math.sqrt(b.speed * b.speed - min * min);
    }
}
