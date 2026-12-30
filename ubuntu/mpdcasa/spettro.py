"""Spettro della musica (calcolato da cava sul player, vedi /api/spectrum di deezer-ponte) e comandi del display OLED."""
import http.client
import json
import socket
import threading
import time

from gi.repository import Adw, Gdk, GLib, Graphene, Gsk, Gtk, Pango

from .disegni import BASES, DIALS, EFFECTS, HEX, LAMPS, LOOKS, OLED_STYLES, STYLES, TINTS, Bars, Painter, needle_dots, rect, rgba
from .widgets import Cover, Full, button, popover

MODES = [("both", "Sotto la copertina"), ("over", "Sopra la copertina"), ("only", "Da solo")]
LETTERS = ["Piccolo", "Normale", "Grande", "Molto grande"]


class Feed:
    """Riceve lo spettro mentre qualcuno lo guarda. got(bytes) ed error(testo) arrivano nel filo della finestra."""

    def __init__(self, got, error):
        self.got, self.error, self.key, self.sock = got, error, None, None

    def want(self, key):
        """key = (indirizzo, porta, barre); None = basta."""
        if key == self.key:
            return
        self.key = key
        self._cut()
        if key:
            threading.Thread(target=self._run, args=(key,), daemon=True).start()

    def _cut(self):
        s, self.sock = self.sock, None
        if s:
            try:
                s.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def _run(self, key):
        last = [None]

        def show():
            f, last[0] = last[0], None
            if f and self.key == key:
                self.got(f)
            return False

        def fail(text):
            GLib.idle_add(lambda: (self.key == key and self.error(text), False)[1])
        while self.key == key:
            c = http.client.HTTPConnection(key[0], key[1], timeout=8)
            try:
                c.connect()
                self.sock = c.sock
                c.request("GET", f"/api/spectrum?bars={key[2]}" + ("&stereo=1" if key[2] == 2 else ""), headers={"Connection": "close"})
                r = c.getresponse()
                if r.status != 200:
                    try:
                        text = json.loads(r.read()).get("error") or ""
                    except ValueError:
                        text = ""
                    fail("Per lo spettro serve deezer-ponte 1.7 sul player" if r.status == 404 else text or f"errore {r.status}")
                else:
                    first = True
                    while self.key == key and len(f := r.read(key[2])) == key[2]:
                        if first:
                            fail("")
                            first = False
                        # se la finestra e' indietro si disegna solo il quadro piu' recente
                        old, last[0] = last[0], f
                        if old is None:
                            GLib.idle_add(show)
            except (OSError, http.client.HTTPException):
                fail("Lo spettro non risponde: sul player serve deezer-ponte 1.7")
            finally:
                c.close()
            for _ in range(15):
                if self.key != key:
                    return
                time.sleep(0.2)


