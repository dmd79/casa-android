"""Disegno dello spettro: segmenti a LED, LED tondi o display fluorescente, e VU a lancetta."""
import colorsys
import math
import random

from gi.repository import Gdk, Graphene, Gsk, Gtk, Pango

# gli stessi di mpd_oled, nello stesso ordine: 0-4 barre, 5-9 VU a colonne, 10-14 VU a lancetta (sinistra e destra)
STYLES = ["Pieno", "Pieno con picchi", "Punti", "Invertito", "Invertito con picchi", "VU pieno", "VU con picchi", "VU punti", "VU invertito", "VU invertito con picchi",
          "Lancette in piedi", "Lancette capovolte", "Lancette coricate a sinistra", "Lancette coricate a destra", "Lancette a specchio"]
# sul display le lancette sono stilizzate: 10-14 a lama, 15-19 con l'arco a blocchi
OLED_STYLES = STYLES[:10] + ["Lama in piedi", "Lama capovolta", "Lama coricata a sinistra", "Lama coricata a destra", "Lama a specchio",
                             "Arco in piedi", "Arco capovolto", "Arco coricato a sinistra", "Arco coricato a destra", "Arco a specchio"]
# per ogni quadrante: gradi, e se e' speculare. Coricate, le lancette salgono sempre dal basso
TURNS = [((0, False),) * 2, ((180, False),) * 2, ((-90, False),) * 2, ((90, True),) * 2, ((-90, False), (90, True))]
LAMPS = [("warm", "Calda"), ("blue", "Blu"), ("green", "Verde"), ("off", "Spenta")]
BASES = [("black", "Nero"), ("brass", "Ottone"), ("tone", "Tono del quadrante")]
LIGHT = {"warm": ((1, 0.77, 0.41), (1, 0.91, 0.70)), "blue": ((0.27, 0.59, 1), (0.75, 0.86, 1)), "green": ((0.31, 0.90, 0.55), (0.78, 1, 0.86))}
LOOKS = [("led", "LED"), ("round", "LED tondi"), ("vfd", "Display fluorescente")]
DIALS = [("light", "Classico chiaro"), ("dark", "Scuro")]
TINTS = [("white", "Bianco", "#ffffff"), ("green", "Verde acqua", "#5dcaa5"), ("leaf", "Verde", "#4fd15a"), ("lime", "Lime", "#b8e04a"), ("yellow", "Giallo", "#f7dd4c"), ("amber", "Ambra", "#f5b942"),
         ("orange", "Arancio", "#f58a3c"), ("red", "Rosso", "#f0564b"), ("pink", "Rosa", "#f277b0"), ("violet", "Viola", "#a884f3"), ("deep", "Blu", "#5b7cf5"), ("blue", "Azzurro", "#6cb4f5")]
EFFECTS = [("auto", "Automatico"), ("level", "Verde, giallo, rosso"), ("rainbow", "Arcobaleno"), ("flow", "Arcobaleno che scorre"), ("song", "Casuale a ogni brano"), ("each", "Casuale per ogni barra")]
HEX = {k: tuple(int(c[i:i + 2], 16) / 255 for i in (1, 3, 5)) for k, _, c in TINTS}
GREEN, YELLOW, RED, TEAL = (0.29, 0.83, 0.36), (0.97, 0.83, 0.27), (0.95, 0.30, 0.27), (0.36, 0.93, 0.80)


def rgba(c, alpha=1.0):
    r = Gdk.RGBA()
    r.red, r.green, r.blue, r.alpha = *c, alpha
    return r


def rect(x, y, w, h):
    return Graphene.Rect().init(x, y, w, h)


def hue(h):
    return colorsys.hls_to_rgb(h % 1, 0.6, 0.88)


class Luck:
    """Colori a caso: cambiano quando cambia il brano."""
    song, color, each = None, HEX["pink"], [hue(random.random()) for _ in range(32)]

    @classmethod
    def turn(cls, song):
        if song != cls.song:
            cls.song = song
            cls.color = random.choice([c for c in HEX.values() if c != cls.color])
            cls.each = [hue(random.random()) for _ in range(32)]


