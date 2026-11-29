"""Draw the pixel-art title card in the style of the Four Winds cover: draw_title.py OUT.png [scale]

A leather plaque with a brass frame and a compass rose tooled into the leather, brass capitals with an oxblood leather extrusion for
FOUR WINDS, and cream letters on an oak signpost arrow for ROADWORKS. Palette from art/four-winds.ora.
"""
import math
import sys

import numpy as np
from PIL import Image

OUT = sys.argv[1]
SCALE = int(sys.argv[2]) if len(sys.argv) > 2 else 8
rng = np.random.default_rng(11)

INK = (17, 13, 18)
DARK = (46, 30, 34)
LEATHER_HI = (112, 64, 82)
LEATHER = (96, 54, 70)
LEATHER_M = (86, 47, 63)
LEATHER_D = (76, 41, 56)
LEATHER_DD = (58, 30, 43)
STITCH = (150, 98, 104)
BRASS_W = (255, 246, 214)
BRASS_HI = (246, 226, 168)
BRASS_1 = (225, 189, 117)
BRASS_2 = (198, 154, 91)
BRASS_3 = (172, 123, 79)
BRASS_4 = (155, 105, 69)
BRASS_SH = (120, 81, 60)
OAK_HI = (198, 154, 91)
OAK = (172, 123, 79)
OAK_2 = (155, 105, 69)
OAK_GR = (137, 96, 68)
OAK_SH = (101, 73, 54)
OAK_DD = (78, 56, 42)
CREAM = (225, 189, 117)
CREAM_HI = (246, 226, 168)
CREAM_SH = (172, 123, 79)

BIG = {
    'F': ['#######', '#######', '##.....', '##.....', '######.', '######.', '##.....', '##.....', '##.....', '##.....'],
    'O': ['.######.', '########', '##....##', '##....##', '##....##', '##....##', '##....##', '##....##', '########',
          '.######.'],
    'U': ['##....##', '##....##', '##....##', '##....##', '##....##', '##....##', '##....##', '##....##', '########',
          '.######.'],
    'R': ['#######.', '########', '##....##', '##....##', '########', '#######.', '##..##..', '##...##.', '##....##',
          '##....##'],
    'W': ['##......##', '##......##', '##......##', '##..##..##', '##..##..##', '##..##..##', '##..##..##', '##########',
          '.###..###.', '.##....##.'],
    'I': ['######', '######', '..##..', '..##..', '..##..', '..##..', '..##..', '..##..', '######', '######'],
    'N': ['##....##', '###...##', '####..##', '##.##.##', '##.##.##', '##..####', '##...###', '##....##', '##....##',
          '##....##'],
    'D': ['######..', '#######.', '##...###', '##....##', '##....##', '##....##', '##....##', '##...###', '#######.',
          '######..'],
    'S': ['.#######', '########', '##......', '##......', '#######.', '.#######', '......##', '......##', '########',
          '#######.'],
}
SMALL = {
    'R': ['####.', '#...#', '#...#', '####.', '#.#..', '#..#.', '#...#'],
    'O': ['.###.', '#...#', '#...#', '#...#', '#...#', '#...#', '.###.'],
    'A': ['.###.', '#...#', '#...#', '#####', '#...#', '#...#', '#...#'],
    'D': ['####.', '#...#', '#...#', '#...#', '#...#', '#...#', '####.'],
    'W': ['#...#', '#...#', '#...#', '#.#.#', '#.#.#', '##.##', '#...#'],
    'K': ['#...#', '#..#.', '#.#..', '##...', '#.#..', '#..#.', '#...#'],
    'S': ['.####', '#....', '#....', '.###.', '....#', '....#', '####.'],
}


def text_mask(text, font, gap, space, k):
    h = len(next(iter(font.values())))
    cols = []
    for ch in text:
        cols.append(np.zeros((h, space), bool) if ch == ' ' else np.array([[c == '#' for c in r] for r in font[ch]]))
        cols.append(np.zeros((h, gap), bool))
    m = np.concatenate(cols[:-1], axis=1)
    return np.kron(m, np.ones((k, k), bool)).astype(bool)


def shift(m, dy, dx):
    out = np.zeros_like(m)
    h, w = m.shape
    out[max(0, dy):h + min(0, dy), max(0, dx):w + min(0, dx)] = m[max(0, -dy):h - max(0, dy), max(0, -dx):w - max(0, dx)]
    return out


def dilate(m, r=1):
    out = m.copy()
    for dy in range(-r, r + 1):
        for dx in range(-r, r + 1):
            if abs(dy) + abs(dx) <= r + (1 if r > 1 else 0):
                out |= shift(m, dy, dx)
    return out


def round_corners(m):
    up, dn, lf, rt = shift(m, 1, 0), shift(m, -1, 0), shift(m, 0, 1), shift(m, 0, -1)
    corner = m & ((~up & ~lf) | (~up & ~rt) | (~dn & ~lf) | (~dn & ~rt))
    return m & ~corner


