"""Builds the sharp v3 sprites. Run after extract_levels.py, which writes the old small ones.

usage: python make_art.py <project dir>
art/background.png, steel.webp and red_bricks.webp are the owner's pictures. The intact brick, paddle and
ball are redrawn here in their original design. Sprites are 4x the level pictures' pixels.
"""
import sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

root = sys.argv[1]
res, art = root + "/app/src/main/res/drawable-nodpi/", root + "/art/"
K, SS = 4, 4                       # output scale, extra supersampling while drawing
BW, BH = 79 * K, 36 * K

# ---- the owner's pictures
field = Image.open(art + "background.png").convert("RGB")
field.save(res + "field.png", optimize=True)

# The main page's wall: the same picture carried on downwards. The plates are mirrored at the join; the
# striped frame repeats every 71.75 px, so it continues with a copy from 287 px (4 repeats) higher up.
w, h = field.size
F, tall = np.asarray(field), 2500
wall = np.concatenate([F, F[:42:-1], F[43:]])[:tall].copy()
for y in range(h, tall):
    wall[y, :40], wall[y, 952:] = wall[y - 287, :40], wall[y - 287, 952:]
Image.fromarray(wall).save(res + "menu_wall.png", optimize=True)

def crop(path, box, name):
    im = Image.open(art + path).convert("RGBA").crop(box)
    a = np.asarray(im).astype(float)                           # premultiply so clear pixels cannot tint the edge
    a[..., :3] *= a[..., 3:] / 255
    ch = [np.asarray(Image.fromarray(a[..., i].astype("float32")).resize((BW, BH), Image.LANCZOS)) for i in range(4)]
    al = np.clip(ch[3], 0, 255)
    rgb = np.stack(ch[:3], 2) * 255 / np.maximum(al, 1)[..., None]
    Image.fromarray(np.dstack([rgb, al]).round().clip(0, 255).astype("uint8"), "RGBA").save(res + name + ".png")

crop("steel.webp", (128, 320, 896, 704), "brick_s")
for name, y in (("brick_3", 64), ("brick_2", 384), ("brick_1", 704)):
    crop("red_bricks.webp", (256, y, 768, y + 256), name)

