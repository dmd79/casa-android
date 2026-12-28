"""Disegno dello spettro: segmenti a LED, LED tondi o display fluorescente, e VU a lancetta."""
import colorsys
import math
import random

from gi.repository import Gdk, Graphene, Gsk, Gtk, Pango

# gli stessi di mpd_oled, nello stesso ordine: 0-4 barre, 5-9 VU a colonne, 10-14 VU a lancetta (sinistra e destra)
STYLES = ["Pieno", "Pieno con picchi", "Punti", "Invertito", "Invertito con picchi", "VU pieno", "VU con picchi", "VU punti", "VU invertito", "VU invertito con picchi",
          "Lancette in piedi", "Lancette capovolte", "Lancette coricate a sinistra", "Lancette coricate a destra", "Lancette a specchio"]
TURNS = [(0, 0), (180, 180), (-90, -90), (90, 90), (-90, 90)]
LOOKS = [("led", "LED"), ("round", "LED tondi"), ("vfd", "Display fluorescente")]
DIALS = [("dark", "Scuro"), ("light", "Classico chiaro")]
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

    def needles(self, sn, x, y, w, h, bars, conf, phase, over, widget, mono=False):
        turn, light = TURNS[conf["sp_type"] - 10], conf["sp_dial"] == "light" and not mono
        g = 0 if mono else w * 0.03
        s = min((w - g) / 2, h)
        key = ("dial", round(s), light, mono)
        if key != self.key:
            self.key, self.kept = key, {}
        ink = (0.23, 0.19, 0.13) if light else (0.79, 0.83, 0.83)
        if mono:
            ink = (1, 1, 1)
        if over:
            sn.push_opacity(conf["sp_alpha"] / 100)
        x0 = x + (w - 2 * s - g) / 2
        for i in (0, 1):
            v = (bars.h[i] if i < len(bars.h) else 0) / 255
            sn.save()
            sn.translate(Graphene.Point().init(x0 + i * (s + g) + s / 2, y + h / 2))
            sn.rotate(turn[i])
            sn.append_node(self._keep("dial", lambda q: self._dial(q, s, light, ink, mono)))
            z = zones(conf["sp_color"], conf["sp_look"], i * 3, 6, phase)
            c = ink if mono or light and conf["sp_color"] in ("auto", "white") else next(c for to, c in z if v <= to)
            a = self._angle(v)
            r, py = s * 0.60, s * 0.33
            line(sn, 0, py, math.cos(a) * r, py + math.sin(a) * r, max(1.2, s * 0.016), c)
            disc(sn, 0, py, s * 0.036, ink)
            if widget and not mono:
                sn.translate(Graphene.Point().init(0, py - s * 0.17))
                sn.rotate(-turn[i])
                l = widget.create_pango_layout("LR"[i])
                d = Pango.FontDescription.from_string("Sans Bold")
                d.set_absolute_size(max(6, s * 0.075) * Pango.SCALE)
                l.set_font_description(d)
                tw, th = l.get_pixel_size()
                sn.translate(Graphene.Point().init(-tw / 2, -th / 2))
                sn.append_layout(l, rgba(ink, 0.8))
            sn.restore()
        if over:
            sn.pop()

    @staticmethod
    def _angle(v):
        return -math.pi / 2 + (min(max(v, 0), 1) - 0.5) * 1.5

    def _dial(self, sn, s, light, ink, mono):
        b = rect(-s / 2, -s / 2, s, s)
        k = Gsk.RoundedRect()
        k.init_from_rect(b, s * 0.05)
        if not mono:
            sn.push_rounded_clip(k)
            sn.append_color(rgba((0.95, 0.90, 0.77) if light else (0.086, 0.11, 0.12)), b)
            sn.pop()
        r, py, red = s * 0.62, s * 0.33, ink if mono else (0.89, 0.29, 0.29)
        arc(sn, 0, py, r, self._angle(0), self._angle(0.75), max(1, s * 0.009), ink)
        arc(sn, 0, py, r, self._angle(0.75), self._angle(1), max(1.5, s * 0.021), red)
        for i in range(11):
            a, q = self._angle(i / 10), r - s * 0.045
            line(sn, math.cos(a) * q, py + math.sin(a) * q, math.cos(a) * r, py + math.sin(a) * r, max(0.8, s * (0.012 if i % 5 == 0 else 0.006)), red if i > 7 else ink)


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
