"""Pezzi dell'interfaccia: copertina, elenco, menu."""
import weakref

from gi.repository import Adw, Gdk, GdkPixbuf, Gio, GLib, GObject, Graphene, Gsk, Gtk, Pango


def clock(s):
    s = int(max(0, s))
    return f"{s // 3600}:{s % 3600 // 60:02}:{s % 60:02}" if s >= 3600 else f"{s // 60}:{s % 60:02}"


def label(text="", *css, **p):
    l = Gtk.Label(label=text, xalign=p.pop("xalign", 0), ellipsize=p.pop("ellipsize", Pango.EllipsizeMode.END), **p)
    for c in css:
        l.add_css_class(c)
    return l


def button(icon, tip, f, *css):
    b = Gtk.Button(icon_name=icon, tooltip_text=tip, valign=Gtk.Align.CENTER)
    b.connect("clicked", lambda w: f(w) if f.__code__.co_argcount > hasattr(f, "__self__") else f())
    for c in css or ("flat",):
        b.add_css_class(c)
    return b


def popover(widget, p, x=None, y=None):
    """Attacca un popup alla finestra, puntato su un elemento o su un suo punto. Smontarne uno appena chiuso fa bloccare GTK."""
    win = widget.get_root()
    root, old = win.get_content(), win.pops
    for q in old:
        q.popdown()
    p.set_parent(root)
    # si smontano solo quelli chiusi da un pezzo
    win.pops = old[-3:] + [p]
    for q in old[:-3]:
        q.unparent()
    ok, b = widget.compute_bounds(root)
    r = Gdk.Rectangle()
    if x is None:
        r.x, r.y, r.width, r.height = int(b.get_x()), int(b.get_y()), int(b.get_width()), int(b.get_height())
    else:
        px, py = widget.translate_coordinates(root, x, y)
        r.x, r.y, r.width, r.height = int(px), int(py), 1, 1
    p.set_pointing_to(r)
    return p


def menu(widget, items, x=None, y=None):
    """items = [(testo, funzione)]; None = riga di separazione."""
    g, model, sec = Gio.SimpleActionGroup(), Gio.Menu(), Gio.Menu()
    model.append_section(None, sec)
    for i, it in enumerate(items):
        if it is None:
            sec = Gio.Menu()
            model.append_section(None, sec)
            continue
        text, f, *on = it  # poi, se servono: spunta e scorciatoia
        a = Gio.SimpleAction.new_stateful(f"a{i}", None, GLib.Variant("b", on[0])) if on else Gio.SimpleAction.new(f"a{i}", None)
        a.connect("activate", lambda *_, f=f: f())
        g.add_action(a)
        voce = Gio.MenuItem.new(text.replace("_", "__"), f"voce.a{i}")
        if len(on) > 1:
            voce.set_attribute_value("accel", GLib.Variant("s", on[1]))
        sec.append_item(voce)
    p = popover(widget, Gtk.PopoverMenu.new_from_model(model), x, y)
    p.insert_action_group("voce", g)
    if x is not None:
        p.set_has_arrow(False)
        p.set_halign(Gtk.Align.START)
    p.popup()
    return p


