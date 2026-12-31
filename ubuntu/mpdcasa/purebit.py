"""Impostazioni del player pure-bit: le stesse sezioni della sua pagina web, con gli stessi comandi (porta 80)."""
import http.client
import json
import re
import socket
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

from gi.repository import Adw, Gio, GLib, Gtk, Pango

_direct = urllib.request.build_opener(urllib.request.ProxyHandler({}))  # il player e' in casa: niente proxy
SEZIONI = (("src", "Sorgenti", "folder-symbolic"), ("look", "Aspetto", "view-dual-symbolic"), ("aud", "Audio", "audio-volume-high-symbolic"), ("ir", "Telecomando", "view-grid-symbolic"), ("oled", "Display", "video-display-symbolic"), ("net", "Rete", "network-server-symbolic"), ("sys", "Sistema", "emblem-system-symbolic"), ("app", "App", "help-about-symbolic"))
TEMPI = [(0, "Subito"), (60, "Dopo 1 minuto"), (120, "Dopo 2 minuti"), (300, "Dopo 5 minuti"), (600, "Dopo 10 minuti"), (1800, "Dopo 30 minuti"), (3600, "Dopo 1 ora"), (-1, "Mai")]
FASI = {"scarico": ("Scarico i pacchetti…", 0.15), "installo": ("Installo…", 0.45), "riavvio": ("Il player si riavvia…", 0.75), "provo": ("Controllo che sia ancora bit perfect…", 0.9)}


class PbError(Exception):
    """pure-bit ha detto di no."""


def chiama(ip, path, body=None, wait=20, data=None, method=None):
    """Una richiesta alla pagina di pure-bit; con body e' un comando. Torna i byte della risposta."""
    h = f"[{ip}]" if ":" in ip else ip
    r = urllib.request.Request(f"http://{h}{path}", data if data is not None else None if body is None else json.dumps(body).encode(), {"Content-Type": "application/octet-stream" if data is not None else "application/json"}, method=method)
    try:
        with _direct.open(r, timeout=wait) as x:
            return x.read(8 << 20)
    except urllib.error.HTTPError as e:
        with e:
            try:
                t = json.loads(e.read(65536)).get("errore")
            except (OSError, ValueError, AttributeError):
                t = None
        raise PbError(t[:1].upper() + t[1:] if t else f"Non riuscito ({e.code})") from None
    except http.client.HTTPException as e:
        raise OSError(str(e)) from None


# --- righe --------------------------------------------------------------------
# Una pagina e' un elenco di gruppi (titolo, descrizione, righe). Quando i dati cambiano si ridisegna: se le righe sono le
# stesse si aggiornano sul posto, cosi' la pagina non salta e quello che si sta scrivendo resta.

def info(title, sub="", val="", css="dim-label", btns=()):
    return {"k": "info", "title": title, "sub": sub, "val": val, "css": css, "btns": btns}


def scelta(title, sub, names, values, now, f):
    return {"k": "scelta", "title": title, "sub": sub, "names": tuple(names), "values": list(values), "now": now, "f": f}


def si_no(title, sub, on, f, enabled=True):
    return {"k": "si_no", "title": title, "sub": sub, "on": bool(on), "f": f, "enabled": enabled}


def campo(key, title, val):
    return {"k": "campo", "key": key, "title": title, "val": val or ""}


def testo(t):
    return {"k": "testo", "title": "", "val": t}


def bt(text, f, css="", busy=None):
    return {"text": busy or text, "f": f, "css": css, "on": busy is None}


class Riga:
    def __init__(self, d, campi):
        self.d, self.quiet = d, False
        k = d["k"]
        if k == "info":
            w = Adw.ActionRow(use_markup=False)
            self.val = Gtk.Label(wrap_mode=Pango.WrapMode.WORD_CHAR, xalign=1, justify=Gtk.Justification.RIGHT, margin_end=6)
            w.add_suffix(self.val)
            self.btns = []
            for i, _ in enumerate(d["btns"]):
                b = Gtk.Button(valign=Gtk.Align.CENTER)
                b.connect("clicked", lambda _, i=i: self.d["btns"][i]["f"]())
                w.add_suffix(b)
                self.btns.append(b)
        elif k == "scelta":
            w = Adw.ComboRow(use_markup=False, model=Gtk.StringList.new(list(d["names"])))
            w.connect("notify::selected", lambda w, _: self.quiet or self.d["f"](self.d["values"][w.get_selected()]))
        elif k == "si_no":
            w = Adw.SwitchRow(use_markup=False)
            w.connect("notify::active", lambda w, _: self.quiet or self.d["f"](w.get_active()))
        elif k == "campo":
            w = Adw.EntryRow(use_markup=False, title=d["title"], text=d["val"])
            campi[d["key"]] = w
        else:
            w = Gtk.Label(selectable=True, wrap=True, wrap_mode=Pango.WrapMode.WORD_CHAR, xalign=0, margin_top=10, margin_bottom=10, margin_start=12, margin_end=12, css_classes=["monospace", "caption"])
        self.w = w
        self.metti(d, True)

    def metti(self, d, nuova=False):
        prima, self.d = self.d, d
        self.quiet = True
        w, k = self.w, d["k"]
        if k in ("info", "scelta", "si_no"):
            w.set_title(d["title"])
            w.set_subtitle(d["sub"])
        if k == "info":
            lungo = len(d["val"]) > 30
            self.val.set_wrap(lungo)
            self.val.set_width_chars(24 if lungo else -1)
            self.val.set_max_width_chars(34 if lungo else -1)
            self.val.set_label(d["val"])
            self.val.set_visible(bool(d["val"]))
            self.val.set_css_classes([d["css"]] if d["css"] else [])
            for b, x in zip(self.btns, d["btns"]):
                b.set_label(x["text"])
                b.set_sensitive(x["on"])
                b.set_css_classes([x["css"]] if x["css"] else [])
        elif k == "scelta":
            i = d["values"].index(d["now"]) if d["now"] in d["values"] else 0
            if w.get_selected() != i:
                w.set_selected(i)
        elif k == "si_no":
            if w.get_active() != d["on"]:
                w.set_active(d["on"])
            w.set_sensitive(d["enabled"])
        elif k == "campo":
            if not nuova and d["val"] != prima["val"] and w.get_text() == prima["val"]:  # non si tocca quello che si sta scrivendo
                w.set_text(d["val"])
        else:
            w.set_label(d["val"])
        self.quiet = False


class Vista:
    """I gruppi di una pagina."""

    def __init__(self, page):
        self.page, self.firma, self.gruppi, self.righe, self.campi = page, None, [], [], {}

    def metti(self, spec):
        spec = [(t, s, [r for r in rr if r]) for t, s, rr in spec]
        firma = [(t, [(r["k"], r.get("key"), r.get("names"), len(r.get("btns", ()))) for r in rr]) for t, _, rr in spec]
        if firma == self.firma:
            for (_, s, rr), (g, ll) in zip(spec, self.gruppi):
                g.set_description(s or None)
                for r, l in zip(rr, ll):
                    l.metti(r)
            return
        self.firma = firma
        for g, _ in self.gruppi:
            self.page.remove(g)
        self.gruppi, self.campi = [], {}
        for t, s, rr in spec:
            g = Adw.PreferencesGroup(title=GLib.markup_escape_text(t), description=s or None)
            ll = [Riga(r, self.campi) for r in rr]
            for l in ll:
                g.add(l.w)
            self.page.add(g)
            self.gruppi.append((g, ll))


