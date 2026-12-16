"""Turns the 34 level images of MylevelsGame.pdf into levels.json + sprites, then proves the result.

usage: python extract_levels.py <dir with l01.png..l34.png (the PDF's embedded images)> <app/src/main> <comparison output dir>
Cells: . empty, 1-4 red brick (hits left), S steel.  Capsule bricks are listed as [row, col].
"""
import json, sys
import numpy as np
from PIL import Image, ImageDraw

src, main, cmp_dir = sys.argv[1:4]
X0, Y0, PX, PY, BW, BH = 32, 29, 87, 42, 79, 36
ROWS, COLS, FIELD_H = 11, 7, 674
# capsule totals as printed at the bottom of each page
PRINTED = [2,4,3,3,3,3,5,0,7,0,4,5,0,3,2,1,0,8,2,2,7,0,2,14,5,4,0,11,4,2,0,5,0,1]
CENTERS = {1: 133, 2: 170, 3: 221, 4: 249}
A = np.stack([np.asarray(Image.open(f"{src}/l{i:02d}.png").convert("RGB")).astype(float) for i in range(1, 35)])
blue = (A[..., 2] - A[..., 0]) > 90

# ---- background: median over the levels where a cell is empty; paddle/ball zone interpolated sideways
bg = np.median(A[:, :FIELD_H], axis=0)

# Vertical offset of each level's wall, measured by sliding a steel / red template over the page.
def measure_offset(l):
    best = None
    for dy in range(-20, 21):
        score = 0
        for r in range(ROWS + 1):
            for c in range(COLS):
                x, y = X0 + c * PX, Y0 + r * PY + dy
                if y < 24: continue
                p = A[l, y:y+BH, x:x+BW]
                if p.shape[0] < BH: continue
                if (p.max(2) - p.min(2)).mean() > 25: continue        # red brick, not steel
                score = score + max(0, 16 - np.abs(p - STEEL).mean())
        if best is None or score > best[0]: best = (score, dy)
    return best[1] if best[0] > 0 else 0   # no steel on the page: shared red grid, offset 0
STEEL = np.median([A[l, Y0+r*PY:Y0+r*PY+BH, X0+c*PX:X0+c*PX+BW] for l, r, c in
                   ((15, 1, 1), (15, 4, 1), (19 - 1, 1, 0), (27 - 1, 3, 3), (33, 3, 1))], axis=0)
OFF = [measure_offset(l) for l in range(34)]
print("offsets", OFF)
def rect(r, c, l=0): return X0 + c * PX, Y0 + r * PY + OFF[l]

levels = []
for l in range(34):
    grid, caps = [], []
    for r in range(ROWS + 1):
        row = ""
        for c in range(COLS):
            x, y = rect(r, c, l)
            p = A[l, y+11:y+26, x+12:x+66]
            red = (p[..., 0] - p[..., 1]) > 60
            diff = np.abs(p - np.median(A[:, y+11:y+26, x+12:x+66], axis=0)).mean()
            if red.mean() > .5:
                v = p[..., 0][red].mean()
                k = min(CENTERS, key=lambda k: abs(CENTERS[k] - v))
                row += str(k)
                # strongest blue line near each of the four edges; all four must be there
                sides = [blue[l, y-6:y+7, x+10:x+69].mean(1).max(), blue[l, y+29:y+43, x+10:x+69].mean(1).max(),
                         blue[l, y+8:y+28, max(0, x-6):x+7].mean(0).max(), blue[l, y+8:y+28, x+72:x+86].mean(0).max()]
                if min(sides) > .5: caps.append([r, c])
            else:
                q = A[l, y:y+BH, x:x+BW]
                e = np.abs(q - STEEL).mean() if q.shape[0] == BH else 99     # distance to the steel picture
                if e < 14: row += "S"
                elif e > 20: row += "."
                else: sys.exit(f"ambiguous cell level {l+1} r{r} c{c} err {e:.1f}")
        grid.append(row)
    assert grid[ROWS] == "." * 7, (l + 1, grid[ROWS])
    grid = grid[:ROWS]
    if len(caps) != PRINTED[l]: sys.exit(f"level {l+1}: found {len(caps)} capsules, page says {PRINTED[l]}")
    levels.append({"level": l + 1, "yOffset": OFF[l], "grid": grid, "capsules": caps})

# background again, now masking every occupied cell and the watermark
mask = np.zeros((34, FIELD_H, 663), bool)
for l, L in enumerate(levels):
    for r in range(ROWS):
        for c in range(COLS):
            if L["grid"][r][c] != ".":
                x, y = rect(r, c, l); mask[l, max(0, y-8):y+BH+8, max(0, x-7):x+BW+7] = True
M = np.where(mask[..., None], np.nan, A[:, :FIELD_H])
lum = np.nan_to_num(M.mean(3), nan=255)
for l in range(34):                                          # drop the watermark's text band on each page
    rows = np.where((lum[l, 430:565, 135:530] < 95).sum(1) > 2)[0] + 430
    M[l, rows.min()-9:rows.max()+10, 125:540] = np.nan