class Cover(Adw.Bin):
    """Copertina quadrata con gli angoli tondi; finche' non arriva mostra un'icona."""

    on, all = True, weakref.WeakSet()  # impostazione "Mostra le copertine"

    def __init__(self, size, icon="folder-music-symbolic", css="", small=None, **p):
        super().__init__(overflow=Gtk.Overflow.HIDDEN, **p)
        self.size, self.small = size, small or size
        self.pic = Gtk.Image(icon_name=icon, opacity=0.5)
        self.set_child(self.pic)
        self.set_layout_manager(None)  # misure e disegno sono qui sotto
        self.tex = self.key = self.asked = None
        self.keep = False  # icone che servono anche senza copertine (cartelle)
        Cover.all.add(self)
        self.set_visible(Cover.on)
        self.add_css_class("copertina")
        if css:
            self.add_css_class(css)

    def set(self, art, key, src=None, big=False, icon=None):
        if icon:
            self.pic.set_from_icon_name(icon)
        if key == self.key and (self.tex or key is None):
            self.queue_draw()
            return
        self.key, self.tex, self.asked = key, None, (art, key, src, big)
        self.queue_draw()

        def got(t):
            if self.key == key:
                self.tex = t
                self.queue_draw()
        art.want(key, src, big, got)

    @classmethod
    def show_all(cls, on):
        cls.on = on
        for c in list(cls.all):
            c.set_visible(on or c.keep)
            if not on:
                c.tex = None
                c.queue_draw()
            elif c.asked:
                c.set(*c.asked)

    def do_get_request_mode(self):
        return Gtk.SizeRequestMode.CONSTANT_SIZE

    def do_measure(self, orientation, for_size):
        return self.small, self.size, -1, -1

    def do_snapshot(self, sn):
        # angoli e sfondo vengono dallo stile (.copertina), che ritaglia anche l'immagine
        w, h = self.get_width(), self.get_height()
        if self.tex:
            tw, th = self.tex.get_width(), self.tex.get_height()
            z = max(w / tw, h / th)
            sn.append_scaled_texture(self.tex, Gsk.ScalingFilter.TRILINEAR, Graphene.Rect().init((w - tw * z) / 2, (h - th * z) / 2, tw * z, th * z))
            return
        self.snapshot_child(self.pic, sn)

    def do_size_allocate(self, w, h, baseline):
        self.pic.set_pixel_size(max(16, min(96, int(min(w, h) * 0.42))))
        self.pic.measure(Gtk.Orientation.HORIZONTAL, -1)
        self.pic.allocate(w, h, -1, None)


class Full(Cover):
    """Copertina che occupa tutta la finestra: intera su se stessa sfocata, o ritagliata per riempire."""

    def __init__(self, conf):
        super().__init__(200, small=100, hexpand=True, vexpand=True)
        self.remove_css_class("copertina")
        self.conf, self.back, self.back_key = conf, None, None

    def do_snapshot(self, sn):
        w, h = self.get_width(), self.get_height()
        if not self.tex or not w or not h:
            return
        tw, th = self.tex.get_width(), self.tex.get_height()

        def draw(t, z, f):
            sn.append_scaled_texture(t, f, Graphene.Rect().init((w - tw * z) / 2, (h - th * z) / 2, tw * z, th * z))
        if not self.conf["fit"]:
            return draw(self.tex, max(w / tw, h / th), Gsk.ScalingFilter.TRILINEAR)
        self.blur(sn, w, h, 0.35)
        draw(self.tex, min(w / tw, h / th), Gsk.ScalingFilter.TRILINEAR)

    def blur(self, sn, w, h, dark):
        """Sfondo: la copertina sfocata e scurita."""
        if self.back_key != self.key:
            # rimpicciolita a pochi punti e poi ingrandita: e' gia' sfocata, senza lavoro a ogni disegno
            n, m, L = GdkPixbuf.InterpType.BILINEAR, 160, self.tex.save_to_png_bytes()
            p = GdkPixbuf.Pixbuf.new_from_stream(Gio.MemoryInputStream.new_from_bytes(L), None)
            for d in (90, 9, 27, 81, m):
                p = p.scale_simple(d, d, n)
            self.back, self.back_key = Gdk.Texture.new_for_pixbuf(p), self.key
        tw, th = self.back.get_width(), self.back.get_height()
        z = max(w / tw, h / th) * 1.05
        sn.append_scaled_texture(self.back, Gsk.ScalingFilter.LINEAR, Graphene.Rect().init((w - tw * z) / 2, (h - th * z) / 2, tw * z, th * z))
        c = Gdk.RGBA()
        c.parse("black")
        c.alpha = dark
        sn.append_color(c, Graphene.Rect().init(0, 0, w, h))