class Modulo(Adw.Dialog):
    """Finestra con dei campi: resta aperta finche' il player non accetta, e dice perche' no."""

    def __init__(self, title, fields, ok, busy, send, note="", check=None, extra=None):
        super().__init__(title=title, content_width=440)
        self.w, self.chiusa = {}, False
        self.connect("closed", lambda *_: setattr(self, "chiusa", True))
        self.go = Gtk.Button(label=ok, css_classes=["suggested-action"])
        no = Gtk.Button(label="Annulla")
        no.connect("clicked", lambda *_: self.close())
        h = Adw.HeaderBar(show_end_title_buttons=False, show_start_title_buttons=False)
        h.pack_start(no)
        h.pack_end(self.go)
        g = self.g = Adw.PreferencesGroup(description=note or None)
        for k, t, v, kind in fields:
            if kind == "password":
                w = Adw.PasswordEntryRow(title=t, use_markup=False)
            elif isinstance(kind, (list, tuple)):
                w = Adw.ComboRow(title=t, use_markup=False, model=Gtk.StringList.new([n for _, n in kind]), selected=next((i for i, x in enumerate(kind) if x[0] == v), 0))
                w.values = [x for x, _ in kind]
            else:
                w = Adw.EntryRow(title=t, use_markup=False, text=v or "", editable=kind != "fisso", sensitive=kind != "fisso")
            if isinstance(w, Adw.EntryRow):
                w.connect("entry-activated", lambda *_: self.go.get_sensitive() and self.invia())
            self.w[k] = w
            g.add(w)
        self.bad = Gtk.Label(wrap=True, xalign=0, visible=False, css_classes=["error"], margin_bottom=12)
        b = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, margin_top=12, margin_bottom=18, margin_start=18, margin_end=18)
        b.append(self.bad)  # sopra: la finestra non cresce e in fondo non si vedrebbe
        b.append(g)
        if extra:
            b.append(extra(self))
        tb = Adw.ToolbarView(content=Gtk.ScrolledWindow(child=b, hscrollbar_policy=Gtk.PolicyType.NEVER, propagate_natural_height=True))
        tb.add_top_bar(h)
        self.set_child(tb)
        self.ok, self.busy, self.send, self.check = ok, busy, send, check
        self.go.connect("clicked", lambda *_: self.invia())

    def valori(self):
        return {k: w.values[w.get_selected()] if isinstance(w, Adw.ComboRow) else w.get_text() for k, w in self.w.items()}

    def dice(self, t):
        self.bad.set_label(t or "")
        self.bad.set_visible(bool(t))

    def invia(self):
        d = self.valori()
        t = self.check(d) if self.check else None
        self.dice(t)
        if t:
            return
        self.go.set_sensitive(False)
        self.go.set_label(self.busy)

        def fine(e):
            if self.chiusa:
                return
            if e is None:
                self.close()
            else:
                self.dice(e)
                self.go.set_sensitive(True)
                self.go.set_label(self.ok)
        self.send(d, fine)


def ago(s):
    g, h, m = s // 86400, s // 3600 % 24, s // 60 % 60
    return f"{g} g {h} h" if g else f"{h} h {m} min" if h else f"{m} min"


def mila(n):
    return f"{n:,}".replace(",", ".") if n > 9999 else str(n)  # come la pagina web


def khz(r):
    return f"{r / 1000:g} kHz".replace(".", ",")