bg = np.nanmedian(M, axis=0)
assert not np.isnan(bg).any()
clean = bg.copy()
for y in range(565, FIELD_H):
    a, b = bg[y, 256:262].mean(0), bg[y, 402:408].mean(0)
    t = np.linspace(0, 1, 140)[:, None]
    clean[y, 262:402] = a * (1 - t) + b * t
res = main + "/res/drawable-nodpi/"
Image.fromarray(clean.round().astype("uint8")).save(res + "field.png")

def save_rgba(name, rgb, alpha):
    Image.fromarray(np.dstack([rgb, alpha * 255]).round().clip(0, 255).astype("uint8"), "RGBA").save(res + name + ".png")

# ---- brick sprites: median of all un-outlined samples
for k in "1234S":
    sam, bgs = [], []
    for l, L in enumerate(levels):
        for r in range(ROWS):
            for c in range(COLS):
                near = any([rr, cc] in L["capsules"] for rr in (r-1, r, r+1) for cc in (c-1, c, c+1))
                if L["grid"][r][c] == k and not near:
                    x, y = rect(r, c, l); sam.append(A[l, y-1:y+BH+2, x-1:x+BW+2]); bgs.append(clean[y-1:y+BH+2, x-1:x+BW+2])
    m = np.median(sam, axis=0)
    d = np.median(np.abs(np.array(sam) - np.array(bgs)).max(3), axis=0)
    alpha = np.clip((d - 14) / 40, 0, 1)
    if k == "S": alpha = np.ones_like(alpha)
    print("sprite", k, "samples", len(sam))
    save_rgba("brick_" + k.lower(), m, alpha)

# ---- paddle & ball (same place on every page)
d = np.abs(bg - clean).max(2)
py, px = slice(638, 674), slice(262, 402)
pa = np.clip((d[py, px] - 12) / 30, 0, 1)
pa[:4, 50:85] = 0                                            # bottom of the ball
def fill_rows(a, x0, x1):                                    # highlights have the wall's colour: close the holes
    for row in a:
        on = np.where(row[x0:x1] > .5)[0]
        if len(on): row[x0 + on[0]:x0 + on[-1] + 1] = 1
fill_rows(pa[20:], 40, 100)
save_rgba("paddle", bg[py, px], pa)
ba = np.clip((d[622:642, 320:340] - 20) / 60, 0, 1)
fill_rows(ba, 0, 20)
yy, xx = np.mgrid[0:20, 0:20]
ba *= np.clip(9.5 - np.hypot(yy - 10.5, xx - 9.5), 0, 1)
save_rgba("ball", bg[622:642, 320:340], ba)

# ---- launcher icon
ic = Image.fromarray(clean.round().astype("uint8")).crop((0, 0, 300, 300)).resize((192, 192))
for i, k in enumerate("4312"):
    b = Image.open(res + f"brick_{k}.png").resize((76, 34)); ic.paste(b, (26 + (i % 2) * 80, 34 + (i // 2) * 38), b)
b = Image.open(res + "paddle.png").resize((132, 34)); ic.paste(b, (34, 146), b)
b = Image.open(res + "ball.png").resize((26, 26)); ic.paste(b, (100, 118), b)
ic.save(main + "/res/mipmap-xxxhdpi/ic_launcher.png")

json.dump(levels, open(main + "/assets/levels.json", "w"), indent=0)
for L in levels: print(L["level"], " ".join(L["grid"]), "caps", len(L["capsules"]))

# ---- proof: rebuild every page from json + sprites, compare against the PDF
spr = {k: Image.open(res + f"brick_{k.lower()}.png") for k in "1234S"}
worst = []
for l, L in enumerate(levels):
    im = Image.open(res + "field.png").convert("RGB"); dr = ImageDraw.Draw(im)
    for r in range(ROWS):
        for c in range(COLS):
            k = L["grid"][r][c]
            if k != ".": x, y = rect(r, c, l); im.paste(spr[k], (x-1, y-1), spr[k])
    for r, c in L["capsules"]:
        x, y = rect(r, c, l); dr.rectangle((x-5, y-5, x+BW+4, y+BH+4), outline=(51, 153, 255), width=7)
    im.paste(Image.open(res + "paddle.png"), (262, 638), Image.open(res + "paddle.png"))
    im.paste(Image.open(res + "ball.png"), (320, 622), Image.open(res + "ball.png"))
    e = np.abs(np.asarray(im).astype(float) - A[l, :FIELD_H]).mean(2)
    for r in range(ROWS):
        for c in range(COLS):
            x, y = rect(r, c, l); worst.append((e[y:y+BH, x:x+BW].mean(), l+1, r, c, L["grid"][r][c]))
    both = Image.new("RGB", (1340, FIELD_H)); both.paste(Image.fromarray(A[l, :FIELD_H].astype("uint8")), (0, 0)); both.paste(im, (677, 0))
    both.save(f"{cmp_dir}/cmp{l+1:02d}.png")
worst.sort(reverse=True); print("worst cell errors (0-255):", [(round(w[0], 1),) + w[1:] for w in worst[:12]])