def zones(kind, look, i, n, phase):
    """Colori di una barra dal basso: ((fino a, colore), ...)."""
    if kind == "auto":
        kind = "vfd" if look == "vfd" else "level"
    if kind == "vfd":
        return ((0.82, TEAL), (1, (1.0, 0.36, 0.26)))
    if kind == "level":
        return ((0.6, GREEN), (0.82, YELLOW), (1, RED))
    if kind == "rainbow":
        return ((1, hue(i / n * 0.83)),)
    if kind == "flow":  # a passi: ogni tinta si disegna una volta sola e poi si riusa
        return ((1, hue(round((i / n * 0.83 + phase) * 72) / 72)),)
    if kind == "song":
        return ((1, Luck.color),)
    if kind == "each":
        return ((1, Luck.each[i % 32]),)
    return ((1, HEX.get(kind, HEX["green"])),)


class Bars:
    """Altezze (0-255) e picchi: restano su un momento e poi scendono, come sul display."""

    def __init__(self):
        self.h, self.peak, self.hold = [], [], []

    def put(self, frame):
        n = len(frame)
        if n != len(self.h):
            self.peak, self.hold = [0] * n, [0] * n
        self.h = list(frame)
        for i, v in enumerate(self.h):
            if v >= self.peak[i]:
                self.peak[i], self.hold[i] = v, 20
            elif self.hold[i]:
                self.hold[i] -= 1
            else:
                self.peak[i] = max(v, self.peak[i] - 2)


