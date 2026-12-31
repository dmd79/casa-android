"""Copertine mancanti: il player le cerca su Deezer, qui si scelgono e si salvano sul NAS. Come nella pagina web."""
import json
import threading
import urllib.request

from gi.repository import Adw, Gdk, Gio, GLib, GObject, Gtk, Pango

from .purebit import chiama, mila


class Mancanti:
    """Le righe nelle impostazioni: stato, ricerca, e «Annulla» per l'ultimo salvataggio."""

    def __init__(self, pb, g):
        self.pb, self.m, self.chiede = pb, None, False
        self.riga = Adw.ActionRow(title="Copertine mancanti", use_markup=False, visible=False)
        self.b = Gtk.Button(valign=Gtk.Align.CENTER)
        self.b.connect("clicked", lambda *_: self.fai())
        self.riga.add_suffix(self.b)
        self.ultimo = Adw.ActionRow(title="Ultimo salvataggio", use_markup=False, visible=False)
        a = Gtk.Button(label="Annulla…", valign=Gtk.Align.CENTER)
        a.connect("clicked", lambda *_: pb.chiedi("Togliere le copertine aggiunte?", "Toglie dal NAS solo le cover.jpg messe con l'ultimo salvataggio. Quelle che hai cambiato dopo restano.", "Togli", lambda: self.manda("annulla"), True))
        self.ultimo.add_suffix(a)
        g.add(self.riga)
        g.add(self.ultimo)
        self.leggi()
        GLib.timeout_add(1500, self.giro)

    def giro(self):
        if self.pb.chiusa:
            return False
        if self.pb.quale() == "look":
            self.leggi()
        return True

    def leggi(self):
        if self.chiede or not self.pb.ip:
            return
        self.chiede = True

        def fine(r, e):
            self.chiede = False
            if self.pb.chiusa or e:  # un player piu' vecchio non ce l'ha: le righe non compaiono
                return
            self.m = r
            self.riga.set_visible(True)
            self.riga.set_subtitle(r["testo"])
            t = "Ferma" if r["corso"] else "Mostra" if r["sicure"] + r["dubbie"] else "Cerca"
            self.b.set_label(t)
            self.b.set_visible(r["corso"] != "annullo")
            (self.b.add_css_class if t == "Mostra" else self.b.remove_css_class)("suggested-action")
            n = r["annullabili"]
            self.ultimo.set_visible(bool(n) and not r["corso"])
            self.ultimo.set_subtitle(f"{mila(n)} copertin{'a aggiunta' if n == 1 else 'e aggiunte'}")
        self.pb._lancia(lambda: self.pb.get("/api/mancanti", 6), fine)  # noqa: SLF001

    def manda(self, che, corpo=None, fatto=None):
        def fine(_, e):
            if e:
                self.pb.toast(e)
            elif fatto:
                fatto()
            self.leggi()
        self.pb._lancia(lambda: self.pb.post("/api/mancanti/" + che, corpo), fine)  # noqa: SLF001

    def fai(self):
        if not self.m:
            return
        if self.m["corso"]:
            self.manda("ferma")
        elif self.m["sicure"] + self.m["dubbie"]:
            def fine(r, e):
                if e:
                    self.pb.toast(e)
                elif not self.pb.chiusa:
                    Trovate(self, r["voci"]).present(self.pb.d)
            self.pb._lancia(lambda: json.loads(chiama(self.pb.ip, "/api/mancanti/elenco")), fine)  # noqa: SLF001
        else:
            self.manda("cerca")


class Voce(GObject.Object):
    def __init__(self, d):
        super().__init__()
        self.d = d


