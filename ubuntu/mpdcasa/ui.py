"""Finestra dell'app."""
import os
import threading
import weakref

import gi

gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, Gdk, Gio, GLib, Gtk, Pango  # noqa: E402

from . import APP_ID, NOME, VERSIONE, aggiorna, lyrics, mpd  # noqa: E402
from .aggiorna import RELEASE  # noqa: E402
from .art import Art  # noqa: E402
from .conf import Conf  # noqa: E402
from .deezer import Item, releases  # noqa: E402
from .disegni import Bars, Luck  # noqa: E402
from .impostazioni import edit_player, settings  # noqa: E402
from .mpd import END, REPLACE, START  # noqa: E402
from .mpris import Mpris  # noqa: E402
from .player import OFF, Player  # noqa: E402
from .purebit import PureBit  # noqa: E402
from .spettro import Feed, Spectrum, Stage, options  # noqa: E402
from .widgets import Cover, Grid, List, Row, Tree, button, clock, label, menu, touch  # noqa: E402

V, H = Gtk.Orientation.VERTICAL, Gtk.Orientation.HORIZONTAL
ICONS = {"album": "media-optical-cd-audio-symbolic", "playlist": "view-list-symbolic", "artist": "avatar-default-symbolic", "track": "folder-music-symbolic"}
KINDS = {"album": "Album", "single": "Singolo", "ep": "EP", "compile": "Raccolta"}
MONTHS = ("gen", "feb", "mar", "apr", "mag", "giu", "lug", "ago", "set", "ott", "nov", "dic")
SECTIONS = [("coda", "In coda", "view-list-ordered-symbolic"), ("deezer", "Deezer", "audio-headphones-symbolic"), ("cartelle", "Cartelle", "folder-symbolic"),
            ("playlist", "Playlist", "view-list-symbolic"), ("radio", "Radio", "audio-speakers-symbolic"), ("cerca", "Cerca", "system-search-symbolic")]
VIEWS = [("list", "Solo elenco"), ("song", "Elenco e brano in esecuzione"), ("cover", "Copertina a tutta finestra"), ("text", "Testo della canzone"), ("spec", "Spettro")]
BIG = ("cover", "spec")  # viste a tutta finestra: i comandi compaiono muovendo il mouse
CSS = """
banner.dac > revealer > widget { background: #e5a50a; color: #241c00; }
banner.dac.bloccato > revealer > widget { background: #c01c28; color: #fff; }

.elenco { background: none; }
.elenco > row { border-radius: 8px; margin: 1px 8px; padding: 5px 8px; }
.avviso { background: alpha(black, 0.7); color: white; padding: 14px 20px; border-radius: 12px; }
.albero > row { padding: 0; margin: 1px 6px; }
.albero > row > box { padding: 5px 6px; border-radius: 8px; }
.albero > row > box.aperta { background: alpha(@accent_bg_color, 0.18); }
.albero > row > box.aperta label { color: @accent_color; font-weight: bold; }
.freccia { min-width: 20px; min-height: 20px; padding: 2px; }
.in-corso { color: @accent_color; font-weight: bold; }
.barra { background: @headerbar_bg_color; border-top: 1px solid @borders; padding: 4px 12px 8px 12px; }
.barra scale { padding: 4px 0; }
.copertina { border-radius: 6px; background: alpha(currentColor, 0.09); }
.copertina.media { border-radius: 10px; }
.copertina.grande { border-radius: 14px; }
.titolo { font-weight: bold; }
.icone { background: none; padding: 4px 8px; }
.icone > child { padding: 8px 4px; border-radius: 12px; }
.carta { padding: 8px; border-radius: 12px; font-weight: normal; }
.etichetta { background: alpha(@accent_bg_color, 0.18); color: @accent_color; border-radius: 99px; padding: 2px 10px; font-size: 0.85em; font-weight: bold; }
.verso { font-size: 1.7em; font-weight: 600; padding: 8px 14px; border-radius: 10px; opacity: 0.42; }
.verso.fisso { opacity: 0.9; font-weight: 500; font-size: 1.5em; }
.verso.ora { opacity: 1; font-size: 2.15em; font-weight: 800; }
.lettere0 { font-size: 0.78em; }
.lettere2 { font-size: 1.3em; }
.lettere3 { font-size: 1.65em; }
.pannello .verso { font-size: 1.15em; padding: 5px 4px; }
.pannello .verso.ora { font-size: 1.4em; }
.piena { background: @window_bg_color; }
.piena headerbar { background: alpha(@headerbar_bg_color, 0.85); }
.piena.scura { background: #0d1214; }
.chiaro { color: #eef1f2; }
.oled { border-radius: 10px; background: black; }
.piena .gigante { font-size: 2.6em; font-weight: 800; }
.menualto > .top-bar { background: @sidebar_bg_color; }
.menualto button.sezione { font-weight: normal; padding: 4px 10px; }
"""


def song_row(art, s, ident=None):
    return Row(s, s.title, s.sub, clock(s.secs) if s.secs else "", art.key(s), s.file, "audio-speakers-symbolic" if s.stream else "folder-music-symbolic", ident)


def item_row(i):
    sub = " · ".join(x for x in (i.artist, i.album if i.type == "track" else "", f"{i.tracks} brani" if i.tracks else "") if x)
    return Row(i, i.title, sub, clock(i.secs) if i.secs and i.type == "track" else "", i.cover, None, ICONS.get(i.type, "folder-music-symbolic"), f"{i.type}{i.id}", not i.available)


class Page(Adw.NavigationPage):
    """Pagina: intestazione, poi attesa, errore o contenuto."""

    def __init__(self, title, load=None):
        super().__init__(title=title)
        self.load, self.error, self.used = load, False, False
        self.head = Adw.HeaderBar()
        self.tb = Adw.ToolbarView(content=(st := Gtk.Stack(transition_type=Gtk.StackTransitionType.CROSSFADE, transition_duration=120)))
        self.tb.add_top_bar(self.head)
        self.stack, self.again = st, None
        st.add_named(Gtk.Spinner(spinning=True, halign=Gtk.Align.CENTER, valign=Gtk.Align.CENTER, width_request=32, height_request=32), "wait")
        self.status = Adw.StatusPage()
        st.add_named(self.status, "status")
        self.set_child(self.tb)

    def content(self, w):
        old = self.stack.get_child_by_name("content")
        if old is not w:
            if old:
                self.stack.remove(old)
            self.stack.add_named(w, "content")
        self.error = False
        self.stack.set_visible_child_name("content")

    def resume(self, p, what):
        """Pulsante «Riprendi» in alto: l'ultimo brano dal punto in cui era, o l'ultima radio. Solo con pure-bit."""
        c = Adw.ButtonContent(icon_name="media-playback-start-symbolic", can_shrink=True)
        b = Gtk.Button(child=c, css_classes=["pill", "suggested-action"], halign=Gtk.Align.START, margin_start=12, margin_end=12, margin_top=2, margin_bottom=8, visible=False)
        b.connect("clicked", lambda *_: p.dacdo("/api/riprendi", {"cosa": what}, "Riprende"))
        self.tb.add_top_bar(b)

        def show():
            t = p.to_resume(what)
            b.set_visible(bool(t))
            if t:
                c.set_label("Riprendi: " + t)
        self.again = show
        show()

    def message(self, title, text="", icon="folder-music-symbolic", child=None):
        self.status.set_title(GLib.markup_escape_text(title))
        self.status.set_description(GLib.markup_escape_text(text) if text else None)
        self.status.set_icon_name(icon)
        self.status.set_child(child)
        self.stack.set_visible_child_name("status")

    def failed(self, err):
        self.error = True
        b = Gtk.Button(label="Riprova", halign=Gtk.Align.CENTER)
        b.add_css_class("pill")
        b.connect("clicked", lambda *_: self.reload())
        self.message(*((OFF, "") if err == OFF else ("Non riesco a leggere", err)), "dialog-warning-symbolic", b if self.load else None)

    def reload(self):
        if self.load:
            self.error = False
            self.load(self)


