"""A night in (Andrew 2026-12-07: "LL mascot sitting on the couch, flipping the channels - bored, then flips to
gielinor games and is excited as hell"). A film in the flask pool: over the back of the couch he sinks through
static, a test card, a price chart and a fishing show; then the lineup comes on, the title lands in a close-up,
and he is jumping on the cushions. The reveal is painted after the show's own thumbnail (his reference): the
contestants queued on the grass, a pot of gold bars, the title top and centre in lettering of our own."""
from hires_kit import *
from hires_batch2c import sm, poly
from hires_theme import logo, outline
from hires_raids import blackout

FILM = 82                                                                       # 11.5 s (Andrew on the 16 s cut: "it's almost too long")
BAR = 20                                                                        # two rows of cells
SCALE = 0.62
GOLD, GREEN, GLOW = np.array((236.0, 200, 110)), np.array((140.0, 200, 140)), np.array((190.0, 255, 170))
SX0, SY0, SW, SH = 30, 28, 155, 92                                              # the screen, in the wide shot
COUCH = 194                                                                     # the top of the couch's back
SEAT = 146                                                                      # where he sits, across the frame
# what is on, from which frame: he flips faster as he gives up
GUIDE = [(0, "static"), (7, "bars"), (14, "chart"), (22, "fish"), (30, "bars"), (33, "static"), (36, "chart"), (39, "gg")]
CLOSE, WILD, OUT = 45, 61, 79                                                    # the close-up, the party, the fade

def arr(im): return np.asarray(im, float)

def canvas(w, h, colour=(0, 0, 0)):
    im = Image.new("RGB", (w, h), colour)
    return im, ImageDraw.Draw(im)

def shade(c, f): return tuple(int(min(255, v * f)) for v in c)

# ---- lettering of our own: five by seven, scaled without smoothing ----
FONT = {
    "G": ("01110", "10001", "10000", "10111", "10001", "10001", "01110"),
    "I": ("11111", "00100", "00100", "00100", "00100", "00100", "11111"),
    "E": ("11111", "10000", "10000", "11110", "10000", "10000", "11111"),
    "L": ("10000", "10000", "10000", "10000", "10000", "10000", "11111"),
    "N": ("10001", "11001", "10101", "10101", "10011", "10001", "10001"),
    "O": ("01110", "10001", "10001", "10001", "10001", "10001", "01110"),
    "R": ("11110", "10001", "10001", "11110", "10100", "10010", "10001"),
    "A": ("01110", "10001", "10001", "11111", "10001", "10001", "10001"),
    "M": ("10001", "11011", "10101", "10101", "10001", "10001", "10001"),
    "S": ("01111", "10000", "10000", "01110", "00001", "00001", "11110"),
}

NARROW = {
    "G": ("0111", "1000", "1000", "1011", "1001", "0111"),
    "I": ("1110", "0100", "0100", "0100", "0100", "1110"),
    "E": ("1111", "1000", "1110", "1000", "1000", "1111"),
    "L": ("1000", "1000", "1000", "1000", "1000", "1111"),
    "N": ("1001", "1101", "1101", "1011", "1011", "1001"),
    "O": ("0110", "1001", "1001", "1001", "1001", "0110"),
    "R": ("1110", "1001", "1001", "1110", "1010", "1001"),
}

def word(text, lw, lh, gap, font=None):
    out = np.zeros((lh, len(text) * (lw + gap) - gap))
    for i, ch in enumerate(text):
        g = np.array([[int(c) for c in row] for row in (font or FONT)[ch]], np.uint8) * 255
        out[:, i * (lw + gap):i * (lw + gap) + lw] = arr(Image.fromarray(g).resize((lw, lh), Image.NEAREST)) / 255
    return out

def put(cv, m, x, y, colour, a=1.0):
    h, w = m.shape
    x0, y0, x1, y1 = max(0, x), max(0, y), min(cv.shape[1], x + w), min(cv.shape[0], y + h)
    if x0 >= x1 or y0 >= y1: return
    mm = m[y0 - y:y1 - y, x0 - x:x1 - x][..., None] * a
    cv[y0:y1, x0:x1] = cv[y0:y1, x0:x1] * (1 - mm) + np.array(colour, float) * mm

