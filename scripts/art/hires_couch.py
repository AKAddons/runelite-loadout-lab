"""A night in (Andrew 2026-12-07: "LL mascot sitting on the couch, flipping the channels - bored, then flips to
gielinor games and is excited as hell"). A film in the flask pool: over the back of the couch he sinks through
static, a test card, a price chart and a fishing show; then the lineup comes on, the title lands on the screen,
and he is jumping on the cushions. The reveal is painted after the show's own thumbnail (his reference): the
contestants queued on the grass, a pot of gold bars, its wordmark in pixels of our own.
The first cut was flat shapes on a bare room and he called it "unfinished/pixelated": everything is now drawn
three times the size and shrunk (soft edges), shaded with a light side and a dark side, and grained like the
boss sprites; the room is furnished, the couch has cushions, and he is big, filled and lit by the screen.
There was a cut to a full-frame title card ("the zoom into the gielionr games is unnecessary"): the camera now
stays behind the couch and the title comes up on the television itself.
The show's host was a small figure at the far end of the queue, behind where the mascot jumps; Andrew wanted
"his face more prominent": he is now a bust the height of the screen, on its left (the thumbnail, turned round).
Paper squares fell through the party; Andrew: "no confetti". The party is him, the sparkles off his landings
and the thrown remote."""
from hires_kit import *
from hires_batch2c import sm
from hires_theme import logo, outline
from hires_raids import blackout

FILM = 75                                                                       # 10.5 s (Andrew on the 16 s cut: "it's almost too long")
BAR = 20                                                                        # two rows of cells
GOLD, GREEN, GLOW = np.array((236.0, 200, 110)), np.array((140.0, 200, 140)), np.array((190.0, 255, 170))
SX0, SY0, SW, SH = 30, 30, 155, 85                                              # the screen, in the wide shot
COUCH = 194                                                                     # the top of the couch's back
SEAT = 150                                                                      # where he sits, across the frame
# what is on, from which frame: he flips faster as he gives up
GUIDE = [(0, "static"), (7, "bars"), (14, "chart"), (22, "fish"), (30, "bars"), (33, "static"), (36, "chart"), (39, "gg")]
TITLE, WILD, OUT = 42, 54, 72                                                   # the title on the screen, the party, the fade

def arr(im): return np.asarray(im, float)
def shade(c, f): return tuple(int(max(0, min(255, v * f))) for v in c)

class Pen:
    """ImageDraw at three times the size: shapes come out with soft edges once shrunk, which the glyph match
    turns into lighter cells instead of a hard stair."""
    def __init__(self, w, h, base=None, ss=3):
        self.w, self.h, self.ss = w, h, ss
        self.im = Image.new("RGB", (w * ss, h * ss)) if base is None else Image.fromarray(np.clip(base, 0, 255).astype(np.uint8)).resize((w * ss, h * ss), Image.BILINEAR)
        self.d = ImageDraw.Draw(self.im)
    def _s(self, xy):
        return [(p[0] * self.ss, p[1] * self.ss) for p in xy] if isinstance(xy[0], (tuple, list)) else [v * self.ss for v in xy]
    def rectangle(self, xy, fill): self.d.rectangle(self._s(xy), fill=fill)
    def ellipse(self, xy, fill): self.d.ellipse(self._s(xy), fill=fill)
    def polygon(self, xy, fill): self.d.polygon(self._s(xy), fill=fill)
    def chord(self, xy, a, b, fill): self.d.chord(self._s(xy), a, b, fill=fill)
    def line(self, xy, fill, width=1): self.d.line(self._s(xy), fill=fill, width=max(1, int(width * self.ss)))
    def rounded(self, xy, r, fill=None, outline=None, width=1):
        self.d.rounded_rectangle(self._s(xy), r * self.ss, fill=fill, outline=outline, width=max(1, int(width * self.ss)))
    def done(self): return arr(self.im.resize((self.w, self.h), Image.LANCZOS))