class Lyrics(Gtk.ScrolledWindow):
    """Testo del brano: il verso in corso resta al centro, un clic su un verso ci va."""

    def __init__(self, player, conf, hold):
        super().__init__(hscrollbar_policy=Gtk.PolicyType.NEVER, vexpand=True, hexpand=True)
        self.p, self.song, self.found, self.cur, self.hold, self.anim = player, None, None, -2, 0, None
        self.rows = []
        self.box = Gtk.Box(orientation=V, margin_start=12, margin_end=24)
        self.set_child(self.box)
        self.conf, self.hold_of = conf, hold
        touch(self.box, None, lambda x, y: hold(self.box, x, y, "lyrics"))
        self.box.set_cursor(None)
        for c, sig in ((Gtk.EventControllerScroll(flags=Gtk.EventControllerScrollFlags.VERTICAL), "scroll"),):
            c.set_propagation_phase(Gtk.PropagationPhase.CAPTURE)
            c.connect(sig, lambda *_: (setattr(self, "hold", GLib.get_monotonic_time() + 5000000), False)[1])
            self.add_controller(c)
        self.connect("map", lambda *_: self.update())

    def _clear(self, text=None):
        self.rows = []
        while c := self.box.get_first_child():
            self.box.remove(c)
        if text:
            self.box.append(label(text, "title-3", "dim-label", wrap=True, ellipsize=Pango.EllipsizeMode.NONE, margin_top=48, margin_start=14))

    def update(self):
        s = self.p.song
        key = s and (s.file, s.title)
        if not self.get_mapped() or key == self.song:
            return
        self.song, self.found, self.cur, self.hold = key, None, -2, 0
        if not s or self.p.status.state == "stop":
            self.song = None
            self._clear("Nessun brano in riproduzione")
            return
        self._clear("Cerco il testo…")
        secs, api = self.p.status.duration or s.secs, self.p.s.api if self.p.s else None

        def run():
            try:
                f, err = lyrics.find(s, secs, api), None
            except OSError:
                f, err = None, "Testo non disponibile: internet non risponde"
            GLib.idle_add(lambda: (self._show(key, f, err), False)[1])
        threading.Thread(target=run, daemon=True).start()

    def _show(self, key, f, err):
        if key != self.song:
            return
        self._clear(err or (None if f else "Nessun testo per questo brano"))
        self.found = f
        self.get_vadjustment().set_value(0)
        if not f:
            return
        for ms, v in f.lines or [(None, v) for v in f.plain.splitlines()]:
            l = label(v or ("♪" if f.lines else " "), "verso", wrap=True, ellipsize=Pango.EllipsizeMode.NONE)
            if ms is None:
                l.add_css_class("fisso")
                l.set_selectable(True)
            else:
                touch(l, lambda *_, ms=ms: self._go(ms), lambda x, y, l=l: self.hold_of(l, x, y, "lyrics"))
            self.box.append(l)
            self.rows.append(l)
        if not f.lines:
            self.box.prepend(label("Testo senza tempi: scorre in modo indicativo", "dim-label", "caption", margin_start=14))
        self.box.append(label(f"Testo: {f.source}", "dim-label", "caption", margin_start=14, margin_top=20, margin_bottom=200))
        self.rows and self.rows[0].set_margin_top(60)
        self.look()
        GLib.timeout_add(80, lambda: (self.tick(), False)[1])

    def look(self):
        """Grandezza e allineamento scelti; il verso in corso torna al centro."""
        for i in range(4):
            (self.box.add_css_class if i == self.conf["ly_size"] else self.box.remove_css_class)(f"lettere{i}")
        mid = self.conf["ly_center"]
        for l in self.rows:
            l.set_xalign(0.5 if mid else 0)
            l.set_justify(Gtk.Justification.CENTER if mid else Gtk.Justification.LEFT)
        self.hold = 0
        GLib.timeout_add(60, lambda: (self._center(), False)[1])

    def _go(self, ms):
        self.hold = 0
        self.p.seek(ms / 1000)

    def tick(self):
        f = self.found
        if not f or not self.rows or not self.get_mapped():
            return
        t = self.p.now()
        i = lyrics.at(f.lines, t) if f.lines else lyrics.guess(len(self.rows), t, self.p.status.duration)
        if i != self.cur:
            if f.lines:
                for n, on in ((self.cur, False), (i, True)):
                    if 0 <= n < len(self.rows):
                        (self.rows[n].add_css_class if on else self.rows[n].remove_css_class)("ora")
            self.cur = i
            # dopo il ridisegno: il verso in corso e' piu' grande e sposta gli altri
            GLib.timeout_add(30, lambda: (self._center(), False)[1])
        elif self.hold and GLib.get_monotonic_time() > self.hold:
            self.hold = 0
            self._center()

    def _center(self):
        if self.hold and GLib.get_monotonic_time() < self.hold or not self.rows:
            return
        w = self.rows[max(0, min(self.cur, len(self.rows) - 1))]
        ok, r = w.compute_bounds(self.box)
        a = self.get_vadjustment()
        if not ok:
            return
        to = max(0, min(a.get_upper() - a.get_page_size(), r.get_y() + r.get_height() / 2 - a.get_page_size() * 0.42))
        if self.anim:
            self.anim.pause()
        self.anim = Adw.TimedAnimation.new(self, a.get_value(), to, 450, Adw.CallbackAnimationTarget.new(lambda v: a.set_value(v)))
        self.anim.play()