class Painter:
    """Disegna in un riquadro. Le parti fisse si preparano una volta e poi si ritagliano: a ogni quadro il lavoro e' poco."""

    def __init__(self):
        self.key, self.kept = None, {}

    def _keep(self, name, f):
        node = self.kept.get(name)
        if node is None:
            s = Gtk.Snapshot()
            f(s)
            node = self.kept[name] = s.to_node()
        return node

    def draw(self, sn, x, y, w, h, bars, conf, phase=0, over=False, widget=None):
        n, style = len(bars.h), conf["sp_type"]
        if not n or w < 20 or h < 10:
            return
        if style > 9:
            return self.needles(sn, x, y, w, h, bars, conf, phase, over, widget)
        look = conf["sp_look"]
        if not over:  # il vetro nero del pannello
            k = Gsk.RoundedRect()
            k.init_from_rect(rect(x, y, w, h), h * 0.035)
            sn.push_rounded_clip(k)
            sn.append_color(rgba((0.016, 0.055, 0.05) if look == "vfd" else (0.043, 0.051, 0.059)), rect(x, y, w, h))
            sn.pop()
            m = h * 0.045
            x, y, w, h = x + m, y + m, w - 2 * m, h - 2 * m
        key = (round(w), round(h), n, look, over)
        if key != self.key or len(self.kept) > 3000:
            self.key, self.kept = key, {}
        kind, vu = style % 5, style > 4
        gap = w * 0.05 if vu else w / n * 0.2
        bw = (w - gap * (n - 1)) / n
        rows = 28 if look == "vfd" else 20 if look == "led" else max(12, min(24, round(h / (min(bw, h / 14) * 1.12))))
        sh = h / rows

        def cells(s, r0, r1, color, bright):
            """Segmenti da r0 a r1 (dal basso) di una barra larga bw, in x = 0."""
            if r1 <= r0:
                return
            top = h - r1 * sh
            if look == "round":
                d = min(sh * 0.84, bw)
                c = max(1, int((bw + 2) / (d * 1.12)))
                st = bw / c
                s.push_repeat(rect(0, top, bw, (r1 - r0) * sh), rect(0, top, st, sh))
                k = Gsk.RoundedRect()
                k.init_from_rect(rect((st - d) / 2, top + (sh - d) / 2, d, d), d / 2)
                s.push_rounded_clip(k)
                s.append_color(color, rect(0, top, st, sh))
                s.pop()
            else:
                th = sh * (0.62 if look == "vfd" else 0.72)
                s.push_repeat(rect(0, top, bw, (r1 - r0) * sh), rect(0, top, bw, sh))
                s.append_color(color, rect(0, top + (sh - th) / 2, bw, th))
                if bright and look == "led":
                    s.append_color(rgba((1, 1, 1), 0.22), rect(bw * 0.06, top + (sh - th) / 2 + th * 0.12, bw * 0.88, th * 0.26))
            s.pop()

        def column(z, bright):
            def f(s):
                r0 = 0
                if bright and look == "vfd":  # alone
                    s.append_color(rgba(z[0][1], 0.16), rect(-gap * 0.4, 0, bw + gap * 0.8, h))
                for to, c in z:
                    r1 = round(to * rows)
                    dim = tuple(v * 0.2 + 0.01 for v in c)
                    cells(s, r0, r1, rgba(c if bright else dim), bright)
                    r0 = r1
            return f
        alpha = conf["sp_alpha"] / 100 if over else 1
        if alpha < 1:
            sn.push_opacity(alpha)
        for i in range(n):
            z = zones(conf["sp_color"], look, i, n, phase)
            lit, pk = round(bars.h[i] / 255 * rows), round(bars.peak[i] / 255 * rows)
            sn.save()
            sn.translate(Graphene.Point().init(x + i * (bw + gap), y))
            if not over:
                sn.append_node(self._keep((z, False), column(z, False)))
            node = self._keep((z, True), column(z, True))

            def show(r0, r1):
                if r1 > r0:
                    sn.push_clip(rect(-gap * 0.4, h - r1 * sh, bw + gap * 0.8, (r1 - r0) * sh))
                    sn.append_node(node)
                    sn.pop()
            peak = kind in (1, 4) and pk > lit
            if kind < 2:
                show(0, lit)
                if peak:
                    show(pk - 1, pk)
            elif kind == 2:
                show(max(0, lit - 1), max(1, lit))
            elif peak:  # negli invertiti il picco e' un segmento spento
                show(lit, pk - 1)
                show(pk, rows)
            else:
                show(lit, rows)
            sn.restore()
        if look == "vfd" and not over:  # la griglia davanti ai segmenti
            sn.push_repeat(rect(x, y, w, h), rect(x, y, 4, h))
            sn.append_color(rgba((0, 0, 0), 0.22), rect(x, y, 1, h))
            sn.pop()
        if alpha < 1:
            sn.pop()

    # --- lancette ---
    # Coordinate del quadrante: lato s, centro (0, 0), perno in (0, py), scala in alto, lampadine in basso.
    # Girandolo o specchiandolo si girano e si specchiano anche luce, ombre e riflesso.

    def needles(self, sn, x, y, w, h, bars, conf, phase, over, widget):
        g = w * 0.03
        s = min((w - g) / 2, h)
        light, lamp, base = conf["sp_dial"] == "light", conf["sp_lamp"], conf["sp_base"]
        lamp = lamp if lamp in LIGHT else "off"
        base = base if base in dict(BASES) else "black"
        key = ("dial", round(s), light, lamp, base)
        if key != self.key:
            self.key, self.kept = key, {}
        if over:
            sn.push_opacity(conf["sp_alpha"] / 100)
        x0, py = x + (w - 2 * s - g) / 2, s * 0.33
        for i, (deg, flip) in enumerate(TURNS[conf["sp_type"] - 10]):
            v = min(1, (bars.h[i] if i < len(bars.h) else 0) / 255)
            a = self._angle(v)
            sn.save()
            sn.translate(point(x0 + i * (s + g) + s / 2, y + h / 2))
            sn.rotate(deg)
            if flip:
                sn.scale(-1, 1)
            k = Gsk.RoundedRect()
            k.init_from_rect(rect(-s / 2, -s / 2, s, s), s * 0.04)
            sn.push_rounded_clip(k)
            sn.append_color(rgba(((0.72, 0.62, 0.42) if lamp != "off" else (0.85, 0.80, 0.67)) if light else (0.05, 0.067, 0.075)), rect(-s / 2, -s / 2, s, s))
            if lamp != "off":  # con la musica forte la luce si rinforza un poco
                sn.push_opacity(0.84 + 0.16 * v)
                sn.append_node(self._keep("lamp", lambda q: self._lamp(q, s, light, lamp)))
                sn.pop()
            sn.append_node(self._keep(("dial", i, deg), lambda q: self._dial(q, s, light, deg, flip, "LR"[i], widget)))
            sn.append_node(self._keep("base", lambda q: self._base(q, s, light, base)))
            z = zones(conf["sp_color"], "led", i * 3, 6, phase)
            c = ((0.106, 0.082, 0.063) if light else (1, 0.42, 0.24)) if conf["sp_color"] == "auto" else next(c for to, c in z if v <= to)
            # l'ombra cade dalla parte opposta alla lampadina piu' vicina
            for name, dx, dy, f in (("shadow", -math.cos(a) * s * 0.024, -s * 0.013, lambda q: self._shadow(q, s, light)), ("coil", 0, 0, lambda q: self._coil(q, s)),
                                    (("needle", c), 0, 0, lambda q: self._needle(q, s, rgba(c)))):
                sn.save()
                sn.translate(point(dx, py + dy))
                sn.rotate(math.degrees(a) + 90)
                sn.append_node(self._keep(name, f))
                sn.restore()
            sn.append_node(self._keep("glass", lambda q: self._glass(q, s)))
            sn.pop()
            sn.restore()
        if over:
            sn.pop()

    @staticmethod
    def _angle(v):
        return -math.pi / 2 + (min(max(v, 0), 1) - 0.5) * 1.5

    @staticmethod
    def _lamp(sn, s, light, lamp):
        b, (deep, near) = rect(-s / 2, -s / 2, s, s), LIGHT[lamp]
        for lx in (-0.34, 0.34):
            glow(sn, b, s * lx, s * 0.46, s * 0.78, ((0, near, 0.95 if light else 0.7), (0.35, deep, 0.6 if light else 0.34), (1, deep, 0)))
        glow(sn, b, 0, s * 0.1, s * 0.8, ((0.3, (0, 0, 0), 0), (1, (0, 0, 0), 0.34 if light else 0.5)))

    @staticmethod
    def _base(sn, s, light, base):
        """Fondo circolare incassato dietro alla bobina: prende luce dal basso."""
        dark, mid, edge = {"black": ("#050607", "#2b2622", "#6b5a3c"), "brass": ("#6d5220", "#c9a452", "#f0d692"),
                           "tone": ("#8d7548", "#c7ae78", "#f0dcae") if light else ("#070a0b", "#1b2326", "#4a5a5f")}[base]
        dark, mid, edge = (tuple(int(c[i:i + 2], 16) / 255 for i in (1, 3, 5)) for c in (dark, mid, edge))
        r, y = s * 0.149, s * 0.33

        def clip(d, cy=y):
            k = Gsk.RoundedRect()
            k.init_from_rect(rect(-d, cy - d, 2 * d, 2 * d), d)
            sn.push_rounded_clip(k)
            return rect(-d, cy - d, 2 * d, 2 * d)
        sn.append_color(rgba((0, 0, 0), 0.3), clip(r * 1.06, y - s * 0.008))
        sn.pop()
        b = clip(r * 1.03)
        sn.append_linear_gradient(b, point(0, y - r), point(0, y + r), stops((0, edge, 1), (1, dark, 1)))
        sn.pop()
        glow(sn, clip(r * 0.95), 0, y + r * 0.6, r * 1.5, ((0, mid, 1), (1, dark, 1)))
        sn.pop()

    def _dial(self, sn, s, light, deg, flip, name, widget):
        ink, red = ((0.17, 0.14, 0.09), (0.76, 0.15, 0.11)) if light else ((0.83, 0.86, 0.86), (1, 0.35, 0.29))
        r, py = s * 0.60, s * 0.33

        def at(v, d):
            a = self._angle(v)
            return math.cos(a) * d, py + math.sin(a) * d
        arc(sn, 0, py, r, self._angle(0), self._angle(0.72), max(1, s * 0.008), ink)
        arc(sn, 0, py, r + s * 0.009, self._angle(0.72), self._angle(1), max(1.5, s * 0.026), red)
        for i in range(21):
            big = i % 4 == 0
            line(sn, *at(i / 20, r), *at(i / 20, r + s * (0.055 if big else 0.03)), max(0.8, s * (0.012 if big else 0.006)), red if i / 20 > 0.72 else ink)

        def text(t, x, y, size, c, font="Sans Bold"):
            if not widget:
                return
            l = widget.create_pango_layout(t)
            d = Pango.FontDescription.from_string(font)
            d.set_absolute_size(max(5, size) * Pango.SCALE)
            l.set_font_description(d)
            tw, th = l.get_pixel_size()
            sn.save()
            sn.translate(point(x, y))
            if flip:
                sn.scale(-1, 1)
            sn.rotate(-deg)  # le scritte restano dritte
            sn.translate(point(-tw / 2, -th / 2))
            sn.append_layout(l, rgba(c))
            sn.restore()
        if s > 90:
            for i, t in enumerate(("20", "10", "5", "0", "3", "5")):
                text(t, *at(i / 5, r - s * 0.055), s * 0.052, red if i > 3 else ink)
        text(f"VU {name}", 0, py - s * 0.29, s * 0.07, ink, "Serif Bold")

    @staticmethod
    def _needle(sn, s, c):
        r = s * 0.63
        fill(sn, ((-0.011 * s, 0), (-0.0028 * s, -r), (0.0028 * s, -r), (0.011 * s, 0), (0.008 * s, 0.1 * s), (-0.008 * s, 0.1 * s)), c)
        plate(sn, -0.02 * s, 0.075 * s, 0.04 * s, 0.04 * s, 0.008 * s, c)
        disc(sn, 0, 0, s * 0.021, (0.85, 0.70, 0.36))
        sn.append_color(rgba((0.42, 0.32, 0.13)), rect(-s * 0.016, -s * 0.003, s * 0.032, s * 0.006))

    @staticmethod
    def _shadow(sn, s, light):
        r, c = s * 0.63, rgba((0, 0, 0), 0.26 if light else 0.42)
        fill(sn, ((-0.012 * s, 0), (-0.004 * s, -r), (0.004 * s, -r), (0.012 * s, 0), (0.01 * s, 0.1 * s), (-0.01 * s, 0.1 * s)), c)
        plate(sn, -0.104 * s, -0.046 * s, 0.208 * s, 0.092 * s, 0.014 * s, c)

    @staticmethod
    def _coil(sn, s):
        """La bobina mobile: telaio, filo di rame e molla a spirale. Gira con la lancetta."""
        m = s * 0.105
        plate(sn, -m * 0.98, -m * 0.42, m * 1.96, m * 0.84, m * 0.12, rgba((0.54, 0.29, 0.11)))
        for i in range(7):
            sn.append_color(rgba((0.89, 0.60, 0.33) if i % 2 else (0.71, 0.42, 0.17)), rect(-m * 0.92, -m * 0.37 + i * m * 0.113, m * 1.84, m * 0.06))
        plate(sn, -m * 0.27, -m * 0.48, m * 0.54, m * 0.96, m * 0.08, rgba((0.80, 0.64, 0.30)))
        old = None
        for i in range(91):
            f = i / 90
            p = math.cos(f * 6 * math.pi) * m * (0.14 + 0.44 * f), math.sin(f * 6 * math.pi) * m * (0.14 + 0.44 * f)
            if old:
                line(sn, *old, *p, max(0.7, s * 0.0045), (0.36, 0.25, 0.08))
            old = p

    @staticmethod
    def _glass(sn, s):
        """Riflesso sul vetro, dal lato opposto alle lampadine, e cornice."""
        fill(sn, ((-s / 2, -s / 2), (s * 0.16, -s / 2), (-s / 2, s * 0.16)), rgba((1, 1, 1), 0.07))
        fill(sn, ((-s / 2, -s / 2), (-s * 0.1, -s / 2), (-s / 2, -s * 0.1)), rgba((1, 1, 1), 0.06))
        k = Gsk.RoundedRect()
        k.init_from_rect(rect(-s / 2, -s / 2, s, s), s * 0.04)
        sn.append_border(k, [max(1, s * 0.01)] * 4, [rgba((0.16, 0.18, 0.2))] * 4)