# ------------------------------------------------------------------ layout
title = round_corners(text_mask('FOUR WINDS', BIG, 2, 4, 2))
th, tw = title.shape
sub = text_mask('ROADWORKS', SMALL, 2, 3, 2)
sh_, sw = sub.shape
DEPTH = 5
board_h = sh_ + 12
board_w = sw + 22
arrow = board_h // 2 + 1
plaque_w = max(tw, board_w + arrow) + 44
plaque_h = th + DEPTH + 10 + board_h + 30
W, H = plaque_w + 8, plaque_h + 8
canvas = np.zeros((H, W, 4), np.uint8)
yy, xx = np.indices((H, W))


def put(mask, color):
    canvas[mask, :3] = color
    canvas[mask, 3] = 255


# ------------------------------------------------------------------ plaque: leather, brass frame, compass rose
px0, py0 = 4, 4
plaque = (xx >= px0) & (xx < px0 + plaque_w) & (yy >= py0) & (yy < py0 + plaque_h)
cut = 9
for dy in range(cut):
    for dx in range(cut - dy):
        for cx, cy in ((px0 + dx, py0 + dy), (px0 + plaque_w - 1 - dx, py0 + dy),
                       (px0 + dx, py0 + plaque_h - 1 - dy), (px0 + plaque_w - 1 - dx, py0 + plaque_h - 1 - dy)):
            plaque[cy, cx] = False
put(dilate(plaque, 1) & ~plaque, INK)
inner = plaque.copy()
for _ in range(4):
    inner = inner & shift(inner, 1, 0) & shift(inner, -1, 0) & shift(inner, 0, 1) & shift(inner, 0, -1)
ring = plaque & ~inner
put(ring, BRASS_2)
put(ring & ~shift(plaque, 1, 0), BRASS_HI)
put(ring & ~shift(plaque, 0, 1) & shift(plaque, 1, 0), BRASS_1)
put(ring & ~shift(plaque, -1, 0), BRASS_SH)
put(ring & ~shift(plaque, 0, -1) & shift(plaque, -1, 0), BRASS_3)
inner_edge = inner & ~(shift(inner, 1, 0) & shift(inner, -1, 0) & shift(inner, 0, 1) & shift(inner, 0, -1))
put(inner_edge, DARK)
leather = inner & ~inner_edge
noise = rng.random((H, W))
put(leather, LEATHER)
put(leather & (noise < 0.22), LEATHER_M)
put(leather & (noise > 0.93), LEATHER_HI)
put(leather & (noise > 0.80) & (noise < 0.86), LEATHER_D)
# stitched seam just inside the frame
seam = inner.copy()
for _ in range(3):
    seam = seam & shift(seam, 1, 0) & shift(seam, -1, 0) & shift(seam, 0, 1) & shift(seam, 0, -1)
seam_line = seam & ~(shift(seam, 1, 0) & shift(seam, -1, 0) & shift(seam, 0, 1) & shift(seam, 0, -1))
put(seam_line & (((xx + yy) % 4) < 2), STITCH)
# compass rose centred behind the title: ring and an eight-point star
ccx, ccy = px0 + plaque_w / 2, py0 + plaque_h * 0.5
R = plaque_h * 0.42
rr = np.hypot(xx - ccx, yy - ccy)
ang = np.arctan2(yy - ccy, xx - ccx)
put(leather & (rr > R - 2) & (rr < R - 1), LEATHER_DD)
put(leather & (rr >= R - 1) & (rr < R), LEATHER_HI)


def star(points, outer, inner_r, rot):
    a = (ang - rot) % (2 * math.pi / points)
    a = np.minimum(a, 2 * math.pi / points - a)
    # radius of the star outline at this angle (linear between tip and notch)
    lim = outer - (outer - inner_r) * (a / (math.pi / points))
    return rr < lim


big_star = leather & star(4, R * 1.18, R * 0.2, 0)
small_star = leather & star(4, R * 0.8, R * 0.16, math.pi / 4) & ~big_star
put(small_star, LEATHER_D)
put(big_star, LEATHER_DD)
half = np.sin(2 * ang) > 0
put(big_star & half, LEATHER_D)
put(big_star & ~shift(big_star, 1, 0), LEATHER_HI)
put(big_star & ~shift(big_star, 0, 1), LEATHER_HI)
put(leather & (rr < 3), BRASS_2)
put(leather & (rr < 1.5), BRASS_HI)
# brass studs in the corners
for sx, sy in ((px0 + 11, py0 + 11), (px0 + plaque_w - 12, py0 + 11), (px0 + 11, py0 + plaque_h - 12),
               (px0 + plaque_w - 12, py0 + plaque_h - 12)):
    stud = (np.abs(xx - sx) <= 1) & (np.abs(yy - sy) <= 1)
    put(dilate(stud, 1) & ~stud, INK)
    put(stud, BRASS_2)
    canvas[sy - 1, sx - 1, :3] = BRASS_HI
    canvas[sy + 1, sx + 1, :3] = BRASS_SH

