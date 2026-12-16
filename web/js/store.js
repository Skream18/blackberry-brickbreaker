/** Settings, scores and the saved game, kept in this browser. Works without storage too, just without memory. */
const PREFIX = 'brickbreaker.';
const memory = new Map();

export const store = {
    get(key, fallback) {
        try {
            const v = localStorage.getItem(PREFIX + key);
            if (v !== null) return JSON.parse(v);
        } catch { /* storage blocked or damaged */ }
        return memory.has(key) ? memory.get(key) : fallback;
    },
    set(key, value) {
        memory.set(key, value);
        try { localStorage.setItem(PREFIX + key, JSON.stringify(value)); } catch { /* storage blocked */ }
    },
    remove(key) {
        memory.delete(key);
        try { localStorage.removeItem(PREFIX + key); } catch { /* storage blocked */ }
    },
};