def needle_dots(w, h, kind, values):
    """Gli stessi punti di draw_needles in mpd_oled: due strumenti con cornice; kind 0-4 lama, 5-9 arco a blocchi."""
    arc_, big, half, bottom, dots = kind > 4, h > 40, w // 2, h - 1, set()
    for side in (0, 1):
        to = ((0, 0), (1, 1), (2, 2), (3, 3), (2, 3))[kind % 5][side]
        v = min(1.0, max(0.0, values[side]))
        left = side * half + (2 if side else 0)
        right = left + half - 3
        for x in range(left + 2, right - 1):
            dots |= {(x, 0), (x, bottom)}
        for y in range(2, bottom - 1):
            dots |= {(left, y), (right, y)}
        dots |= {(left + 1, 1), (right - 1, 1), (left + 1, bottom - 1), (right - 1, bottom - 1)}
        if to < 2:
            r = min(h - 12, (half / 2 - (8 if big else 5)) / math.sin(0.8))
            px, py, a0, a1 = (left + right) / 2, math.floor((h + r) / 2 + 0.5) - (1 if big else 0), -0.8, 0.8
            if to:
                py, a0, a1 = bottom - py, a0 + math.pi, a1 + math.pi
        else:
            r = min(half - (19 if big else 14), (h / 2 - 5) / math.sin(0.72))
            m = (half - r - (6 if big else 3)) / 2 + (3 if big else 0)
            py = bottom / 2
            px, a0, a1 = (right - m, -math.pi / 2 - 0.72, -math.pi / 2 + 0.72) if to == 2 else (left + m, math.pi / 2 + 0.72, math.pi / 2 - 0.72)
        span = a1 - a0
        nx, ny = math.sin(a0 + span * v), -math.cos(a0 + span * v)

        def dot(u, dist, plus=False):
            a = a0 + span * u
            x, y = math.floor(px + math.sin(a) * dist + 0.5), math.floor(py - math.cos(a) * dist + 0.5)
            dots.update({(x, y), (x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)} if plus else {(x, y)})
        blocks, thick = (14, 5) if big else (9, 3)
        lit = math.floor(v * blocks + 0.5)
        if arc_:
            for i in range(lit, blocks):
                dot((i + 0.58) / blocks, r - thick / 2)
        else:
            for i in range(9):
                dot(i / 8, r - 1, big and i > 5)
        start = ((0.3 if arc_ else 0.2) if big else 0.1) * r
        end = r - (thick + (3 if big else 1) if arc_ else 6 if big else 4)
        for y in range(1, bottom):
            for x in range(left + 1, right):
                dx, dy = x - px, y - py
                along, across = dx * nx + dy * ny, abs(dy * nx - dx * ny)
                on = start <= along <= end and across <= (0.72 if arc_ else (1.6 if big else 1.3) * (1.35 - 0.95 * along / r) + 0.12)
                if not on and arc_ and r - thick < math.sqrt(dx * dx + dy * dy) <= r:
                    a = math.atan2(dx, -dy) - a0
                    p = (a - 2 * math.pi * math.floor((a + math.pi) / (2 * math.pi))) / span * blocks
                    on = 0 <= p < lit and p - math.floor(p) > blocks * 1.15 / (r * abs(span))
                if on:
                    dots.add((x, y))
    return dots


