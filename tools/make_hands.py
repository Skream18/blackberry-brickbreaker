"""Cuts the two hands out of art/hand_guide.jpg and turns them into a yellow work glove with a steel cuff.

usage: python make_hands.py <project dir>
"""
import sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

root = sys.argv[1]
src = Image.open(root + "/art/hand_guide.jpg").convert("RGB")
K = 3
W, H = 365, 285                                    # both cut-outs put the wrist in the same place
# brightness of the drawing -> glove colours: outline, creases, inside of the hand, shade, glove
LUM = [0, 50, 108, 128, 172, 206, 255]
COL = [(21, 24, 28), (21, 24, 28), (122, 74, 4), (158, 100, 6), (224, 152, 12), (255, 206, 32), (255, 214, 60)]

for name, (x0, y0), seed, nail in (
        ("hand_open", (215, 285), (440, 400), [[(229, 318), (262, 312), (268, 326), (240, 331)], [(247, 422), (286, 423), (284, 449), (250, 443)]]),
        ("hand_pinch", (833, 280), (1080, 400), [[(862, 378), (872, 358), (890, 357), (874, 384)], [(864, 388), (902, 390), (901, 423), (866, 412)]])):
    a = np.asarray(src.crop((x0, y0, x0 + W, y0 + H))).astype(float)
    solid = Image.fromarray(((a.min(2) < 232) * 120).astype("uint8")).copy()
    ImageDraw.floodfill(solid, (seed[0] - x0, seed[1] - y0), 255)          # only what hangs together with the hand
    mask = np.asarray(solid) == 255
    lum = a @ [.299, .587, .114]
    nails = Image.new("L", (W, H)); d = ImageDraw.Draw(nails)
    for poly in nail: d.polygon([(x - x0, y - y0) for x, y in poly], fill=255)
    lum[(np.asarray(nails) > 0) & (lum > 95)] = 206                         # a glove has no nails
    inner = np.asarray(Image.fromarray((mask * 255).astype("uint8")).filter(ImageFilter.MinFilter(5))) > 0
    lum[mask & ~inner] = 40                                                 # the faded rim of the outline
    lum[~mask] = 40                                                         # outside counts as outline, so edges stay clean
    big = Image.fromarray(lum.clip(0, 255).astype("uint8")).resize((W * K, H * K), Image.LANCZOS).filter(ImageFilter.UnsharpMask(3, 130, 2))
    al = Image.fromarray((mask * 255).astype("uint8")).resize((W * K, H * K), Image.BICUBIC).filter(ImageFilter.GaussianBlur(2))
    al = np.clip((np.asarray(al).astype(float) - 96) * 4, 0, 255)
    L = np.asarray(big).astype(float)
    rgb = np.stack([np.interp(L, LUM, [c[i] for c in COL]) for i in range(3)], 2)
    im = Image.fromarray(np.dstack([rgb, al]).astype("uint8"), "RGBA")
    # cuff across the wrist, drawn 3x larger and shrunk for smooth edges
    S = 3
    cuff = Image.new("RGBA", (W * K * S, H * K * S)); d = ImageDraw.Draw(cuff)
    A, B = np.array([548., 462.]) - (215, 285), np.array([476., 550.]) - (215, 285)      # the two ends of the wrist
    along = (B - A) / np.hypot(*(B - A)); out = np.array([-along[1], along[0]]);
    if out[0] < 0: out = -out
    A, B = A - along * 7, B + along * 7
    def quad(u0, u1, v0, v1, fill): d.polygon([tuple((A + (B - A) * u + out * v) * K * S) for u, v in ((u0, v0), (u1, v0), (u1, v1), (u0, v1))], fill=fill)
    quad(-.03, 1.03, -30, 20, (21, 24, 28, 255))
    quad(0, 1, -27, 17, (180, 192, 201, 255)); quad(0, .16, -27, 17, (222, 229, 234, 255)); quad(.8, 1, -27, 17, (118, 131, 141, 255))
    for v in (-17, 4): quad(0, 1, v, v + 2.6, (72, 84, 94, 255))
    im.alpha_composite(cuff.resize(im.size, Image.LANCZOS))
    im.save(root + f"/app/src/main/res/drawable-nodpi/{name}.png", optimize=True)