# ---- intact brick: the same bright red with a clean bevel and a faint grain
def soft_noise(w, h, cell, seed):
    n = np.random.default_rng(seed).random((h // cell + 3, w // cell + 3)).astype("float32")
    return np.asarray(Image.fromarray(n).resize((w, h), Image.BICUBIC)) - .5

W, H, b = BW * SS, BH * SS, 10 * SS
im = Image.new("RGB", (W, H)); d = ImageDraw.Draw(im)
d.polygon([(0, 0), (W, 0), (W - b, b), (b, b)], fill=(255, 112, 104))
d.polygon([(0, 0), (b, b), (b, H - b), (0, H)], fill=(255, 62, 56))
d.polygon([(W, 0), (W, H), (W - b, H - b), (W - b, b)], fill=(158, 0, 0))
d.polygon([(0, H), (b, H - b), (W - b, H - b), (W, H)], fill=(128, 0, 0))
a = np.asarray(im).astype(float).copy()
yy, xx = np.mgrid[0:H, 0:W]
grain = soft_noise(W, H, 72 * SS // 4, 4) * 34 + soft_noise(W, H, 24 * SS // 4, 5) * 14
light = 26 * (1 - (xx / W + yy / H)) + grain
face = np.stack([252 + light * .25, 14 + np.clip(light, -14, 60), 10 + np.clip(light, -10, 60)], 2)
inner = (slice(b, H - b), slice(b, W - b))
a[inner] = face[inner]
im = Image.fromarray(a.clip(0, 255).astype("uint8")); d = ImageDraw.Draw(im)
d.line([(b, H - b), (b, b), (W - b, b)], fill=(255, 150, 142), width=SS)
d.line([(W - b, b), (W - b, H - b), (b, H - b)], fill=(196, 0, 0), width=SS)
im.resize((BW, BH), Image.LANCZOS).convert("RGBA").save(res + "brick_4.png")

# ---- paddle, drawn on the original's 140 x 36 grid
def canvas(w, h): return Image.new("RGBA", (w * K * SS, h * K * SS), (0, 0, 0, 0))
def pts(*p): return [(x * K * SS, y * K * SS) for x, y in p]
def vgrad(size, stops):
    w, h = size
    t = np.linspace(0, 1, h); s = np.array([q[0] for q in stops])
    return Image.fromarray(np.repeat(np.stack([np.interp(t, s, [q[1][i] for q in stops]) for i in range(3)], 1)[:, None], w, 1).astype("uint8"))
def hgrad(size, stops): return vgrad(size[::-1], stops).transpose(Image.TRANSPOSE)
def shape(im, poly, paint):
    m = Image.new("L", im.size); ImageDraw.Draw(m).polygon(pts(*poly), fill=255)
    if isinstance(paint, tuple): paint = Image.new("RGB", im.size, paint)
    im.paste(paint, (0, 0), m)

pad = canvas(140, 36); size = pad.size
shape(pad, [(43, 21), (97, 21), (97, 36), (43, 36)], (10, 12, 22))                                            # motor housing
shape(pad, [(44, 22), (96, 22), (96, 27), (99, 29), (99, 32), (94, 36), (46, 36), (41, 32), (41, 29), (44, 27)],
      hgrad(size, [(0, (60, 62, 66)), (.30, (70, 72, 78)), (.42, (228, 230, 234)), (.5, (255, 255, 255)), (.6, (170, 172, 178)), (.71, (40, 42, 48)), (1, (30, 30, 34))]))
shape(pad, [(44, 27), (96, 27), (99, 29), (41, 29)], (92, 94, 98))
body = [(13, 3), (124, 3), (128, 5), (134, 15), (138, 20), (138, 30), (135, 36), (121, 36), (108, 21), (30, 21), (19, 36), (5, 36), (2, 30), (2, 20), (8, 12)]
shape(pad, body, vgrad(size, [(0, (20, 40, 190)), (.45, (6, 12, 150)), (1, (2, 4, 84))]))
shape(pad, [(124, 3), (128, 5), (134, 15), (138, 20), (138, 30), (135, 36), (130, 36), (131, 21), (122, 8)], (3, 4, 70))   # shaded side
shape(pad, [(13, 3), (122, 3), (120, 9), (16, 9), (10, 18), (9, 25), (3, 28), (2, 20), (8, 12)],
      vgrad(size, [(0, (84, 172, 255)), (.3, (44, 130, 232)), (1, (30, 100, 214))]))
shape(pad, [(17, 9), (121, 9), (119, 13), (18, 13), (13, 20), (10, 19)], (176, 212, 255))
shape(pad, [(14, 3.4), (122, 3.4), (121.6, 4.4), (13.4, 4.4)], (170, 216, 255))
pad.resize((140 * K, 36 * K), Image.LANCZOS).save(res + "paddle.png")

# ---- ball: dark blue-grey steel like the original
N = 20 * K * SS
yy, xx = (np.mgrid[0:N, 0:N] + .5) / N * 2 - 1
r = np.hypot(xx, yy) / .93
hl = np.hypot(xx + .34, yy + .38)
t = np.clip(hl / 1.35, 0, 1)
stops = [(0, (250, 252, 255)), (.16, (214, 222, 236)), (.45, (112, 124, 150)), (.8, (40, 48, 72)), (1, (18, 22, 38))]
col = np.stack([np.interp(t, [s[0] for s in stops], [s[1][i] for s in stops]) for i in range(3)], 2)
al = (r <= 1) * 255.
Image.fromarray(np.dstack([col, al]).astype("uint8"), "RGBA").resize((20 * K, 20 * K), Image.LANCZOS).save(res + "ball.png")

# ---- launcher icon
ic = field.crop((0, 0, 470, 470)).resize((192, 192), Image.LANCZOS)
def put(n, box):
    s = Image.open(res + n + ".png").resize((box[2], box[3]), Image.LANCZOS); ic.paste(s, box[:2], s)
for i, k in enumerate("4312"): put("brick_" + k, (26 + (i % 2) * 80, 34 + (i // 2) * 38, 75, 34))
put("paddle", (34, 146, 132, 34)); put("ball", (88, 119, 26, 26))
ic.save(root + "/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png")