def point(x, y):
    return Graphene.Point().init(x, y)


def fill(sn, points, c):
    """Poligono pieno."""
    b = Gsk.PathBuilder.new()
    b.move_to(*points[0])
    for p in points[1:]:
        b.line_to(*p)
    b.close()
    sn.append_fill(b.to_path(), Gsk.FillRule.WINDING, c)


def plate(sn, x, y, w, h, r, c):
    k = Gsk.RoundedRect()
    k.init_from_rect(rect(x, y, w, h), r)
    sn.push_rounded_clip(k)
    sn.append_color(c, rect(x, y, w, h))
    sn.pop()


def stops(*l):
    r = []
    for at, c, alpha in l:
        t = Gsk.ColorStop()
        t.offset, t.color = at, rgba(c, alpha)
        r.append(t)
    return r


def glow(sn, box, x, y, r, l):
    sn.append_radial_gradient(box, point(x, y), r, r, 0, 1, stops(*l))


def line(sn, x0, y0, x1, y1, width, c):
    """Segmento: un rettangolo girato, che va bene con ogni versione di GTK."""
    sn.save()
    sn.translate(Graphene.Point().init(x0, y0))
    sn.rotate(math.degrees(math.atan2(y1 - y0, x1 - x0)))
    sn.append_color(rgba(c), rect(0, -width / 2, math.hypot(x1 - x0, y1 - y0), width))
    sn.restore()


def arc(sn, cx, cy, r, a0, a1, width, c, steps=40):
    for i in range(steps):
        a, b = a0 + (a1 - a0) * i / steps, a0 + (a1 - a0) * (i + 1.08) / steps
        line(sn, cx + math.cos(a) * r, cy + math.sin(a) * r, cx + math.cos(b) * r, cy + math.sin(b) * r, width, c)


def disc(sn, x, y, r, c):
    k = Gsk.RoundedRect()
    k.init_from_rect(rect(x - r, y - r, 2 * r, 2 * r), r)
    sn.push_rounded_clip(k)
    sn.append_color(rgba(c), rect(x - r, y - r, 2 * r, 2 * r))
    sn.pop()
