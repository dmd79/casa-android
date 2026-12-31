"""Impostazioni e scelta del player."""
import socket
import threading
from concurrent.futures import ThreadPoolExecutor

from gi.repository import Adw, GLib, GObject, Gtk

from . import NOME, VERSIONE
from .conf import label as name_of
from .deezer import Api, DzError
from .mancanti import Mancanti
from .mpd import Mpd, MpdError, num, status
from .player import address, why
from .purebit import SEZIONI, PureBit
from .disegni import BASES, DIALS, LAMPS, LOOKS, STYLES
from .spettro import LETTERS, MODES, colors, oled_page, sensitivity
from .widgets import button

E = GLib.markup_escape_text


def scan(port=6600):
    """Cerca i player nella rete di casa (stessa /24)."""
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("192.168.255.254", 9))  # non manda niente: serve a sapere il proprio indirizzo
        base = s.getsockname()[0].rsplit(".", 1)[0]
    except OSError:
        return []
    finally:
        s.close()

    def one(i):
        ip = f"{base}.{i}"
        try:
            with socket.create_connection((ip, port), 1.2) as c:
                if not c.recv(64).startswith(b"OK MPD"):
                    return None
        except OSError:
            return None
        try:
            n = socket.gethostbyaddr(ip)[0].split(".")[0]
        except OSError:
            n = ""
        return ip, n
    with ThreadPoolExecutor(64) as x:
        return [r for r in x.map(one, range(1, 255)) if r]