class Window(Adw.ApplicationWindow):
    views, all_sections = VIEWS, SECTIONS

    def __init__(self, app):
        w, h = app.conf["size"]
        # sotto questa misura non si va: ci sta sempre tutto e nessun pulsante si nasconde
        super().__init__(application=app, title="MPD", default_width=max(w, 940), default_height=max(h, 560), width_request=940, height_request=560)
        self.app, self.conf, self.p, self.art = app, app.conf, app.p, app.art
        self.dz_boxes, self.dz_switches = weakref.WeakSet(), weakref.WeakSet()
        self.section, self.kept, self.was_ready, self.drag, self.turn = None, {}, False, 0, -1
        self.who = self.conf.server and [self.conf.server[k] for k in ("id", "host", "port")]
        self.view, self.base, self.seen = None, "list" if self.conf["view"] == "list" else "song", 0
        self.big = "spec"
        Cover.on = self.conf["covers"]
        self.bars = Bars()
        self.feed = Feed(self._bars_got, self._bars_error)
        self.toasts = Adw.ToastOverlay()
        root = self.box = Gtk.Box(orientation=V)
        self.banner = Adw.Banner(button_label="Aggiorna")
        self.banner.connect("button-clicked", lambda *_: self.app.upgrade())
        self.root = Gtk.Stack(vexpand=True, transition_type=Gtk.StackTransitionType.SLIDE_UP_DOWN)
        self.toasts.set_child(self.root)  # sopra gli elenchi, non sopra i comandi
        self.bar = self._bar()
        self.dac_banner = Adw.Banner(button_label="Dettagli")
        self.dac_banner.connect("button-clicked", lambda *_: settings(self, "aud"))
        for x in (self.dac_banner, self.banner, self.toasts, self.bar):
            root.append(x)
        self.set_content(root)
        self.root.add_named(self._home(), "home")
        self.root.add_named(self._now(), "now")
        self.root.add_named(self._full(), "full")

        self.pop, self.pops = None, []
        c = Gtk.GestureClick(button=0, propagation_phase=Gtk.PropagationPhase.CAPTURE)
        c.connect("pressed", self._outside)
        self.add_controller(c)
        k = Gtk.EventControllerKey(propagation_phase=Gtk.PropagationPhase.CAPTURE)
        k.connect("key-pressed", self._key)
        self.add_controller(k)
        self.connect("close-request", self._close)
        self.p.connect("changed", lambda *_: self.refresh())
        self.p.connect("queue", lambda *_: self.load_queue())
        self.p.connect("note", lambda _, t: self.toast(t))
        self.connect("notify::suspended", lambda *_: self.spectrum())
        self.connect("notify::is-active", lambda *_: self.is_active() and self.p.retry())
        GLib.timeout_add(250, self._tick)
        self.refresh()
        self.go("coda")
        self.set_view(self.conf["view"])

    def _close(self, *_):
        self.save()
        return False

    def save(self):
        q = self.kept.get("coda")
        if q and q.placed:
            self.conf["queue_at"] = round(q.list.where(), 2)
        if t := self.kept.get("cartelle"):
            self.conf["folder"] = t.cur
            if t.pane.get_position() > 0:
                self.conf["tree"] = t.pane.get_position()
        if not self.is_maximized():
            self.conf["size"] = list(self.get_default_size())

    def toast(self, text):
        self.toasts.add_toast(Adw.Toast(title=GLib.markup_escape_text(text), timeout=3))

    # --- struttura ---

    def _home(self):
        self.side = Gtk.ListBox()
        self.side.add_css_class("navigation-sidebar")
        self.side_rows = {}
        for k, name, icon in SECTIONS:
            b = Gtk.Box(spacing=12, margin_top=8, margin_bottom=8)
            b.append(Gtk.Image(icon_name=icon))
            b.append(label(name))
            r = Gtk.ListBoxRow(child=b)
            r.key = k
            self.side_rows[k] = r
            self.side.append(r)
        self.side.connect("row-activated", lambda _, r: self.go(r.key))
        opts = Gtk.Button(margin_start=6, margin_end=6, margin_bottom=6, child=(b := Gtk.Box(spacing=12)))
        b.append(Gtk.Image(icon_name="emblem-system-symbolic"))
        b.append(label("Impostazioni"))
        opts.add_css_class("flat")
        opts.connect("clicked", lambda *_: settings(self))
        box = Gtk.Box(orientation=V)
        box.append(Gtk.ScrolledWindow(child=self.side, vexpand=True, hscrollbar_policy=Gtk.PolicyType.NEVER))
        box.append(opts)
        tb = Adw.ToolbarView(content=box)
        self.head = Adw.WindowTitle(title="MPD")
        tb.add_top_bar(Adw.HeaderBar(title_widget=self.head))
        self.nav = Adw.NavigationView()
        self.nav.connect("notify::visible-page", lambda *_: self._page_shown())
        self.split = Adw.NavigationSplitView(sidebar=Adw.NavigationPage(title="MPD", child=tb), content=Adw.NavigationPage(title="MPD", child=self.nav),
                                             min_sidebar_width=190, max_sidebar_width=230)
        self.panel = Adw.OverlaySplitView(content=self.split, sidebar=self._panel(), sidebar_position=Gtk.PackType.END, show_sidebar=False, enable_show_gesture=False,
                                          enable_hide_gesture=False, min_sidebar_width=250, max_sidebar_width=330, sidebar_width_fraction=0.3)
        return self.panel

    def _panel(self):
        """Brano in esecuzione accanto agli elenchi."""
        b = Gtk.Box(orientation=V, spacing=6, margin_start=18, margin_end=18, margin_bottom=12, vexpand=True)
        b.add_css_class("pannello")
        self.pan_cover = Cover(290, css="grande", small=100, margin_bottom=8, vexpand=False)
        touch(self.pan_cover, lambda *_: self.pick("cover"), lambda x, y: self.hold(self.pan_cover, x, y, "cover"))
        self.pan_song = label("", "title-4", wrap=True, lines=3, max_width_chars=20)
        self.pan_sub = label("", "dim-label", wrap=True, lines=2, max_width_chars=20)
        self.pan_next = label("", "dim-label", "caption", margin_top=8, max_width_chars=20)
        self.pan_lyrics = Lyrics(self.p, self.conf, self.hold)
        self.pan_spec = Spectrum(self.conf, self.bars, margin_top=4, margin_bottom=4, vexpand=False, visible=self.conf["sp_panel"])
        touch(self.pan_spec, lambda *_: self.pick("spec"), lambda x, y: self.hold(self.pan_spec, x, y, "spec"))
        for w in (self.pan_song, self.pan_sub):
            touch(w, lambda *_: self.enlarge(), lambda x, y, w=w: self.hold(w, x, y, "text"))
        for x in (self.pan_cover, self.pan_spec, self.pan_song, self.pan_sub, self.pan_next, self.pan_lyrics):
            b.append(x)
        tb = Adw.ToolbarView(content=b)
        tb.add_top_bar(Adw.HeaderBar(title_widget=Gtk.Box()))
        return tb

    def _full(self):
        """Copertina a tutta finestra: i comandi compaiono muovendo il mouse."""
        o = Gtk.Overlay()
        o.add_css_class("piena")
        self.full = Stage(self.conf, self.bars)
        touch(self.full, lambda x, y: self.pick(self.full.hit(x, y)), lambda x, y: self.hold(self.full, x, y, self.full.hit(x, y)))
        words = Gtk.Box(orientation=V, spacing=10, valign=Gtk.Align.CENTER, halign=Gtk.Align.CENTER, margin_start=32, margin_end=32)
        self.full_song = label("", "gigante", wrap=True, lines=4, xalign=0.5, justify=Gtk.Justification.CENTER)
        self.full_sub = label("", "title-2", "dim-label", wrap=True, lines=2, xalign=0.5, justify=Gtk.Justification.CENTER)
        words.append(self.full_song)
        words.append(self.full_sub)
        self.words = words
        o.set_child(self.full)
        words.set_can_target(False)
        self.sc_note = label("", "title-4", wrap=True, xalign=0.5, justify=Gtk.Justification.CENTER, halign=Gtk.Align.CENTER, valign=Gtk.Align.CENTER, max_width_chars=44, ellipsize=Pango.EllipsizeMode.NONE, visible=False)
        self.sc_note.add_css_class("avviso")
        self.sc_note.set_can_target(False)
        o.add_overlay(self.sc_note)
        o.add_overlay(words)
        h = Adw.HeaderBar(title_widget=Gtk.Box())
        h.pack_start(button("go-down-symbolic", "Torna agli elenchi (Esc)", lambda: self.set_view(self.base)))
        h.set_title_widget(self._views())
        self.full_top = Gtk.Revealer(child=h, valign=Gtk.Align.START, transition_type=Gtk.RevealerTransitionType.CROSSFADE)
        self.full_bar = Gtk.Revealer(valign=Gtk.Align.END, transition_type=Gtk.RevealerTransitionType.SLIDE_UP)
        o.add_overlay(self.full_top)
        o.add_overlay(self.full_bar)
        m = Gtk.EventControllerMotion()
        self.at = None

        def moved(_, x, y):
            if self.at != (x, y):  # il disegno che cambia sotto un mouse fermo non conta
                self.at = (x, y)
                self._controls(True)
        m.connect("motion", moved)
        o.add_controller(m)
        self.over = Gtk.EventControllerMotion()
        self.full_bar.add_controller(self.over)
        self.full_box = o
        return o

    def _controls(self, on):
        if on:
            self.seen = GLib.get_monotonic_time()
        if self.full_bar.get_reveal_child() != on:
            self.full_bar.set_reveal_child(on)
            self.full_top.set_reveal_child(on)
            self.full_box.set_cursor(None if on else Gdk.Cursor.new_from_name("none"))

    def set_view(self, v):
        """list = elenco, song = elenco e brano, cover = copertina, text = testo, spec = spettro."""
        if v not in dict(VIEWS):
            v = "list"
        old, self.view = self.view, v
        if v in ("list", "song"):
            self.base = v
        if v in BIG:
            self.big = v  # vista grande in cui tornare
        full = v in BIG
        if full != (old in BIG):  # la barra dei comandi e' una sola: sotto la finestra o sopra la copertina
            if full:
                self.box.remove(self.bar)
                self.full_bar.set_child(self.bar)
            else:
                self.full_bar.set_child(None)
                self.box.append(self.bar)
        self.root.set_visible_child_name({"cover": "full", "spec": "full", "text": "now"}.get(v, "home"))
        self.lyr_b.set_active(v == "text")
        self.panel.set_show_sidebar(v == "song")
        if full:
            self._controls(True)
        self.refresh()
        if old in (*BIG, "text") and v == self.base and self.section == "coda":
            self.place_queue()

    # --- spettro ---

    def _bars_got(self, f):
        self.bars.put(f)
        for w in (self.pan_spec, self.now_spec, self.full):
            if w.get_mapped():
                w.queue_draw()

    def _bars_error(self, text):
        if text and self.p.off:
            text = OFF
        self.sc_note.set_label(text)
        self.sc_note.set_visible(bool(text) and self.view == "spec")

    def spectrum(self):
        """Sistema la vista dello spettro, e lo riceve solo mentre si vede."""
        spec, mode = self.view == "spec", self.conf["sp_mode"]
        self.pan_spec.set_visible(self.conf["sp_panel"])
        self.full.mode = mode if spec else None
        self.sc_note.set_visible(spec and bool(self.sc_note.get_label()))
        for w, css in ((self.full_box, "scura"), (self.words, "chiaro")):
            (w.add_css_class if spec else w.remove_css_class)(css)
        self.words.set_valign(Gtk.Align.START if spec else Gtk.Align.CENTER)  # le barre stanno sotto
        self.words.set_margin_top(62 if spec else 0)
        for k, b in self.view_tabs:
            b.set_active(k == ((mode if spec else self.view)))
        self.now_spec.set_visible(self.conf["sp_panel"])
        n = 290 if self.conf["sp_panel"] else 360  # con lo spettro sotto, la copertina resta quadrata
        if self.now_cover.size != n:
            self.now_cover.size = n
            self.now_cover.queue_resize()
        self.now_cover.set_halign(Gtk.Align.START if self.conf["sp_panel"] else Gtk.Align.FILL)
        seen = (spec or self.view in ("text", "song") and self.conf["sp_panel"]) and self.get_mapped() and not self.props.suspended
        s = self.p.s
        self.feed.want((s.ip, s.server["dz_port"], 2 if self.conf["sp_type"] > 4 else self.conf["sp_bars"]) if seen and s and self.p.ready else None)
        for w in (self.pan_spec, self.now_spec, self.full):
            w.queue_draw()

    # --- clic sugli elementi: uno solo in grande, un altro clic li rimette insieme ---

    def show(self, what):
        """cover, both, over, only, text"""
        if what in ("both", "over", "only"):
            self.conf["sp_mode"] = what
            self.set_view("spec")
        else:
            self.set_view(what)

    def enlarge(self):
        """Clic su copertina piccola o titolo: l'ultima vista grande; se c'e' gia', si passa da copertina a spettro e viceversa."""
        self.set_view(self.big if self.view not in BIG else "spec" if self.view == "cover" else "cover")

    def pick(self, what):
        if what == "cover":
            self.show("both" if self.view == "cover" else "cover")
        elif what == "spec":
            self.show("both" if self.view == "spec" and self.full.alone else "only")

    def hold(self, w, x, y, what):
        """Pressione lunga o tasto destro: impostazioni di quell'elemento."""
        if what == "text":
            return self._more(w)
        if what:
            on = self.conf["covers"]

            def changed():
                nonlocal on
                if self.conf["covers"] != on:
                    on = self.conf["covers"]
                    self.covers()
                if what == "lyrics":
                    self.lyrics.look()
                    self.pan_lyrics.look()
                self.refresh()
            self.close_options()
            self.pop = options(w, x, y, self.conf, changed, what, self.p.s and self.p.s.ip)
        return None

    def close_options(self):
        """Chiude il popup delle impostazioni, se e' aperto."""
        p, self.pop = self.pop, None
        if p and p.get_mapped():
            p.popdown()
            return True
        return False

    def _outside(self, g, *_):
        """Clic nella finestra: dopo una scelta da una tendina il popup a volte non si accorge piu' dei clic fuori."""
        if self.pop and g.get_current_event().get_surface() == self.get_surface() and self.close_options():
            g.set_state(Gtk.EventSequenceState.CLAIMED)

    def _views(self):
        """Le viste, da scegliere direttamente."""
        b = Gtk.Box(halign=Gtk.Align.CENTER)
        b.add_css_class("linked")
        if not hasattr(self, "view_tabs"):
            self.view_tabs = []
        for k, icon, tip in (("cover", "mpd-copertina-symbolic", "Copertina"), ("both", "mpd-sotto-symbolic", "Copertina con lo spettro sotto"), ("over", "mpd-sopra-symbolic", "Spettro sopra la copertina"),
                             ("only", "mpd-spettro-symbolic", "Solo spettro"), ("text", "media-view-subtitles-symbolic", "Testo")):
            t = Gtk.ToggleButton(label=tip) if k == "text" else Gtk.ToggleButton(icon_name=icon, tooltip_text=tip)
            t.connect("clicked", lambda *_, k=k: (self.show(k), self.spectrum()))
            b.append(t)
            self.view_tabs.append((k, t))
        return b

    def sections(self):
        """Voci della barra laterale accese nelle impostazioni."""
        for k, r in self.side_rows.items():
            r.set_visible(k not in self.conf["hide"] and (k != "deezer" or self.p.dz is not None))

    def _bar(self):
        p = self.p
        self.cover = Cover(56)
        self.title, self.artist = label("", "titolo"), label("", "dim-label", "caption")
        t = Gtk.Box(orientation=V, valign=Gtk.Align.CENTER, hexpand=True, spacing=2)
        t.append(self.title)
        t.append(self.artist)
        left = Gtk.Box(spacing=12)
        left.append(self.cover)
        left.append(t)
        # copertina piccola e titolo: copertina o spettro in grande, poi si alternano. Per il testo c'e' il pulsante
        touch(self.cover, lambda *_: self.enlarge(), lambda x, y: self.hold(self.cover, x, y, "cover"))
        touch(t, lambda *_: self.enlarge(), lambda x, y: self.hold(t, x, y, "text"))
        mid = Gtk.Box(spacing=6, halign=Gtk.Align.CENTER)
        self.play = button("media-playback-start-symbolic", "Riproduci o pausa (spazio)", p.toggle, "circular", "suggested-action")
        self.play.set_size_request(44, 44)
        self.stop_b = button("media-playback-stop-symbolic", "Ferma", p.stop, "flat", "circular")
        for b in (button("media-skip-backward-symbolic", "Precedente", p.prev, "flat", "circular"), self.play, self.stop_b, button("media-skip-forward-symbolic", "Successivo", p.next, "flat", "circular")):
            mid.append(b)
        right = Gtk.Box(spacing=2, halign=Gtk.Align.END)
        self.times = label("", "dim-label", "caption", "numeric", margin_end=8, ellipsize=Pango.EllipsizeMode.NONE)
        self.mix = Gtk.Button(label="Mix", tooltip_text="Avvia un mix dal brano in riproduzione", valign=Gtk.Align.CENTER)
        self.mix.add_css_class("flat")
        self.mix.connect("clicked", lambda *_: self.p.dz and self.p.dz.track and self.p.dz_mix(self.p.dz.track, self.p.song.title))
        self.vol = Gtk.ScaleButton(adjustment=Gtk.Adjustment(upper=100, step_increment=2, page_increment=10), valign=Gtk.Align.CENTER, tooltip_text="Volume",
                                   icons=["audio-volume-muted-symbolic", "audio-volume-high-symbolic", "audio-volume-low-symbolic", "audio-volume-medium-symbolic"])
        self.vol.add_css_class("flat")
        self.vol_set = False
        self.vol.connect("value-changed", lambda _, v: self.vol_set or (setattr(self, "vol_at", GLib.get_monotonic_time()), p.volume(round(v))))
        self.vol_at = 0
        self.lyr_b = Gtk.ToggleButton(label="Testo", tooltip_text="Mostra il testo della canzone (Ctrl+L)", valign=Gtk.Align.CENTER, margin_end=4)
        self.lyr_b.connect("clicked", lambda *_: self.show_now(self.view != "text"))
        self.view_b = button("view-dual-symbolic", "Cambia vista (Ctrl+1, 2, 3, 4, 5)", lambda w: menu(w, [(t, lambda v=v: self.set_view(v), self.view == v, f"<Control>{i + 1}") for i, (v, t) in enumerate(VIEWS)]))
        self.wide = Gtk.Box(spacing=2)
        self.wide.append(self.mix)
        self.queue_b = button("view-list-ordered-symbolic", "In coda", lambda: self.go("coda"))
        for b in (self.times, self.wide, self.vol, self.lyr_b, self.queue_b, self.view_b, button("view-more-symbolic", "Altro", self._more)):
            right.append(b)
        c = Gtk.CenterBox(start_widget=left, center_widget=mid, end_widget=right, shrink_center_last=True)
        self.scale = Gtk.Scale(adjustment=Gtk.Adjustment(upper=1, step_increment=5, page_increment=30), hexpand=True)
        self.scale.connect("change-value", self._dragged)
        bar = Gtk.Box(orientation=V)
        bar.add_css_class("barra")
        bar.append(self.scale)
        bar.append(c)
        return bar

    def _now(self):
        tb = Adw.ToolbarView()
        self.now_title = Adw.WindowTitle(title="In riproduzione")
        h = Adw.HeaderBar()
        h.pack_start(button("go-down-symbolic", "Torna agli elenchi (Esc)", lambda: self.show_now(False)))
        h.pack_start(self.now_title)
        h.set_title_widget(self._views())
        tb.add_top_bar(h)
        self.now_box = Gtk.Box(spacing=24, margin_start=32, margin_end=12, margin_bottom=12)
        left = Gtk.Box(orientation=V, spacing=8, valign=Gtk.Align.CENTER)
        self.now_cover = Cover(360, css="grande", small=160)
        touch(self.now_cover, lambda *_: self.show("both"), lambda x, y: self.hold(self.now_cover, x, y, "cover"))
        self.now_song = label("", "title-2", wrap=True, lines=2, max_width_chars=26, margin_top=8)
        self.now_sub = label("", "dim-label", wrap=True, lines=2, max_width_chars=34)
        tags = Gtk.Box(spacing=10)
        self.now_dz = label("Deezer", "etichetta")
        self.now_audio = label("", "dim-label", "caption")
        tags.append(self.now_dz)
        tags.append(self.now_audio)
        self.now_slot = Gtk.Box()
        self.now_slot.append(self.now_cover)
        self.now_spec = Spectrum(self.conf, self.bars, vexpand=False, width_request=290, halign=Gtk.Align.START, visible=self.conf["sp_panel"])
        touch(self.now_spec, lambda *_: self.pick("spec"), lambda x, y: self.hold(self.now_spec, x, y, "spec"))
        for w in (self.now_song, self.now_sub):
            touch(w, lambda *_: self.enlarge(), lambda x, y, w=w: self.hold(w, x, y, "text"))
        for x in (self.now_slot, self.now_spec, self.now_song, self.now_sub, tags):
            left.append(x)
        self.lyrics = Lyrics(self.p, self.conf, self.hold)
        self.now_box.append(left)
        self.now_box.append(self.lyrics)
        tb.set_content(self.now_box)
        return tb

    def show_now(self, on=True):
        self.set_view("text" if on else self.base)

    # --- tastiera ---

    def _key(self, _, key, code, mod):
        if d := self.get_visible_dialog():
            f = self.get_focus()
            if key == Gdk.KEY_Escape and not (f and f.get_ancestor(Gtk.Popover)):
                d.close()  # anche quando nessuna voce e' scelta
                return True
            return False
        if key == Gdk.KEY_Escape and self.close_options():
            return True
        f = self.get_focus()
        ctrl = mod & Gdk.ModifierType.CONTROL_MASK
        if ctrl:
            if key in (Gdk.KEY_f, Gdk.KEY_F):
                self.show_now(False)
                if self.section != "deezer":
                    self.go("cerca")
                pg = self.nav.get_visible_page()
                e = getattr(pg, "entry", None)
                if not e:
                    self.go(self.section, True)
                    e = getattr(self.nav.get_visible_page(), "entry", None)
                if e:
                    e.grab_focus()
                return True
            if key in (Gdk.KEY_l, Gdk.KEY_L):
                self.show_now(self.view != "text")
                return True
            n = "12345".find(chr(Gdk.keyval_to_unicode(key) or 32))
            if n >= 0:
                self.set_view(VIEWS[n][0])
                return True
            return False
        if key == Gdk.KEY_Escape and self.view != self.base and not (f and f.get_ancestor(Gtk.Popover)):
            self.set_view(self.base)
            return True
        if isinstance(f, Gtk.Text) or f and f.get_ancestor(Gtk.Popover) or mod & Gdk.ModifierType.ALT_MASK:
            return False
        if key == Gdk.KEY_space:
            self.p.toggle()
        elif key in (Gdk.KEY_Left, Gdk.KEY_Right):
            self.p.seek_by(self.conf["seek"] * (1 if key == Gdk.KEY_Right else -1))
        else:
            return False
        return True

    # --- stato ---

    def refresh(self):
        p, st, s = self.p, self.p.status, self.p.song
        puro = p.dac is not None and p.s is not None  # come la pagina web: nome del player e indirizzo
        self.head.set_title("pure-bit" if puro else "MPD")
        self.head.set_subtitle((p.s.ip if puro else p.name) if p.ready else p.info or "")
        self.head.set_tooltip_text(None if p.ready else p.cause if p.off else p.info)
        warn = (p.dac or {}).get("avviso") if p.ready else None
        if warn:
            self.dac_banner.set_title(warn)
            self.dac_banner.set_css_classes(["dac", p.dac["stato"]])
        self.dac_banner.set_revealed(bool(warn))
        self.sections()
        for x in self.kept.values():
            if getattr(x, "again", None):
                x.again()
        Luck.turn(s and (s.file, s.id))
        on = s and st.state != "stop"
        self.title.set_label(s.title if s else "Niente in riproduzione" if p.ready else p.info or "")
        self.artist.set_label((s.sub or ("Deezer" if p.deezer else "")) if s else "")
        self.cover.set(self.art, self.art.key(s), s and s.file)
        self.play.set_icon_name("media-playback-pause-symbolic" if st.going else "media-playback-start-symbolic")
        self.stop_b.set_sensitive(st.state != "stop")
        self.mix.set_visible(p.deezer)
        self.vol.set_visible(not p.deezer and st.volume is not None)
        if st.volume is not None and GLib.get_monotonic_time() - self.vol_at > 1000000:
            self.vol_set = True
            self.vol.set_value(st.volume)
            self.vol_set = False
        name, sub = s.title if s else "Niente in riproduzione", s.sub if s else ""
        if self.view == "song":
            self.pan_song.set_label(name)
            self.pan_sub.set_label(sub)
            q = getattr(self.kept.get("coda"), "songs", None) or []
            n = (-1 if st.random else st.pos + 1) if p.deezer else st.next
            self.pan_next.set_label(f"Poi: {q[n].title}" if on and 0 < n < len(q) or n == 0 and q and st.repeat else "")
            text = self.conf["panel_text"]
            self.pan_cover.size = 120 if text else 290
            self.pan_cover.set_halign(Gtk.Align.START if text else Gtk.Align.FILL)
            self.pan_cover.queue_resize()
            self.pan_cover.set(self.art, self.art.key(s), s and s.file, True)
            self.pan_lyrics.set_visible(text)
            self.pan_lyrics.update()
        elif self.view in BIG:
            self.full.set(self.art, self.art.key(s), s and s.file, True)
            self.full_song.set_label(name)
            self.full_sub.set_label(sub)
            self._words()
        elif self.view == "text":
            self.now_song.set_label(name)
            self.now_sub.set_label(sub)
            self.now_dz.set_visible(p.deezer)
            self.now_audio.set_label(p.audio or "")
            self.now_title.set_subtitle(f"Brano {st.pos + 1} di {st.length}" if on and st.pos >= 0 else "")
            self.now_cover.set(self.art, self.art.key(s), s and s.file, True)
            self.lyrics.update()
        self.spectrum()
        self._time()
        l = getattr(self.kept.get("coda"), "list", None)
        if l:
            l.mark(st.song_id if on else None)
            self.follow()
        if p.ready != self.was_ready or self.turn != p.turn:
            who = self.conf.server and [self.conf.server[k] for k in ("id", "host", "port")]
            old, self.who = self.who, who
            if old != who:  # player cambiato (non solo ricollegato): gli elenchi non valgono piu'
                self.kept = {}
                self.conf["queue_at"] = 0.0
                self.conf["folder"] = ""
                self.art.forget()
                self.go("coda", True)
            elif p.ready:
                for pg in [*self.kept.values(), self.nav.get_visible_page()]:
                    if pg and pg.error:
                        pg.reload()
            self.was_ready, self.turn = p.ready, p.turn
            if self.section == "coda":
                self.load_queue()
        if self.section == "deezer" and p.dz is None and p.ready:
            self.go("coda")
        dz = self.kept.get("deezer")
        if dz:
            dz.pills()
        self.app.empty_check()

    def _time(self):
        st, t = self.p.status, self.p.now()
        ok = st.duration > 0 and st.state != "stop"
        self.scale.set_sensitive(ok)
        if GLib.get_monotonic_time() < self.drag:
            return
        self.scale.set_range(0, st.duration if ok else 1)
        self.scale.set_value(t if ok else 0)
        self.times.set_label("" if st.state == "stop" else f"{clock(t)} / {clock(st.duration)}" if ok else clock(t))

    def covers(self):
        """Copertine accese o spente nelle impostazioni."""
        Cover.show_all(self.conf["covers"])
        self.refresh()

    def _words(self):
        """Senza copertina (radio, o copertine spente) si leggono titolo e artista."""
        self.words.set_visible(self.full.alone if self.view == "spec" else not self.full.tex or not Cover.on)

    def _tick(self):
        if self.view in BIG:
            self._words()
            f = self.get_focus()
            pop = f and f.get_ancestor(Gtk.Popover)
            busy = pop and pop.get_mapped() or self.pop and self.pop.get_mapped()
            # sui comandi si aspetta di piu', ma non per sempre: chiuso un menu il mouse puo' risultare ancora li'
            if self.conf["hide_bar"] and not busy and GLib.get_monotonic_time() - self.seen > (8000000 if self.over.contains_pointer() else 3000000):
                self._controls(False)
        if self.p.status.state == "play" and self.get_mapped():
            self._time()
            self.lyrics.tick()
            self.pan_lyrics.tick()
        return True

    def _dragged(self, _, kind, v):
        """Trascinando si manda un solo comando, quando il cursore si ferma."""
        v = max(0, min(v, self.p.status.duration))
        self.drag = mine = GLib.get_monotonic_time() + 1500000
        self.times.set_label(f"{clock(v)} / {clock(self.p.status.duration)}")

        def go():
            if self.drag == mine:
                self.p.seek(v)
            return False
        GLib.timeout_add(220, go)
        return False

    def _more(self, w):
        p, st = self.p, self.p.status
        items = [("Casuale", p.random, st.random), ("Ripeti la coda", lambda: self._rep(1), st.repeat and not st.single), ("Ripeti il brano", lambda: self._rep(2), st.repeat and st.single), None,
                 (f"Avanti {self.conf['seek']} secondi", lambda: p.seek_by(self.conf["seek"])), (f"Indietro {self.conf['seek']} secondi", lambda: p.seek_by(-self.conf["seek"])), ("Ferma", p.stop)]
        if p.deezer and p.dz.track:
            items += [None, ("Avvia mix", lambda: p.dz_mix(p.dz.track, p.song.title)), ("Aggiungi a una playlist…", lambda: self.to_playlist(p.dz.track, p.song.title))]
        menu(w, items)

    def _rep(self, want):
        st = self.p.status
        if want == (0 if not st.repeat else 2 if st.single else 1):
            want = 0
        if self.p.deezer:
            self.p.dzdo(lambda a: a.post("/command", cmd="repeat", mode=("none", "all", "one")[want]))
        else:
            self.p.do(lambda m: m.batch([["repeat", "1" if want else "0"], ["single", "1" if want == 2 else "0"]]))

    # --- sezioni ---

    def go(self, key, fresh=False):
        again = key == self.section
        self.section = key
        if self.view and self.view != self.base:
            self.set_view(self.base)
        self.side.select_row(self.side_rows[key])
        pg = None if fresh else self.kept.get(key)
        if pg is None:
            pg = self.kept[key] = {"coda": self.page_queue, "deezer": self.page_dz, "cartelle": self.page_tree, "playlist": self.page_playlists,
                                   "radio": lambda: self.page_radio(self.conf["radio"], "Radio"), "cerca": self.page_search}[key]()
        if again and not fresh and self.nav.get_visible_page() is not pg:
            self.nav.pop_to_page(pg)
        else:
            self.nav.replace([pg])
        self.split.set_show_content(True)
        if key == "coda":
            self.load_queue(True)

    def _page_shown(self):
        pg = self.nav.get_visible_page()
        if isinstance(pg, Page) and not pg.used:
            pg.used = True
            pg.reload()

    # coda
    def page_queue(self):
        pg = Page("In coda")
        def play(r, _):
            pg.clicked = GLib.get_monotonic_time()
            self.p.play_id(r.ident)
        pg.list = List(self.art, play, self._queue_menu)
        pg.songs, pg.seq, pg.placed, pg.now, pg.clicked = None, 0, False, None, 0
        return pg

    def load_queue(self, center=False):
        pg = self.kept.get("coda")
        if not pg or not self.p.ready:
            if pg and not pg.songs:
                pg.failed(self.p.info or "") if self.p.failed else pg.stack.set_visible_child_name("wait")
            return
        pg.seq += 1
        seq = pg.seq

        def got(l, err):
            if seq != pg.seq:
                return
            if err:
                if pg.songs is None:
                    pg.load = lambda _: self.load_queue(True)
                    pg.failed(err)
                return
            first = pg.songs is None or center
            if not l:
                pg.songs = l
                pg.message("La coda è vuota", "Scegli la musica da Cartelle, Playlist, Radio o Deezer")
                return
            if l != pg.songs:
                pg.list.fill([song_row(self.art, s, s.id) for s in l])
            pg.songs = l
            pg.content(pg.list)
            st = self.p.status
            pg.list.mark(st.song_id if st.state != "stop" else None)
            if first:
                self.place_queue()
            else:
                self.follow()
            if self.view == "song":
                self.refresh()
        self.p.queue_list(got)

    def place_queue(self):
        """Aprendo l'elenco: al brano in esecuzione, o dov'era l'ultima volta, o all'inizio."""
        pg = self.kept.get("coda")
        if not pg or not pg.songs:
            return
        n, st = len(pg.songs), self.p.status
        pg.now = st.song_id

        def ready():  # solo adesso il punto in cui si trova e' quello scelto da chi guarda
            pg.placed = True
        if self.conf["center"] and st.pos >= 0:
            pg.list.center(min(st.pos, n - 1), done=ready)
        elif not self.conf["center"] and self.conf["queue_start"] == "top":
            pg.list.center(0, True, ready)
        elif not pg.placed:  # riaprendola mentre l'app e' in funzione e' gia' dov'era
            pg.list.center(min(self.conf["queue_at"], n - 1), True, ready)

    def follow(self):
        """Il brano e' cambiato con l'elenco aperto: resta al centro, se chi guarda non e' andato altrove."""
        pg, st = self.kept.get("coda"), self.p.status
        if not pg or not pg.songs or not pg.placed or pg.now == st.song_id or not 0 <= st.pos < len(pg.songs) or pg.songs[st.pos].id != st.song_id:
            return
        old, pg.now = pg.now, st.song_id
        if self.conf["center"] and self.nav.get_visible_page() is pg and GLib.get_monotonic_time() - pg.clicked > 3000000:
            if pg.list.shows(old) or all(s.id != old for s in pg.songs):
                pg.list.center(st.pos)

    def _queue_menu(self, r):
        s = r.data
        items = [("Riproduci", lambda: self.p.play_id(r.ident))]
        if s.file.startswith("deezer:track/"):
            n = int(s.file.rsplit("/", 1)[1])
            return items + [("Avvia mix", lambda: self.p.dz_mix(n, s.title)), ("Aggiungi a una playlist…", lambda: self.to_playlist(n, s.title))]
        return items + [("Togli dalla coda", lambda: self.p.do(lambda m: m.cmd("deleteid", r.ident)))]

    # MPD
    def put_items(self, name, f):
        return [(t, lambda how=how: self.p.put(name, how, f)) for t, how in (("Sostituisci la coda", REPLACE), ("Aggiungi sopra", START), ("Aggiungi sotto", END))]

    def _put_button(self, pg, name, f):
        b = Gtk.Button(child=Adw.ButtonContent(icon_name="media-playback-start-symbolic", label="Riproduci"))
        b.connect("clicked", lambda w: menu(w, self.put_items(name, f)))
        pg.head.pack_end(b)
        return b

    def page_tree(self):
        """Cartelle: albero a sinistra, contenuto della cartella aperta a destra."""
        pg = Page("Cartelle")
        pg.cur, pg.seq = self.conf["folder"], 0

        def folder_items(e):
            return self.put_items(e.name, lambda m, how: mpd.put_folder(m, e.path, how))

        def parents(p):
            return [""] + [p[:i] for i, c in enumerate(p) if c == "/"] if p else []

        def read(m, paths):
            return {x: m.cmd("lsinfo", *([x] if x else [])) for x in paths}

        def arrow(p):
            """Apre o chiude un ramo senza cambiare la cartella mostrata a destra."""
            t = pg.tree
            if p in t.wide:
                t.wide.discard(p)
                t.redraw()
            elif p in t.kids:
                t.wide.add(p)
                t.redraw()
            else:
                def got(r, err):
                    if err:
                        return self.toast(err)
                    t.kids[p] = mpd.dirs(r)
                    t.wide.add(p)
                    t.redraw()
                self.p.fetch(lambda m: m.cmd("lsinfo", p), got)

        def clicked(p):
            if p == pg.cur and p in pg.tree.wide:
                arrow(p)
            else:
                go(p)

        def go(p):
            pg.seq += 1
            seq, t, first = pg.seq, pg.tree, not pg.tree.kids
            ask = [x for x in parents(p) if x not in t.kids] + [p]

            def run(m):
                try:
                    return p, read(m, ask)
                except mpd.MpdError:
                    if not p:
                        raise
                    return "", read(m, [""])  # la cartella non c'e' piu': si riparte dall'inizio

            def got(r, err):
                if seq != pg.seq:
                    return
                if err:
                    if first:
                        return pg.failed(err)
                    return self.toast(err)
                at, found = r
                for x, v in found.items():
                    t.kids[x] = mpd.dirs(v)
                pg.cur = t.cur = at
                t.wide.update(parents(at)[1:])
                if at:
                    t.wide.add(at)
                rows = t.redraw()
                pos = next((i for i, x in enumerate(rows) if x.data.path == at), -1)
                if pos >= 0 and (first or not t.shows(at)):
                    t.center(pos)
                fill(at, found[at])
                pg.content(pg.pane)
            self.p.fetch(run, got)

        def fill(path, r):
            ds, ss, ps = mpd.dirs(r), mpd.songs(r), mpd.playlists(r)
            files = [s.file for s in ss]

            def items(row):
                d = row.data
                if isinstance(d, mpd.Song):
                    i = files.index(d.file)
                    return self.put_items(d.title, lambda m, how: mpd.put_songs(m, files, how, i) if how == REPLACE else mpd.put_songs(m, [d.file], how))
                return self.put_items(d.name, lambda m, how: mpd.put_playlist(m, d.path, how)) if d in ps else folder_items(d)

            def act(row, w):
                if isinstance(row.data, mpd.Entry) and row.data not in ps:
                    go(row.data.path)
                else:
                    menu(w, items(row))
            l = List(self.art, act, items)
            l.set_size_request(220, -1)
            l.fill([Row(d, d.name, key="dir:" + d.path, icon="folder-symbolic") for d in ds] + [Row(d, d.name, icon="view-list-symbolic") for d in ps] + [song_row(self.art, s) for s in ss])
            pg.list = l
            pg.pane.set_end_child(l if ds or ss or ps else Adw.StatusPage(title="Cartella vuota", icon_name="folder-symbolic"))
            name = path.rsplit("/", 1)[-1]
            pg.words.set_title(name or "Cartelle")
            pg.words.set_subtitle(path.replace("/", " / ") if "/" in path else "")
            pg.up.set_sensitive(bool(path))
            pg.play.set_sensitive(bool(path))
        pg.tree = Tree(self.art, clicked, arrow, lambda r: folder_items(r.data))
        pg.tree.set_size_request(150, -1)
        pg.pane = Gtk.Paned(start_child=pg.tree, position=self.conf["tree"], shrink_start_child=False, shrink_end_child=False, resize_start_child=False)
        pg.words = Adw.WindowTitle(title="Cartelle")
        pg.head.set_title_widget(pg.words)
        pg.up = button("go-up-symbolic", "Cartella superiore", lambda: go(pg.cur.rpartition("/")[0]))
        pg.head.pack_start(pg.up)
        pg.play = Gtk.Button(child=Adw.ButtonContent(icon_name="media-playback-start-symbolic", label="Riproduci"))
        pg.play.connect("clicked", lambda w: menu(w, folder_items(mpd.Entry(pg.cur.rsplit("/", 1)[-1], pg.cur))))
        pg.head.pack_end(pg.play)
        pg.load = lambda _: go(pg.cur)
        pg.resume(self.p, "musica")
        return pg

    def page_playlists(self):
        def load(pg):
            pg.stack.set_visible_child_name("wait")

            def got(l, err):
                if err:
                    return pg.failed(err)
                l = [e for e in l if not e.path.startswith(self.conf["radio"] + "/")]
                x = List(self.art, lambda r, _: self.nav.push(self.page_playlist(r.data)), lambda r: self.put_items(r.data.name, lambda m, how: mpd.put_playlist(m, r.data.path, how)))
                x.fill([Row(e, e.name, icon="view-list-symbolic") for e in l])
                pg.content(x) if l else pg.message("Nessuna playlist", icon="view-list-symbolic")
            self.p.fetch(lambda m: mpd.playlists(m.cmd("listplaylists")), got)
        return Page("Playlist", load)

    def page_playlist(self, e):
        def load(pg):
            pg.stack.set_visible_child_name("wait")

            def got(l, err):
                if err:
                    return pg.failed(err)

                def items(r):
                    i, s = r.pos, r.data
                    return self.put_items(s.title, lambda m, how: mpd.put(m, how, lambda: m.cmd("load", e.path), i) if how == REPLACE else mpd.put_songs(m, [s.file], how))
                x = List(self.art, lambda r, w: menu(w, items(r)), items)
                rows = [song_row(self.art, s) for s in l]
                for i, r in enumerate(rows):
                    r.pos = i
                x.fill(rows)
                pg.content(x) if l else pg.message("Playlist vuota", icon="view-list-symbolic")
            self.p.fetch(lambda m: mpd.songs(m.cmd("listplaylistinfo", e.path)), got)
        pg = Page(e.name, load)
        self._put_button(pg, e.name, lambda m, how: mpd.put_playlist(m, e.path, how))
        return pg

    def page_radio(self, path, title):
        def load(pg):
            pg.stack.set_visible_child_name("wait")

            def got(r, err):
                if err:
                    return pg.failed(err)
                ds, ps = mpd.dirs(r), mpd.playlists(r)

                def act(row, _):
                    e = row.data
                    if e in ds:
                        return self.nav.push(self.page_radio(e.path, e.name))

                    def go(m):
                        n = mpd.status(m.cmd("status")).length
                        m.cmd("load", e.path)
                        m.cmd("play", n)
                    self.p.do(go)
                def items(row):
                    if row.data in ds:
                        return None
                    e, l = row.data, self.put_items(row.data.name, lambda m, how: mpd.put_playlist(m, row.data.path, how))
                    if self.p.dac is None:
                        return l
                    pb = PureBit(self, None, self.toast)
                    return [*l, None, ("Preferita del telecomando", lambda: pb.fai("pref", "", "/api/aspetto", {"radio": e.path}, f"Il tasto «Radio preferita» apre {e.name}")),
                            ("Elimina…", lambda: pb.chiedi(f"Eliminare «{e.name}»?", "", "Elimina", lambda: pb.fai("no", "", "/api/radio/togli", {"p": e.path}, f"{e.name} eliminata", dopo=lambda _: pg.reload()), True))]
                x = List(self.art, act, items)
                x.fill([Row(e, e.name, icon="folder-symbolic") for e in ds] + [Row(e, e.name, icon="audio-speakers-symbolic") for e in ps])
                pg.content(x) if ds or ps else pg.message("Nessuna radio", f"Cartella «{path}»", "audio-speakers-symbolic")
            self.p.fetch(lambda m: m.cmd("lsinfo", path), got)
        pg = Page(title, load)
        if title == "Radio":
            pg.resume(self.p, "radio")
        if self.p.dac is not None:  # pure-bit: le stazioni si aggiungono da qui
            pg.head.pack_end(button("list-add-symbolic", "Aggiungi stazione", lambda: PureBit(self, None, self.toast).radio(pg.reload)))
        return pg

    def _entry(self, pg, hint, f):
        """Campo di ricerca nell'intestazione: cerca mentre si scrive."""
        e = pg.entry = Gtk.SearchEntry(placeholder_text=hint, hexpand=True, search_delay=400)
        e.connect("search-changed", lambda e: f(e.get_text().strip()))
        e.connect("stop-search", lambda e: e.set_text(""))
        pg.head.set_title_widget(Adw.Clamp(child=e, maximum_size=480, hexpand=True))

    def page_search(self):
        pg = Page("Cerca")
        pg.seq = 0

        def items(r):
            return self.put_items(r.data.title, lambda m, how: mpd.put_songs(m, [r.data.file], how))

        def find(q):
            pg.seq += 1
            seq = pg.seq
            if len(q) < 2:
                return pg.message("Cerca nella tua musica", "Titolo, artista o album: bastano due lettere", "system-search-symbolic")
            pg.stack.set_visible_child_name("wait")

            def run(m):
                try:
                    return mpd.songs(m.cmd("search", "any", q, "window", "0:300"))
                except mpd.MpdError:
                    return mpd.songs(m.cmd("search", "any", q))[:300]

            def got(l, err):
                if seq != pg.seq:
                    return
                if err:
                    pg.load = lambda _: find(q)
                    return pg.failed(err)
                x = List(self.art, lambda r, w: menu(w, items(r)), items)
                x.fill([song_row(self.art, s) for s in l])
                pg.content(x) if l else pg.message("Nessun risultato", q, "system-search-symbolic")
            self.p.fetch(run, got)
        self._entry(pg, "Cerca nella tua musica", find)
        find("")
        return pg

    # Deezer
    def dz_items(self, i, whole=None):
        p = self.p
        add = ([("Aggiungi sopra", lambda: p.dz_add(i, True))] if p.dz and p.dz.add_top else []) + [("Aggiungi sotto", lambda: p.dz_add(i))]
        if i.type == "track":
            return [("Sostituisci la coda", lambda: p.dz_from(whole or [i], i)), *add, None,
                    ("Avvia mix", lambda: p.dz_mix(i.id, i.title)), ("Aggiungi a una playlist…", lambda: self.to_playlist(i.id, i.title))]
        return [("Sostituisci la coda", lambda: p.dz_play(i)), ("Sostituisci, in ordine casuale", lambda: p.dz_play(i, True)), *add]

    def dz_list(self, l, whole=True, sub=None):
        """Voci di Deezer, a icone o a elenco. whole: il brano scelto parte con tutto l'elenco dietro; nella ricerca da solo."""
        def items(r):
            return self.dz_items(r.data, l if whole else None) if r.data.available else [("Non disponibile su Deezer", lambda: None)]

        def act(r, w):
            if r.data.type == "track":
                menu(w, items(r))
            else:
                self.nav.push(self.page_dz_list(r.data))
        box = Adw.Bin(vexpand=True)

        def draw():
            x = (Grid if self.conf["dz_icons"] else List)(self.art, act, items)
            rows = [item_row(i) for i in l]
            for r in rows:
                if sub:
                    r.sub = sub(r.data)
                elif self.conf["dz_icons"] and r.data.type == "track":
                    r.sub = r.data.artist
            x.fill(rows)
            box.set_child(x)
        box.draw = draw
        draw()
        self.dz_boxes.add(box)
        return box

    def dz_views(self):
        """Icone o elenco: cambiano subito tutte le pagine di Deezer aperte."""
        for b in list(self.dz_boxes):
            b.draw()
        for b in list(self.dz_switches):
            b.draw()

    def dz_switch(self, pg):
        def flip():
            self.conf["dz_icons"] = not self.conf["dz_icons"]
            self.dz_views()
        b = button("view-grid-symbolic", "", flip)

        def draw():
            on = self.conf["dz_icons"]
            b.set_icon_name("view-list-symbolic" if on else "view-grid-symbolic")
            b.set_tooltip_text("Mostra a elenco" if on else "Mostra a icone")
        b.draw = draw
        draw()
        self.dz_switches.add(b)
        pg.head.pack_end(b)

    def page_dz_list(self, i):
        if i.type == "artist":
            return self.page_dz_artist(i)

        def load(pg, quiet=False):
            if not quiet:
                pg.stack.set_visible_child_name("wait")

            def got(l, err):
                if err:
                    return None if quiet else pg.failed(err)
                if quiet and l == pg.shown:
                    return None
                pg.shown = l
                pg.content(self.dz_list(l)) if l else pg.message("Nessun brano", icon=ICONS["track"])
            self.p.dzfetch(lambda a: a.items("/my/tracks" if i.type == "favorites" else f"/{i.type}/{i.id}"), got)
        pg = Page(i.title, load)
        pg.shown, pg.dz_id, pg.again = None, i.id if i.type == "playlist" else None, lambda: load(pg, True)
        self._dz_play(pg, i)
        return pg

    def _dz_play(self, pg, i):
        b = Gtk.Button(child=Adw.ButtonContent(icon_name="media-playback-start-symbolic", label="Riproduci"))
        b.connect("clicked", lambda w: menu(w, self.dz_items(i)))
        pg.head.pack_end(b)
        self.dz_switch(pg)

    def page_dz_artist(self, i):
        """Artista: brani piu' ascoltati, ultime uscite, discografia."""
        pg = Page(i.title)
        tabs = Gtk.Box(halign=Gtk.Align.CENTER, margin_top=8, margin_bottom=8)
        tabs.add_css_class("linked")
        body = Gtk.Stack(vexpand=True)
        box = Gtk.Box(orientation=V)
        box.append(tabs)
        box.append(body)
        got = {}  # letture gia' fatte: "top" i brani, "albums" le uscite

        def when(x):
            y, m = x.date[:4], x.date[5:7]
            return f"{MONTHS[int(m) - 1]} {y}" if m.isdigit() and 1 <= int(m) <= 12 else y

        def draw(k):
            old = body.get_child_by_name(k)
            if old:
                body.remove(old)
            l, err = got.get("top" if k == "top" else "albums", (None, None))
            if err:
                b = Gtk.Button(label="Riprova", halign=Gtk.Align.CENTER)
                b.add_css_class("pill")
                b.connect("clicked", lambda *_: show(k, True))
                w = Adw.StatusPage(title=GLib.markup_escape_text(err), icon_name="dialog-warning-symbolic", child=b)
            elif l is None:
                w = Gtk.Spinner(spinning=True, halign=Gtk.Align.CENTER, valign=Gtk.Align.CENTER, width_request=32, height_request=32)
            else:
                if k == "new":
                    l, sub = l[:40], lambda x: " · ".join(t for t in (KINDS.get(x.kind, ""), when(x)) if t)
                elif k == "all":
                    l, sub = [x for x in l if x.kind == "album"], lambda x: x.date[:4]
                else:
                    sub = None
                w = self.dz_list(l, True, sub) if l else Adw.StatusPage(title="Niente da mostrare", icon_name=ICONS["album"])
            body.add_named(w, k)

        def show(k, again=False):
            src = "top" if k == "top" else "albums"
            if again:
                got.pop(src, None)
            ask = src not in got
            if ask:
                got[src] = (None, None)
            if ask or not body.get_child_by_name(k):
                draw(k)
            body.set_visible_child_name(k)

            def done(l, err):
                got[src] = (l, err)
                for x in ("top",) if src == "top" else ("new", "all"):
                    if body.get_child_by_name(x):
                        on = body.get_visible_child_name() == x
                        draw(x)
                        if on:
                            body.set_visible_child_name(x)
            if ask:
                if src == "top":
                    self.p.dzfetch(lambda a: a.items(f"/artist/{i.id}"), done)
                else:
                    self.p.background(lambda: releases(i), done)
        first = None
        for k, t in (("top", "Più ascoltati"), ("new", "Ultime uscite"), ("all", "Discografia")):
            b = Gtk.ToggleButton(label=t, group=first, active=first is None)
            first = first or b
            b.connect("toggled", lambda b, k=k: b.get_active() and show(k))
            tabs.append(b)
        self._dz_play(pg, i)
        pg.content(box)
        show("top")
        return pg

    def page_dz_all(self, title, l):
        pg = Page(title)
        pg.content(self.dz_list(l))
        self.dz_switch(pg)
        return pg

    def page_dz(self):
        box = Gtk.Box(orientation=V, spacing=14, margin_top=12, margin_bottom=24, margin_start=16, margin_end=16)
        home = Gtk.ScrolledWindow(child=Adw.Clamp(child=box, maximum_size=1100), hscrollbar_policy=Gtk.PolicyType.NEVER)
        row = Gtk.Box(spacing=8)
        box.append(row)

        def pill(text, icon, f, *css):
            b = Gtk.Button(child=(c := Adw.ButtonContent(icon_name=icon, label=text, can_shrink=True)), halign=Gtk.Align.START)
            for x in ("pill", *css):
                b.add_css_class(x)
            b.connect("clicked", lambda *_: f())
            row.append(b)
            return b, c
        again, again_text = pill("Riprendi", "media-playback-start-symbolic", self.p.dz_resume, "suggested-action")
        pill("Flow", "media-playlist-shuffle-symbolic", lambda: self.p.dz_play(Item("flow", 0, "Flow")))
        pill("Preferiti", "emblem-favorite-symbolic", lambda: self.nav.push(self.page_dz_list(Item("favorites", 0, "Preferiti"))))

        def pills():
            d = self.p.dz
            again.set_visible(bool(d and d.resume))
            if d and d.resume:
                again_text.set_label("Riprendi: " + (d.resume if len(d.resume) < 48 else d.resume[:30].rstrip() + "… " + d.resume[d.resume.rindex("·"):]))

        def group(title, path):
            head = Gtk.Box(margin_top=10)
            head.append(label(title, "title-4", hexpand=True))
            every = Gtk.Button(label="Mostra tutto", visible=False)
            every.add_css_class("flat")
            head.append(every)
            every.connect("clicked", lambda *_: self.nav.push(self.page_dz_all(title, every.all)))
            flow = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=True, column_spacing=4, row_spacing=4, min_children_per_line=2, max_children_per_line=7)
            info = label("carico…", "dim-label")
            for w in (head, info, flow):
                box.append(w)

            def got(l, err):
                info.set_visible(bool(err) or not l)
                info.set_label(err or "Vuoto")
                flow.remove_all()
                pg.error = pg.error or bool(err)
                l = l or []
                every.set_visible(len(l) > 21)
                every.all = l
                for i in l[:21]:
                    c = Gtk.Box(orientation=V, spacing=6)
                    cv = Cover(132, ICONS[i.type], "media", halign=Gtk.Align.CENTER)
                    cv.set(self.art, i.cover)
                    c.append(cv)
                    c.append(label(i.title, xalign=0.5, max_width_chars=16))
                    c.append(label(i.artist if i.type == "album" else f"{i.tracks} brani" if i.tracks else "", "dim-label", "caption", xalign=0.5, max_width_chars=18))
                    b = Gtk.Button(child=c, tooltip_text=i.title)
                    b.add_css_class("flat")
                    b.add_css_class("carta")
                    b.connect("clicked", lambda *_, i=i: self.nav.push(self.page_dz_list(i)))
                    g = Gtk.GestureClick(button=3)
                    g.connect("pressed", lambda g, n, x, y, i=i, b=b: menu(b, self.dz_items(i), x, y))
                    b.add_controller(g)
                    flow.append(Gtk.FlowBoxChild(child=b, focusable=False))
            return lambda: self.p.dzfetch(lambda a: a.items(path), got)

        # risultati della ricerca, divisi per tipo
        res = Gtk.Box(orientation=V)
        kinds = Gtk.Box(halign=Gtk.Align.CENTER, margin_top=8, margin_bottom=8)
        kinds.add_css_class("linked")
        body = Gtk.Stack(vexpand=True)
        body.add_named(Gtk.Spinner(spinning=True, halign=Gtk.Align.CENTER, valign=Gtk.Align.CENTER, width_request=32, height_request=32), "wait")
        none = Adw.StatusPage(icon_name="system-search-symbolic")
        body.add_named(none, "none")
        res.append(kinds)
        res.append(body)
        q = {"text": "", "kind": "track", "seq": 0}

        def search():
            q["seq"] += 1
            seq, text, kind = q["seq"], q["text"], q["kind"]
            if len(text) < 2:
                return pg.content(home)
            pg.content(res)
            body.set_visible_child_name("wait")

            def got(l, err):
                if seq != q["seq"]:
                    return
                if err or not l:
                    none.set_title(GLib.markup_escape_text(err or "Nessun risultato"))
                    return body.set_visible_child_name("none")
                if old := body.get_child_by_name("list"):
                    body.remove(old)
                body.add_named(self.dz_list(l, False), "list")
                body.set_visible_child_name("list")
            self.p.dzfetch(lambda a: a.search(text, kind), got)
        first = None
        for k, t in (("track", "Brani"), ("album", "Album"), ("playlist", "Playlist"), ("artist", "Artisti")):
            b = Gtk.ToggleButton(label=t, group=first, active=first is None)
            first = first or b
            b.connect("toggled", lambda b, k=k: b.get_active() and (q.update(kind=k), search()))
            kinds.append(b)

        loaders = []

        def load(pg):
            if not loaders:
                loaders.extend((group("Le tue playlist", "/my/playlists"), group("I tuoi album", "/my/albums")))
            pg.content(home)
            for f in loaders:
                f()
        pg = Page("Deezer", load)
        pg.pills = pills
        pills()
        self._entry(pg, "Cerca su Deezer", lambda t: (q.update(text=t), search()))
        pg.head.pack_end(button("view-refresh-symbolic", "Ricarica playlist e album", pg.reload))
        self.dz_switch(pg)
        return pg

    def playlist_changed(self, i):
        """Rilegge la pagina della playlist, se e' aperta, lasciando a schermo l'elenco finche' non arriva il nuovo."""
        for pg in list(self.nav.get_navigation_stack()):
            if getattr(pg, "dz_id", None) == i.id:
                pg.again()

    def to_playlist(self, track, title):
        d = Adw.Dialog(title="Aggiungi a una playlist", content_width=420, content_height=520)
        tb = Adw.ToolbarView()
        tb.add_top_bar(Adw.HeaderBar(title_widget=Adw.WindowTitle(title="Aggiungi a una playlist", subtitle=title)))
        tb.set_content(Gtk.Spinner(spinning=True, halign=Gtk.Align.CENTER, valign=Gtk.Align.CENTER, width_request=32, height_request=32))
        d.set_child(tb)

        def got(l, err):
            l = [i for i in l or [] if i.mine]
            if not l:
                return tb.set_content(Adw.StatusPage(title=GLib.markup_escape_text(err or "Nessuna playlist tua"), icon_name="view-list-symbolic"))
            x = List(self.art, lambda r, _: (d.close(), self.p.dz_to_playlist(r.data, track, lambda: self.playlist_changed(r.data))))
            x.fill([item_row(i) for i in l])
            tb.set_content(x)
        self.p.dzfetch(lambda a: a.items("/my/playlists"), got)
        d.present(self)