class Spectrum(Gtk.Widget):
    """Le barre, larghe il doppio dell'altezza come il display."""

    def __init__(self, conf, bars, **p):
        super().__init__(**p)
        self.conf, self.bars, self.paint = conf, bars, Painter()

    def do_get_request_mode(self):
        return Gtk.SizeRequestMode.HEIGHT_FOR_WIDTH

    def do_measure(self, orientation, for_size):
        low, n = (100, 100) if orientation == Gtk.Orientation.HORIZONTAL else (50, max(50, min(for_size // 2, 400)))
        return low, n, -1, -1

    def do_snapshot(self, sn):
        self.paint.draw(sn, 0, 0, self.get_width(), self.get_height(), self.bars, self.conf, phase(), widget=self)


def phase():
    """Punto dell'arcobaleno che scorre: un giro in 9 secondi."""
    return GLib.get_monotonic_time() / 9e6 % 1


class Stage(Full):
    """Vista grande: copertina da sola, con lo spettro sotto o sopra, o spettro da solo. Lo spettro e' sempre 2:1, come il display."""

    def __init__(self, conf, bars):
        super().__init__(conf)
        self.keep, self.bars, self.paint, self.mode = True, bars, Painter(), None  # mode None = solo copertina
        self.set_visible(True)

    @property
    def alone(self):
        """Senza copertina, o con lo spettro da solo: in alto si leggono titolo e artista."""
        return self.mode is not None and (self.mode == "only" or not self.tex or not Cover.on)

    def places(self):
        """Riquadri di copertina e spettro (x, y, larghezza, altezza), o None."""
        w, h, m = self.get_width(), self.get_height(), 24
        if self.mode is None:
            return (0, 0, w, h), None
        up, down = 56, 100  # barre dei comandi: compaiono sopra, ma non coprono niente
        if self.alone:
            top = 190
            n = max(20, min(w - 2 * m, 2 * (h - top - down)))
            return None, ((w - n) / 2, top + (h - top - down - n / 2) / 2, n, n / 2)
        if self.mode == "over":
            n = max(20, min(w - 2 * m, h - up - down))
            x, y = (w - n) / 2, up + (h - up - down - n) / 2
            return (x, y, n, n), (x, y + n / 2, n, n / 2)
        gap = 14
        n = max(20, min(w - 2 * m, (h - up - down - gap) / 1.5))
        x, y = (w - n) / 2, up + (h - up - down - n * 1.5 - gap) / 2
        return (x, y, n, n), (x, y + n + gap, n, n / 2)

    def hit(self, x, y):
        """Cosa c'e' sotto il mouse: "spec", "cover" o niente."""
        c, s = self.places()
        for name, r in (("spec", s), ("cover", c)):
            if r and r[0] <= x <= r[0] + r[2] and r[1] <= y <= r[1] + r[3]:
                return name
        return None

    def do_snapshot(self, sn):
        w, h = self.get_width(), self.get_height()
        if not w or not h:
            return None
        if self.mode is None:
            return Full.do_snapshot(self, sn) if Cover.on else None
        c, s = self.places()
        if self.tex and Cover.on:
            self.blur(sn, w, h, 0.6)
        if c:
            r = rect(*c)
            sn.push_clip(r)
            tw, th = self.tex.get_width(), self.tex.get_height()
            z = max(c[2] / tw, c[3] / th)
            sn.append_scaled_texture(self.tex, Gsk.ScalingFilter.TRILINEAR, rect(c[0] + (c[2] - tw * z) / 2, c[1] + (c[3] - th * z) / 2, tw * z, th * z))
            sn.pop()
        over = self.mode == "over" and not self.alone
        if over:
            sn.append_color(rgba((0, 0, 0), 0.28), rect(*c))
        p = 12 if over else 0
        self.paint.draw(sn, s[0] + p, s[1], s[2] - 2 * p, s[3] - p, self.bars, self.conf, phase(), over, self)
        return None


class Swatch(Gtk.Widget):
    """Tondino di colore da scegliere."""

    def __init__(self, c, tip):
        super().__init__(width_request=26, height_request=26, tooltip_text=tip, focusable=True)
        self.c, self.on = c, False
        self.set_cursor(Gdk.Cursor.new_from_name("pointer"))

    def do_snapshot(self, sn):
        def disc(d, c):
            k = Gsk.RoundedRect()
            k.init_from_rect(rect(13 - d / 2, 13 - d / 2, d, d), d / 2)
            sn.push_rounded_clip(k)
            sn.append_color(c, rect(0, 0, 26, 26))
            sn.pop()
        if self.on:
            disc(26, self.get_color())
            back = Gdk.RGBA()
            back.parse("#333333" if Adw.StyleManager.get_default().get_dark() else "#ffffff")
            disc(22, back)
        disc(18, rgba((0.5, 0.5, 0.5)))
        disc(17, rgba(self.c))


def colors(conf, changed):
    """Righe per scegliere il colore: tinte e, sotto, effetti."""
    names = ["Una tinta", *(t for _, t in EFFECTS)]
    keys = [None, *(k for k, _ in EFFECTS)]
    g, dots = Gtk.Grid(column_spacing=4, row_spacing=4, halign=Gtk.Align.END, valign=Gtk.Align.CENTER), []
    d = Gtk.DropDown.new_from_strings(names)

    def show():
        for k, w in dots:
            w.on = conf["sp_color"] == k
            w.queue_draw()
        d.set_selected(keys.index(conf["sp_color"]) if conf["sp_color"] in keys else 0)

    def put(k):
        if conf["sp_color"] != k:
            conf["sp_color"] = k
            changed()
        show()
    for i, (k, t, _) in enumerate(TINTS):
        w = Swatch(HEX[k], t)
        c = Gtk.GestureClick()
        c.connect("released", lambda *_, k=k: put(k))
        w.add_controller(c)
        g.attach(w, i % 6, i // 6, 1, 1)
        dots.append((k, w))
    show()
    d.connect("notify::selected", lambda d, _: put(keys[d.get_selected()] or (conf["sp_color"] if conf["sp_color"] in HEX else "green")))
    return ("Tinta", g), ("Effetto", d)


def app_sens(s, conf):
    """Voce della sensibilita' del display che vale per lo spettro dell'app: la stessa scelta che fa deezer-ponte."""
    if conf["sp_type"] > 4:
        return "sens_vu"
    n = conf["sp_bars"]
    return f"sens_{64 if n != 32 and s['full_spectrum'] == 0 else 128}_{[6, 16, 32].index(n)}"


def number(adjustment):
    """Numero con i tasti - e +, che si puo' anche scrivere (Invio per confermare)."""
    n = Gtk.SpinButton(adjustment=adjustment, numeric=True, digits=0, climb_rate=2, width_chars=4, valign=Gtk.Align.CENTER, update_policy=Gtk.SpinButtonUpdatePolicy.IF_VALID)
    n.update_property([Gtk.AccessibleProperty.LABEL], ["Sensibilità"])
    for c in list(n.observe_controllers()):
        if isinstance(c, Gtk.EventControllerScroll):  # la rotella scorre la pagina, non cambia il valore
            c.set_propagation_phase(Gtk.PropagationPhase.NONE)
    return n


def sensitivity(conf, ip):
    """Cursore e numero della sensibilita', la stessa per app e display. Torna (comandi, da chiamare se cambia lo stile, chiusura)."""
    a = Gtk.Scale(adjustment=Gtk.Adjustment(lower=0, upper=100, step_increment=1, page_increment=10), draw_value=False, width_request=130, hexpand=True)
    n = number(Gtk.Adjustment(lower=1, upper=500, step_increment=1, page_increment=10))
    for c in list(a.observe_controllers()):
        if isinstance(c, Gtk.EventControllerScroll):
            c.set_propagation_phase(Gtk.PropagationPhase.NONE)
    box = Gtk.Box(spacing=8, sensitive=False)
    box.append(a)
    box.append(n)
    d = {"top": 500, "state": None, "fill": False, "at": 0}

    def value(v):  # corsa quadratica: i valori bassi, che sono i piu' usati, si scelgono con precisione
        return max(1, round(d["top"] * (v / 100) ** 2))

    def show(s=None, err=None):
        if err:
            box.set_sensitive(False)
            box.set_tooltip_text(err)
            return
        s = d["state"] = s or d["state"]
        if not s or GLib.get_monotonic_time() < d["at"]:
            return
        k = app_sens(s, conf)
        box.set_sensitive(True)
        box.set_tooltip_text("La stessa del display: li cambia tutti e due")
        d["fill"], d["top"] = True, 1000 if k == "sens_vu" else 500
        n.set_range(1, d["top"])
        n.set_value(s[k])
        a.set_value(100 * (s[k] / d["top"]) ** 0.5)
        d["fill"] = False

    def moved(w):
        if d["fill"] or not d["state"]:
            return
        d["fill"] = True  # cursore e numero si muovono insieme
        if w is a:
            n.set_value(value(a.get_value()))
        else:
            a.set_value(100 * (n.get_value() / d["top"]) ** 0.5)
        d["fill"] = False
        d["at"] = mine = GLib.get_monotonic_time() + 2500000  # intanto non lo si sposta sotto le dita

        def go():
            if d["at"] == mine:
                oled.ask(app_sens(d["state"], conf), n.get_value_as_int())
            return False
        GLib.timeout_add(300, go)
    a.connect("value-changed", moved)
    n.connect("value-changed", moved)
    oled = Oled(ip, show) if ip else None
    return box, show, oled.close if oled else lambda: None


def options(widget, x, y, conf, changed, what, ip=None):
    """Finestrella con le impostazioni della vista, aperta sull'elemento premuto."""
    g = Gtk.Grid(row_spacing=8, column_spacing=14, margin_top=8, margin_bottom=8, margin_start=8, margin_end=8)
    rows = [0]
    hooks = {"tune": lambda: None, "close": lambda: None}

    only = []  # voci che servono solo ad alcuni stili: (da, a, etichetta, comando)

    def row(text, w, lo=0, hi=99):
        w.set_hexpand(True)
        l = Gtk.Label(label=text, xalign=0)
        only.append((lo, hi, l, w))
        for c in list(w.observe_controllers()):
            if isinstance(w, Gtk.Scale) and isinstance(c, Gtk.EventControllerScroll):  # la rotella scorre il popup
                c.set_propagation_phase(Gtk.PropagationPhase.NONE)
        g.attach(l, 0, rows[0], 1, 1)
        g.attach(w, 1, rows[0], 1, 1)
        rows[0] += 1

    def put(k, v):
        conf[k] = v
        changed()
        hooks["tune"]()
        fit()

    def fit():
        for lo, hi, l, w in only:
            on = what != "spec" or lo <= conf["sp_type"] <= hi
            l.set_visible(on)
            w.set_visible(on)

    def pick(text, k, names, values, lo=0, hi=99):
        d = Gtk.DropDown.new_from_strings(names)
        d.set_selected(values.index(conf[k]) if conf[k] in values else 0)
        d.connect("notify::selected", lambda d, _: put(k, values[d.get_selected()]))
        row(text, d, lo, hi)

    def switch(text, k):
        s = Gtk.Switch(active=conf[k], halign=Gtk.Align.END)
        s.connect("notify::active", lambda s, _: put(k, s.get_active()))
        row(text, s)
    if what == "lyrics":
        pick("Grandezza del testo", "ly_size", LETTERS, list(range(len(LETTERS))))
        pick("Allineamento", "ly_center", ["A sinistra", "Al centro"], [False, True])
        switch("Spettro sotto la copertina", "sp_panel")
    else:
        pick("Spettro", "sp_mode", [t for _, t in MODES], [k for k, _ in MODES])
    if what == "cover":
        pick("A tutta finestra", "fit", ["Intera", "Riempie la finestra"], [True, False])
        switch("Mostra le copertine", "covers")
    elif what == "spec":
        pick("Aspetto", "sp_look", [t for _, t in LOOKS], [k for k, _ in LOOKS], 0, 9)
        pick("Stile", "sp_type", STYLES, list(range(len(STYLES))))
        sens, hooks["tune"], hooks["close"] = sensitivity(conf, ip)
        row("Sensibilità, anche del display", sens)
        pick("Quadrante delle lancette", "sp_dial", [t for _, t in DIALS], [k for k, _ in DIALS], 10)
        pick("Lampadina delle lancette", "sp_lamp", [t for _, t in LAMPS], [k for k, _ in LAMPS], 10)
        pick("Fondo della bobina", "sp_base", [t for _, t in BASES], [k for k, _ in BASES], 10)
        pick("Barre", "sp_bars", ["6", "16", "32"], [6, 16, 32], 0, 4)
        for text, w in colors(conf, changed):
            row(text, w)
    if what != "lyrics":
        a = Gtk.Scale(adjustment=Gtk.Adjustment(lower=20, upper=100, step_increment=5, page_increment=10, value=conf["sp_alpha"]), draw_value=True, digits=0, value_pos=Gtk.PositionType.RIGHT, width_request=190)
        a.connect("value-changed", lambda a: put("sp_alpha", round(a.get_value())))
        row("Opacità sulla copertina", a)
    head = Gtk.Box()
    head.append(Gtk.Label(label={"cover": "Copertina", "lyrics": "Testo"}.get(what, "Spettro"), xalign=0, hexpand=True, margin_start=8, css_classes=["heading"]))
    box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
    box.append(head)
    # sempre sopra il punto premuto e mai piu' alto dello spazio che c'e': se non ci sta, GTK si blocca
    root = widget.get_root()
    tall = min(g.measure(Gtk.Orientation.VERTICAL, -1)[1], root.get_height() - 130)
    down = widget.translate_coordinates(root, 0, 0)[1]
    y = max(y, tall + 110 - down)
    fit()
    box.append(Gtk.ScrolledWindow(child=g, hscrollbar_policy=Gtk.PolicyType.NEVER, propagate_natural_height=True, max_content_height=tall))
    p = popover(widget, Gtk.Popover(child=box, position=Gtk.PositionType.TOP), x, y)
    head.append(button("window-close-symbolic", "Chiudi", lambda: p.popdown(), "flat", "circular"))
    p.connect("closed", lambda *_: hooks["close"]())
    p.popup()
    return p


def draw(sn, x, y, w, h, bars, style, color, gap=None, line=None):
    n = len(bars.h)
    if not n or w < n or h < 4:
        return
    kind, vu = style % 5, style > 4
    gap = gap if gap is not None else w * 0.06 if vu else w / n * 0.22
    b, l = (w - gap * (n - 1)) / n, line or max(2, h * 0.012)
    for i in range(n):
        v, p = bars.h[i] / 255 * (h - l) + l, bars.peak[i] / 255 * (h - l) + l
        bx = x + i * (b + gap)
        if kind == 2:
            sn.append_color(color, rect(bx, y + h - v, b, l))
        elif kind < 2:
            sn.append_color(color, rect(bx, y + h - v, b, v))
            if kind == 1 and p > v + l:
                sn.append_color(color, rect(bx, y + h - p - l, b, l))
        elif kind == 4 and p > v + l:  # il picco e' una riga vuota nella parte accesa
            sn.append_color(color, rect(bx, y, b, max(0, h - p)))
            sn.append_color(color, rect(bx, y + h - p + l, b, max(0, p - l - v)))
        else:
            sn.append_color(color, rect(bx, y, b, max(0, h - v)))


# --- display OLED -----------------------------------------------------------


SCREENS = ["Normale", "Grande", "Tutto spettro"]
PORT = 8080  # mpd_oled_ctrl_server.py
EQ = ["Bassi", "Medio-bassi", "Medi", "Medio-alti", "Alti"]


def presets(s):
    """Numeri di barre possibili nella schermata in corso, e voce scelta."""
    return ([6, 16, 21], int(s["bars_idx_64"])) if s["full_spectrum"] == 0 else ([6, 16, 32], int(s["bars_idx_128"]))


def sens_key(s):
    return "sens_vu" if s["spectrum_type"] > 4 else ("sens_64_" if s["full_spectrum"] == 0 else "sens_128_") + str(presets(s)[1])


class Oled:
    """Comandi al display, uno alla volta: mpd_oled ne perde uno se ne arrivano due insieme."""

    def __init__(self, ip, changed, port=PORT):
        self.ip, self.port, self.changed = ip, port, changed
        self.todo, self.cond, self.open = {}, threading.Condition(), True
        threading.Thread(target=self._run, daemon=True).start()

    def _call(self, path, body=None):
        c = http.client.HTTPConnection(self.ip, self.port, timeout=5)
        try:
            c.request("GET" if body is None else "POST", path, None if body is None else json.dumps(body), {} if body is None else {"Content-Type": "application/json"})
            r = json.loads(c.getresponse().read())
        except (ValueError, http.client.HTTPException) as e:
            raise OSError(str(e)) from None
        finally:
            c.close()
        if body is not None and not r.get("ok"):
            raise OSError("il display non ha preso il comando: mpd_oled è fermo?")
        return r

    def _state(self):
        s = self._call("/state")
        if not {"spectrum_type", "full_spectrum", "bars_idx_64", "bars_idx_128", "sens_vu", "eq5"} <= set(s):
            raise OSError("risposta non valida")
        return s

    def ask(self, what, value=None):
        """Vale l'ultima richiesta di ogni genere: con un cursore ne arrivano tante."""
        with self.cond:
            self.todo.pop(what, None)
            self.todo[what] = value
            self.cond.notify_all()

    def close(self):
        with self.cond:
            self.open = False
            self.cond.notify_all()

    def _pipe(self, *cmds):
        for c in cmds:
            self._call("/cmd", {"action": "pipe", "command": c})
            time.sleep(0.3 if c.startswith("screensaver") else 1.0)  # cava riparte

    def _do(self, what, v):
        if what == "type":
            self._pipe(f"set_type:{v}")
        elif what == "screen":
            d = (v - int(self._state()["full_spectrum"])) % 3
            self._pipe(*[(), ("next_screen",), ("prev_screen",)][d])
        elif what == "bars":
            d = v - presets(self._state())[1]
            self._pipe(*["bars_up" if d > 0 else "bars_down"] * abs(d))
        elif what == "saver":
            self._pipe("screensaver_off", *(["screensaver"] if v else []))
        elif what == "eq":
            self._call("/cmd", {"action": "eq", **{f"eq{i + 1}": x for i, x in enumerate(v)}})
            time.sleep(1.0)
        elif what.startswith("sens"):
            self._call("/cmd", {"action": "sens_vu" if what == "sens_vu" else "save_sens", what: v})
            time.sleep(1.0)

    def _run(self):
        while self.open:
            job, s, err = None, None, None
            with self.cond:
                if self.todo:
                    job = next(iter(self.todo))
                    job = job, self.todo.pop(job)
            try:
                if job:
                    self._do(*job)
                s = self._state()
            except OSError as e:
                err = str(e) if "display" in str(e) else "Il display non risponde sulla porta 8080 del player"
            with self.cond:
                if self.open and not self.todo:  # con altre richieste in attesa lo stato letto e' gia' vecchio
                    GLib.idle_add(lambda s=s, err=err: (self.open and not self.todo and self.changed(s, err), False)[1])
                    self.cond.wait(1.5)


class Screen(Gtk.Widget):
    """Riproduzione del display, 128x64 punti: schermata e stile sono quelli, le barre vengono dalla musica."""

    def __init__(self, p):
        super().__init__(width_request=384, height_request=192, halign=Gtk.Align.CENTER, overflow=Gtk.Overflow.HIDDEN)
        self.add_css_class("oled")
        self.p, self.s, self.bars = p, None, Bars()

    def do_measure(self, orientation, for_size):
        n = 384 if orientation == Gtk.Orientation.HORIZONTAL else 192
        return n, n, -1, -1

    def _text(self, sn, x, y, size, text, width=None):
        l = self.create_pango_layout(text)
        d = Pango.FontDescription.from_string("Monospace Bold")
        d.set_absolute_size(size * Pango.SCALE)
        l.set_font_description(d)
        if width:
            l.set_width(int(width * Pango.SCALE))
            l.set_ellipsize(Pango.EllipsizeMode.END)
        sn.save()
        sn.translate(Graphene.Point().init(x, y))
        sn.append_layout(l, rgba((1, 1, 1)))
        sn.restore()

    def do_snapshot(self, sn):
        z = min(self.get_width() / 128, self.get_height() / 64)
        white = rgba((1, 1, 1))
        sn.append_color(rgba((0, 0, 0)), rect(0, 0, self.get_width(), self.get_height()))
        s = self.s
        if not s:
            return
        sn.scale(z, z)
        view, style = int(s["full_spectrum"]), int(s["spectrum_type"])
        w, h = (128 if view else 64), (32, 48, 64)[view]
        n = 2 if style > 4 else presets(s)[0][presets(s)[1]]
        dial = style > 9
        gap = 10 if style > 4 else {6: 6 if view else 2, 16: 2}.get(n, 1)
        w = n * ((w - gap * (n - 1)) // n) + gap * (n - 1)  # come sul display: barre di punti interi
        if dial:
            v = [x / 255 for x in self.bars.h] + [0, 0]
            rows = {}  # punti vicini in una riga sola: molti meno rettangoli
            for x, y in sorted(needle_dots(128 if view else 64, h, style - 10, v), key=lambda q: (q[1], q[0])):
                last = rows.setdefault(y, [])
                if last and last[-1][1] == x:
                    last[-1][1] = x + 1
                else:
                    last.append([x, x + 1])
            for y, l in rows.items():
                for a, b in l:
                    sn.append_color(white, rect(a, y, b - a, 1))
        else:
            sn.append_color(white, rect(0, h - 1, w, 1))
        if not dial and len(self.bars.h) == n:
            draw(sn, 0, 0, w, h, self.bars, style, white, gap, 1)
        g, st = self.p.song, self.p.status
        done = st.duration and self.p.now() / st.duration or 0
        if view == 0:
            self._text(sn, 70, 10, 17, time.strftime("%H:%M"))
            self._text(sn, 0, 34, 9, g.artist or g.sub if g else "", 126)
            self._text(sn, 0, 47, 9, g.title if g else "", 126)
            sn.append_color(white, rect(0, 62, 128 * done, 2))
        elif view == 1:
            self._text(sn, 0, 50, 9, g.title if g else "", 100)
            sn.append_color(white, rect(0, 63, 128 * done, 1))


def oled_page(win, dialog, page, group, adw):
    """Pagina delle impostazioni che comanda il display."""
    p = win.p
    ip = p.s.ip if p.s else None
    g = group("Display OLED", "Il display collegato al player (mpd_oled). Segue anche i cambiamenti fatti col telecomando.")
    note = Gtk.Label(wrap=True, visible=False, margin_top=8, justify=Gtk.Justification.CENTER)
    note.add_css_class("dim-label")
    view = Screen(p)
    box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6)
    box.append(view)
    box.append(note)
    g.add(box)
    rows = group("Aspetto")
    fill = [False]  # si sta scrivendo lo stato letto: non e' una scelta di chi usa l'app
    hold = {}

    def combo(title, names, what):
        r = adw.ComboRow(title=title, model=Gtk.StringList.new(names))
        r.connect("notify::selected", lambda r, _: fill[0] or r.get_selected() == Gtk.INVALID_LIST_POSITION or oled.ask(what, r.get_selected()))
        rows.add(r)
        return r

    def slider(g, title, lo, hi, step, digits, f):
        r = adw.ActionRow(title=title)
        a = Gtk.Scale(adjustment=Gtk.Adjustment(lower=lo, upper=hi, step_increment=step, page_increment=step * 10), draw_value=True, digits=digits, value_pos=Gtk.PositionType.LEFT, width_request=300, valign=Gtk.Align.CENTER)

        def moved(a):
            if fill[0]:
                return
            hold[a] = mine = GLib.get_monotonic_time()

            def go():
                if hold.get(a) == mine:
                    del hold[a]
                    f(a.get_value())
                return False
            GLib.timeout_add(450, go)
        a.connect("value-changed", moved)
        for c in list(a.observe_controllers()):
            if isinstance(c, Gtk.EventControllerScroll):  # la rotella scorre la pagina, non cambia il valore
                c.set_propagation_phase(Gtk.PropagationPhase.NONE)
        r.add_suffix(a)
        g.add(r)
        return r, a
    if not ip:
        note.set_label("Il player non è collegato")
        note.set_visible(True)
        rows.set_visible(False)
        return
    screen, style, bars = combo("Schermata", SCREENS, "screen"), combo("Stile", OLED_STYLES, "type"), combo("Barre", ["6", "16", "21"], "bars")
    sens_row, sens = slider(rows, "Sensibilità", 1, 500, 1, 0, lambda v: oled.ask(sens_key(view.s), round(v)))
    sens.set_draw_value(False)
    sens.set_size_request(200, -1)
    sens_row.add_suffix(number(sens.get_adjustment()))
    r = adw.ActionRow(title="Salvaschermo", subtitle="Puntini a caso, contro la bruciatura dello schermo")
    for t, on in (("Accendi", True), ("Spegni", False)):
        b = Gtk.Button(label=t, valign=Gtk.Align.CENTER)
        b.connect("clicked", lambda *_, on=on: oled.ask("saver", on))
        r.add_suffix(b)
    rows.add(r)
    eg = group("Equalizzatore dello spettro", "Cambia solo le barre del display, non il suono")

    def send_eq(_=None):
        oled.ask("eq", [round(a.get_value(), 1) for a in eqs])
    eqs = [slider(eg, t, 1, 10, 0.1, 1, send_eq)[1] for t in EQ]

    def flat():
        fill[0] = True
        for a in eqs:
            a.set_value(1)
        fill[0] = False
        send_eq()
    eg.set_header_suffix(button("view-refresh-symbolic", "Azzera", flat))
    feed = Feed(lambda f: (view.bars.put(f), view.queue_draw()), lambda _: None)

    def changed(s, err):
        note.set_label(err or "")
        note.set_visible(bool(err))
        for x in (rows, eg):
            x.set_sensitive(not err)
        if err or hold:
            return
        new, view.s = view.s is None or presets(s)[0] != presets(view.s)[0], s
        view.queue_draw()
        fill[0] = True
        vu = s["spectrum_type"] > 4
        screen.set_selected(int(s["full_spectrum"]))
        style.set_selected(int(s["spectrum_type"]))
        if new:
            bars.set_model(Gtk.StringList.new([str(x) for x in presets(s)[0]]))
        bars.set_selected(presets(s)[1])
        bars.set_sensitive(not vu)
        sens_row.set_title("Sensibilità" + (" del VU" if vu else f" · {presets(s)[0][presets(s)[1]]} barre"))
        sens.get_adjustment().set_upper(1000 if vu else 500)
        sens.set_value(s[sens_key(s)])
        for i, a in enumerate(eqs):
            a.set_value(s[f"eq{i + 1}"])
        fill[0] = False
        look()

    def look(*_):
        s = view.s
        on = s and view.get_mapped() and win.conf.server
        feed.want((ip, win.conf.server["dz_port"], 2 if s["spectrum_type"] > 4 else presets(s)[0][presets(s)[1]]) if on else None)
    for sig in ("map", "unmap"):
        view.connect(sig, look)
    oled = Oled(ip, changed)
    clock = GLib.timeout_add(500, lambda: (view.queue_draw(), True)[1])
    dialog.connect("closed", lambda *_: (oled.close(), feed.want(None), GLib.source_remove(clock)))