def edit_player(win, server=None, saved=None):
    s = server or {}
    d = Adw.Dialog(title="Modifica player" if server else "Aggiungi player", content_width=460)
    tb = Adw.ToolbarView()
    head = Adw.HeaderBar()
    save = Gtk.Button(label="Salva", sensitive=bool(s))
    save.add_css_class("suggested-action")
    head.pack_end(save)
    tb.add_top_bar(head)
    page = Adw.PreferencesPage()
    tb.set_content(page)
    d.set_child(tb)

    g = Adw.PreferencesGroup()
    page.add(g)
    find = Adw.ActionRow(title="Cerca in rete", subtitle="Trova i player accesi in casa", activatable=True)
    find.add_suffix(spin := Gtk.Spinner())
    find.add_suffix(Gtk.Image(icon_name="system-search-symbolic"))
    g.add(find)
    seen = []

    g = Adw.PreferencesGroup()
    page.add(g)
    name = Adw.EntryRow(title="Nome (facoltativo)", text=s.get("name", ""))
    host = Adw.EntryRow(title="Indirizzo o nome in rete", text=s.get("host", ""))
    port = Adw.SpinRow.new_with_range(1, 65535, 1)
    port.set_title("Porta di MPD")
    port.set_value(s.get("port", 6600))
    pw = Adw.PasswordEntryRow(title="Password di MPD (di solito nessuna)", text=s.get("password", ""))
    for w in (name, host, port, pw):
        g.add(w)
    g = Adw.PreferencesGroup(title="Deezer", description="Serve deezer-ponte sul player. Se non risponde, la sezione Deezer non compare.")
    page.add(g)
    dz = Adw.SwitchRow(title="Usa Deezer", active=s.get("deezer", True))
    dport = Adw.SpinRow.new_with_range(1, 65535, 1)
    dport.set_title("Porta del ponte")
    dport.set_value(s.get("dz_port", 6611))
    dz.bind_property("active", dport, "sensitive", 2)
    g.add(dz)
    g.add(dport)
    g = Adw.PreferencesGroup()
    page.add(g)
    test = Adw.ActionRow(title="Prova il collegamento", activatable=True)
    g.add(test)

    def values():
        return {**s, "name": name.get_text().strip(), "host": host.get_text().strip(), "port": int(port.get_value()), "password": pw.get_text(), "deezer": dz.get_active(), "dz_port": int(dport.get_value())}

    host.connect("changed", lambda *_: save.set_sensitive(bool(host.get_text().strip())))

    def later(f, *a):
        GLib.idle_add(lambda: (f(*a), False)[1])

    def do_find(*_):
        if spin.get_spinning():
            return
        spin.start()
        find.set_subtitle("Cerco…")

        def show(l):
            spin.stop()
            find.set_subtitle("Scegli il player qui sotto" if l else "Nessun player trovato: scrivi l'indirizzo a mano")
            for w in seen:
                find.get_parent().remove(w)
            seen.clear()
            for ip, n in l:
                r = Adw.ActionRow(title=E(n or ip), subtitle=ip if n else "", activatable=True)
                r.add_prefix(Gtk.Image(icon_name="audio-speakers-symbolic"))
                r.connect("activated", lambda *_, ip=ip, n=n: (host.set_text(ip), name.get_text() or name.set_text(n)))
                find.get_parent().append(r)
                seen.append(r)
        threading.Thread(target=lambda: later(show, scan(int(port.get_value()))), daemon=True).start()
    find.connect("activated", do_find)

    def do_test(*_):
        v = values()
        if not v["host"]:
            return test.set_subtitle("Scrivi l'indirizzo del player")
        test.set_subtitle("Provo…")

        def run():
            try:
                ip = address(v["host"])
                m = Mpd(ip, v["port"], v["password"])
                n = status(m.cmd("status")).length
                r = f"✓ risponde · MPD {m.version} · {n} brani in coda"
                m.close()
                if v["deezer"]:
                    try:
                        r += "\n✓ Deezer risponde" if Api(ip, v["dz_port"]).status().state != "offline" else "\nDeezer è spento sul player"
                    except (OSError, DzError) as e:
                        r += "\nDeezer: " + why(e, v)
            except (OSError, MpdError, ValueError) as e:
                r = "✗ " + why(e, v)
            later(lambda: test.set_subtitle(E(r)))
        threading.Thread(target=run, daemon=True).start()
    test.connect("activated", do_test)

    def do_save(*_):
        win.conf.save(values())
        d.close()
        win.p.start()
        if saved:
            saved()
    save.connect("clicked", do_save)
    if server:
        rm = Adw.ActionRow(title="Elimina questo player", activatable=True)
        rm.add_css_class("error")
        rm.connect("activated", lambda *_: (win.conf.delete(s["id"]), d.close(), win.p.start(), saved and saved()))
        g.add(rm)
    d.present(win)
    if not server:
        do_find()