def touch(widget, click=None, hold=None):
    """Clic, e pressione lunga o tasto destro: click(x, y) e hold(x, y)."""
    g, long, done = Gtk.GestureClick(), Gtk.GestureLongPress(), [False]

    def pressed(*_):
        done[0] = False

    def held(_, x, y):
        done[0] = True  # il clic che arriva alzando il dito non conta
        long.set_state(Gtk.EventSequenceState.CLAIMED)
        hold(x, y)
    g.connect("pressed", pressed)
    g.connect("released", lambda _, n, x, y: done[0] or click and click(x, y))
    widget.add_controller(g)
    if hold:
        long.connect("pressed", held)
        widget.add_controller(long)
        long.group(g)
        r = Gtk.GestureClick(button=3)
        r.connect("pressed", lambda g, n, x, y: (g.set_state(Gtk.EventSequenceState.CLAIMED), hold(x, y)))
        widget.add_controller(r)
    widget.set_cursor(Gdk.Cursor.new_from_name("pointer"))


class Row(GObject.Object):
    """Voce di un elenco. data = brano, cartella o voce di Deezer."""

    def __init__(self, data, title, sub="", right="", key=None, src=None, icon="folder-music-symbolic", ident=None, dim=False):
        super().__init__()
        self.data, self.title, self.sub, self.right = data, title, sub, right
        self.key, self.src, self.icon, self.ident, self.dim = key, src, icon, ident, dim