def ink_line(cv, a, b, colour, width=3):
    im = Image.new("L", (W, H), 0); ImageDraw.Draw(im).line((a, b), fill=255, width=width)
    m = arr(im)[..., None] / 255
    cv[:] = cv * (1 - m) + np.array(colour, float) * m

def ink_poly(cv, pts, colour):
    m = poly([(float(x), float(y)) for x, y in pts])
    cv[:] = cv * (1 - m) + np.array(colour, float) * m

def sparkle(cv, x, y, s, colour):
    line(cv, (x - s, y), (x + s, y), colour, 1.0)
    line(cv, (x, y - s * 1.4), (x, y + s * 1.4), colour, 1.0)

# ---- the contestants: blocky folk, one hair colour and one shirt each ----
CAST = [((240, 214, 90), (150, 150, 162), True), ((112, 72, 44), (176, 62, 52), False), ((228, 122, 44), (70, 112, 184), False),
        ((70, 202, 196), (192, 92, 152), False), ((236, 236, 236), (92, 152, 92), False), ((52, 46, 46), (204, 162, 72), False),
        ((152, 92, 204), (122, 122, 134), False)]
SKIN = (226, 178, 138)

def fig(d, cx, base, s, hair, shirt, mohawk=False, up=0.0):
    hip, sh = base - 1.0 * s, base - 2.5 * s
    top = sh - 1.05 * s
    for sx in (-1, 1): d.rectangle((cx + sx * 0.32 * s - 0.24 * s, hip, cx + sx * 0.32 * s + 0.24 * s, base), fill=(52, 46, 60))
    for sx in (-1, 1):                                                          # arms: down, or thrown up
        if up > 0: d.line((cx + sx * 0.8 * s, sh + 0.2 * s, cx + sx * 1.3 * s, sh - 0.9 * s * up), fill=SKIN, width=max(2, int(0.34 * s)))
        else: d.rectangle((cx + sx * 1.0 * s - 0.17 * s, sh, cx + sx * 1.0 * s + 0.17 * s, sh + 1.25 * s), fill=shade(shirt, 0.8))
    d.polygon([(cx - 0.85 * s, sh), (cx + 0.85 * s, sh), (cx + 0.6 * s, hip), (cx - 0.6 * s, hip)], fill=shirt)
    d.polygon([(cx - 0.5 * s, top + 0.25 * s), (cx - 0.3 * s, top), (cx + 0.3 * s, top), (cx + 0.5 * s, top + 0.25 * s), (cx + 0.42 * s, sh), (cx - 0.42 * s, sh)], fill=SKIN)
    d.polygon([(cx - 0.56 * s, top + 0.45 * s), (cx - 0.36 * s, top - 0.14 * s), (cx + 0.36 * s, top - 0.14 * s), (cx + 0.56 * s, top + 0.45 * s), (cx + 0.3 * s, top + 0.22 * s), (cx - 0.3 * s, top + 0.22 * s)], fill=hair)
    if mohawk: d.polygon([(cx - 0.14 * s, top + 0.1 * s), (cx, top - 0.75 * s), (cx + 0.14 * s, top + 0.1 * s)], fill=hair)

def pot(d, x, y, s):
    """the prize: a black pot, gold bars standing out of it. (x, y): the middle of its rim"""
    d.ellipse((x - s, y - 0.3 * s, x + s, y + 0.3 * s), fill=(44, 44, 50))
    for j in range(6):
        bx = x - 0.75 * s + j * 0.27 * s; hgt = (0.75 + 0.3 * ((j * 7) % 3)) * s
        d.polygon([(bx, y), (bx + 0.1 * s, y - hgt), (bx + 0.34 * s, y - hgt), (bx + 0.24 * s, y)], fill=(240, 200, 70))
        d.line((bx + 0.1 * s, y - hgt, bx + 0.34 * s, y - hgt), fill=(255, 238, 140), width=max(1, int(0.08 * s)))
    d.chord((x - s, y - 0.3 * s, x + s, y + 0.3 * s), 0, 180, fill=(30, 30, 36))
    d.rounded_rectangle((x - 0.95 * s, y, x + 0.95 * s, y + 1.5 * s), int(0.45 * s), fill=(26, 26, 30))
    d.rectangle((x - 0.95 * s, y + 0.45 * s, x + 0.95 * s, y + 0.6 * s), fill=(150, 124, 60))