class Trovate(Adw.Dialog):
    """Le copertine trovate: le sicure gia' spuntate, le altre le decide chi guarda. Si costruiscono solo le righe che si vedono."""

    def __init__(self, chi, voci):
        super().__init__(title="Copertine trovate", content_width=560, content_height=680)
        self.chi, self.chiusa, self.cv = chi, False, threading.Condition()
        self.voci = sorted(voci, key=lambda x: x["esito"] != "sicura")
        self.scelte = {x["id"] for x in self.voci if x["esito"] == "sicura"}
        self.foto, self.coda, self.righe = {}, [], set()  # immagini arrivate, da scaricare, righe costruite
        self.connect("closed", self.via)
        f = Gtk.SignalListItemFactory()
        f.connect("setup", self.prepara)
        f.connect("bind", self.riempi)
        f.connect("unbind", lambda _, i: self.righe.discard(i))
        s = Gio.ListStore(item_type=Voce)
        s.splice(0, 0, [Voce(x) for x in self.voci])
        l = Gtk.ListView(model=Gtk.NoSelection(model=s), factory=f, single_click_activate=True)
        l.connect("activate", lambda _, n: self.cambia(s.get_item(n).d["id"]))
        self.ok = Gtk.Button(css_classes=["suggested-action"])
        self.ok.connect("clicked", lambda *_: self.salva())
        self.tt = Gtk.Button()
        self.tt.connect("clicked", lambda *_: self.tutte())
        di_nuovo = Gtk.Button(label="Cerca di nuovo")
        di_nuovo.connect("clicked", lambda *_: (self.close(), chi.manda("cerca")))
        m = chi.m
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        for x in (f"{mila(m['sicure'])} sicure, {mila(m['dubbie'])} da controllare, {mila(m['niente'])} non trovate", "Aggiunge cover.jpg nella cartella dell'album. Le immagini che ci sono già non si toccano."):
            box.append(Gtk.Label(label=x, wrap=True, xalign=0, css_classes=["dim-label"], margin_start=18, margin_end=18, margin_bottom=6))
        box.append(Gtk.ScrolledWindow(child=l, hscrollbar_policy=Gtk.PolicyType.NEVER, vexpand=True))
        piede = Gtk.Box(spacing=8, margin_top=12, margin_bottom=12, margin_start=18, margin_end=18)
        for b in (self.ok, self.tt, di_nuovo):
            piede.append(b)
        tb = Adw.ToolbarView(content=box, bottom_bar_style=Adw.ToolbarStyle.RAISED_BORDER)
        tb.add_top_bar(Adw.HeaderBar())
        tb.add_bottom_bar(piede)
        self.set_child(tb)
        self.conta()
        for _ in range(4):
            threading.Thread(target=self.scarica, daemon=True).start()

    def prepara(self, _, i):
        testo = lambda *css: Gtk.Label(xalign=0, wrap=True, wrap_mode=Pango.WrapMode.WORD_CHAR, css_classes=list(css))
        r = Gtk.Box(spacing=12, margin_top=6, margin_bottom=6, margin_start=12, margin_end=12)
        i.pic = Gtk.Picture(width_request=48, height_request=48, content_fit=Gtk.ContentFit.COVER, halign=Gtk.Align.CENTER, valign=Gtk.Align.CENTER, css_classes=["copertina"], overflow=Gtk.Overflow.HIDDEN)
        c = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, hexpand=True, valign=Gtk.Align.CENTER)
        i.t, i.s, i.nota = testo(), testo("caption", "dim-label"), testo("caption", "warning")
        for w in (i.t, i.s, i.nota):
            c.append(w)
        i.si = Gtk.CheckButton(valign=Gtk.Align.CENTER, can_target=False)  # si tocca tutta la riga
        for w in (i.pic, c, i.si):
            r.append(w)
        i.set_child(r)

    def riempi(self, _, i):
        x = i.get_item().d
        i.t.set_label(x["t"])
        s = "\n".join(t for t in (x["s"], "Cartella con più album: resta sul player" if x["player"] else "") if t)
        i.s.set_label(s)
        i.s.set_visible(bool(s))
        i.nota.set_label("Da controllare" + (": " + x["nota"] if x["nota"] else ""))
        i.nota.set_visible(x["esito"] == "dubbia")
        i.si.set_active(x["id"] in self.scelte)
        i.pic.set_paintable(self.foto.get(x["img"]))
        self.righe.add(i)
        if x["img"] not in self.foto:
            with self.cv:
                self.coda.append(x["img"])
                self.cv.notify()

    def scarica(self):
        while True:
            with self.cv:
                while not self.coda and not self.chiusa:
                    self.cv.wait()
                if self.chiusa:
                    return
                u = self.coda.pop()  # prima quelle appena comparse
            if u in self.foto:
                continue
            try:
                with urllib.request.urlopen(u, timeout=15) as f:
                    t = Gdk.Texture.new_from_bytes(GLib.Bytes.new(f.read(1 << 20)))
            except (OSError, ValueError, GLib.Error):
                continue
            GLib.idle_add(self.arrivata, u, t)

    def arrivata(self, u, t):
        self.foto[u] = t
        for i in self.righe:
            if i.get_item() and i.get_item().d["img"] == u:
                i.pic.set_paintable(t)
        return False

    def via(self, *_):
        with self.cv:
            self.chiusa = True
            self.cv.notify_all()

    def cambia(self, k):
        self.scelte ^= {k}
        self.conta()

    def conta(self):
        n = len(self.scelte)
        for i in self.righe:
            if i.get_item():
                i.si.set_active(i.get_item().d["id"] in self.scelte)
        self.ok.set_label(f"Salva {mila(n)}")
        self.ok.set_sensitive(n > 0)
        self.tt.set_label("Togli tutte" if n else "Scegli le sicure")

    def tutte(self):
        self.scelte = set() if self.scelte else {x["id"] for x in self.voci if x["esito"] == "sicura"}
        self.conta()

    def salva(self):
        self.ok.set_sensitive(False)
        self.chi.manda("salva", {"ids": sorted(self.scelte)}, self.close)
