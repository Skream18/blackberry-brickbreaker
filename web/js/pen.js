/** Drawing helpers: text, bevelled metal plates and the dot-matrix digits. */
export const INK = '#15181c', MUTED = '#5b626b', BLUE = '#3399ff', RED = '#c1121f', WHITE = '#ffffff';
export const STEEL_FACE = '#b4c0c9', DARK = '#2b333c', PLAY_RED = '#d50f0f', PALE = '#d3dbe0', LAMP_ON = '#3ddc5a', LAMP_OFF = '#7b8791';
export const HEAVY = '900 {}px "Arial Black", "Segoe UI Black", "Roboto Black", Arial, sans-serif', PLAIN = '{}px Arial, Roboto, sans-serif';

/** 5 x 7 dots per digit, one number per row. */
const DIGITS = ['0E11131519110E', '040C040404040E', '0E11010204081F', '1F02040201110E', '02060A121F0202', '1F101E0101110E',
    '0608101E11110E', '1F010204080808', '0E11110E11110E', '0E11110F01020C'].map(s => s.match(/../g).map(h => parseInt(h, 16)));

export function mix(a, b, t) {
    const at = (s, i) => parseInt(s.slice(1 + i * 2, 3 + i * 2), 16);
    return '#' + [0, 1, 2].map(i => Math.round(at(a, i) * (1 - t) + at(b, i) * t).toString(16).padStart(2, '0')).join('');
}

export class Pen {
    constructor(ctx) { this.c = ctx; }

    rect(x, y, w, h, color) {
        this.c.fillStyle = color;
        this.c.fillRect(x, y, w, h);
    }

    width(t, size, font) {
        this.c.font = font.replace('{}', size);
        return this.c.measureText(t).width;
    }

    /** align: left, center or right. Shrinks to fit room when given. */
    text(t, x, y, size, color, font = PLAIN, align = 'left', room = Infinity) {
        const w = this.width(t, size, font);
        if (w > room) this.c.font = font.replace('{}', size * room / w);
        this.c.fillStyle = color;
        this.c.textAlign = align;
        this.c.fillText(t, x, y);
    }

    poly(color, ...q) {
        const c = this.c;
        c.fillStyle = color;
        c.beginPath();
        for (let i = 0; i < q.length; i += 2) c.lineTo(q[i], q[i + 1]);
        c.closePath();
        c.fill();
    }

    circle(x, y, r, color) {
        this.c.fillStyle = color;
        this.c.beginPath();
        this.c.arc(x, y, r, 0, 7);
        this.c.fill();
    }

    /** A bevelled metal plate, the base of all bricks and buttons. */
    plate(x, y, w, h, face, down = false) {
        const e = 4, light = mix(face, WHITE, .45), dark = mix(face, '#000000', .42);
        this.rect(x + 2, y + 3, w, h, 'rgba(0,0,0,.25)');
        this.poly(down ? dark : light, x, y, x + w, y, x + w - e, y + e, x + e, y + e);
        this.poly(down ? dark : mix(face, WHITE, .25), x, y, x + e, y + e, x + e, y + h - e, x, y + h);
        this.poly(down ? light : mix(face, '#000000', .28), x + w, y, x + w, y + h, x + w - e, y + h - e, x + w - e, y + e);
        this.poly(down ? light : dark, x, y + h, x + e, y + h - e, x + w - e, y + h - e, x + w, y + h);
        this.rect(x + e, y + e, w - 2 * e, h - 2 * e, down ? mix(face, '#000000', .12) : face);
    }

    /** A plate with a small name and big dot-matrix digits. */
    number(name, digits, x, y, w, h, lit) {
        this.plate(x, y, w, h, lit ? DARK : STEEL_FACE);
        const pad = 14, from = y + 26;
        this.text(name, x + pad, from - 3, 12, lit ? '#9fb0be' : INK, HEAVY, 'left', w - 2 * pad);
        const q = Math.min((w - 2 * pad) / (6 * digits.length - 1), (y + h - 12 - from - 4) / 7);
        const top = from + 4 + (y + h - 12 - from - 4 - 7 * q) / 2, dot = q * .88;
        [...digits].forEach((d, i) => {
            for (let r = 0; r < 7; r++)
                for (let k = 0; k < 5; k++) {
                    const on = DIGITS[+d][r] >> (4 - k) & 1;
                    this.rect(x + pad + (i * 6 + k) * q, top + r * q, dot, dot, on ? (lit ? '#ff3b30' : INK) : lit ? '#39424c' : '#a5b2bc');
                }
        });
    }
}
