/** Turns hand landmarks into a steady paddle position and a clean pinch. Same numbers as the phone app. */
export class HandMapper {
    constructor() {
        this.margin = 0.26;
        this.has = this.pinching = false;
        this.x = this.dx = this.last = 0;
    }

    /** 0 = low, 1 = normal, 2 = high. Higher needs less hand movement for the full width. */
    setSpeed(speed) { this.margin = [0.08, 0.15, 0.26][speed]; }

    toPaddle(mirroredX) { return Math.max(0, Math.min(1, (mirroredX - this.margin) / (1 - 2 * this.margin))); }

    /** One Euro filter: heavy smoothing while the hand rests, almost none while it moves. */
    smooth(v, ms) {
        if (!this.has || ms - this.last > 500) {
            this.has = true;
            this.x = v;
            this.dx = 0;
        } else if (ms > this.last) {
            const dt = (ms - this.last) / 1000, alpha = cutoff => 1 / (1 + 1 / (2 * Math.PI * cutoff) / dt);
            this.dx += alpha(1) * ((v - this.x) / dt - this.dx);
            this.x += alpha(1.6 + 9 * Math.abs(this.dx)) * (v - this.x);
        }
        this.last = ms;
        return this.x;
    }

    /** gap = thumb tip to index tip in palm lengths. True only at the moment a pinch starts. */
    pinchStarted(gap) {
        if (!this.pinching && gap < 0.28) return this.pinching = true;
        if (gap > 0.42) this.pinching = false;
        return false;
    }
}

const VENDOR = new URL('../vendor/mediapipe/', import.meta.url).href;

/** Webcam -> hand landmarks. The picture never leaves this computer. */
export class HandTracker {
    /** onFrame(points, paddle, pinchStarted, pinching): points are 21 mirrored [x, y] pairs (0..1), or null without a hand. */
    constructor(onFrame, onError) {
        this.onFrame = onFrame;
        this.onError = onError;
        this.mapper = new HandMapper();
        this.video = document.createElement('video');
        this.video.muted = this.video.playsInline = true;
        this.session = 0;
        this.model = null;
    }

    /** Asks for the webcam. Rejects when it is refused or missing; the hand model loads afterwards. */
    async start() {
        const session = ++this.session;
        if (!navigator.mediaDevices?.getUserMedia) throw new DOMException('no camera access', 'NotFoundError');
        const stream = await navigator.mediaDevices.getUserMedia({
            audio: false, video: { width: { ideal: 640 }, height: { ideal: 480 }, frameRate: { ideal: 30 }, facingMode: 'user' },
        });
        if (session !== this.session) { stream.getTracks().forEach(t => t.stop()); return false; }
        this.stream = stream;
        stream.getVideoTracks()[0].addEventListener('ended', () => { if (session === this.session) this.onError('The webcam was disconnected'); });
        this.video.srcObject = stream;
        await this.video.play();
        this.run(session);
        return true;
    }

    stop() {
        this.session++;
        this.stream?.getTracks().forEach(t => t.stop());
        this.stream = null;
        this.video.srcObject = null;
    }

    async load() {
        const { HandLandmarker } = await import(VENDOR + 'vision_bundle.mjs');
        const files = { wasmLoaderPath: VENDOR + 'vision_wasm_internal.js', wasmBinaryPath: VENDOR + 'vision_wasm_internal.wasm' };
        const make = delegate => HandLandmarker.createFromOptions(files, {
            baseOptions: { modelAssetPath: VENDOR + 'hand_landmarker.task', delegate },
            runningMode: 'VIDEO', numHands: 1, minHandDetectionConfidence: 0.5, minHandPresenceConfidence: 0.5, minTrackingConfidence: 0.5,
        });
        try { return await make('GPU'); } catch { return make('CPU'); }
    }

    async run(session) {
        const giveUp = e => {
            console.error(e);
            this.model = null;
            if (session === this.session) this.onError('Hand control could not start in this browser');
        };
        let landmarker, lastTime = -1, failed = 0;
        try {
            this.model ??= this.load();
            landmarker = await this.model;
        } catch (e) { giveUp(e); return; }

        const look = () => {
            if (session !== this.session) return;
            const v = this.video;
            if (v.readyState >= 2 && v.currentTime !== lastTime) {
                lastTime = v.currentTime;
                this.stamp = Math.max((this.stamp ?? 0) + 1, performance.now());   // must always grow, also after a restart
                try {
                    this.report(landmarker.detectForVideo(v, this.stamp).landmarks[0], this.stamp, v.videoWidth, v.videoHeight);
                    failed = 0;
                } catch (e) {                                    // a bad frame is skipped; many in a row end hand control
                    if (++failed > 60) { giveUp(e); return; }
                }
            }
            if (v.requestVideoFrameCallback) v.requestVideoFrameCallback(look); else requestAnimationFrame(look);
        };
        look();
    }

    report(hand, ms, w, h) {
        if (!hand) { this.onFrame(null, 0, false, false); return; }
        const p = hand.map(q => [1 - q.x, q.y]);                 // mirrored, like looking in a mirror
        const dist = (a, b) => Math.hypot((p[a][0] - p[b][0]) * w, (p[a][1] - p[b][1]) * h);
        // palm centre = wrist + the four knuckles; steadier than any fingertip
        const palm = (p[0][0] + p[5][0] + p[9][0] + p[13][0] + p[17][0]) / 5;
        const paddle = this.mapper.smooth(this.mapper.toPaddle(palm), ms);
        const started = this.mapper.pinchStarted(dist(4, 8) / Math.max(1, dist(0, 9)));
        this.onFrame(p, paddle, started, this.mapper.pinching);
    }
}