_SPECK = np.kron(np.random.RandomState(4391).rand(H // 3 + 1, W // 3 + 1), np.ones((3, 3)))[:H, :W] - 0.5
_HATCH = np.sin((XX + YY * 0.7) * 0.9) * np.sin((XX - YY * 0.7) * 0.55)

def grain(img, amount=0.5, y0=0, x0=0):
    """the boss sprites' surface grain (fit): a hatch and a speck, so no fill lies flat"""
    h, w = img.shape[:2]
    return img * (1 + amount * (0.2 * _HATCH[y0:y0 + h, x0:x0 + w] + 0.3 * _SPECK[y0:y0 + h, x0:x0 + w]))[..., None]

# ---- the show's wordmark, in pixels of our own ----
# The real one is all white: GIELINOR small between two bars, GAMES heavy under it, a bar under that. A cell holds
# one ink on the panel's dark, so it is drawn white on a dark board, every stroke on the half-cell grid
# (2.5 x 5 pixels: the quadrant glyphs draw those exactly).
BIG = {
    "G": ("01110", "10001", "10000", "10111", "10001", "01110"),
    "A": ("01110", "10001", "10001", "11111", "10001", "10001"),
    "M": ("10001", "11011", "10101", "10001", "10001", "10001"),
    "E": ("11111", "10000", "11110", "10000", "10000", "11111"),
    "S": ("01111", "10000", "01110", "00001", "00001", "11110"),
}
SMALL = {
    "G": ("111", "100", "101", "101", "111"),
    "I": ("1", "1", "1", "1", "1"),
    "E": ("111", "100", "110", "100", "111"),
    "L": ("100", "100", "100", "100", "111"),
    "N": ("1001", "1101", "1011", "1001", "1001"),
    "O": ("111", "101", "101", "101", "111"),
    "R": ("110", "101", "110", "101", "101"),
    "A": ("010", "101", "111", "101", "101"),
    "M": ("10001", "11011", "10101", "10001", "10001"),
    "S": ("111", "100", "111", "001", "111"),
}
WHITE, BOARD = (250, 250, 255), np.array((22.0, 26, 40))

def word(text, font, px, py, lead=0.0):
    """text as a mask. px, py: one font pixel in screen pixels (2.5 is half a cell); lead: empty pixels before
    it. Built at twice the size and halved, so an edge on a half pixel is exact."""
    parts = []
    for ch in text:
        g = np.array([[int(c) for c in row] for row in font[ch]], float)
        parts += [g, np.zeros((g.shape[0], 1))]
    big = np.kron(np.concatenate(parts[:-1], 1), np.ones((int(py * 2), int(px * 2))))
    big = np.pad(big, ((0, 0), (int(lead * 2), 0)))
    if big.shape[1] % 2: big = np.pad(big, ((0, 0), (0, 1)))
    return big.reshape(big.shape[0] // 2, 2, big.shape[1] // 2, 2).mean((1, 3))

def put(cv, m, x, y, colour, a=1.0):
    h, w = m.shape
    x0, y0, x1, y1 = max(0, x), max(0, y), min(cv.shape[1], x + w), min(cv.shape[0], y + h)
    if x0 >= x1 or y0 >= y1: return
    mm = m[y0 - y:y1 - y, x0 - x:x1 - x][..., None] * a
    cv[y0:y1, x0:x1] = cv[y0:y1, x0:x1] * (1 - mm) + np.array(colour, float) * mm

def sparkle(cv, x, y, s, colour):
    line(cv, (x - s, y), (x + s, y), colour, 1.0)
    line(cv, (x, y - s * 1.4), (x, y + s * 1.4), colour, 1.0)

# ---- the contestants: blocky folk, each with a light side and a shadow side ----
CAST = [((240, 214, 90), (156, 156, 168), True), ((112, 72, 44), (184, 64, 54), False), ((228, 122, 44), (72, 116, 192), False),
        ((70, 202, 196), (198, 96, 158), False), ((236, 236, 236), (94, 158, 94), False), ((52, 46, 46), (210, 168, 74), False),
        ((152, 92, 204), (126, 126, 140), False)]
SKIN = (232, 184, 142)

def fig(d, cx, base, s, hair, shirt, mohawk=False, up=0.0, ground=None):
    hip, sh = base - 1.0 * s, base - 2.5 * s
    top = sh - 1.05 * s
    g = base if ground is None else ground
    d.ellipse((cx - 1.0 * s, g - 0.16 * s, cx + 1.3 * s, g + 0.22 * s), fill=(70, 132, 62))                 # where he stands
    for sx in (-1, 1):
        d.rectangle((cx + sx * 0.32 * s - 0.25 * s, hip, cx + sx * 0.32 * s + 0.25 * s, base), fill=(64, 58, 78) if sx < 0 else (46, 42, 58))
        d.rectangle((cx + sx * 0.32 * s - 0.3 * s, base - 0.2 * s, cx + sx * 0.32 * s + 0.34 * s, base), fill=(40, 34, 34))
    for sx in (-1, 1):                                                          # arms: down, or thrown up
        arm = shade(shirt, 1.0 if sx < 0 else 0.7)
        if up > 0:
            hand = (cx + sx * 1.35 * s, sh - 0.95 * s * up)
            d.line((cx + sx * 0.78 * s, sh + 0.2 * s, hand[0], hand[1]), fill=arm, width=0.36 * s)
            d.ellipse((hand[0] - 0.22 * s, hand[1] - 0.22 * s, hand[0] + 0.22 * s, hand[1] + 0.22 * s), fill=SKIN)
        else:
            d.rectangle((cx + sx * 1.0 * s - 0.18 * s, sh, cx + sx * 1.0 * s + 0.18 * s, sh + 1.15 * s), fill=arm)
            d.rectangle((cx + sx * 1.0 * s - 0.16 * s, sh + 1.15 * s, cx + sx * 1.0 * s + 0.16 * s, sh + 1.4 * s), fill=shade(SKIN, 1.0 if sx < 0 else 0.8))
    d.polygon([(cx - 0.85 * s, sh), (cx + 0.85 * s, sh), (cx + 0.6 * s, hip), (cx - 0.6 * s, hip)], fill=shirt)
    d.polygon([(cx + 0.2 * s, sh), (cx + 0.85 * s, sh), (cx + 0.6 * s, hip), (cx + 0.14 * s, hip)], fill=shade(shirt, 0.72))
    d.polygon([(cx - 0.85 * s, sh), (cx - 0.55 * s, sh), (cx - 0.42 * s, hip), (cx - 0.6 * s, hip)], fill=shade(shirt, 1.18))
    d.rectangle((cx - 0.62 * s, hip - 0.16 * s, cx + 0.62 * s, hip), fill=shade(shirt, 0.5))                 # a belt
    head = [(cx - 0.5 * s, top + 0.25 * s), (cx - 0.3 * s, top), (cx + 0.3 * s, top), (cx + 0.5 * s, top + 0.25 * s), (cx + 0.42 * s, sh), (cx - 0.42 * s, sh)]
    d.polygon(head, fill=SKIN)
    d.polygon([(cx + 0.14 * s, top), (cx + 0.3 * s, top), (cx + 0.5 * s, top + 0.25 * s), (cx + 0.42 * s, sh), (cx + 0.1 * s, sh)], fill=shade(SKIN, 0.8))
    if s > 6:
        for sx in (-1, 1): d.rectangle((cx + sx * 0.2 * s - 0.07 * s, top + 0.45 * s, cx + sx * 0.2 * s + 0.07 * s, top + 0.6 * s), fill=(40, 30, 30))
    crown = [(cx - 0.56 * s, top + 0.45 * s), (cx - 0.36 * s, top - 0.14 * s), (cx + 0.36 * s, top - 0.14 * s), (cx + 0.56 * s, top + 0.45 * s), (cx + 0.3 * s, top + 0.22 * s), (cx - 0.3 * s, top + 0.22 * s)]
    d.polygon(crown, fill=hair)
    d.polygon([(cx + 0.1 * s, top - 0.14 * s), (cx + 0.36 * s, top - 0.14 * s), (cx + 0.56 * s, top + 0.45 * s), (cx + 0.3 * s, top + 0.22 * s), (cx + 0.1 * s, top + 0.22 * s)], fill=shade(hair, 0.74))
    if mohawk: d.polygon([(cx - 0.16 * s, top + 0.1 * s), (cx, top - 0.8 * s), (cx + 0.16 * s, top + 0.1 * s)], fill=hair)

def pot(d, x, y, s):
    """the prize: a black pot, gold bars standing out of it. (x, y): the middle of its rim"""
    d.ellipse((x - 1.1 * s, y + 1.3 * s, x + 1.5 * s, y + 1.75 * s), fill=(70, 132, 62))
    d.ellipse((x - s, y - 0.3 * s, x + s, y + 0.3 * s), fill=(52, 52, 60))
    d.ellipse((x - 0.86 * s, y - 0.22 * s, x + 0.86 * s, y + 0.22 * s), fill=(18, 18, 22))
    for j in range(6):
        bx = x - 0.76 * s + j * 0.26 * s; hgt = (0.75 + 0.3 * ((j * 7) % 3)) * s
        d.polygon([(bx, y), (bx + 0.1 * s, y - hgt), (bx + 0.26 * s, y - hgt), (bx + 0.18 * s, y)], fill=(238, 196, 64))
        d.polygon([(bx + 0.18 * s, y), (bx + 0.26 * s, y - hgt), (bx + 0.36 * s, y - hgt * 0.96), (bx + 0.28 * s, y)], fill=(176, 134, 40))
        d.polygon([(bx + 0.1 * s, y - hgt), (bx + 0.26 * s, y - hgt), (bx + 0.36 * s, y - hgt * 0.96), (bx + 0.2 * s, y - hgt * 0.94)], fill=(255, 240, 150))
    d.chord((x - s, y - 0.3 * s, x + s, y + 0.3 * s), 0, 180, fill=(40, 40, 48))
    d.rounded((x - 0.95 * s, y, x + 0.95 * s, y + 1.5 * s), 0.45 * s, fill=(28, 28, 34))
    d.rounded((x - 0.84 * s, y + 0.16 * s, x - 0.52 * s, y + 1.2 * s), 0.14 * s, fill=(66, 66, 78))          # the light down its side
    d.rectangle((x - 0.95 * s, y + 0.5 * s, x + 0.95 * s, y + 0.66 * s), fill=(170, 138, 62))
    d.rectangle((x - 0.95 * s, y + 0.5 * s, x - 0.3 * s, y + 0.66 * s), fill=(214, 180, 86))

HOST_HAIR, HOST_SKIN, HOST_SHIRT = (250, 206, 56), (240, 196, 164), (170, 170, 182)
QUEUE = [(70, 98, 20), (88, 89, 16), (103, 81, 13), (115, 75, 11), (125, 70, 9)]       # behind the host: middle, feet, size

def host(d, k=1.0):
    """The show's host at the head of the queue, as on its thumbnail: a bust that fills the screen's height,
    a blond mohawk, eyes like slits, a moustache hanging in two tails over a laced grey shirt. Andrew asked for
    his face "more prominent": he was a small figure before, and stood where the mascot jumps. Drawn for a
    155 x 85 screen (k = 1) whose corner is on a cell corner, and every edge that parts two colours lies on a
    cell edge (5 x 10): a cell holds one ink, so an edge inside a cell turns both colours to mud. The eyes are
    the top half of a row of cells, each tail of the moustache is a column of them. His face and hair are flat,
    with no shadow side: a shaded fill comes out as a half-filled glyph, which reads as grey grain on a face."""
    P = lambda *pts: [(x * k, y * k) for x, y in pts]
    R = lambda x0, y0, x1, y1: P((x0, y0), (x1, y0), (x1, y1), (x0, y1))
    d.polygon(P((0, 70), (15, 60), (45, 60), (60, 70), (65, 86), (0, 86)), fill=HOST_SHIRT)
    d.polygon(P((35, 60), (45, 60), (60, 70), (65, 86), (35, 86)), fill=shade(HOST_SHIRT, 0.7))
    d.polygon(R(25, 60, 35, 86), fill=(34, 30, 36))                             # the lacing: red crosses down the front
    for y in (60, 70, 80):
        d.line(P((26, y + 1), (34, y + 9)), fill=(224, 52, 46), width=2.6 * k)
        d.line(P((34, y + 1), (26, y + 9)), fill=(224, 52, 46), width=2.6 * k)
    d.polygon(P((10, 28), (15, 20), (45, 20), (50, 28), (50, 44), (42, 60), (18, 60), (10, 44)), fill=HOST_SKIN)
    for x in (15, 35): d.polygon(R(x, 30, x + 10, 35), fill=(26, 20, 22))       # the eyes
    d.polygon(R(25, 50, 35, 60), fill=shade(HOST_SKIN, 0.5))                    # his chin, in the moustache's shadow
    d.polygon(R(20, 40, 40, 50), fill=HOST_HAIR)                                # the moustache, and its two tails
    d.polygon(P((20, 48), (25, 48), (25, 70), (22.5, 79), (20, 70)), fill=HOST_HAIR)
    d.polygon(P((35, 48), (40, 48), (40, 70), (37.5, 79), (35, 70)), fill=HOST_HAIR)
    d.polygon(P((25, 21), (25, 5), (28, 0), (32, 0), (35, 5), (35, 21)), fill=HOST_HAIR)   # the mohawk

def show(w, h, f, cheer=1.0, hz=0.56):
    """The show's opening shot, after its thumbnail but turned round: sky, a tree line, the queue on the path
    with the host at its head, the pot. The host is on the left, where the mascot does not jump in front."""
    k = w / 155
    yy, xx = np.mgrid[0:h, 0:w].astype(float)
    hy = h * hz; u = h - hy
    sky = ramp([(84, 148, 236), (136, 190, 246), (200, 228, 250)], np.clip(yy / hy, 0, 1))
    for cx, cy, rx, ry in ((0.2, 0.3, 0.16, 0.1), (0.62, 0.5, 0.2, 0.11), (0.92, 0.22, 0.12, 0.08)):         # clouds, drifting
        x = (cx * w + f * 0.25) % (w * 1.3) - 0.15 * w
        m = np.clip(1.5 * np.exp(-((xx - x) / (rx * w)) ** 2 - ((yy - cy * hy) / (ry * hy)) ** 2) - 0.25, 0, 1)[..., None]
        sky = sky * (1 - 0.8 * m) + np.array((246.0, 250, 255)) * 0.8 * m
    d = Pen(w, h, sky)
    d.polygon([(0, hy - 0.1 * u), (0.2 * w, hy - 0.24 * u), (0.45 * w, hy - 0.1 * u), (0.7 * w, hy - 0.26 * u), (w, hy - 0.12 * u), (w, hy + 2), (0, hy + 2)], fill=(104, 158, 140))
    for i in range(10):                                                         # the tree line, lit from the left
        x = i * w / 9; rr = (0.16 + 0.05 * ((i * 5) % 3)) * u
        d.ellipse((x - rr * 1.2, hy - rr * 1.5, x + rr * 1.2, hy + rr * 0.5), fill=(38, 92, 50))
        d.ellipse((x - rr * 1.0, hy - rr * 1.42, x + rr * 0.45, hy - rr * 0.3), fill=(64, 132, 66))
    d.rectangle((0, hy, w, h), fill=(100, 182, 82))
    d.rectangle((0, hy, w, hy + 0.14 * u), fill=(82, 156, 72))
    d.polygon([(0.67 * w, hy + 0.06 * u), (0, hy + 0.2 * u), (0, h), (0.44 * w, h)], fill=(196, 170, 120))
    d.polygon([(0.54 * w, hy + 0.2 * u), (0, hy + 0.44 * u), (0, h), (0.3 * w, h)], fill=(214, 190, 142))
    for i in range(len(QUEUE) - 1, -1, -1):                                     # the queue, back to front
        cx, base, s = (v * k for v in QUEUE[i])
        hop = 0.05 * u * max(0.0, math.sin(2 * math.pi * (f / 6 + i * 0.17))) * cheer
        fig(d, cx, base - hop, s, *CAST[i + 1], up=cheer if (i + f // 3) % 2 == 0 else 0.0, ground=base)
    pot(d, 138 * k, 57 * k, 13 * k)
    host(d, k)                                                                  # he stands still: a face that bobs shimmers in the cells
    return d.done()

# ---- what is on ----
def ch_static(f):
    n = np.kron(np.random.RandomState(4100 + f).rand(SH // 4 + 1, SW // 3 + 1), np.ones((4, 3)))[:SH, :SW]
    band = np.exp(-((np.arange(SH)[:, None] - (f * 13) % SH) / 7.0) ** 2)
    return ((40 + 150 * n) * (0.75 + 0.5 * band))[..., None] * np.array((1.0, 1.0, 1.05))

def ch_bars(f):
    d = Pen(SW, SH, np.full((SH, SW, 3), 16.0)); bw = SW / 7
    for i, c in enumerate([(180, 180, 180), (180, 180, 30), (30, 180, 180), (30, 180, 30), (180, 30, 180), (180, 30, 30), (30, 30, 180)]):
        d.rectangle((i * bw, 0, (i + 1) * bw, SH * 0.7), fill=c)
    for i, c in enumerate([(30, 30, 180), (16, 16, 16), (180, 30, 180), (16, 16, 16), (30, 180, 180), (16, 16, 16), (180, 180, 180)]):
        d.rectangle((i * bw, SH * 0.7, (i + 1) * bw, SH * 0.8), fill=c)
    d.rectangle((SW * 0.3, SH * 0.82, SW * 0.5, SH), fill=(200, 200, 200))
    return d.done() * (0.92 + 0.08 * math.sin(f * 2.1))

_WALK = np.cumsum(np.random.RandomState(4200).randn(240)); _WALK = (_WALK - _WALK.min()) / (_WALK.max() - _WALK.min())
_VOL = np.random.RandomState(4201).rand(240)

def ch_chart(f):
    """the Grand Exchange channel: a line going nowhere, volume under it, a ticker crawling"""
    d = Pen(SW, SH, np.tile(np.array((12.0, 18, 30)), (SH, SW, 1)))
    for x in range(0, SW + 22, 22): d.line((x - (f * 2) % 22, 0, x - (f * 2) % 22, SH - 14), fill=(30, 42, 64), width=0.7)
    for y in range(8, SH - 14, 16): d.line((0, y, SW, y), fill=(30, 42, 64), width=0.7)
    for x in range(2, SW, 8):
        v = _VOL[(x // 8 + f // 2) % 240]
        d.rectangle((x, SH - 16 - 4 - 12 * v, x + 5, SH - 16), fill=(150, 62, 62) if v > 0.5 else (62, 130, 82))
    pts = [(x, 12 + 34 * _WALK[(x // 3 + f) % 240]) for x in range(0, SW + 3, 3)]
    d.polygon(pts + [(SW, SH - 34), (0, SH - 34)], fill=(20, 40, 44))
    d.line(pts, fill=(104, 200, 126), width=1.6)
    d.rectangle((0, SH - 13, SW, SH), fill=(24, 30, 48))
    for i in range(8):
        x = (i * 26 - f * 4) % (SW + 26) - 13
        d.rectangle((x, SH - 10, x + 14, SH - 5), fill=(130, 130, 96))
    d.ellipse((6, 5, 22, 21), fill=(170, 134, 46)); d.ellipse((7, 6, 19, 18), fill=(222, 186, 76))
    return d.done()

def ch_fish(f):
    """fishing at dusk: the float bobs, nothing bites"""
    yy, xx = np.mgrid[0:SH, 0:SW].astype(float)
    hz = SH * 0.56; sunx, suny = 0.72 * SW, hz - 7
    img = ramp([(50, 58, 96), (116, 96, 106), (192, 134, 94), (228, 172, 112)], np.clip(yy / hz, 0, 1))
    img += np.exp(-((xx - sunx) ** 2 + (yy - suny) ** 2) / (2 * 15.0 ** 2))[..., None] * np.array((70.0, 46, 20))
    water = ramp([(70, 88, 114), (30, 52, 86)], np.clip((yy - hz) / (SH - hz), 0, 1))
    ripple = np.sin(yy * 1.9 + f * 0.7 + np.sin(xx * 0.2) * 1.5) > 0.55
    water = water + (ripple * np.exp(-((xx - sunx) / 10.0) ** 2))[..., None] * np.array((150.0, 106, 66)) + ripple[..., None] * 9.0
    d = Pen(SW, SH, np.where((yy > hz)[..., None], water, img))
    d.ellipse((sunx - 8, suny - 8, sunx + 8, suny + 8), fill=(252, 210, 146))
    d.polygon([(0, hz - 5), (28, hz - 13), (64, hz - 3), (64, hz + 1), (0, hz + 1)], fill=(46, 54, 74))
    bank = SH * 0.74
    d.polygon([(0, bank), (56, bank + 3), (72, SH), (0, SH)], fill=(20, 24, 26))
    d.polygon([(0, bank), (56, bank + 3), (58, bank + 6), (0, bank + 3)], fill=(64, 60, 54))
    bx = 36                                                                     # the fisher, sat on the bank in a hat
    d.rounded((bx - 7, bank - 20, bx + 7, bank + 1), 3, fill=(30, 34, 42))
    d.ellipse((bx - 5, bank - 30, bx + 5, bank - 20), fill=(36, 40, 48))
    d.polygon([(bx - 10, bank - 26), (bx + 10, bank - 26), (bx + 4, bank - 33), (bx - 4, bank - 33)], fill=(74, 62, 46))
    bob = 1.5 * math.sin(f * 0.9); tip = (104, hz - 26)
    d.line((bx + 4, bank - 13, tip[0], tip[1]), fill=(104, 84, 60), width=1.6)
    d.line((tip[0], tip[1], tip[0], hz + 9 + bob), fill=(176, 176, 176), width=0.7)
    d.ellipse((tip[0] - 3, hz + 7 + bob, tip[0] + 3, hz + 13 + bob), fill=(216, 56, 44))
    d.chord((tip[0] - 3, hz + 7 + bob, tip[0] + 3, hz + 13 + bob), 180, 360, fill=(240, 240, 236))
    return d.done()

def ch_gg(f):
    out = show(SW, SH, f, 1.0, 0.5)
    out[0:40, 95:SW] = BOARD                                                    # the show's mark in the corner: GAMES and its bar
    put(out, word("GAMES", SMALL, 2.5, 5), 100, 5, WHITE)
    put(out, np.ones((5, 55)), 100, 35, WHITE)
    return out

CHANNELS = {"static": ch_static, "bars": ch_bars, "chart": ch_chart, "fish": ch_fish, "gg": ch_gg}

def on_air(f):
    name, since = "static", 0
    for start, n in GUIDE:
        if f >= start: name, since = n, start
    return name, f - since

def tv_title(screen, u):
    """The show's wordmark as the title card, on the television (Andrew: "can you use the actual gielinor games
    logo"; the first card was lettering of our own in pale blue and gold). Laid out as the real one: GIELINOR
    between two bars, GAMES across the width, a bar under it, all white. screen: the screen's own pixels, whose
    corner is on a cell corner."""
    a1, a2, a3 = sm(0.0, 0.14, u), sm(0.24, 0.36, u), sm(0.34, 0.5, u)
    screen[:] = screen * (1 - 0.95 * sm(0.0, 0.1, u)) + BOARD * 0.95 * sm(0.0, 0.1, u)
    if a1 > 0:
        dy = -10 * round(2 * (1 - a1))                                          # the top line drops in, a row at a time
        put(screen, word("GIELINOR", SMALL, 2.5, 5, lead=2.5), 40, 5 + dy, WHITE, a1)
        for x in (5, 120): put(screen, np.ones((15, 30)), x, 10 + dy, WHITE, a1)
    if a2 > 0: put(screen, word("GAMES", BIG, 5, 5), 5, 35, WHITE, a2)
    if a3 > 0: put(screen, np.ones((10, 5 * round(29 * a3))), 5, 70, WHITE)     # its bar is drawn in from the left, a cell at a time

# ---- the room ----
def room():
    wall = np.array([46.0, 48, 62]) * (0.62 + 0.45 * fbm(4301, (26, 11, 5))[..., None]) * (1 + 0.08 * np.sin(XX * 0.42))[..., None]
    d = Pen(W, H, wall)
    d.rectangle((0, 150, W, H), fill=(36, 31, 31))
    d.rectangle((0, 146, W, 150), fill=(66, 60, 66))                            # skirting
    d.rounded((34, 124, 181, 150), 2, fill=(70, 50, 36))                        # the cabinet: two doors, brass knobs
    d.rectangle((34, 124, 181, 127), fill=(108, 80, 56))
    for x in (40, 112): d.rounded((x, 131, x + 63, 147), 1.5, fill=(56, 40, 30))
    for x in (99, 116): d.ellipse((x - 2, 137, x + 2, 141), fill=(170, 136, 76))
    d.rectangle((98, SY0 + SH + 5, 117, 122), fill=(26, 26, 30)); d.rounded((82, 120, 133, 124), 1.5, fill=(40, 40, 46))
    d.rounded((SX0 - 6, SY0 - 6, SX0 + SW + 5, SY0 + SH + 5), 5, fill=(18, 18, 22), outline=(82, 82, 94), width=1)
    d.ellipse((SX0 + SW - 2, SY0 + SH + 1, SX0 + SW + 1, SY0 + SH + 4), fill=(226, 54, 44))
    d.polygon([(5, 150), (23, 150), (21, 133), (7, 133)], fill=(128, 78, 54))  # a plant in a pot
    d.polygon([(5, 150), (10, 150), (11, 133), (7, 133)], fill=(158, 100, 70))
    for dx, dy, r, c in ((-6, -16, 9, (40, 104, 56)), (7, -22, 10, (54, 128, 66)), (0, -34, 9, (46, 116, 60)), (-8, -40, 6, (66, 146, 76)), (9, -44, 6, (50, 122, 62))):
        d.ellipse((14 + dx - r * 0.6, 133 + dy - r, 14 + dx + r * 0.6, 133 + dy + r), fill=c)
    d.line((203, 150, 203, 98), fill=(84, 84, 96), width=1.6); d.ellipse((196, 147, 210, 152), fill=(70, 70, 80))   # a lamp
    d.polygon([(193, 98), (213, 98), (208, 80), (198, 80)], fill=(214, 172, 100))
    d.polygon([(193, 98), (199, 98), (201, 80), (198, 80)], fill=(244, 210, 140))
    img = d.done()
    img += np.exp(-((XX - 203) ** 2 + (YY - 104) ** 2) / (2 * 24.0 ** 2))[..., None] * np.array((52.0, 38, 16))
    return grain(img, 0.3)

def couch():
    d = Pen(W, H)
    d.rounded((10, COUCH, 204, H + 40), 16, fill=(255, 255, 255))
    for x in (-6, 190): d.rounded((x, COUCH - 12, x + 30, H + 40), 12, fill=(255, 255, 255))
    m = d.done()[..., :1] / 255
    depth = np.clip((YY - COUCH) / 44, 0, 1)
    col = np.array([128.0, 58, 78]) * (1.22 - 0.62 * depth)[..., None]          # a rounded back: lit along the top
    col *= (1 - 0.55 * np.exp(-((XX - 107) / 2.2) ** 2) * (YY > COUCH + 5))[..., None]                       # two cushions
    col *= (1 + 0.14 * ((XX < 24) | (XX > 190)))[..., None]
    col = grain(col, 0.4)
    top = np.clip(m - np.roll(m, 3, axis=0), 0, 1); top[:3] = 0                 # the piping the screen lights
    return m, col, top

def place(m, x, y):
    out = np.zeros((H, W), bool); h, w = m.shape
    x0, y0, x1, y1 = max(0, x), max(0, y), min(W, x + w), min(H, y + h)
    if x0 < x1 and y0 < y1: out[y0:y1, x0:x1] = m[y0 - y:y1 - y, x0 - x:x1 - x]
    return out[..., None]

def flask_couch():
    # the logo's own pixels, three screen pixels each: even steps, where a free scale left ragged ones
    sil, gold, cap = (np.kron(arr(Image.fromarray((m * 255).astype(np.uint8)).resize((34, 49), Image.NEAREST)) > 128, np.ones((3, 3), bool)) for m in logo())
    edge = outline(sil, 1)
    bh, bw = sil.shape
    rows, cols = np.mgrid[0:bh, 0:bw]
    up = (bh - rows) / bh
    WALL = room()
    CM, CCOL, CTOP = couch()
    scan = (0.88 + 0.12 * ((np.arange(SH) % 3) > 0))[:, None, None]
    flips = [s for s, _ in GUIDE[1:]]
    burst = [(math.cos(i * GOLDEN_ANGLE), math.sin(i * GOLDEN_ANGLE), 12 + 7 * math.sqrt(i)) for i in range(1, 15)]
    bubbles = Motes(4331, 10, lambda r: (bw * (0.2 + 0.6 * r.rand()), bh * 0.95, 6 * (r.rand() - 0.5), -bh * (0.4 + 0.5 * r.rand()), 0))

    def guy(cv, t, rise, level, tone, lean=0.0, squash=0.0, capfly=0.0, light=None):
        """rise: how much of him shows over the couch. tone: 0 flat and grey, 1 lit up."""
        sy = np.clip(rows - np.round(squash * up).astype(int), 0, bh - 1)
        sx = np.clip(cols - np.round(lean * up ** 1.2).astype(int), 0, bw - 1)
        x, y = int(SEAT - bw / 2), int(COUCH - rise)
        S, E, Gm = place(sil[sy, sx], x, y), place(edge[sy, sx], x, y), place(gold[sy, sx], x, y)
        Cm = place(cap[sy, sx], x, int(y - capfly))
        surface = y + bh * (1 - 0.9 * level) + 1.8 * np.sin(XX * 0.24 + 2 * math.pi * t * 16)
        v = np.clip(noise(4321, 14, t) * 0.22 + 0.75 * (1 - (YY - surface) / 110), 0, 1)
        fluid = ramp([(72, 100, 88), (96, 128, 110), (122, 152, 130)], v) * (1 - tone) + ramp([(70, 150, 86), (120, 200, 120), (168, 232, 150)], v) * tone
        glass = np.array((48.0, 70, 66)) + (0.5 + 0.5 * np.sin((XX - YY) * 0.16))[..., None] * 10
        inner = np.where((YY > surface)[..., None], fluid, glass)
        crest = (np.abs(YY - surface) < 1.8)[..., None]
        inner = inner * (1 - crest) + (GLOW * (0.55 + 0.45 * tone)) * crest
        if tone > 0.6:                                                          # fizzing
            tmp = np.zeros_like(cv)
            for t0, (px, py, vx, vy, g) in bubbles.p:
                q = (t * 10 + t0) % 1.0
                stamp(tmp, x + px + vx * q, y + py + vy * q, (40, 56, 38), 2.6)
            inner = inner + tmp * (YY > surface)[..., None]
        sheen = (0.5 + 0.5 * np.sin((XX + YY * 0.5) * 0.08 - 2 * math.pi * t * 2)) ** 10                      # light sliding over the glass
        inner = inner + (sheen * (12 + 14 * tone))[..., None]
        rim = GREEN * (0.72 + 0.28 * tone)
        if light is not None: rim = rim * 0.75 + light * 0.3
        cv[:] = cv * (1 - S) + inner * S
        cv[:] = cv * (1 - E) + rim * E
        cv[:] = cv * (1 - Gm) + GOLD * (0.6 + 0.45 * tone) * Gm
        cv[:] = cv * (1 - Cm) + GOLD * (0.66 + 0.45 * tone) * Cm
        return x, y, rim

    def limb(cv, a, b, colour, width):
        im = Image.new("L", (W * 2, H * 2), 0)
        ImageDraw.Draw(im).line((a[0] * 2, a[1] * 2, b[0] * 2, b[1] * 2), fill=255, width=width * 2)
        m = arr(im.resize((W, H), Image.LANCZOS))[..., None] / 255
        cv[:] = cv * (1 - m) + np.array(colour, float) * m

    def block(cv, x, y, w, h, colour):
        x0, y0, x1, y1 = int(max(0, x)), int(max(0, y)), int(min(W, x + w)), int(min(H, y + h))
        if x0 < x1 and y0 < y1: cv[y0:y1, x0:x1] = colour

    def wide(f, t):
        name, age = on_air(f)
        chan = CHANNELS[name](f)
        if age == 0 and f > 0: chan = 0.45 * chan + 0.55 * ch_static(f) + 40          # the flip itself
        avg = chan.mean((0, 1))
        cv = WALL * (0.8 + 0.5 * avg.mean() / 255)
        glow(cv, SX0 + SW / 2, SY0 + SH / 2, 82, avg, 0.4)
        cv[SY0:SY0 + SH, SX0:SX0 + SW] = chan * scan
        if TITLE <= f < WILD: tv_title(cv[SY0:SY0 + SH, SX0:SX0 + SW], (f - TITLE) / (WILD - TITLE))
        party = f >= WILD
        if not party:
            bored = sm(0, GUIDE[-1][0] - 2, f)
            perk = sm(GUIDE[-1][0] + 2, TITLE + 3, f)                           # two frames of disbelief first
            buzz = 2.5 * math.sin(f * 2.4) * perk                               # then bolt upright, and he cannot sit still
            rise = (80 - 34 * bored + 1.5 * wave(t, 12)) * (1 - perk) + (78 + buzz) * perk   # below the screen: the title stays clear
            lean = (3 + 16 * bored) * (1 - perk)
            x, y, rim = guy(cv, t, rise, 0.56 - 0.14 * bored + 0.3 * perk, 0.25 - 0.13 * bored + 0.55 * perk, lean, light=avg)
            click = 1.0 if any(f in (s, s + 1) for s in flips) else 0.0
            hand = (SEAT - 64, COUCH - 18 + 9 * bored - 5 * click - 12 * perk)
            limb(cv, (x + bw * 0.12 + lean * 0.4, y + bh * 0.42), hand, rim, 5)  # the arm he flips with
            block(cv, hand[0] - 4, hand[1] - 20, 9, 24, (84, 84, 96)); block(cv, hand[0] - 2, hand[1] - 16, 5, 3, (150, 150, 160))
            block(cv, hand[0] - 4, hand[1] - 2, 9, 6, rim)
            if click: glow(cv, hand[0], hand[1] - 21, 5, (255, 60, 50), 1.4)
        else:
            u = (f - WILD) / (OUT - WILD)
            q = (u * 3) % 1
            hop = abs(math.sin(math.pi * q))
            lean = 6 * math.sin(2 * math.pi * u * 2)
            fly = 40 * math.sin(math.pi * min(1.0, u * 3)) if u < 1 / 3 else 7 * hop
            x, y, rim = guy(cv, t, 96 + 44 * hop, 0.97, 1.0, lean, 8 * (1 - hop) ** 4 - 4 * hop, fly, light=avg)
            for sx in (-1, 1):                                                  # both arms up
                sh_ = (SEAT + sx * 36 + lean * 0.4, y + bh * 0.42)
                fist = (sh_[0] + sx * (16 + 4 * wave(t, 16, 0.25 * sx)), sh_[1] - 30 - 7 * hop)
                limb(cv, sh_, fist, rim, 6)
                block(cv, fist[0] - 5, fist[1] - 5, 10, 10, GLOW)
            neck = (SEAT + lean, y + 10)
            if u < 0.3: plume(cv, neck[0], neck[1], 0, -1, 60, 24, (t * 9) % 1, [(240, 255, 225), (180, 245, 160), (110, 200, 120), (60, 130, 80)], 4341, min(1.0, 1.4 - u * 4), wobble=0.12)
            if u < 0.4:                                                         # the remote goes over his shoulder
                w_ = u / 0.4; a = 9 * w_
                rx, ry = SEAT - 64 - 60 * w_, COUCH - 40 - 130 * math.sin(math.pi * w_ * 0.85) + 60 * w_
                limb(cv, (rx - 9 * math.cos(a), ry - 9 * math.sin(a)), (rx + 9 * math.cos(a), ry + 9 * math.sin(a)), (96, 96, 108), 6)
            for i, (dx, dy, rr) in enumerate(burst):                            # sparkles off each landing
                dd = rr * (0.5 + 1.8 * q) * 1.5
                sparkle(cv, SEAT + dx * dd, COUCH - 60 + dy * dd - 10 * q, 2 + (i % 3 == 0), GOLD * (1 - q) ** 1.5)
        lit = 0.55 + 0.6 * avg.mean() / 255
        cv = cv * (1 - CM) + CCOL * lit * CM
        cv += CTOP * (avg * 0.5 + 26)
        cv *= 1 - 0.5 * np.exp(-((XX - SEAT) / (bw * 0.55)) ** 2 - ((YY - COUCH - 5) / 9.0) ** 2)[..., None] * CM   # his shadow on the cushion
        return cv

    def scene(t):
        f = int(round(t * FILM)) % FILM
        cv = feather(np.clip(wide(f, t), 0, 255))
        cv[:BAR] = BG; cv[H - BAR:] = BG
        dark = max(1 - f / 3, (f - OUT + 1) / 3 if f >= OUT else 0.0)           # in from the dark, and out to it
        return np.clip(blackout(cv, min(1.0, max(0.0, dark))), 0, 255)
    return ("flask", "a night in", scene, FILM)

RECIPES = [flask_couch]