# ---- what is on ----
def ch_static(f):
    n = np.kron(np.random.RandomState(4100 + f).rand(SH // 4 + 1, SW // 3 + 1), np.ones((4, 3)))[:SH, :SW]
    band = np.exp(-((np.arange(SH)[:, None] - (f * 13) % SH) / 7.0) ** 2)
    return ((40 + 150 * n) * (0.75 + 0.5 * band))[..., None] * np.array((1.0, 1.0, 1.05))

def ch_bars(f):
    im, d = canvas(SW, SH, (16, 16, 16)); bw = SW / 7
    for i, c in enumerate([(180, 180, 180), (180, 180, 30), (30, 180, 180), (30, 180, 30), (180, 30, 180), (180, 30, 30), (30, 30, 180)]):
        d.rectangle((i * bw, 0, (i + 1) * bw, SH * 0.7), fill=c)
    for i, c in enumerate([(30, 30, 180), (16, 16, 16), (180, 30, 180), (16, 16, 16), (30, 180, 180), (16, 16, 16), (180, 180, 180)]):
        d.rectangle((i * bw, SH * 0.7, (i + 1) * bw, SH * 0.8), fill=c)
    d.rectangle((SW * 0.3, SH * 0.82, SW * 0.5, SH), fill=(200, 200, 200))
    return arr(im) * (0.92 + 0.08 * math.sin(f * 2.1))

_WALK = np.cumsum(np.random.RandomState(4200).randn(240)); _WALK = (_WALK - _WALK.min()) / (_WALK.max() - _WALK.min())
_VOL = np.random.RandomState(4201).rand(240)

def ch_chart(f):
    """the Grand Exchange channel: a line going nowhere, volume under it, a ticker crawling"""
    im, d = canvas(SW, SH, (12, 18, 30))
    for x in range(0, SW + 22, 22): d.line((x - (f * 2) % 22, 0, x - (f * 2) % 22, SH - 14), fill=(28, 38, 58))
    for y in range(10, SH - 14, 18): d.line((0, y, SW, y), fill=(28, 38, 58))
    for x in range(2, SW, 8):
        v = _VOL[(x // 8 + f // 2) % 240]
        d.rectangle((x, SH - 16 - 4 - 12 * v, x + 5, SH - 16), fill=(140, 58, 58) if v > 0.5 else (58, 120, 76))
    d.line([(x, 14 + 40 * _WALK[(x // 3 + f) % 240]) for x in range(0, SW + 3, 3)], fill=(90, 180, 110), width=2)
    d.rectangle((0, SH - 13, SW, SH), fill=(22, 28, 44))
    for i in range(8):
        x = (i * 26 - f * 4) % (SW + 26) - 13
        d.rectangle((x, SH - 10, x + 14, SH - 5), fill=(124, 124, 92))
    d.ellipse((6, 5, 20, 19), fill=(204, 168, 62))
    return arr(im)

def ch_fish(f):
    """fishing at dusk: the float bobs, nothing bites"""
    yy = np.arange(SH)[:, None, None] * np.ones((1, SW, 1))
    img = ramp([(58, 66, 98), (124, 102, 100), (172, 126, 92)], np.clip(yy[..., 0] / 52, 0, 1))
    water = np.array([34.0, 62, 92]) * (1 + 0.25 * (((yy + f) % 6) < 1))
    img = np.where(yy > 52, water, img)
    im = Image.fromarray(np.clip(img, 0, 255).astype(np.uint8)); d = ImageDraw.Draw(im)
    d.ellipse((112, 36, 130, 54), fill=(224, 172, 112))
    d.rectangle((0, 52, SW, 53), fill=(90, 96, 110))
    d.polygon([(0, 60), (52, 64), (66, SH), (0, SH)], fill=(20, 26, 24))
    d.ellipse((33, 31, 43, 41), fill=(26, 30, 34)); d.rectangle((33, 41, 44, 64), fill=(26, 30, 34))
    bob = round(1.5 * math.sin(f * 0.9))
    d.line((42, 46, 100, 18), fill=(70, 58, 44), width=2)
    d.line((100, 18, 100, 62 + bob), fill=(150, 150, 150))
    d.ellipse((97, 60 + bob, 103, 66 + bob), fill=(204, 52, 42))
    return arr(im)

def ch_gg(f):
    """the show, as the small screen has it: sky, grass, the queue, the pot, a title top left"""
    yy = np.arange(SH)[:, None] * np.ones((1, SW))
    img = ramp([(100, 168, 240), (176, 214, 250)], np.clip(yy / 52, 0, 1))
    im = Image.fromarray(np.clip(img, 0, 255).astype(np.uint8)); d = ImageDraw.Draw(im)
    for i in range(8): d.ellipse((i * 22 - 14, 40 + (i % 3) * 3, i * 22 + 14, 62), fill=(46 + 6 * (i % 2), 104 + 8 * (i % 3), 56))
    d.rectangle((0, 56, SW, SH), fill=(104, 186, 84))
    d.polygon([(40, 62), (SW, 70), (SW, SH), (78, SH)], fill=(196, 170, 120))
    n = len(CAST)
    for i in range(n - 1, -1, -1):
        k = i / (n - 1)
        hop = 2 * max(0.0, math.sin(2 * math.pi * (f / 6 + i * 0.17)))
        fig(d, 140 - 78 * k, 90 - 20 * k - hop, 9.5 - 4.5 * k, *CAST[i], up=1.0 if (i + f // 3) % 2 == 0 else 0.0)
    pot(d, 24, 66, 13)
    d.rounded_rectangle((4, 4, 70, 15), 3, fill=(36, 104, 220)); d.rectangle((9, 8, 65, 11), fill=(236, 240, 250))
    out = arr(im)
    put(out, word("GAMES", 9, 13, 2), 6, 19, (28, 76, 190)); put(out, word("GAMES", 9, 13, 2), 5, 18, (250, 250, 255))
    return out

CHANNELS = {"static": ch_static, "bars": ch_bars, "chart": ch_chart, "fish": ch_fish, "gg": ch_gg}

def on_air(f):
    name, since = "static", 0
    for start, n in GUIDE:
        if f >= start: name, since = n, start
    return name, f - since

# ---- the close-up: the title card ----
def title_card(f, u):
    sky = ramp([(96, 164, 240), (150, 200, 248), (196, 226, 250)], np.clip((YY - 16) / 130, 0, 1))
    im = Image.fromarray(np.clip(sky, 0, 255).astype(np.uint8)); d = ImageDraw.Draw(im)
    for i in range(10): d.ellipse((i * 26 - 18, 118 + (i % 3) * 5, i * 26 + 18, 158), fill=(44 + 6 * (i % 2), 100 + 8 * (i % 3), 54))
    d.rectangle((0, 150, W, H), fill=(104, 186, 84))
    d.polygon([(70, 160), (W, 176), (W, H), (128, H)], fill=(196, 170, 120))
    n = len(CAST)
    for i in range(n - 1, -1, -1):                                              # the queue, back to front
        k = i / (n - 1)
        hop = 4 * max(0.0, math.sin(2 * math.pi * (f / 6 + i * 0.17))) * sm(0.3, 0.45, u)
        fig(d, 184 - 112 * k, 220 - 46 * k - hop, 19 - 9 * k, *CAST[i], up=sm(0.3, 0.45, u) if (i + f // 3) % 2 == 0 else 0.0)
    pot(d, 38, 170, 26)
    cv = arr(im).copy()
    for j in range(5):                                                          # the gold catches the light
        tw = max(0.0, math.sin(2 * math.pi * (f / 7 + j * 0.23)))
        sparkle(cv, 18 + j * 10, 146 + (j * 5) % 11, 3, np.array((255.0, 250, 200)) * tw * 0.7)
    cv *= (0.93 + 0.07 * ((YY % 4) > 0))[..., None]                             # it is still a television
    return cv

def title(cv, u):
    """The words, over the finished picture. A cell holds one ink on the panel's dark, so the letters are
    bright on a dark board and every stroke sits on the half-cell grid; a blue rule stands in for the plate."""
    a1, a2 = sm(0.10, 0.18, u), sm(0.30, 0.38, u)
    board = max(a1, a2)
    if board > 0: cv[20:120] = cv[20:120] * (1 - 0.94 * board) + np.array((22.0, 26, 40)) * 0.94 * board
    if a1 > 0:                                                                  # GIELINOR drops in
        put(cv, word("GIELINOR", 20, 30, 5, NARROW), 10, 30 - 10 * round(2 * (1 - a1)), (236, 242, 255), a1)
        put(cv, np.ones((5, 195)), 10, 65, (60, 130, 240), a1)
    if a2 > 0:                                                                  # GAMES lands under it
        put(cv, word("GAMES", 25, 35, 5), 35, 75, (255, 226, 130), a2)
        flash = a2 * (1 - sm(0.38, 0.5, u))
        if flash > 0: glow(cv, W / 2, 92, 70, (255, 244, 200), 0.35 * flash)
        q = sm(0.36, 0.95, u)
        if 0 < q < 1:
            for i, (x, y) in enumerate(phyllotaxis(W / 2, 150, 12, 30)):
                sparkle(cv, W / 2 + (x - W / 2) * (0.6 + 1.2 * q), 150 + (y - 150) * (0.5 + 0.8 * q), 2 + (i % 3 == 0), GOLD * (1 - q))

# ---- the room ----
def room():
    wall = np.array([40.0, 42, 52]) * (0.6 + 0.5 * fbm(4301, (26, 11, 5))[..., None])
    wall = wall + hex_mask(19, W / 2, 80, math.pi / 6, 1.5)[..., None] * np.array([8.0, 16, 14])
    im = Image.fromarray(np.clip(wall, 0, 255).astype(np.uint8)); d = ImageDraw.Draw(im)
    d.rectangle((0, 152, W, H), fill=(30, 30, 34))
    d.rectangle((36, 134, 179, 152), fill=(58, 44, 34)); d.line((36, 134, 179, 134), fill=(88, 66, 50))
    d.rectangle((100, SY0 + SH + 4, 115, 134), fill=(24, 24, 28))
    d.rounded_rectangle((SX0 - 5, SY0 - 5, SX0 + SW + 4, SY0 + SH + 4), 4, fill=(20, 20, 24), outline=(70, 70, 78))
    return arr(im)

def couch():
    im = Image.new("L", (W, H), 0); d = ImageDraw.Draw(im)
    d.rounded_rectangle((12, COUCH, 202, H + 20), 14, fill=255)
    for x in (0, 188): d.rounded_rectangle((x, COUCH - 10, x + 26, H + 20), 10, fill=255)
    m = arr(im) / 255
    col = np.array([96.0, 48, 64]) * (0.8 + 0.4 * fbm(4311, (12, 5, 3)))[..., None]
    col[(np.abs(XX - 107) < 1.3) & (YY > COUCH + 4)] *= 0.55                    # two cushions
    top = np.clip(m - np.roll(m, 4, axis=0), 0, 1); top[:4] = 0                 # the edge the screen lights
    return m[..., None], col, top[..., None]

def place(m, x, y):
    out = np.zeros((H, W), bool); h, w = m.shape
    x0, y0, x1, y1 = max(0, x), max(0, y), min(W, x + w), min(H, y + h)
    if x0 < x1 and y0 < y1: out[y0:y1, x0:x1] = m[y0 - y:y1 - y, x0 - x:x1 - x]
    return out[..., None]

def flask_couch():
    sil, gold, cap = (arr(Image.fromarray((m * 255).astype(np.uint8)).resize((int(m.shape[1] * SCALE), int(m.shape[0] * SCALE)), Image.NEAREST)) > 128 for m in logo())
    edge = outline(sil, 1)
    bh, bw = sil.shape
    rows, cols = np.mgrid[0:bh, 0:bw]
    up = (bh - rows) / bh
    WALL = room()
    CM, CCOL, CTOP = couch()
    scan = (0.86 + 0.14 * ((np.arange(SH) % 3) > 0))[:, None, None]
    flips = [s for s, _ in GUIDE[1:]]
    burst = [(math.cos(i * GOLDEN_ANGLE), math.sin(i * GOLDEN_ANGLE), 12 + 7 * math.sqrt(i)) for i in range(1, 15)]
    bubbles = Motes(4331, 14, lambda r: (r.rand() * bw, bh, 6 * (r.rand() - 0.5), -bh * (0.5 + 0.5 * r.rand()), 0))

    def guy(cv, t, rise, level, tone, lean=0.0, squash=0.0, capfly=0.0, light=None):
        """rise: how much of him shows over the couch. tone: 0 flat and grey, 1 lit up."""
        sy = np.clip(rows - np.round(squash * up).astype(int), 0, bh - 1)
        sx = np.clip(cols - np.round(lean * up ** 1.2).astype(int), 0, bw - 1)
        x, y = int(SEAT - bw / 2), int(COUCH - rise)
        S, E, Gm = place(sil[sy, sx], x, y), place(edge[sy, sx], x, y), place(gold[sy, sx], x, y)
        Cm = place(cap[sy, sx], x, int(y - capfly))
        surface = y + bh * (1 - 0.86 * level) + 1.5 * np.sin(XX * 0.3 + 2 * math.pi * t * 16)
        v = np.clip(noise(4321, 8, t) * 0.6 + 0.5 * (1 - (YY - surface) / 45), 0, 1)
        fluid = ramp([(64, 92, 78), (84, 116, 96), (106, 136, 114)], v) * (1 - tone) + ramp([(70, 150, 86), (120, 200, 120), (168, 232, 150)], v) * tone
        inner = np.where((YY > surface)[..., None], fluid, np.array((48.0, 70, 64)))
        if tone > 0.6:                                                          # fizzing
            tmp = np.zeros_like(cv)
            for t0, (px, py, vx, vy, g) in bubbles.p:
                q = (t * 12 + t0) % 1.0
                stamp(tmp, x + px + vx * q, y + py + vy * q, (70, 90, 60), 2.0)
            inner = inner + tmp * (YY > surface)[..., None]
        rim = GREEN * (0.72 + 0.28 * tone)
        if light is not None: rim = rim * 0.75 + light * 0.3
        cv[:] = cv * (1 - S) + inner * S
        cv[:] = cv * (1 - E) + rim * E
        cv[:] = cv * (1 - Gm) + GOLD * (0.55 + 0.5 * tone) * Gm
        cv[:] = cv * (1 - Cm) + GOLD * (0.6 + 0.5 * tone) * Cm
        return x, y, rim

    def wide(f, t):
        name, age = on_air(f)
        chan = CHANNELS[name](f)
        if age == 0 and f > 0: chan = 0.45 * chan + 0.55 * ch_static(f) + 40          # the flip itself
        avg = chan.mean((0, 1))
        cv = WALL.copy()
        glow(cv, SX0 + SW / 2, SY0 + SH / 2, 78, avg, 0.42)
        cv[SY0:SY0 + SH, SX0:SX0 + SW] = chan * scan
        party = f >= WILD
        if not party:
            bored = sm(0, GUIDE[-1][0] - 2, f)
            perk = sm(GUIDE[-1][0] + 2, CLOSE - 1, f)                                                # two frames of disbelief first
            rise = (66 - 36 * bored + 1.5 * wave(t, 12)) * (1 - perk) + (84 + 8 * math.sin(math.pi * perk)) * perk
            lean = (3 + 15 * bored) * (1 - perk)
            x, y, rim = guy(cv, t, rise, 0.5 - 0.15 * bored + 0.3 * perk, 0.3 - 0.12 * bored + 0.5 * perk, lean, light=avg)
            click = 1.0 if any(f in (s, s + 1) for s in flips) else 0.0
            hand = (SEAT - 48, COUCH - 14 + 8 * bored - 5 * click - 12 * perk)
            ink_line(cv, (x + bw * 0.14 + lean * 0.5, y + bh * 0.46), hand, rim, 3)   # the arm he flips with
            ink_poly(cv, [(hand[0] - 4, hand[1] - 15), (hand[0] + 3, hand[1] - 15), (hand[0] + 4, hand[1] + 2), (hand[0] - 3, hand[1] + 2)], (74, 74, 84))
            if click: glow(cv, hand[0], hand[1] - 15, 4, (255, 60, 50), 1.2)
        else:
            u = (f - WILD) / (OUT - WILD)
            q = (u * 3) % 1
            hop = abs(math.sin(math.pi * q))
            lean = 5 * math.sin(2 * math.pi * u * 2)
            fly = 36 * math.sin(math.pi * min(1.0, u * 3)) if u < 1 / 3 else 6 * hop
            x, y, rim = guy(cv, t, 84 + 56 * hop, 0.96, 1.0, lean, 7 * (1 - hop) ** 4 - 3 * hop, fly, light=avg)
            for sx in (-1, 1):                                                  # both arms up
                sh_ = (SEAT + sx * 26 + lean * 0.5, y + bh * 0.44)
                fist = (sh_[0] + sx * (15 + 4 * wave(t, 16, 0.25 * sx)), sh_[1] - 26 - 6 * hop)
                ink_line(cv, sh_, fist, rim, 5)
                ink_poly(cv, [(fist[0] - 4, fist[1] - 4), (fist[0] + 4, fist[1] - 4), (fist[0] + 4, fist[1] + 4), (fist[0] - 4, fist[1] + 4)], GLOW)
            neck = (SEAT + lean, y + 8)
            if u < 0.3: plume(cv, neck[0], neck[1], 0, -1, 56, 22, (t * 9) % 1, [(240, 255, 225), (180, 245, 160), (110, 200, 120), (60, 130, 80)], 4341, min(1.0, 1.4 - u * 4), wobble=0.12)
            if u < 0.4:                                                         # the remote goes over his shoulder
                w_ = u / 0.4; a = 9 * w_
                rx, ry = SEAT - 48 - 70 * w_, COUCH - 34 - 130 * math.sin(math.pi * w_ * 0.85) + 60 * w_
                dx, dy = 8 * math.cos(a), 8 * math.sin(a)
                ink_line(cv, (rx - dx, ry - dy), (rx + dx, ry + dy), (90, 90, 100), 5)
            for i, (dx, dy, rr) in enumerate(burst):                            # sparkles off each landing
                dd = rr * (0.5 + 1.8 * q)
                sparkle(cv, SEAT + dx * dd * 1.3, COUCH - 54 + dy * dd * 1.3 - 10 * q, 2 + (i % 3 == 0), GOLD * (1 - q) ** 1.5)
        lit = 0.5 + 0.6 * avg.mean() / 255
        cv = cv * (1 - CM) + CCOL * lit * CM
        cv += CTOP * avg * 0.55
        return cv

    def scene(t):
        f = int(round(t * FILM)) % FILM
        cv = title_card(f, (f - CLOSE) / (WILD - CLOSE)) if CLOSE <= f < WILD else wide(f, t)
        cv = feather(np.clip(cv, 0, 255))
        if CLOSE <= f < WILD: title(cv, (f - CLOSE) / (WILD - CLOSE))
        cv[:BAR] = BG; cv[H - BAR:] = BG
        dark = max(1 - f / 3, (f - OUT + 1) / 3 if f >= OUT else 0.0)           # in from the dark, and out to it
        return np.clip(blackout(cv, min(1.0, max(0.0, dark))), 0, 255)
    return ("flask", "a night in", scene, FILM)

RECIPES = [flask_couch]