class Finestra(Adw.Dialog):
    """Le sezioni a sinistra, o in alto, e la pagina scelta. La pagina web del player ha la stessa finestra."""

    def __init__(self, menu):
        super().__init__(title="Impostazioni", content_width=900, content_height=660, width_request=340, height_request=280)
        self.pagine, self.righe, self.tasti, self.cambiata, self.avviso, self.dove = {}, {}, {}, None, None, None
        self.lista = Gtk.ListBox(css_classes=["navigation-sidebar"])
        self.stack = Gtk.Stack(transition_type=Gtk.StackTransitionType.CROSSFADE, transition_duration=120)
        self.toasts = Adw.ToastOverlay(child=self.stack)
        a, self.lato = Adw.ToolbarView(content=Gtk.ScrolledWindow(child=self.lista, hscrollbar_policy=Gtk.PolicyType.NEVER)), Adw.ToolbarView()
        a.add_top_bar(Adw.HeaderBar(show_end_title_buttons=False))
        self.lato.add_top_bar(Adw.HeaderBar())
        self.dentro = Adw.NavigationPage(title="Impostazioni", child=self.lato)
        self.split = Adw.NavigationSplitView(sidebar=Adw.NavigationPage(title="Impostazioni", child=a), content=self.dentro, min_sidebar_width=210, max_sidebar_width=210)
        self.riga = Gtk.Box(spacing=4, halign=Gtk.Align.CENTER, hexpand=True, margin_start=10, margin_end=10, margin_bottom=8)
        self.alto = Adw.ToolbarView(css_classes=["menualto"])
        self.alto.add_top_bar(Adw.HeaderBar(title_widget=Adw.WindowTitle(title="Impostazioni")))
        self.alto.add_top_bar(Gtk.ScrolledWindow(child=self.riga, vscrollbar_policy=Gtk.PolicyType.NEVER, hscrollbar_policy=Gtk.PolicyType.EXTERNAL))
        stretta = Adw.Breakpoint.new(Adw.BreakpointCondition.parse("max-width: 620sp"))
        stretta.add_setter(self.split, "collapsed", True)
        self.add_breakpoint(stretta)
        self.lista.connect("row-selected", lambda _, r: r and self._mostra(r.key))
        self.lista.connect("row-activated", lambda *_: self.split.set_show_content(True))
        self.disponi(menu)

    def disponi(self, menu):
        """v = sezioni a sinistra, h = in alto."""
        if menu == self.dove:
            return
        self.dove = menu
        nuovo, vecchio = (self.alto, self.lato) if menu == "h" else (self.lato, self.alto)
        vecchio.set_content(None)
        nuovo.set_content(self.toasts)
        self.set_child(self.alto if menu == "h" else self.split)
        self.split.set_show_content(True)

    def aggiungi(self, k, title, icon):
        p = Adw.PreferencesPage(title=title)
        self.stack.add_named(p, k)

        def voce(spazio, **m):
            b = Gtk.Box(spacing=spazio, **m)
            b.append(Gtk.Image(icon_name=icon))
            b.append(Gtk.Label(label=title, xalign=0))
            return b
        r = Gtk.ListBoxRow(child=voce(12, margin_top=8, margin_bottom=8))
        r.key = k
        self.lista.append(r)
        t = Gtk.ToggleButton(child=voce(8), css_classes=["flat", "sezione"], group=next(iter(self.tasti.values()), None))
        t.connect("toggled", lambda t: t.get_active() and self.vai(k))
        self.riga.append(t)
        self.pagine[k], self.righe[k], self.tasti[k] = p, r, t
        return p

    def _mostra(self, k):
        self.stack.set_visible_child_name(k)
        self.dentro.set_title(self.pagine[k].get_title())
        self.tasti[k].set_active(True)
        if self.cambiata:
            self.cambiata()

    def quale(self):
        return self.stack.get_visible_child_name()

    def vai(self, k):
        self.lista.select_row(self.righe[k])

    def toast(self, text):
        if self.avviso:
            self.avviso.dismiss()
        self.avviso = Adw.Toast(title=E(text), timeout=4)
        self.toasts.add_toast(self.avviso)