class List(Gtk.ScrolledWindow):
    """Elenco anche lunghissimo: esistono solo le righe a schermo."""

    def __init__(self, art, activate, menu_of=None):
        super().__init__(hscrollbar_policy=Gtk.PolicyType.NEVER, vexpand=True)
        self.art, self.activate, self.menu_of, self.current = art, activate, menu_of, None
        self.store = Gio.ListStore(item_type=Row)
        self.bound, self.job = {}, None
        f = Gtk.SignalListItemFactory()
        f.connect("setup", self._setup)
        f.connect("bind", self._bind)
        f.connect("unbind", self._unbind)
        self.view = self._make(Gtk.NoSelection(model=self.store), f)
        self.view.add_css_class("elenco")
        self.view.connect("activate", self._activate)
        self.set_child(self.view)

    def _make(self, model, f):
        return Gtk.ListView(model=model, factory=f, single_click_activate=True)

    def _setup(self, _, li):
        b = Gtk.Box(spacing=12)
        b.cover = Cover(44)
        t = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER, spacing=1)
        b.title, b.sub, b.right = label(), label("", "dim-label", "caption"), label("", "dim-label", "numeric")
        t.append(b.title)
        t.append(b.sub)
        for w in (b.cover, t, b.right):
            b.append(w)
        if self.menu_of:
            b.more = button("view-more-symbolic", "Altre azioni", lambda w: self._menu(li, w))
            b.append(b.more)
            g = Gtk.GestureClick(button=3)
            g.connect("pressed", lambda g, n, x, y: self._right(g, li, b, x, y))
            b.add_controller(g)
        li.set_child(b)

    def _bind(self, _, li):
        r, b = li.get_item(), li.get_child()
        self.bound[li.get_position()] = b
        b.row = r
        b.title.set_label(r.title)
        b.sub.set_label(r.sub)
        b.sub.set_visible(bool(r.sub))
        b.right.set_label(r.right)
        b.cover.keep = r.icon in ("folder-symbolic", "view-list-symbolic", "avatar-default-symbolic")
        b.cover.set_visible(Cover.on or b.cover.keep)
        b.cover.set(self.art, r.key, r.src, icon=r.icon)
        b.set_opacity(0.45 if r.dim else 1)
        self._mark(b)

    def _unbind(self, _, li):
        b = li.get_child()
        for k in [k for k, v in self.bound.items() if v is b]:
            del self.bound[k]

    def _mark(self, b):
        (b.title.add_css_class if self.current is not None and b.row.ident == self.current else b.title.remove_css_class)("in-corso")

    def mark(self, ident):
        self.current = ident
        for b in self.bound.values():
            self._mark(b)

    def _right(self, g, li, b, x, y):
        g.set_state(Gtk.EventSequenceState.CLAIMED)  # se no la riga resta "premuta" sotto il menu
        self._menu(li, b, x, y)

    def _menu(self, li, w, x=None, y=None):
        items = li.get_item() and self.menu_of(li.get_item())
        if items:
            menu(w, items, x, y)

    def _activate(self, _, pos):
        self.activate(self.store.get_item(pos), self.bound.get(pos) or self.view)

    def fill(self, rows):
        v = self.get_vadjustment().get_value()
        n = self.store.get_n_items()
        self.store.splice(0, n, rows)
        if n and v:
            GLib.idle_add(lambda: (self.get_vadjustment().set_value(v), False)[1])

    def _spot(self, b):
        """Dove sta una riga rispetto alla parte visibile: (alto, altezza), None se non e' disegnata."""
        w = b.get_parent()  # la riga intera, coi margini
        ok, r = w.compute_bounds(self) if w and w.get_mapped() else (False, None)
        return (r.get_y(), r.get_height()) if ok and r.get_height() > 0 else None

    def _drawn(self, pos):
        r = self.store.get_item(pos)
        return next((b for b in self.bound.values() if b.row is r), None)

    def shows(self, ident):
        """La voce si vede adesso?"""
        for b in self.bound.values():
            if b.row.ident == ident and (s := self._spot(b)):
                return s[0] + s[1] > 0 and s[0] < self.get_height()
        return False

    def where(self):
        """Prima voce visibile (con la parte decimale), per poterci tornare."""
        for b in self.bound.values():
            s = self._spot(b)
            if s and s[0] <= 0 < s[0] + s[1]:
                ok, pos = self.store.find(b.row)
                if ok:
                    return pos - s[0] / s[1]
        a = self.get_vadjustment()  # elenco non a schermo: si stima
        return a.get_value() / a.get_upper() * self.store.get_n_items() if a.get_upper() else 0.0

    def center(self, pos, top=False, done=None):
        """
        Porta la voce a meta' dell'elenco, o in cima (top). L'altezza totale dell'elenco e' solo stimata,
        quindi si guarda dove sta davvero la riga e si corregge, un disegno alla volta, finche' e' a posto.
        """
        self.job = job = object()
        n = [0]

        def step(*_):
            if self.job is not job or not 0 <= pos < self.store.get_n_items():
                return False
            n[0] += 1
            a, h = self.get_vadjustment(), self.get_height()
            b = self._drawn(int(pos))
            s = self._spot(b) if b else None
            if h > 0 and s:
                now = a.get_value()
                to = now + (s[0] + (pos - int(pos)) * s[1] if top else s[0] + s[1] / 2 - h / 2)
                to = max(a.get_lower(), min(to, a.get_upper() - a.get_page_size()))
                if abs(to - now) < 1.5:
                    n.append(0)  # fermo: due disegni di fila e basta
                    if len(n) > 3:
                        done and done()
                        return False
                else:
                    a.set_value(to)
            elif h > 0 and n[0] % 5 == 1:
                self.view.scroll_to(int(pos), Gtk.ListScrollFlags.NONE, None)
            if n[0] > 120:
                done and done()
                return False
            self.queue_draw()
            return True
        self.add_tick_callback(step)


