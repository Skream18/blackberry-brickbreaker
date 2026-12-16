import { makeLevel } from './engine.js';
import { Game } from './game.js';
import { HandTracker } from './hand.js';
import { Sounds } from './sound.js';
import { store } from './store.js';

const NAMES = ['field', 'menu_wall', 'paddle', 'ball', 'brick_1', 'brick_2', 'brick_3', 'brick_4', 'brick_s', 'hand_open', 'hand_pinch'];
const note = document.getElementById('note');

async function picture(name) {
    const img = new Image();
    img.src = `assets/img/${name}.png`;
    await img.decode();
    return [name, img];
}

try {
    const [levels, pictures] = await Promise.all([
        fetch('assets/levels.json').then(r => { if (!r.ok) throw new Error('levels: ' + r.status); return r.json(); }),
        Promise.all(NAMES.map(picture)),
    ]);
    const game = new Game(document.getElementById('game'), Object.fromEntries(pictures), levels.map(makeLevel), new Sounds());
    game.tracker = new HandTracker((...frame) => game.onHandFrame(...frame), message => game.onTrackerError(message));
    game.applyOptions();
    note.hidden = true;
    document.getElementById('game').focus();
    // Hand control comes back by itself only if it was on last time and the webcam is still allowed.
    if (store.get('hand', false)) {
        const allowed = await navigator.permissions?.query({ name: 'camera' }).catch(() => null);
        if (allowed?.state === 'granted') game.chooseHand(false);
    }
    if (location.hostname === 'localhost') window.game = game;  // for testing on this computer
} catch (e) {
    console.error(e);
    note.textContent = location.protocol === 'file:' ? 'This game has to be opened through a web server, not as a file.' : 'The game could not load. Please refresh the page.';
}
