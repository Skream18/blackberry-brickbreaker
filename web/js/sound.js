import { SOUNDS } from './engine.js';

/** Browsers only allow sound after a click or key press; unlock() is called on those. */
export class Sounds {
    constructor() {
        this.buffers = [];
        this.context = null;
        this.files = Promise.all(SOUNDS.map(n => fetch(`assets/snd/${n}.wav`).then(r => r.arrayBuffer())));
        this.files.catch(() => {});
    }

    unlock() {
        if (this.context) {
            if (this.context.state === 'suspended') this.context.resume().catch(() => {});
            return;
        }
        const Audio = window.AudioContext || window.webkitAudioContext;
        if (!Audio) return;
        this.context = new Audio();
        this.files.then(all => Promise.all(all.map(b => this.context.decodeAudioData(b)))).then(b => { this.buffers = b; }).catch(() => {});
    }

    /** One bit per entry of SOUNDS. */
    play(mask) {
        if (!mask || !this.context || this.context.state !== 'running') return;
        this.buffers.forEach((buffer, i) => {
            if (!(mask >> i & 1)) return;
            const source = this.context.createBufferSource();
            source.buffer = buffer;
            source.connect(this.context.destination);
            source.start();
        });
    }
}