# ------------------------------------------------------------------ FOUR WINDS
ox = px0 + (plaque_w - tw) // 2
oy = py0 + 14
big = np.zeros((H, W), bool)
big[oy:oy + th, ox:ox + tw] = title
extr = np.zeros_like(big)
for d in range(1, DEPTH + 1):
    extr |= shift(big, d, 0)
solid = big | extr
put(dilate(solid, 2) & ~dilate(solid, 1), INK)
put(dilate(solid, 1) & ~solid, DARK)
for d in range(DEPTH, 0, -1):
    layer = shift(big, d, 0) & ~big
    put(layer, LEATHER_DD if d == 1 else LEATHER_D if d == DEPTH else LEATHER)
side_seam = extr & ~big & shift(big, 3, 0) & ~shift(big, 2, 0) & (xx % 3 == 0)
put(side_seam, STITCH)
grad = [BRASS_HI, BRASS_1, BRASS_1, BRASS_1, BRASS_2, BRASS_2, BRASS_2, BRASS_2, BRASS_2, BRASS_3, BRASS_3, BRASS_3,
        BRASS_3, BRASS_4, BRASS_4, BRASS_4, BRASS_4, BRASS_4, BRASS_SH, BRASS_SH]
for r in range(th):
    put(big & (yy == oy + r), grad[r * len(grad) // th])
hammer = big & (rng.random((H, W)) < 0.10)
put(hammer & (yy < oy + th // 2), BRASS_2)
put(hammer & (yy >= oy + th // 2), BRASS_SH)
top = big & ~shift(big, 1, 0)
second = big & shift(top, 1, 0)
left = big & ~shift(big, 0, 1)
right = big & ~shift(big, 0, -1)
bottom = big & ~shift(big, -1, 0)
put(second, BRASS_1)
put(left & ~top, BRASS_HI)
put(right & ~top, BRASS_3)
put(bottom, BRASS_SH)
put(top, BRASS_HI)
glints = top & left
put(glints, BRASS_W)
for gy, gx in zip(*np.nonzero(glints)):
    if gx + 1 < W and big[gy, gx + 1]:
        canvas[gy, gx + 1, :3] = BRASS_W

# ------------------------------------------------------------------ ROADWORKS on an oak arrow
bx0 = px0 + (plaque_w - board_w - arrow) // 2
by0 = oy + th + DEPTH + 10
board = (xx >= bx0) & (xx < bx0 + board_w) & (yy >= by0) & (yy < by0 + board_h)
for k in range(arrow):
    board |= (xx == bx0 + board_w + k) & (yy >= by0 + k) & (yy < by0 + board_h - k)
for dy, dx in ((0, 0), (0, 1), (1, 0), (board_h - 1, 0), (board_h - 1, 1), (board_h - 2, 0)):
    board[by0 + dy, bx0 + dx] = False
thick = shift(board, 3, 0) & ~board
put(dilate(board | thick, 2) & ~dilate(board | thick, 1), INK)
put(dilate(board | thick, 1) & ~(board | thick), DARK)
put(thick, OAK_DD)
put(thick & shift(board, 1, 0), OAK_SH)
put(board, OAK)
for gy in range(by0 + 3, by0 + board_h - 2, 5):
    for gx in range(bx0, bx0 + board_w + arrow):
        if board[gy, gx] and rng.random() < 0.7:
            canvas[gy, gx, :3] = OAK_GR if rng.random() < 0.8 else OAK_2
put(board & (rng.random((H, W)) < 0.05), OAK_2)
put(board & ~shift(board, 1, 0), OAK_HI)
put(board & shift(board, 1, 0) & ~shift(board, 2, 0), OAK_HI)
put(board & ~shift(board, -1, 0), OAK_SH)
for nx in (bx0 + 5, bx0 + board_w + arrow - 9):
    for ny in (by0 + 4, by0 + board_h - 6):
        canvas[ny, nx, :3] = (70, 64, 66)
        canvas[ny, nx + 1, :3] = (110, 104, 104)
        canvas[ny + 1, nx, :3] = (52, 46, 48)
        canvas[ny + 1, nx + 1, :3] = (70, 64, 66)
letters = np.zeros((H, W), bool)
lx, ly = bx0 + 11, by0 + 6
letters[ly:ly + sh_, lx:lx + sw] = sub
put(shift(letters, 1, 1) & board & ~letters, OAK_DD)
put(shift(letters, 1, 0) & board & ~letters, OAK_SH)
put(letters, CREAM)
put(letters & ~shift(letters, 1, 0), CREAM_HI)
put(letters & ~shift(letters, -1, 0), CREAM_SH)

ys, xs = np.nonzero(canvas[..., 3] > 0)
crop = canvas[ys.min():ys.max() + 1, xs.min():xs.max() + 1]
img = Image.fromarray(crop, 'RGBA')
img = img.resize((img.width * SCALE, img.height * SCALE), Image.NEAREST)
img.save(OUT)
print(OUT, img.size, 'pixel size', crop.shape[1], crop.shape[0])