class Grid(List):
    """Come List, ma a icone: copertina grande con titolo e una riga sotto."""

    def _make(self, model, f):
        v = Gtk.GridView(model=model, factory=f, single_click_activate=True, min_columns=2, max_columns=10)
        v.add_css_class("icone")
        return v

    def _setup(self, _, li):
        b = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=4)
        b.cover = Cover(132, css="media", halign=Gtk.Align.CENTER, margin_bottom=4)
        b.title, b.sub = label(xalign=0.5, max_width_chars=16), label("", "dim-label", "caption", xalign=0.5, max_width_chars=18)
        for w in (b.cover, b.title, b.sub):
            b.append(w)
        g = Gtk.GestureClick(button=3)
        g.connect("pressed", lambda g, n, x, y: self._right(g, li, b, x, y))
        b.add_controller(g)
        li.set_child(b)

    def _bind(self, _, li):
        r, b = li.get_item(), li.get_child()
        self.bound[li.get_position()] = b
        b.row = r
        b.title.set_label(r.title)
        b.title.set_tooltip_text(r.title)
        b.sub.set_label(r.sub)
        b.cover.keep = True
        b.cover.set_visible(True)
        b.cover.set(self.art, r.key, r.src, icon=r.icon)
        b.set_opacity(0.45 if r.dim else 1)
        self._mark(b)


class Tree(List):
    """Albero delle cartelle. Le sottocartelle si leggono quando servono (kids: percorso -> cartelle)."""

    def __init__(self, art, opened, arrow, menu_of):
        self.kids, self.wide, self.rows, self.cur = {}, set(), {}, None
        self.arrow = arrow
        super().__init__(art, lambda r, _: opened(r.data.path), menu_of)
        self.view.add_css_class("albero")

    def _setup(self, _, li):
        b = Gtk.Box(spacing=4)
        b.arrow = Gtk.Button(icon_name="pan-end-symbolic", valign=Gtk.Align.CENTER, focusable=False)
        b.arrow.add_css_class("flat")
        b.arrow.add_css_class("freccia")
        b.arrow.connect("clicked", lambda *_: self.arrow(li.get_item().data.path))
        b.pic, b.title = Gtk.Image(icon_name="folder-symbolic"), label(margin_start=4, hexpand=True)
        for w in (b.arrow, b.pic, b.title):
            b.append(w)
        g = Gtk.GestureClick(button=3)
        g.connect("pressed", lambda g, n, x, y: self._right(g, li, b, x, y))
        b.add_controller(g)
        li.set_child(b)

    def _bind(self, _, li):
        r, b = li.get_item(), li.get_child()
        self.bound[li.get_position()] = b
        b.row = r
        b.title.set_label(r.title)
        b.arrow.set_margin_start(r.data.path.count("/") * 16)
        self._mark(b)

    def _mark(self, b):
        p = b.row.data.path
        b.arrow.set_icon_name("pan-down-symbolic" if p in self.wide else "pan-end-symbolic")
        b.arrow.set_opacity(0 if self.kids.get(p) == [] else 1)  # senza sottocartelle: niente freccia
        # si colora il contenuto, non la riga: mentre la riga nasce GTK non vuole che la si tocchi
        (b.add_css_class if p == self.cur else b.remove_css_class)("aperta")

    def redraw(self):
        """Ridisegna solo le righe comparse o sparite: il resto dell'albero non si muove."""
        new = []

        def branch(p):
            for d in self.kids.get(p) or []:
                r = self.rows.get(d.path)
                if not r:
                    r = self.rows[d.path] = Row(d, d.name, ident=d.path)
                new.append(r)
                if d.path in self.wide:
                    branch(d.path)
        branch("")
        old = [self.store.get_item(i) for i in range(self.store.get_n_items())]
        a = z = 0
        while a < min(len(old), len(new)) and old[a] is new[a]:
            a += 1
        while z < min(len(old), len(new)) - a and old[-1 - z] is new[-1 - z]:
            z += 1
        if a + z < max(len(old), len(new)):
            self.store.splice(a, len(old) - a - z, new[a:len(new) - z])
        for b in self.bound.values():
            self._mark(b)
        return new
