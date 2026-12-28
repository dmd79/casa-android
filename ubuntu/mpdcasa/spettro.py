"""Spettro della musica (calcolato da cava sul player, vedi /api/spectrum di deezer-ponte) e comandi del display OLED."""
import http.client
import json
import socket
import threading
import time
<<<<<<< HEAD
import weakref
=======
>>>>>>> stable

from gi.repository import Gdk, GLib, Graphene, Gtk, Pango

from .widgets import button

# gli stessi di mpd_oled, nello stesso ordine: da 5 in poi sono VU, un canale per lato
STYLES = ["Pieno", "Pieno con picchi", "Punti", "Invertito", "Invertito con picchi", "VU pieno", "VU con picchi", "VU punti", "VU invertito", "VU invertito con picchi"]
MODES = [("only", "Solo spettro"), ("both", "Accanto alla copertina"), ("over", "Sopra la copertina")]
COLORS = [("auto", "Automatico", None), ("white", "Bianco", "#ffffff"), ("green", "Verde acqua", "#5dcaa5"), ("blue", "Azzurro", "#6cb4f5"), ("amber", "Ambra", "#f5b942"), ("red", "Rosso", "#f0776b")]


def rgba(text, alpha=1.0):
    c = Gdk.RGBA()
    c.parse(text)
    c.alpha = alpha
    return c


def rect(x, y, w, h):
    return Graphene.Rect().init(x, y, w, h)


class Bars:
    """Altezze (0-255) e picchi, che restano su un momento e poi scendono come sul display."""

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
                self.peak[i] = max(v, self.peak[i] - 4)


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
    """Le barre. over = sopra la copertina: sfondo scurito e barre trasparenti nella parte bassa."""

<<<<<<< HEAD
    all = weakref.WeakSet()

    def __init__(self, conf, bars, over=False, **p):
        super().__init__(**p)
        self.conf, self.bars, self.over = conf, bars, over
        Spectrum.all.add(self)
=======
    def __init__(self, conf, bars, over=False, **p):
        super().__init__(**p)
        self.conf, self.bars, self.over = conf, bars, over
>>>>>>> stable
        if over:
            self.set_can_target(False)

    def do_snapshot(self, sn):
        w, h = self.get_width(), self.get_height()
        color = next((c for k, _, c in COLORS if k == self.conf["sp_color"]), None) or ("#ffffff" if self.over else "#5dcaa5")
        x = y = 0
        if self.over:
            sn.append_color(rgba("#000000", 0.28), rect(0, 0, w, h))
            x, y = 16, h * 0.4
            w, h = w - 32, h - y - 14
        draw(sn, x, y, w, h, self.bars, self.conf["sp_type"], rgba(color, self.conf["sp_alpha"] / 100 if self.over else 1.0))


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
        sn.append_layout(l, rgba("#ffffff"))
        sn.restore()

    def do_snapshot(self, sn):
        z = min(self.get_width() / 128, self.get_height() / 64)
        white = rgba("#ffffff")
        sn.append_color(rgba("#000000"), rect(0, 0, self.get_width(), self.get_height()))
        s = self.s
        if not s:
            return
        sn.scale(z, z)
        view, style = int(s["full_spectrum"]), int(s["spectrum_type"])
        w, h = (128 if view else 64), (32, 48, 64)[view]
        n = 2 if style > 4 else presets(s)[0][presets(s)[1]]
        gap = 10 if style > 4 else {6: 6 if view else 2, 16: 2}.get(n, 1)
        w = n * ((w - gap * (n - 1)) // n) + gap * (n - 1)  # come sul display: barre di punti interi
        sn.append_color(white, rect(0, h - 1, w, 1))
        if len(self.bars.h) == n:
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
    screen, style, bars = combo("Schermata", SCREENS, "screen"), combo("Stile", STYLES, "type"), combo("Barre", ["6", "16", "21"], "bars")
    sens_row, sens = slider(rows, "Sensibilità", 1, 500, 1, 0, lambda v: oled.ask(sens_key(view.s), round(v)))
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