class App(Adw.Application):
    def __init__(self):
        super().__init__(application_id=APP_ID)
        self.win, self.new, self.busy, self.told = None, None, False, None

    def do_startup(self):
        Adw.Application.do_startup(self)
        GLib.set_application_name("MPD")
        Gtk.Window.set_default_icon_name(APP_ID)
        # le icone usate stanno anche nel pacchetto: non tutti i temi le hanno
        Gtk.IconTheme.get_for_display(Gdk.Display.get_default()).add_search_path(os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "icone"))
        c = Gtk.CssProvider()
        c.load_from_data(CSS, -1)
        Gtk.StyleContext.add_provider_for_display(Gdk.Display.get_default(), c, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION)
        self.conf = Conf()
        self.theme()
        self.p = Player(self.conf)
        self.art = Art(self.p, self.conf)
        self.mpris = Mpris(self.p, self.art, self.do_activate, self.quit)
        for name, f, keys in (("quit", self.quit, ["<Control>q", "<Control>w"]), ("settings", lambda: self.win and not self.win.get_visible_dialog() and settings(self.win), ["<Control>comma"])):
            a = Gio.SimpleAction.new(name, None)
            a.connect("activate", lambda *_, f=f: f())
            self.add_action(a)
            self.set_accels_for_action("app." + name, keys)
        Gio.NetworkMonitor.get_default().connect("network-changed", lambda *_: self.p.retry())
        try:  # al risveglio dalla sospensione il vecchio collegamento e' morto
            self.bus = Gio.bus_get_sync(Gio.BusType.SYSTEM)
            self.bus.signal_subscribe("org.freedesktop.login1", "org.freedesktop.login1.Manager", "PrepareForSleep", "/org/freedesktop/login1", None, Gio.DBusSignalFlags.NONE,
                                      lambda *a: a[5].unpack()[0] or self.p.start())
        except GLib.Error:
            pass
        self.check()
        GLib.timeout_add_seconds(12 * 3600, lambda: (self.check(), True)[1])

    def do_shutdown(self):
        if self.win:
            self.win.save()
        Adw.Application.do_shutdown(self)

    def do_activate(self):
        if not self.win:
            self.win = Window(self)
            self.win.connect("destroy", lambda *_: setattr(self, "win", None))
            self.p.start()
        self.win.present()

    def theme(self):
        Adw.StyleManager.get_default().set_color_scheme({"light": Adw.ColorScheme.FORCE_LIGHT, "dark": Adw.ColorScheme.FORCE_DARK}.get(self.conf["theme"], Adw.ColorScheme.DEFAULT))

    def empty_check(self):
        """Nessun player: al posto della coda si invita ad aggiungerlo."""
        if self.win and not self.conf.server and (pg := self.win.kept.get("coda")):
            b = Gtk.Button(label="Aggiungi player", halign=Gtk.Align.CENTER)
            for c in ("pill", "suggested-action"):
                b.add_css_class(c)
            b.connect("clicked", lambda *_: edit_player(self.win))
            pg.songs = None
            pg.seq += 1
            pg.message("Benvenuto in MPD", "Aggiungi il tuo player: si può cercare da solo nella rete di casa", APP_ID, b)

    # --- aggiornamento ---

    def check(self, done=None):
        def run():
            r = aggiorna.versione()

            def show():
                if r and r[0] > VERSIONE:
                    self.new = r
                    if not self.busy:
                        self.tell(f"È uscita la versione {r[1] or r[0]} di MPD", "Aggiorna")
                if done:
                    done(r)
                return False
            GLib.idle_add(show)
        threading.Thread(target=run, daemon=True).start()

    def tell(self, text, button=None):
        """Avviso in alto; lo segue anche la riga nelle impostazioni, se sono aperte."""
        if self.win:
            self.win.banner.set_title(text)
            self.win.banner.set_button_label(button)
            self.win.banner.set_revealed(True)
        if self.told:
            self.told(text, button)

    def upgrade(self):
        """Scarica, controlla, installa (la password la chiede Ubuntu) e riapre l'app."""
        if self.busy:
            return
        if not aggiorna.puo():
            Gtk.UriLauncher(uri=RELEASE + "MPD-Ubuntu.deb").launch(self.win, None, None)
            self.win.toast("Scarico: poi apri il file e premi Installa")
            return
        self.busy = True

        def end(ok, error):
            self.busy = False
            if ok:
                aggiorna.riapri()
                self.quit()
            else:
                self.tell(error or "Aggiornamento annullato", "Riprova" if error else "Aggiorna")
            return False

        def run():
            ok = error = None
            try:
                ok = aggiorna.tutto(NOME, lambda t: GLib.idle_add(lambda: (self.tell(t), False)[1]))
            except aggiorna.Fallito as e:
                error = str(e)
            except OSError as e:
                error = f"Aggiornamento non riuscito: {e.strerror}"
            GLib.idle_add(end, ok, error)
        threading.Thread(target=run, daemon=True).start()


def main():
    import sys
    GLib.set_prgname(APP_ID)
    return App().run(sys.argv)