def settings(win, page=None):
    conf, p = win.conf, win.p
    d = Finestra(conf["menu"])
    puro = p.dac is not None and p.s is not None  # il player e' pure-bit: anche le sezioni della sua pagina web
    voci = {k: (t, i) for k, t, i in SEZIONI} if puro else {"look": ("Aspetto", "view-dual-symbolic"), "oled": ("Display", "video-display-symbolic"), "mpd": ("Server MPD", "audio-speakers-symbolic"), "app": ("App", "help-about-symbolic")}
    pages = {k: d.aggiungi(k, *v) for k, v in voci.items()}
    pb = PureBit(win, d, d.toast) if puro else None

    def group(page, title, text=None):
        g = Adw.PreferencesGroup(title=title, description=text)
        pages[page].add(g)
        return g

    def switch(g, title, sub, on, f):
        r = Adw.SwitchRow(title=title, subtitle=sub, active=on)
        r.connect("notify::active", lambda r, _: f(r.get_active()))
        g.add(r)
        return r

    def combo(g, title, sub, names, values, now, f):
        r = Adw.ComboRow(title=title, subtitle=sub, model=Gtk.StringList.new(names), selected=values.index(now) if now in values else 0)
        r.connect("notify::selected", lambda r, _: f(values[r.get_selected()]))
        g.add(r)
        return r

    def spin(g, title, sub, lo, hi, step, now, f):
        r = Adw.SpinRow.new_with_range(lo, hi, step)
        r.set_title(title)
        r.set_subtitle(sub)
        r.set_value(now)
        r.connect("notify::value", lambda r, _: f(int(r.get_value())))
        g.add(r)
        return r

    def act(g, title, sub, text, f):
        r = Adw.ActionRow(title=title, subtitle=sub)
        b = Gtk.Button(label=text, valign=Gtk.Align.CENTER)
        b.connect("clicked", lambda *_: f(r))
        r.add_suffix(b)
        g.add(r)
        return r

    def put(k, after=None):
        """Salva la voce e aggiorna subito la finestra."""
        def f(v):
            conf[k] = v
            if after:
                after()
        return f

    # --- aspetto: stesse voci e stesso ordine della pagina web ---
    g = group("look", "Finestra")
    combo(g, "Tema", "", ["Come il dispositivo", "Chiaro", "Scuro"], ["system", "light", "dark"], conf["theme"], put("theme", win.app.theme))
    combo(g, "Menu delle impostazioni", "Vale solo per questa app", ["In verticale", "In alto"], ["v", "h"], conf["menu"], put("menu", lambda: d.disponi(conf["menu"])))
    combo(g, "Vista all'avvio", "", [t for _, t in win.views], [v for v, _ in win.views], conf["view"], put("view", lambda: win.set_view(conf["view"])))
    switch(g, "Testo nel pannello del brano", "Accanto all'elenco, sotto la copertina", conf["panel_text"], put("panel_text", win.refresh))
    g = group("look", "Copertine")
    c = switch(g, "Mostra le copertine", "", conf["covers"], put("covers", win.covers))
    tutte = None
    if puro:
        tutte = combo(g, "Precarica tutte le copertine", "", ["No", "Solo piccole", "Piccole e grandi"], ["", "small", "all"], conf["covers_pre"], put("covers_pre", win.art.go.set))

        def punto():
            a = win.art.ahead if conf["covers_pre"] else "Solo quelle che guardi"
            tutte.set_subtitle(E("Su questo PC: " + (a or "Un momento…")[:1].lower() + (a or "Un momento…")[1:]))
            return True
        punto()
        giro = GLib.timeout_add(1000, punto)
        d.connect("closed", lambda *_: GLib.source_remove(giro))
        c.bind_property("active", tutte, "sensitive", GObject.BindingFlags.SYNC_CREATE)
    def wipe(r):
        a = Adw.AlertDialog(heading="Cancellare le copertine salvate?", body=f"{salvate.get_subtitle()}. Verranno riscaricate man mano che servono.")
        a.add_response("no", "Annulla")
        a.add_response("si", "Cancella")
        a.set_response_appearance("si", Adw.ResponseAppearance.DESTRUCTIVE)
        a.set_default_response("no")
        a.set_close_response("no")
        a.connect("response", lambda _, x: x == "si" and (tutte and tutte.set_selected(0), win.art.clear(), conta()))
        a.present(d)
    salvate = act(g, "Copertine salvate", "Conto…", "Cancella", wipe)
    chiusa = threading.Event()
    d.connect("closed", lambda *_: chiusa.set())

    def mostra(t):
        if not chiusa.is_set():
            salvate.set_subtitle(E(t))
        return False

    def conta(ancora=False):
        def f():
            while not chiusa.is_set():
                GLib.idle_add(mostra, win.art.size())
                if not ancora or chiusa.wait(4):
                    return
        threading.Thread(target=f, daemon=True).start()
    conta(True)
    if puro:
        Mancanti(pb, g)
    r = combo(g, "Copertina a tutta finestra", "", ["Intera", "Riempie la finestra"], [True, False], conf["fit"], put("fit", win.full.queue_draw))
    c.bind_property("active", r, "sensitive", GObject.BindingFlags.SYNC_CREATE)
    switch(g, "Nascondi i comandi a tutta finestra", "Con copertina e spettro spariscono dopo qualche secondo", conf["hide_bar"], put("hide_bar", lambda: win.view in ("cover", "spec") and win._controls(True)))

    g = group("look", "Spettro")
    solo = []  # righe che servono solo ad alcuni stili: (da, a, riga)

    def stile():
        win.refresh()
        tune()
        for lo, hi, r in solo:
            r.set_visible(lo <= conf["sp_type"] <= hi)

    def widget(title, w):
        r = Adw.ActionRow(title=title)
        w.set_valign(Gtk.Align.CENTER)
        for c in list(w.observe_controllers()):
            if isinstance(w, Gtk.Scale) and isinstance(c, Gtk.EventControllerScroll):  # la rotella scorre la pagina
                c.set_propagation_phase(Gtk.PropagationPhase.NONE)
        r.add_suffix(w)
        g.add(r)
        return r
    combo(g, "Dove", "Si cambia anche toccando copertina e spettro", [t for _, t in MODES], [k for k, _ in MODES], conf["sp_mode"], put("sp_mode", win.refresh))
    solo.append((0, 9, combo(g, "Aspetto", "", [t for _, t in LOOKS], [k for k, _ in LOOKS], conf["sp_look"], put("sp_look", win.refresh))))
    combo(g, "Stile", "", STYLES, list(range(len(STYLES))), conf["sp_type"], put("sp_type", stile))
    sens, tune, fine = sensitivity(conf, p.s.ip if p.s else None)
    d.connect("closed", lambda *_: fine())
    widget("Sensibilità, anche del display", sens)
    solo.append((10, 99, combo(g, "Quadrante delle lancette", "", [t for _, t in DIALS], [k for k, _ in DIALS], conf["sp_dial"], put("sp_dial", win.refresh))))
    solo.append((10, 99, combo(g, "Lampadina delle lancette", "", [t for _, t in LAMPS], [k for k, _ in LAMPS], conf["sp_lamp"], put("sp_lamp", win.refresh))))
    solo.append((10, 99, combo(g, "Fondo della bobina", "", [t for _, t in BASES], [k for k, _ in BASES], conf["sp_base"], put("sp_base", win.refresh))))
    solo.append((0, 4, combo(g, "Barre", "", ["6", "16", "32"], [6, 16, 32], conf["sp_bars"], put("sp_bars", stile))))
    (tinta, punti), (effetto, menu) = colors(conf, win.refresh)
    widget(tinta, punti)
    r = Adw.ComboRow(title=effetto, model=menu.get_model(), selected=menu.get_selected())
    r.menu = menu  # la tendina non si vede: tiene d'accordo riga e tinte
    r.bind_property("selected", menu, "selected", GObject.BindingFlags.BIDIRECTIONAL)
    g.add(r)
    a = Gtk.Scale(adjustment=Gtk.Adjustment(lower=20, upper=100, step_increment=5, page_increment=10, value=conf["sp_alpha"]), draw_value=False, width_request=230)
    a.connect("value-changed", lambda a: put("sp_alpha", win.refresh)(round(a.get_value())))
    widget("Opacità sulla copertina", a)
    switch(g, "Spettro sotto la copertina", "Nel pannello accanto agli elenchi e nella vista del testo", conf["sp_panel"], put("sp_panel", win.refresh))
    stile()

    def words():
        win.lyrics.look()
        win.pan_lyrics.look()
        win.refresh()
    g = group("look", "Testi")
    combo(g, "Grandezza del testo", "", LETTERS, list(range(len(LETTERS))), conf["ly_size"], put("ly_size", words))
    combo(g, "Allineamento", "", ["A sinistra", "Al centro"], [False, True], conf["ly_center"], put("ly_center", words))
    g = group("look", "Elenco dei brani")
    c = switch(g, "Centra il brano in esecuzione", "Quando apri In coda e quando cambia brano", conf["center"], put("center"))
    r = combo(g, "Se non è centrato, parti", "", ["Dall'ultimo punto", "Dall'inizio"], ["last", "top"], conf["queue_start"], put("queue_start"))
    c.bind_property("active", r, "visible", GObject.BindingFlags.SYNC_CREATE | GObject.BindingFlags.INVERT_BOOLEAN)
    combo(g, "Brani e album di Deezer", "Si cambia anche dal pulsante in alto nelle pagine di Deezer", ["A icone", "A elenco"], [True, False], conf["dz_icons"], put("dz_icons", win.dz_views))
    g = group("look", "Comandi")
    secondi = sorted({5, 10, 15, 20, 30, 60, conf["seek"]})
    combo(g, "Avanti e indietro veloce", "Per ogni pressione delle frecce ← →", [f"{s} secondi" for s in secondi], secondi, conf["seek"], put("seek"))
    g = group("look", "Voci nella barra laterale")
    for k, t, icon in win.all_sections[1:]:
        def show(on, k=k):
            conf["hide"] = [x for x in conf["hide"] if x != k] + ([] if on else [k])
            win.sections()
            if not on and win.section == k:
                win.go("coda")
        r = switch(g, t, "", k not in conf["hide"], show)
        r.add_prefix(Gtk.Image(icon_name=icon))

    oled_page(win, d, pages["oled"], lambda title, text=None: group("oled", title, text), Adw)

    # --- app: versione, player collegati, copertine ---
    info = group("app", "Questa app")
    dove = "app" if puro else "mpd"
    g = group(dove, "Player collegati" if puro else "Player")
    g.set_header_suffix(button("list-add-symbolic", "Aggiungi player", lambda: edit_player(win, None, fill)))
    rows = []

    def fill():
        for r in rows:
            g.remove(r)
        rows.clear()
        first = None
        for s in conf["servers"]:
            on = conf.server["id"] == s["id"]
            r = Adw.ActionRow(title=E(name_of(s)), subtitle=E(f"{s['host']}:{s['port']}" + ((f" · {p.info}" + (f": {p.cause}" if p.off else "")) if on and p.info else " · collegato" if on else "")))
            c = Gtk.CheckButton(active=on, group=first, valign=Gtk.Align.CENTER)
            first = first or c
            c.connect("toggled", lambda c, s=s: c.get_active() and conf["active"] != s["id"] and (conf.__setitem__("active", s["id"]), p.start(), GLib.timeout_add(900, lambda: (fill(), False)[1])))
            r.add_prefix(c)
            r.set_activatable_widget(c)
            r.add_suffix(button("document-edit-symbolic", "Modifica", lambda s=s: edit_player(win, s, fill)))
            g.add(r)
            rows.append(r)
    fill()

    if not puro:  # con pure-bit sono nelle sezioni Audio e Sorgenti, come sulla pagina web
        st, on = p.m_status, p.ready
        play = group("mpd", "Riproduzione", "Valgono per il player, quindi anche per telefono e orologio. Non riguardano Deezer.")
        play.set_sensitive(on)
        spin(play, "Dissolvenza tra i brani", "Secondi; 0 = spenta", 0, 15, 1, st.xfade, lambda v: p.do(lambda m: m.cmd("crossfade", v)))
        gain = {"mode": None}
        gains = ["off", "track", "album", "auto"]
        rg = combo(play, "Volume uniforme", "ReplayGain", ["Spento", "Per brano", "Per album", "Automatico"], gains, "off", lambda v: v != gain["mode"] and p.do(lambda m: m.cmd("replay_gain_mode", v)))
        rg.set_sensitive(False)  # finche' non si sa com'e' adesso
        switch(play, "Togli i brani già suonati", "La coda si svuota man mano", st.consume, lambda v: p.do(lambda m: m.cmd("consume", int(v))))
        r = switch(play, "Fermati dopo questo brano", "Non funziona con Ripeti acceso" if st.repeat else "Poi si spegne da solo", st.oneshot, lambda v: p.do(lambda m: m.cmd("single", "oneshot" if v else "0")))
        r.set_sensitive(not st.repeat)
        outs = group("mpd", "Uscite audio")
        outs.set_visible(False)

        def show_server(l, err):
            if err:
                return
            gain["mode"] = dict(l[1]).get("replay_gain_mode", "off")
            rg.set_selected(gains.index(gain["mode"]) if gain["mode"] in gains else 0)
            rg.set_sensitive(True)
            gain["mode"] = None
            cur = {}
            for k, v in l[0]:
                if k == "outputid":
                    cur = {"id": v}
                cur[k] = v
                if k == "outputenabled":
                    switch(outs, E(cur.get("outputname", "?")), "", v == "1", lambda x, i=cur["id"]: p.do(lambda m: m.cmd("enableoutput" if x else "disableoutput", i)))
                    outs.set_visible(True)
        if on:
            p.fetch(lambda m: m.batch([["outputs"], ["replay_gain_status"]]), show_server)
        g = group("mpd", "Archivio")
        s = p.stats
        r = act(g, "Rileggi le cartelle", f"{s.get('songs', '?')} brani · {s.get('albums', '?')} album · {int(num(s.get('db_playtime'))) // 3600} ore · MPD {s.get('version', '?')}" if s else "", "Aggiorna",
                lambda _: (p.do(lambda m: m.cmd("update")), win.toast("MPD rilegge le cartelle")))
        r.set_sensitive(on)
    else:
        g = group(dove, "Radio")
    r = Adw.EntryRow(title="Cartella delle radio", text=conf["radio"], show_apply_button=True)
    r.connect("apply", lambda r: (conf.__setitem__("radio", r.get_text().strip("/ ") or "RADIO"), win.kept.pop("radio", None), win.section == "radio" and win.go("radio", True)))
    g.add(r)

    ver = Adw.ActionRow(title=f"MPD per Ubuntu {NOME}", subtitle="")
    b = Gtk.Button(label="Cerca aggiornamenti", valign=Gtk.Align.CENTER)

    def checked(r):
        ver.set_subtitle("GitHub non risponde" if not r else f"C'è la versione {r[1] or r[0]}" if r[0] > VERSIONE else "È l'ultima versione")
        if r and r[0] > VERSIONE:
            b.set_label("Aggiorna")
    b.connect("clicked", lambda *_: win.app.upgrade() if win.app.new else (ver.set_subtitle("Controllo…"), win.app.check(checked)))
    ver.add_suffix(b)

    def told(text, button):
        ver.set_subtitle(text)
        b.set_label(button or "Attendi…")
        b.set_sensitive(bool(button))
    win.app.told = told
    d.connect("closed", lambda *_: setattr(win.app, "told", None))
    if win.app.busy:
        told(win.app.win.banner.get_title(), None)
    elif win.app.new:
        checked(win.app.new)
    info.add(ver)
    if p.log:
        x = Adw.ExpanderRow(title="Registro Deezer", subtitle="Ultime volte che il ponte non ha risposto")
        for t in p.log:
            x.add_row(Adw.ActionRow(title=E(t)))
        info.add(x)
    if puro:
        for k in ("src", "aud", "ir", "net", "sys", "oled"):
            pb.pagina(k, pages[k])
        d.cambiata = lambda: (pb.disegna(), pb.quale() == "src" and pb.leggi())
    d.vai(page if page in pages else "src" if puro else "look")
    d.present(win)
    # nessuna voce gia' scelta: lo spazio premuto per la pausa cambierebbe un'impostazione
    GLib.idle_add(lambda: (d.set_focus(None), False)[1])