class PureBit:
    """Le pagine del player dentro la finestra delle impostazioni."""

    def __init__(self, win, dialog, toast):
        """dialog None: serve solo per un comando, fuori dalle impostazioni."""
        self.win, self.d, self.p, self.toast = win, dialog or win, win.p, toast
        self.ip = self.p.s.ip if self.p.s else None
        self.x = self.ora = self.reg = None
        self.stazioni = None
        self.err = ""
        self.viste, self.segni = {}, None
        self.lavori, self.sospeso, self.leggo, self.letto, self.chiede = {}, 0, False, 0.0, False
        self.chiusa, self.menu_da = False, 0.0
        if not dialog:
            return
        c = self.p.connect("changed", lambda *_: self.quale() == "aud" and self.disegna())
        t = GLib.timeout_add(1000, self._giro)

        def via(*_):
            self.chiusa = True
            self.p.disconnect(c)
            GLib.source_remove(t)
        dialog.connect("closed", via)
        self.leggi()

    # --- richieste

    def _lancia(self, f, fine):
        """f() in un filo a parte; fine(risultato, errore) nella finestra."""
        def run():
            r = e = None
            try:
                r = f()
            except PbError as x:
                e = str(x)
            except (OSError, ValueError, KeyError) as x:
                e = "Il player ci mette troppo a rispondere" if isinstance(x, TimeoutError) else "Il player non risponde"
            GLib.idle_add(lambda: (fine(r, e), False)[1])
        threading.Thread(target=run, daemon=True).start()

    def get(self, path, wait=20):
        return json.loads(chiama(self.ip, path, wait=wait))

    def post(self, path, body=None, wait=60):
        return json.loads(chiama(self.ip, path, body or {}, wait))

    def leggi(self):
        if self.leggo or not self.ip:
            return
        self.leggo, inizio = True, time.monotonic()

        def f():
            return self.get("/api/stato"), self.get("/api/ora"), len(self.get("/api/radio")["radio"]) if self.quale() == "src" or self.stazioni is None else self.stazioni

        def fine(r, e):
            self.leggo, self.letto = False, time.monotonic()
            if self.chiusa:
                return
            if e:
                self.err = e
            else:
                self.x, self.ora, self.stazioni = r
                self.segni, self.err = self.ora.get("segni"), ""
                m = (self.x.get("aspetto") or {}).get("menu")
                if m in ("v", "h") and inizio > self.menu_da:  # scelto dalla pagina web, o da un'altra copia dell'app
                    self.d.disponi(m)
            if not self.sospeso:
                self.disegna()
        self._lancia(f, fine)

    def menu(self, m):
        """Il menu delle impostazioni di lato o in alto: lo ricorda il player, cosi' vale anche per la pagina web."""
        self.menu_da = float("inf")

        def fine(_, e):
            self.menu_da = time.monotonic()
            if e and not self.chiusa:
                self.toast(e)
        self._lancia(lambda: self.post("/api/aspetto", {"menu": m}, 20), fine)

    def _giro(self):
        """Finche' la finestra e' aperta: quello che cambia da un'altra app si vede da solo."""
        if self.chiusa:
            return False
        if self.sospeso or self.leggo or not self.ip:
            return True
        if not self.x or time.monotonic() - self.letto > 10 or (self.x.get("prova") or {}).get("corso"):
            self.leggi()
            return True

        def fine(r, e):
            self.chiede = False
            if e or self.chiusa or self.sospeso:
                return
            self.ora = r
            if r.get("segni") != self.segni:
                self.leggi()
            elif self.quale() == "aud":
                self.disegna()
        if not self.chiede:
            self.chiede = True
            self._lancia(lambda: self.get("/api/ora", 6), fine)
        return True

    def fai(self, chi, busy, path, body=None, fatto=None, wait=60, dopo=None):
        """Un comando; intanto il suo pulsante dice che cosa succede."""
        if chi in self.lavori:
            return
        self.lavori[chi] = busy
        self.sospeso += 1
        self.disegna()

        def fine(r, e):
            del self.lavori[chi]
            self.sospeso -= 1
            if self.chiusa:
                return
            if e:
                self.toast(e)
            elif fatto:
                self.toast(fatto(r) if callable(fatto) else fatto)
            if not e and dopo:
                dopo(r)
            self.disegna()
            self.leggi()
        self._lancia(lambda: self.post(path, body, wait), fine)

    def chiedi(self, title, text, ok, f, rosso=False):
        a = Adw.AlertDialog(heading=title, body=text)
        a.add_response("no", "Annulla")
        a.add_response("si", ok)
        a.set_response_appearance("si", Adw.ResponseAppearance.DESTRUCTIVE if rosso else Adw.ResponseAppearance.SUGGESTED)
        a.set_default_response("no")
        a.set_close_response("no")
        a.connect("response", lambda _, x: f() if x == "si" else self.disegna())  # annullato: il comando torna com'era
        a.present(self.d)

    def modulo(self, title, fields, ok, busy, path, corpo, fatto, note="", check=None, extra=None, wait=90):
        def send(v, fine):
            def end(r, e):
                fine(e)
                if not e:
                    self.toast(fatto(r) if callable(fatto) else fatto)
                    self.leggi()
            self._lancia(lambda: self.post(path, corpo(v), wait), end)
        m = Modulo(title, fields, ok, busy, send, note, check, extra)
        m.present(self.d)
        return m

    def mostra(self, title, text, sub=""):
        l = Gtk.Label(label=text, selectable=True, wrap=True, wrap_mode=Pango.WrapMode.WORD_CHAR, xalign=0, yalign=0, css_classes=["monospace", "caption"], margin_top=6, margin_bottom=18, margin_start=18, margin_end=18)
        b = Gtk.Box(orientation=Gtk.Orientation.VERTICAL)
        if sub:
            b.append(Gtk.Label(label=sub, wrap=True, xalign=0, margin_start=18, margin_end=18, margin_bottom=6))
        b.append(l)
        tb = Adw.ToolbarView(content=Gtk.ScrolledWindow(child=b, vexpand=True))
        tb.add_top_bar(Adw.HeaderBar())
        Adw.Dialog(title=title, content_width=720, content_height=520, child=tb).present(self.d)

    def salva(self, nome, path, fatto):
        """Scarica un file dal player e chiede dove metterlo."""
        def chosen(f, r):
            try:
                x = f.save_finish(r)
            except GLib.Error:
                return

            def run():
                b = chiama(self.ip, path, wait=30)
                try:
                    x.replace_contents(b, None, False, Gio.FileCreateFlags.REPLACE_DESTINATION, None)
                except GLib.Error:
                    raise PbError("Non riesco a scrivere il file") from None
            self._lancia(run, lambda _, e: self.toast(e or fatto))
        Gtk.FileDialog(initial_name=nome).save(self.win, None, chosen)

    def apri(self, title, nome, tipi, f):
        """Sceglie un file e ne legge il contenuto: f(nome, byte)."""
        def chosen(d, r):
            try:
                x = d.open_finish(r)
                b = x.load_contents(None)[1]
            except GLib.Error as e:
                if not e.matches(Gtk.DialogError.quark(), Gtk.DialogError.DISMISSED):
                    self.toast("Non riesco a leggere il file")
                return
            f(x.get_basename(), b)
        t = Gtk.FileFilter()
        t.set_name(nome)
        for s in tipi:
            t.add_suffix(s)
        l = Gio.ListStore.new(Gtk.FileFilter)
        l.append(t)
        Gtk.FileDialog(title=title, filters=l).open(self.win, None, chosen)

    # --- pagine

    def quale(self):
        return self.d.quale() if self.viste else None

    def pagina(self, k, page):
        self.viste[k] = Vista(page)

    def disegna(self):
        k = self.quale()
        v = self.viste.get(k)
        if not v or self.chiusa:
            return
        if not self.x:
            return v.metti([("", None, [info(self.err or "Leggo dal player…", btns=[bt("Riprova", self.leggi)] if self.err else ())])])
        v.metti(getattr(self, "_" + k)(self.x))

    def b(self, chi, text, f, css=""):
        return bt(text, f, css, self.lavori.get(chi))

    # sorgenti

    def _src(self, x):
        dz, a = x.get("deezer"), x.get("archivio")
        return [
            ("Cartelle della musica", None, [info(c["nome"], f"{'NFS' if c['tipo'] == 'nfs' else 'Samba'} · {c['server']} · {c['percorso']}", btns=[bt("Modifica", lambda c=c: self.nas(c))]) for c in x["cartelle"]]
             + [info("Aggiungi una cartella", "NFS o Samba, sempre in sola lettura", btns=[bt("Aggiungi…", lambda: self.nas(None), "suggested-action")]),
                info("Aggiorna libreria", f"{mila(a['brani'])} brani · {mila(a['album'])} album · {mila(a['ore'])} ore" if a else "Di solito si aggiorna da sola quando cambia qualcosa sul NAS", btns=[self.b("lib", "Aggiorna", lambda: self.fai("lib", "Avvio…", "/api/libreria", fatto="Aggiorno la libreria: può volerci qualche minuto"))])]),
            ("Deezer", None, [info("Account", {"collegato": "Collegato", "errore": "Accesso salvato, ma Deezer non risponde"}.get(dz, "Nessun account collegato"), btns=[
                bt("Collega…" if dz == "scollegato" else "Cambia…", self.deezer, "suggested-action" if dz == "scollegato" else ""),
                *([] if dz == "scollegato" else [self.b("dzno", "Scollega", lambda: self.chiedi("Scollegare Deezer?", "Per riusarlo dovrai reinserire email e password.", "Scollega", lambda: self.fai("dzno", "Scollego…", "/api/deezer/scollega", fatto="Deezer scollegato"), True))])])]),
            ("Radio", None, [info("Stazioni salvate", "Si ascoltano dalla sezione Radio", str(self.stazioni or 0), btns=[bt("Aggiungi…", self.radio)])]),
        ]

    def nas(self, c):
        n = c or {"nome": "", "tipo": "nfs", "server": "", "percorso": "", "utente": ""}

        def togli(m):
            b = Gtk.Button(label="Togli questa cartella", css_classes=["destructive-action"], margin_top=18, halign=Gtk.Align.START)

            def go():
                m.close()
                self.fai("nas", "Tolgo…", "/api/cartelle/togli", {"nome": c["nome"]}, "Cartella tolta")
            b.connect("clicked", lambda *_: self.chiedi(f"Togliere «{c['nome']}»?", "I file sul NAS restano.", "Togli", go, True))
            return b
        m = self.modulo("Modifica cartella" if c else "Aggiungi cartella", [("nome", "Nome, per esempio Music", n["nome"], "fisso" if c else ""), ("tipo", "Tipo", n["tipo"], [("nfs", "NFS"), ("smb", "Samba (Windows)")]),
                        ("server", "Indirizzo del NAS", n["server"], ""), ("percorso", "Cartella condivisa, per esempio /music", n["percorso"], ""), ("utente", "Utente, vuoto = ospite", n["utente"], ""), ("password", "Password", "", "password")],
                        "Salva e prova", "Provo…", "/api/cartelle/salva", lambda v: v, lambda r: r.get("messaggio") or "Salvata", "Sempre in sola lettura." + (" La password resta quella di prima, se non ne scrivi un'altra." if c and c["tipo"] == "smb" else ""), extra=togli if c else None)

        def smb(*_):
            for k in ("utente", "password"):
                m.w[k].set_visible(m.valori()["tipo"] == "smb")
        m.w["tipo"].connect("notify::selected", smb)
        smb()

    def deezer(self):
        self.modulo("Account Deezer", [("email", "Email", "", ""), ("password", "Password", "", "password")], "Collega", "Provo l'accesso…", "/api/deezer/collega", lambda v: {"email": v["email"].strip(), "password": v["password"]}, "Deezer collegato",
                    "Resta solo sul player e non si può rileggere. In casa viaggia senza cifratura. Se entri con Google o Apple, crea prima una password su deezer.com.", lambda v: None if "@" in v["email"] and v["password"] else "Scrivi email e password", wait=120)

    def radio(self, dopo=None):
        """Cerca una stazione nell'elenco pubblico, o la scrive a mano."""
        d = Adw.Dialog(title="Aggiungi stazione", content_width=460, content_height=520)
        q = Gtk.SearchEntry(placeholder_text="Nome della radio", search_delay=500, hexpand=True)
        l = Gtk.ListBox(selection_mode=Gtk.SelectionMode.NONE, css_classes=["boxed-list"], visible=False)
        note = Gtk.Label(label="Scrivi il nome: bastano due lettere", wrap=True, css_classes=["dim-label"], margin_top=12)
        turno = [0]

        def salvata(n):
            d.close()
            self.toast(f"{n} salvata")
            self.leggi()
            if dopo:
                dopo()

        def aggiungi(s, r):
            l.set_sensitive(False)
            r.set_subtitle("Salvo…")

            def fine(_, e):
                l.set_sensitive(True)
                if e:
                    r.set_subtitle(e)
                else:
                    salvata(s["n"])
            self._lancia(lambda: self.post("/api/radio/salva", {"nome": s["n"], "url": s["u"], "immagine": s.get("i") or ""}), fine)

        def cerca(*_):
            turno[0] += 1
            n, t = turno[0], q.get_text().strip()
            if len(t) < 2:
                l.set_visible(False)
                note.set_label("Scrivi il nome: bastano due lettere")
                return note.set_visible(True)
            note.set_label("Cerco…")
            note.set_visible(True)

            def fine(r, e):
                if n != turno[0]:
                    return
                l.remove_all()
                st = (r or {}).get("stazioni") or []
                for s in st:
                    w = Adw.ActionRow(use_markup=False, title=s["n"], subtitle=s.get("s") or "", activatable=True)
                    w.connect("activated", lambda w, s=s: aggiungi(s, w))
                    l.append(w)
                l.set_visible(bool(st))
                note.set_visible(not st)
                note.set_label(e or "Nessuna radio con questo nome")
            self._lancia(lambda: self.get("/api/radio/cerca?q=" + urllib.parse.quote(t), 40), fine)
        q.connect("search-changed", cerca)

        def mano(*_):
            d.close()
            m = self.modulo("Aggiungi stazione", [("nome", "Nome", "", ""), ("url", "Indirizzo, https://…", "", "")], "Salva", "Salvo…", "/api/radio/salva", lambda v: v, "Stazione salvata")
            if dopo:
                m.connect("closed", lambda *_: dopo())
        w = Gtk.Button(label="Scrivi l'indirizzo a mano", halign=Gtk.Align.CENTER, margin_top=12, margin_bottom=12)
        w.connect("clicked", mano)
        b = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=12, margin_top=12, margin_start=18, margin_end=18)
        b.append(q)
        b.append(note)
        b.append(Gtk.ScrolledWindow(child=l, vexpand=True, hscrollbar_policy=Gtk.PolicyType.NEVER))
        b.append(w)
        tb = Adw.ToolbarView(content=b)
        tb.add_top_bar(Adw.HeaderBar())
        d.set_child(tb)
        d.present(self.d)
        q.grab_focus()

    # audio

    def _aud(self, x):
        a, f, o = x["audio"], x.get("formati") or {}, self.ora or {}
        d = self.p.dac or x.get("dac_info")
        if d and o.get("dac_adesso"):  # dalla 0.4.21: lo stato arriva ogni secondo
            d = d | o["dac_adesso"]
        r = []
        if d:
            fermo = d["stato"] != "sblocco"
            r += [("DAC", None, [
                info("Stato", d["sotto"], d["valore"], {"sblocco": "warning", "bloccato": "error"}.get(d["stato"]) or ("success" if d["valore"] == "Risponde" else "dim-label")),
                si_no("Sblocca da solo", "Se smette di rispondere, gli toglie corrente per un secondo e la ridà", d["automatico"],
                      lambda v: self.dac("auto", {"automatico": v}, "Si sblocca da solo" if v else "Non si sblocca più da solo")),
                si_no("Non chiudere il DAC a fine ascolto", "In prova contro i blocchi. Non cambia i bit", d["aperto"], self.aperto) if "aperto" in d else None,
                info("Riavvia il player", "La musica si ferma per circa un minuto", btns=[bt("Riavvia", lambda: self.spegni(True), "destructive-action")]) if d["riavvio"] else
                info("Sblocca adesso", "La musica si ferma per qualche secondo", btns=[bt("Sblocca", lambda: self.dac("sb", {}, "Sblocco il DAC…"), "", None if fermo and "sb" not in self.lavori else "Sblocco…")])]),
                ("Ultimi blocchi", None, [info(b["quando"], b["testo"], btns=[bt("Mostra", lambda b=b: self.mostra(b["quando"], b["righe"], b["testo"]))]) for b in d["blocchi"]]
                 + [info("Registro completo", "Da salvare o mandare", btns=[bt("Salva…", lambda: self.salva("pure-bit-dac.txt", "/api/dac/registro", "Registro salvato"))]) if d["blocchi"] else info("Nessun blocco registrato")])]
        u, b, dz = o.get("uscita"), o.get("brano"), o.get("chi") == "deezer"
        if b:
            ok = o.get("perfetto")
            r.append(("Adesso", None, [
                info("Deezer" if dz else "Radio" if b.get("radio") else "File", "", o.get("audio") or "fermo"),
                info("pleezer" if dz else "MPD", "", "volume escluso" if dz or o.get("fisso") else f"volume {o.get('volume') or 0}%"),
                info("Uscita diretta", "", u["formato"] if u else "ferma"), info("DAC USB", "", khz(u["frequenza"]) if u else "fermo"),
                info("Percorso", "", "fermo" if ok is None else "Bit perfect" if ok else f"Non bit perfect: {o.get('perche')}", "success" if ok else "dim-label")]))
        else:
            r.append(("Adesso", None, [info("Con la musica in ascolto qui vedi il percorso fino al DAC")]))
        freq = sorted({v for k, l in f.items() if not k.startswith("DSD") for v in l})
        nativo = any(k.startswith("DSD") for k in f)
        schede = x.get("schede") or []
        r.append(("Uscita", "Ogni modifica mette in pausa la musica per qualche secondo.", [
            scelta("DAC", "", [s["nome"] for s in schede], [s["id"] for s in schede], x.get("dac_id"), lambda v: self.audio(dac=v)) if len(schede) > 1 else info("DAC", x.get("dac") or "Non trovato: collegalo e accendilo"),
            info("Frequenze del DAC", " · ".join(khz(v).removesuffix(" kHz") for v in freq) + " kHz") if freq else None,
            scelta("Volume", "Regolabile non è bit perfect e vale solo per MPD: Deezer resta al 100%", ["Fisso 100%", "Regolabile"], ["fisso", "regolabile"], a["volume"], self.volume),
            scelta("DSD", "Il DAC dichiara il DSD nativo" if nativo else "Il DAC non dichiara il DSD nativo", ["Automatico", "Nativo", "DoP", "Converti in PCM"], ["auto", "nativo", "dop", "pcm"], a["dsd"], self.dsd),
            scelta("Buffer", "Più grande regge meglio le pause del NAS", ["16 MB", "64 MB", "128 MB"], [16, 64, 128], a["buffer_mb"], lambda v: self.audio(buffer_mb=v))]))
        z = x.get("riproduzione")
        if z:
            secondi = sorted({0, 1, 2, 3, 5, 8, 10, 15, z["dissolvenza"]})
            cambia = lambda k: lambda v: self.fai("ripr" + k, "Attendi…", "/api/riproduzione", {k: v})
            r.append(("Riproduzione", "Vale per MPD, non per Deezer.", [
                scelta("Dissolvenza tra i brani", "Accesa, non è bit perfect", ["Spenta" if s == 0 else "1 secondo" if s == 1 else f"{s} secondi" for s in secondi], secondi, z["dissolvenza"], cambia("dissolvenza")),
                si_no("Togli i brani già suonati", "La coda si svuota man mano", z["togli"], cambia("togli")),
                si_no("Fermati dopo questo brano", "Poi si spegne da solo", z["ferma"], cambia("ferma"))]))
        p = x.get("prova") or {}
        righe, corso = p.get("righe") or [], p.get("corso")

        def riga(t):
            m = re.search(r"(\d+) Hz (\d+) bit.*?(\d+) campioni, (\d+)", t)
            return info(f"{khz(int(m[1]))}, {m[2]} bit", "", "Nessun campione diverso" if m[4] == "0" else f"{m[4]} campioni diversi su {m[3]}", "dim-label" if m[4] == "0" else "error") if m else info(t)
        r.append(("Prova bit perfect", "Fa suonare file di prova con la configurazione vera e confronta ogni campione. Non passa dal DAC e non ferma la musica.", [
            *map(riga, righe), info("Esito", "", "In corso…" if corso else "Bit perfect" if p.get("esito") else "Prova non superata", "dim-label" if corso else "success" if p.get("esito") else "error") if righe or corso else None,
            info("Ripeti la prova" if righe else "Avvia la prova", btns=[bt("Avvia", lambda: self.fai("prova", "Avvio…", "/api/prova"), "suggested-action", "In corso…" if corso else self.lavori.get("prova"))])]))
        return r

    def dac(self, chi, body, fatto):
        def dopo(_):
            self._lancia(lambda: self.get("/api/dac"), lambda d, e: e or (setattr(self.p, "dac", d), self.p.emit_later("changed")))
        self.fai(chi, "Attendi…", "/api/dac", body, fatto, dopo=dopo)

    def aperto(self, v):
        self.chiedi("Provare questa impostazione?" if v else "Tornare al modo normale?", (
            "A fine ascolto il driver lascia il DAC in attesa invece di chiudere il collegamento. I bit della musica restano gli stessi. Il registro dirà se i blocchi continuano." if v
            else "A fine ascolto il driver chiude di nuovo il collegamento.") + "\n\nPer applicarla il DAC si spegne e si riaccende: la musica si ferma per qualche secondo e puoi sentire un colpetto.",
            "Prova" if v else "Torna normale", lambda: self.dac("aperto", {"aperto": v}, "Riavvio il DAC…"))

    def audio(self, **d):
        self.toast("Applico…")
        self.fai("audio", "Applico…", "/api/audio", d, "Fatto: la musica è in pausa", wait=90)

    def volume(self, v):
        if v == "fisso":
            self.chiedi("Passare al volume fisso?", "L'uscita sale al 100%. Abbassa prima l'amplificatore. La musica va in pausa.", "Metti al 100%", lambda: self.audio(volume=v))
        else:
            self.chiedi("Volume regolabile?", "Non sarà più bit perfect. Vale solo per MPD: Deezer suona sempre al 100%, quindi attento quando passi da uno all'altro.", "Usa regolabile", lambda: self.audio(volume=v))

    def dsd(self, v):
        if v in ("dop", "nativo"):
            self.chiedi("Cambiare il modo DSD?", "Se il DAC non lo riconosce si sente un fruscio forte. Alla prima prova abbassa l'amplificatore.", "Cambia", lambda: self.audio(dsd=v))
        else:
            self.audio(dsd=v)

    # telecomando

    def _ir(self, x):
        t = x["tasti"]
        return [
            ("", "Premi «Aggiungi», poi il tasto entro 10 secondi: con un colpo breve, oppure tenendolo premuto un secondo. Sono due comandi diversi, quindi lo stesso tasto può fare due cose. Una funzione può avere più tasti, anche di telecomandi diversi.",
             [info("Acquisisci tutti i tasti", "Uno dopo l'altro", btns=[bt("Inizia…", self.tutti, "suggested-action")])]),
            ("Funzioni", None, [info(n, ", ".join(t.get(k) or []) or "Non assegnato", btns=[
                *([self.b("no" + k, "Togli", lambda k=k: self.fai("no" + k, "Tolgo…", "/api/tasto/togli", {"azione": k}))] if t.get(k) else []),
                self.b("ir" + k, "Aggiungi", lambda k=k, n=n: self.fai("ir" + k, "Premi il tasto", "/api/tasto", {"azione": k}, lambda r: self.preso(n, r), 25))]) for k, n in x["azioni"].items()])]

    @staticmethod
    def preso(n, r):
        return f"{n}: {r['codice']}" + (f". {r['messaggio']}" if r.get("messaggio") else "")

    def tutti(self):
        l, st = list(self.x["azioni"].items()), {"i": 0, "n": 0, "via": False}
        nome = Gtk.Label(css_classes=["title-1"], wrap=True, justify=Gtk.Justification.CENTER)
        bar, sub = Gtk.ProgressBar(), Gtk.Label(css_classes=["dim-label"], wrap=True, justify=Gtk.Justification.CENTER)
        ultimo = Gtk.Label(css_classes=["success"], wrap=True, justify=Gtk.Justification.CENTER)
        b = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=18, margin_top=18, margin_bottom=24, margin_start=24, margin_end=24)
        for w in (nome, bar, sub, ultimo):
            b.append(w)
        tb = Adw.ToolbarView(content=b)
        tb.add_top_bar(Adw.HeaderBar())
        d = Adw.Dialog(title="Premi il tasto sul telecomando", content_width=420, child=tb)
        self.sospeso += 1

        def chiusa(*_):
            st["via"] = True
            self.sospeso -= 1
            self.toast("1 tasto assegnato" if st["n"] == 1 else f"{st['n']} tasti assegnati")
            GLib.timeout_add(400, lambda: (self.leggi(), False)[1])
        d.connect("closed", chiusa)

        def passo():
            if st["via"]:
                return False
            if st["i"] >= len(l):
                d.close()
                return False
            k, n = l[st["i"]]
            nome.set_label(n)
            bar.set_fraction(st["i"] / len(l))
            sub.set_label(f"{st['i'] + 1} di {len(l)}. Se non hai un tasto adatto aspetta 10 secondi e si passa al successivo.")

            def fine(r, e):
                if st["via"]:
                    return
                if e and "nessun tasto" not in e.lower():
                    self.toast(e)
                    d.close()
                    return
                if not e:
                    st["n"] += 1
                    ultimo.set_label(self.preso(n, r))
                st["i"] += 1
                GLib.timeout_add(500, passo)
            self._lancia(lambda: self.post("/api/tasto", {"azione": k}, 25), fine)
            return False
        passo()
        d.present(self.d)

    # display

    def _oled(self, x):
        s = x["display"]

        def tempo(title, sub, k):
            v = s[k]
            l = TEMPI if any(t == v for t, _ in TEMPI) else [*TEMPI[:-1], (v, f"Dopo {v} secondi"), TEMPI[-1]]

            def f(n):
                go = lambda: self.fai("display", "Applico…", "/api/display/spegni", {k: n}, "Il display riparte…")
                if n != -1:
                    return go()
                return self.chiedi("Display sempre acceso?", "È un OLED: se resta fermo sulle stesse scritte per ore, i pixel si consumano in modo diverso e l'immagine resta impressa per sempre. Succede soprattutto con orologio, titolo e bordi fissi.\n\nMeglio al massimo un'ora.", "Tieni sempre acceso", go, True)
            return scelta(title, sub, [n for _, n in l], [t for t, _ in l], v, f)
        return [("Spegnimento", None, [tempo("In stop", "Prima mostra orologio e indirizzo", "spegni_stop"), tempo("In pausa", "Prima mostra il brano fermo", "spegni_pausa")])]

    # rete

    def _net(self, x):
        n = x.get("rete") or {}
        v = self.viste["net"]
        if not hasattr(self, "fisso") or self.fisso_di != n.get("fisso"):
            self.fisso = self.fisso_di = n.get("fisso")

        def tipo(f):
            self.fisso = f
            GLib.idle_add(lambda: (self.disegna(), False)[1])
        r = []
        if n.get("attesa"):
            r.append(("La nuova rete funziona?", "Se non confermi entro 2 minuti torna quella di prima.", [info("Tieni questa rete", btns=[self.b("netok", "Conferma", lambda: self.fai("netok", "Confermo…", "/api/rete/conferma", fatto="Rete salvata"), "suggested-action")])]))
        r += [("", None, [info("Adesso", (n["ip"] + (", fisso" if n.get("fisso") else ", dal router")) if n else "NetworkManager non risponde"),
                          info("Nome in rete", f"Si apre anche con http://{x['nome']}.local", x["nome"], btns=[bt("Cambia…", lambda: self.modulo("Nome in rete", [("nome", "Nome", x["nome"], "")], "Salva", "Salvo…", "/api/nome", lambda v: v, "Nome cambiato", "Lettere, numeri e trattini."))])]),
              ("Indirizzo", None, [scelta("Tipo", "", ["Automatico (DHCP)", "Fisso"], [False, True], bool(self.fisso), tipo),
                                   *([campo("ip", "Indirizzo e maschera, per esempio 192.168.1.9/24", n.get("ip")), campo("router", "Router", n.get("router")), campo("dns", "DNS, anche più di uno separati da uno spazio", n.get("dns"))] if self.fisso else []),
                                   info("Cambia la rete", "Poi va confermata: senza conferma, dopo 2 minuti torna com'era", btns=[self.b("net", "Applica", lambda: self.rete(v.campi), "suggested-action")])]),
              ("SSH", "Wi-Fi e Bluetooth sono disattivati.", [si_no("Accesso SSH", "Utente pi", x.get("ssh"), self.ssh), info("Password SSH", "Dell'utente pi", btns=[bt("Cambia…", self.password)])])]
        return r

    def ssh(self, v):
        if v:
            return self.fai("ssh", "Accendo…", "/api/ssh", {"attivo": True}, "SSH acceso")
        return self.chiedi("Spegnere SSH?", "Restano solo le app e la pagina web per gestire il player.", "Spegni", lambda: self.fai("ssh", "Spengo…", "/api/ssh", {"attivo": False}, "SSH spento"), True)

    def password(self):
        def check(v):
            return "La password nuova deve avere almeno 8 caratteri" if len(v["nuova"]) < 8 else "Le due password nuove non sono uguali" if v["nuova"] != v["ancora"] else None
        self.modulo("Password SSH", [("attuale", "Password attuale", "", "password"), ("nuova", "Password nuova, almeno 8 caratteri", "", "password"), ("ancora", "Ripeti la password nuova", "", "password")], "Cambia", "Controllo…",
                    "/api/password", lambda v: {"attuale": v["attuale"], "nuova": v["nuova"]}, "Password SSH cambiata", check=check)

    def rete(self, campi):
        d = {"fisso": bool(self.fisso)} | {k: campi[k].get_text().strip() if k in campi else "" for k in ("ip", "router", "dns")}
        h = d["ip"].split("/")[0]
        self.chiedi("Cambiare la rete?", (f"Il player passa a {h}." if d["fisso"] else "L'indirizzo lo darà il router.") + " L'app lo cerca al nuovo indirizzo e ti chiede conferma: senza conferma entro 2 minuti torna tutto com'era.", "Applica",
                    lambda: self.fai("net", "Applico…", "/api/rete", d, dopo=lambda _: self.trasloca(h if d["fisso"] else None)))

    def trasloca(self, h):
        """Aspetta il player al nuovo indirizzo e fa confermare."""
        vecchio, nome = self.ip, self.x["nome"]
        l = Gtk.Label(label="Aspetto che il player torni…", wrap=True, justify=Gtk.Justification.CENTER)
        b = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=18, margin_top=18, margin_bottom=24, margin_start=24, margin_end=24)
        b.append(Gtk.Spinner(spinning=True, width_request=32, height_request=32))
        b.append(l)
        tb = Adw.ToolbarView(content=b)
        tb.add_top_bar(Adw.HeaderBar())
        w = Adw.Dialog(title="Cambio la rete", content_width=380, child=tb)
        via = [False]
        self.sospeso += 1

        def chiusa(*_):
            via[0] = True
            self.sospeso -= 1
        w.connect("closed", chiusa)
        w.present(self.d)

        def cerca():
            fine = time.monotonic() + 110
            time.sleep(6)
            while time.monotonic() < fine and not via[0]:
                posti = [h] if h else []
                if not h:
                    try:
                        posti.append(socket.gethostbyname(nome + ".local"))
                    except OSError:
                        pass
                    posti.append(vecchio)
                for i in dict.fromkeys(posti):
                    try:
                        if (json.loads(chiama(i, "/api/stato", wait=5)).get("rete") or {}).get("attesa"):
                            return i
                    except (OSError, PbError, ValueError):
                        pass
                time.sleep(2)
            raise PbError("Il player non risponde al nuovo indirizzo: tra poco torna quello di prima")

        def trovato(i, e):
            chiuso = via[0]
            w.close()
            if chiuso or self.chiusa:
                return
            if e:
                self.toast(e)
                return

            def tieni():
                def fatto(_, e):
                    if e:
                        return self.toast(e)
                    self.toast("Rete salvata")
                    s = self.win.conf.server
                    self.ip = i
                    if s and s["host"] == vecchio and i != vecchio:  # l'app lo cercava con l'indirizzo vecchio
                        self.win.conf.save({**s, "host": i})
                    self.p.start()
                    return self.leggi()
                self._lancia(lambda: json.loads(chiama(i, "/api/rete/conferma", {}, 20)), fatto)
            self.chiedi("La nuova rete funziona", f"Il player risponde a {i}. Tenere questa rete?", "Conferma", tieni)
        self._lancia(cerca, trovato)

    # sistema

    def _sys(self, x):
        v, g, o = x.get("corrente"), x.get("aggiornamento") or {}, x.get("so") or {}
        servizi = [info(n, "", "Attivo" if s == "active" else "Da collegare" if n == "Deezer" and x.get("deezer") == "scollegato" else "Fermo", "dim-label" if s == "active" else "error") for n, s in (x.get("servizi") or {}).items()]
        fase = o.get("fase")
        if fase == "fatto":
            q = time.localtime(o.get("quando") or 0)
            mesi = "gennaio febbraio marzo aprile maggio giugno luglio agosto settembre ottobre novembre dicembre".split()
            manca = o.get("manca") or []
            esito = info("Ultimo aggiornamento", (f"{o['quanti']} pacchetti, " if o.get("quanti") else "") + f"{q.tm_mday} {mesi[q.tm_mon - 1]} {q.tm_year}" + (f". Non risponde: {', '.join(manca)}" if manca else ""),
                         "Bit perfect" if o.get("perfetto") else "Prova non superata", "success" if o.get("perfetto") else "error")
        elif fase == "errore":
            esito = info("Ultimo aggiornamento", o.get("messaggio") or "", "Non riuscito", "error")
        elif fase in FASI:
            esito = info("Aggiornamento in corso", FASI[fase][0], btns=[bt("Mostra", self.segui_so)])
        else:
            esito = None
        return [
            ("Stato", None, [
                info("Temperatura", "", "?" if x.get("temperatura") is None else f"{x['temperatura']} °C".replace(".", ",")),
                info("Alimentazione", "Nessun calo di tensione dall'accensione" if v == "regolare" else "La tensione è scesa troppo: controlla alimentatore e cavo" if v else "", ("È calata" if v == "e' calata" else v[0].upper() + v[1:]) if v else "Non letta", "dim-label" if v in ("regolare", None) else "error"),
                info("Acceso da", "", ago(x.get("acceso") or 0)),
                info("Blocchi del DAC", "Dall'ultima accensione. I dettagli sono in Audio", str(x.get("errori_dac") or 0), "error" if x.get("errori_dac") else "dim-label")]),
            ("Servizi", None, [*servizi, info("Registro del player", btns=[self.b("log", "Mostra", self.registro)])]),
            ("Aggiornamenti", "Se la versione nuova non parte, torna da sola quella di prima.", [
                info("Versione installata", g.get("esito") or "", x.get("versione") or "", btns=[self.b("ag", "Cerca aggiornamenti", self.cerca, "suggested-action")] if g.get("chiave") else ()),
                info("Installa da file", "Un file .agg scaricato da GitHub", btns=[self.b("file", "Scegli…", self.da_file)]),
                info("Chiave di GitHub", "Serve per cercare gli aggiornamenti da qui", "Presente" if g.get("chiave") else "Manca", btns=[bt("Cambia…" if g.get("chiave") else "Aggiungi…", self.chiave)])]),
            ("Raspberry Pi OS", None, [info(o.get("nome") or "Sistema", f"Kernel {o.get('nucleo', '')}", btns=[self.b("so", "Cerca aggiornamenti", self.cerca_so)]), esito]),
            ("Protezione della SD", None, [
                si_no("SD in sola lettura", "Puoi togliere corrente senza spegnere. Le configurazioni si salvano comunque" + ("" if o.get("protetta") == o.get("protetta_ora") else f". {'Si attiva' if o.get('protetta') else 'Si disattiva'} al prossimo riavvio"), o.get("protetta"), self.protezione)]),
            ("Backup", "Contiene cartelle, radio, tasti, display e aspetto. Le password no.", [
                info("Configurazione del player", btns=[bt("Salva…", lambda: self.salva("pure-bit-backup.json", "/api/backup", "Backup salvato")), self.b("ripr", "Ripristina…", self.ripristina)])]),
            ("Player", None, [info("Riavvia", "La musica si ferma per circa un minuto", btns=[bt("Riavvia", lambda: self.spegni(True), "destructive-action")]), info("Spegni", "Per riaccenderlo dovrai togliere e ridare corrente", btns=[bt("Spegni", lambda: self.spegni(False), "destructive-action")])]),
        ]

    def spegni(self, riavvia):
        self.chiedi("Riavviare il player?" if riavvia else "Spegnere il player?", "La musica si ferma per circa un minuto." if riavvia else "Per riaccenderlo dovrai togliere e ridare corrente.", "Riavvia" if riavvia else "Spegni",
                    lambda: self.fai("off", "Attendi…", "/api/spegni", {"riavvia": riavvia}, "Riavvio…" if riavvia else "Spengo…"), True)

    def registro(self):
        self.lavori["log"] = "Leggo…"
        self.disegna()

        def fine(r, e):
            self.lavori.pop("log", None)
            self.disegna()
            if e:
                self.toast(e)
            elif not self.chiusa:
                self.mostra("Registro del player", r.get("righe") or "Vuoto")
        self._lancia(lambda: self.get("/api/registro", 40), fine)

    def chiave(self):
        self.modulo("Chiave di GitHub", [("chiave", "Chiave", "", "password")], "Salva", "Provo…", "/api/aggiorna/chiave", lambda v: {"chiave": v["chiave"].strip()}, "Fatto", "Una chiave «fine-grained» in sola lettura sui contenuti del solo repo pure-bit. Lasciala vuota per toglierla.")

    def cerca(self):
        def trovata(r):
            if not r.get("nuova"):
                return
            self.chiedi(f"Installare la {r['versione']}?", "La musica si ferma per circa un minuto. Le configurazioni restano.", "Installa", lambda: self.fai("ag", "Scarico…", "/api/aggiorna/installa", wait=300, dopo=lambda r: self.segui_agg(r["versione"])))
        self.fai("ag", "Cerco…", "/api/aggiorna/cerca", fatto=lambda r: f"C'è la {r['versione']}" if r.get("nuova") else "Hai già l'ultima versione", dopo=trovata)

    def da_file(self):
        def letto(nome, b):
            def go():
                self.lavori["file"] = "Carico…"
                self.sospeso += 1
                self.disegna()

                def fine(r, e):
                    self.lavori.pop("file", None)
                    self.sospeso -= 1
                    self.disegna()
                    if e:
                        self.toast(e)
                    else:
                        self.segui_agg(r["versione"])
                self._lancia(lambda: json.loads(chiama(self.ip, "/api/aggiorna/file", wait=180, data=b, method="PUT")), fine)
            self.chiedi(f"Installare {nome}?", "La musica si ferma per circa un minuto. Le configurazioni restano.", "Installa", go)
        self.apri("Aggiornamento di pure-bit", "Aggiornamenti di pure-bit (.agg)", ["agg"], letto)

    def _attesa(self, title, text, nota):
        l, bar = Gtk.Label(label=text, wrap=True, justify=Gtk.Justification.CENTER), Gtk.ProgressBar(fraction=0.05)
        b = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=18, margin_top=18, margin_bottom=24, margin_start=24, margin_end=24)
        for w in (l, bar, Gtk.Label(label=nota, wrap=True, justify=Gtk.Justification.CENTER, css_classes=["dim-label"])):
            b.append(w)
        tb = Adw.ToolbarView(content=b)
        tb.add_top_bar(Adw.HeaderBar())
        d = Adw.Dialog(title=title, content_width=420, child=tb)
        via = [False]
        d.connect("closed", lambda *_: via.__setitem__(0, True))
        d.present(self.d)
        return d, l, bar, via

    def segui_agg(self, v):
        d, l, bar, via = self._attesa(f"Installo la {v}", "La musica si ferma.", "Non togliere corrente. Continua anche se chiudi questa finestra.")
        t0 = time.monotonic()

        def giro():
            if via[0] or self.chiusa:
                return False

            def fine(r, e):
                s = time.monotonic() - t0
                if via[0] or self.chiusa:
                    return
                bar.set_fraction(min(0.95, 0.05 + s / 100))
                esito = ((r or {}).get("aggiornamento") or {}).get("esito") or ""
                if not e and s > 8 and not esito.startswith("installo"):
                    d.close()
                    self.toast(esito[:1].upper() + esito[1:])
                    self.leggi()
                    return
                if s > 420:
                    l.set_label("Ci sta mettendo troppo. Riprova tra qualche minuto.")
                GLib.timeout_add(2500, giro)
            self._lancia(lambda: self.get("/api/stato", 8), fine)
            return False
        GLib.timeout_add(2500, giro)

    def cerca_so(self):
        self.toast("Può volerci un minuto…")

        def trovati(r):
            if not r.get("quanti"):
                return
            self.chiedi("Aggiornare Raspberry Pi OS?", f"{r['quanti']} pacchetti" + (f", {r['peso']} da scaricare" if r.get("peso") else "") + (", kernel compreso" if r.get("nucleo") else "") + ".\n\nLa musica si ferma, il player si riavvia e alla fine controlla da solo di essere ancora bit perfect. "
                        "Può volerci un quarto d'ora: non togliere corrente.\n\nDa qui non si torna indietro da soli: se qualcosa va storto si riscrive la SD e si ripristina il backup. Salvalo prima, dalla voce Backup.", "Aggiorna",
                        lambda: self.fai("so", "Avvio…", "/api/so/installa", dopo=lambda _: self.segui_so()))
        self.fai("so", "Cerco…", "/api/so/cerca", fatto=lambda r: f"{r['quanti']} pacchetti da aggiornare" if r.get("quanti") else "Raspberry Pi OS è già aggiornato", wait=900, dopo=trovati)

    def segui_so(self):
        d, l, bar, via = self._attesa("Aggiorno Raspberry Pi OS", FASI["scarico"][0], "Non togliere corrente. Continua anche se chiudi questa finestra.")
        giu = [0]

        def giro():
            if via[0] or self.chiusa:
                return False

            def fine(r, e):
                if via[0] or self.chiusa:
                    return
                o = (r or {}).get("so") or {}
                f = o.get("fase")
                giu[0] = giu[0] + 1 if e else 0
                if f in ("fatto", "errore"):
                    d.close()
                    self.toast(o.get("messaggio") or "Non riuscito" if f == "errore" else "Aggiornato: è ancora bit perfect" if o.get("perfetto") else "Aggiornato, ma la prova bit perfect non è passata")
                    self.leggi()
                    return
                if f in FASI or giu[0] >= 3:
                    t, q = FASI[f if f in FASI else "riavvio"]
                    l.set_label(t if giu[0] < 120 else "Il player non torna da troppo tempo. Prova a togliere e ridare corrente.")
                    bar.set_fraction(q)
                GLib.timeout_add(3000, giro)
            self._lancia(lambda: self.get("/api/stato", 8), fine)
            return False
        GLib.timeout_add(1500, giro)

    def protezione(self, v):
        self.chiedi("Proteggere la SD?" if v else "Togliere la protezione?", "Il sistema resta in sola lettura: niente registri e niente file a metà se manca la corrente. Configurazioni, radio e coda si salvano ancora sulla SD.\n\nIl registro invece si azzera a ogni avvio. Serve un riavvio." if v
                    else "Il sistema torna scrivibile. Serve un riavvio.", "Riavvia ora", lambda: self.fai("prot", "Applico…", "/api/protezione", {"attiva": v}, "Riavvio…", dopo=lambda _: self._lancia(lambda: self.post("/api/spegni", {"riavvia": True}), lambda _, e: e and self.toast(e))))

    def ripristina(self):
        def letto(_, b):
            try:
                j = json.loads(b)
                if not isinstance(j, dict):
                    raise ValueError
            except ValueError:
                return self.toast("Non è un backup di pure-bit")
            return self.chiedi("Ripristinare il backup?", "Sostituisce cartelle, tasti, radio, display e aspetto. L'indirizzo di rete non cambia. Le password vanno reinserite.", "Ripristina", lambda: self.fai("ripr", "Ripristino…", "/api/ripristina", j, "Backup ripristinato", 180))
        self.apri("Backup di pure-bit", "Backup di pure-bit (.json)", ["json"], letto)


