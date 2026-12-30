"""Impostazioni e scelta del player."""
import socket
import threading
from concurrent.futures import ThreadPoolExecutor

from gi.repository import Adw, Gio, GLib, GObject, Gtk, Pango

from . import NOME, VERSIONE
from .conf import label as name_of
from .deezer import Api, DzError
from .mpd import Mpd, MpdError, num, status
from .player import PbError, address, why
from .disegni import BASES, DIALS, EFFECTS, LAMPS, LOOKS, STYLES, TINTS
from .spettro import LETTERS, MODES, oled_page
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


def dac_rows(win, d, group):
    """Stato, sblocco e registro del DAC: le parole le sceglie pure-bit, uguali sulla pagina web e sul telefono."""
    p = win.p
    g = group("mpd", "DAC")
    state = Adw.ActionRow(title="Stato")
    val = Gtk.Label()
    state.add_suffix(val)
    auto = Adw.SwitchRow(title="Sblocca da solo", subtitle="Se smette di rispondere, gli toglie corrente per un secondo e la ridà")
    keep = Adw.SwitchRow(title="Non chiudere il DAC a fine ascolto", subtitle="In prova contro i blocchi. Non cambia i bit")
    now = Adw.ActionRow()
    b = Gtk.Button(valign=Gtk.Align.CENTER)
    now.add_suffix(b)
    for r in (state, auto, keep, now):
        g.add(r)
    h = group("mpd", "Ultimi blocchi")
    mem = {"d": None, "rows": [], "blocks": None}

    def save(*_):
        def chosen(f, r):
            try:
                x = f.save_finish(r)
            except GLib.Error:
                return
            s = p.s

            def run():
                try:
                    if not s:
                        raise OSError
                    x.replace_contents(s.web("/api/dac/registro"), None, False, Gio.FileCreateFlags.REPLACE_DESTINATION, None)
                    p.say("Registro salvato")
                except (OSError, PbError, GLib.Error):
                    p.say("Registro non salvato")
            threading.Thread(target=run, daemon=True).start()
        Gtk.FileDialog(initial_name="pure-bit-dac.txt").save(win, None, chosen)

    def press(*_):
        if not mem["d"]["riavvio"]:
            return p.dacdo("/api/dac", {}, "Sblocco il DAC…")
        a = Adw.AlertDialog(heading="Riavviare il player?", body="La musica si ferma per circa un minuto.")
        a.add_response("no", "Annulla")
        a.add_response("si", "Riavvia")
        a.set_response_appearance("si", Adw.ResponseAppearance.DESTRUCTIVE)
        a.set_default_response("no")
        a.set_close_response("no")
        a.connect("response", lambda _, x: x == "si" and p.dacdo("/api/spegni", {"riavvia": True}, "Riavvio…"))
        a.present(d)

    def show(*_):
        x = p.dac
        if not x or x == mem["d"]:
            return
        mem["d"] = x
        state.set_subtitle(E(x["sotto"]))
        val.set_label(x["valore"])
        val.set_css_classes([{"sblocco": "warning", "bloccato": "error"}.get(x["stato"]) or ("success" if x["valore"] == "Risponde" else "dim-label")])
        if auto.get_active() != x["automatico"]:
            auto.set_active(x["automatico"])
        keep.set_visible("aperto" in x)  # dalla 0.4.19
        if keep.get_active() != x.get("aperto", False):
            keep.set_active(x.get("aperto", False))
        now.set_title("Riavvia il player" if x["riavvio"] else "Sblocca adesso")
        now.set_subtitle("La musica si ferma per circa un minuto" if x["riavvio"] else "La musica si ferma per qualche secondo")
        b.set_label("Riavvia" if x["riavvio"] else "Sblocca")
        b.set_sensitive(x["stato"] != "sblocco")
        if x["blocchi"] == mem["blocks"]:
            return
        mem["blocks"] = x["blocchi"]
        for r in mem["rows"]:
            h.remove(r)
        mem["rows"] = []
        for k in x["blocchi"]:
            r = Adw.ExpanderRow(title=E(k["quando"]), subtitle=E(k["testo"]))
            r.add_row(Gtk.Label(label=k["righe"], selectable=True, wrap=True, wrap_mode=Pango.WrapMode.WORD_CHAR, xalign=0, margin_top=10, margin_bottom=10, margin_start=12, margin_end=12, css_classes=["monospace", "caption"]))
            mem["rows"].append(r)
        r = Adw.ActionRow(title="Registro completo" if x["blocchi"] else "Nessun blocco registrato", subtitle="Da salvare o mandare" if x["blocchi"] else "")
        if x["blocchi"]:
            r.add_suffix(button("document-save-symbolic", "Salva", save))
        mem["rows"].append(r)
        for r in mem["rows"]:
            h.add(r)
    show()

    def driver(r, _):
        v = r.get_active()
        if not p.dac or v == p.dac.get("aperto", False):
            return
        a = Adw.AlertDialog(heading="Provare questa impostazione?" if v else "Tornare al modo normale?", body=(
            "A fine ascolto il driver lascia il DAC in attesa invece di chiudere il collegamento. I bit della musica restano gli stessi. Il registro dirà se i blocchi continuano." if v
            else "A fine ascolto il driver chiude di nuovo il collegamento.") + "\n\nPer applicarla il DAC si spegne e si riaccende: la musica si ferma per qualche secondo e puoi sentire un colpetto.")
        a.add_response("no", "Annulla")
        a.add_response("si", "Prova" if v else "Torna normale")
        a.set_default_response("no")
        a.set_close_response("no")

        def chosen(_, x):
            if x == "si":
                p.dacdo("/api/dac", {"aperto": v}, "Riavvio il DAC…")
            r.set_active(bool(p.dac and p.dac.get("aperto", False)))  # si accende quando il player ha detto di si'
        a.connect("response", chosen)
        a.present(d)
    keep.connect("notify::active", driver)
    b.connect("clicked", press)
    auto.connect("notify::active", lambda r, _: r.get_active() != p.dac["automatico"] and p.dacdo("/api/dac", {"automatico": r.get_active()}, "Si sblocca da solo" if r.get_active() else "Non si sblocca più da solo") if p.dac else None)
    c = p.connect("changed", show)
    d.connect("closed", lambda *_: p.disconnect(c))


def settings(win, page=None):
    conf, p = win.conf, win.p
    d = Adw.PreferencesDialog(title="Impostazioni", search_enabled=False, content_width=820, content_height=640)
    pages = {}
    for k, t, icon in (("gen", "Generale", "emblem-system-symbolic"), ("look", "Aspetto", "view-dual-symbolic"), ("oled", "Display", "video-display-symbolic"), ("mpd", "Server MPD", "network-server-symbolic"), ("app", "App", "help-about-symbolic")):
        pages[k] = Adw.PreferencesPage(title=t, icon_name=icon)
        d.add(pages[k])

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

    # --- generale ---
    g = group("gen", "Elenco dei brani")
    c = switch(g, "Centra il brano in esecuzione", "Quando apro In coda e quando cambia brano", conf["center"], put("center"))
    r = combo(g, "Se non è centrato, parti", "", ["Dall'ultimo punto", "Dall'inizio"], ["last", "top"], conf["queue_start"], put("queue_start"))
    c.bind_property("active", r, "sensitive", GObject.BindingFlags.SYNC_CREATE | GObject.BindingFlags.INVERT_BOOLEAN)
    g = group("gen", "Comandi")
    spin(g, "Avanti e indietro veloce", "Secondi per ogni pressione delle frecce ← →", 5, 60, 5, conf["seek"], put("seek"))
    g = group("gen", "Copertine")

    def wipe(r):
        a = Adw.AlertDialog(heading="Cancellare le copertine salvate?", body=f"{win.art.size()}. Verranno riscaricate man mano che servono.")
        a.add_response("no", "Annulla")
        a.add_response("si", "Cancella")
        a.set_response_appearance("si", Adw.ResponseAppearance.DESTRUCTIVE)
        a.set_default_response("no")
        a.set_close_response("no")
        a.connect("response", lambda _, x: x == "si" and (win.art.clear(), r.set_subtitle(win.art.size())))
        a.present(d)
    act(g, "Copertine salvate", win.art.size(), "Cancella", wipe)

    # --- visualizzazione ---
    g = group("look", "Vista all'avvio", "Si cambia al volo dal pulsante nella barra in basso, o con Ctrl+1, 2, 3, 4, 5")
    first = None
    for v, t in win.views:
        c = Gtk.CheckButton(active=conf["view"] == v, group=first, valign=Gtk.Align.CENTER)
        first = first or c
        c.connect("toggled", lambda c, v=v: c.get_active() and (conf.__setitem__("view", v), win.set_view(v)))
        r = Adw.ActionRow(title=t, activatable_widget=c)
        r.add_prefix(c)
        g.add(r)
    switch(g, "Testo nel pannello del brano", "Accanto all'elenco, sotto la copertina", conf["panel_text"], put("panel_text", win.refresh))
    g = group("look", "Copertine")
    c = switch(g, "Mostra le copertine", "", conf["covers"], put("covers", win.covers))
    r = combo(g, "Copertina a tutta finestra", "", ["Intera", "Riempie la finestra"], [True, False], conf["fit"], put("fit", win.full.queue_draw))
    c.bind_property("active", r, "sensitive", GObject.BindingFlags.SYNC_CREATE)
    g = group("look", "Spettro", "Lo calcola il player mentre lo guardi. Serve deezer-ponte 1.7, ma vale anche per la musica di MPD.")
    combo(g, "Dove", "Nella vista Spettro. Si cambia anche cliccando su copertina e spettro", [t for _, t in MODES], [k for k, _ in MODES], conf["sp_mode"], put("sp_mode", win.refresh))
    combo(g, "Stile", "Gli stessi del display", STYLES, list(range(len(STYLES))), conf["sp_type"], put("sp_type", win.refresh))
    combo(g, "Barre", "Non per gli stili VU", ["6", "16", "32"], [6, 16, 32], conf["sp_bars"], put("sp_bars", win.refresh))
    names = [*EFFECTS, *((k, t) for k, t, _ in TINTS)]
    combo(g, "Colore", "", [t for _, t in names], [k for k, _ in names], conf["sp_color"], put("sp_color", win.refresh))
    combo(g, "Aspetto", "", [t for _, t in LOOKS], [k for k, _ in LOOKS], conf["sp_look"], put("sp_look", win.refresh))
    combo(g, "Quadrante delle lancette", "", [t for _, t in DIALS], [k for k, _ in DIALS], conf["sp_dial"], put("sp_dial", win.refresh))
    combo(g, "Lampadina delle lancette", "", [t for _, t in LAMPS], [k for k, _ in LAMPS], conf["sp_lamp"], put("sp_lamp", win.refresh))
    combo(g, "Fondo della bobina", "", [t for _, t in BASES], [k for k, _ in BASES], conf["sp_base"], put("sp_base", win.refresh))
    spin(g, "Opacità sopra la copertina", "Per cento", 20, 100, 5, conf["sp_alpha"], put("sp_alpha", win.refresh))
    switch(g, "Spettro sotto la copertina", "Nel pannello accanto agli elenchi e nella vista del testo", conf["sp_panel"], put("sp_panel", win.refresh))
    g = group("look", "Testi")

    def words():
        win.lyrics.look()
        win.pan_lyrics.look()
        win.refresh()
    combo(g, "Grandezza", "", LETTERS, list(range(len(LETTERS))), conf["ly_size"], put("ly_size", words))
    combo(g, "Allineamento", "", ["A sinistra", "Al centro"], [False, True], conf["ly_center"], put("ly_center", words))
    g = group("look", "Deezer")
    combo(g, "Brani, album, playlist e artisti", "Si cambia anche dal pulsante in alto nelle pagine di Deezer", ["A icone", "A elenco"], [True, False], conf["dz_icons"], put("dz_icons", win.dz_views))
    g = group("look", "Voci nella barra laterale")
    for k, t, icon in win.all_sections[1:]:
        def show(on, k=k):
            conf["hide"] = [x for x in conf["hide"] if x != k] + ([] if on else [k])
            win.sections()
            if not on and win.section == k:
                win.go("coda")
        r = switch(g, t, "Compare solo se il ponte risponde" if k == "deezer" else "", k not in conf["hide"], show)
        r.add_prefix(Gtk.Image(icon_name=icon))
    g = group("look", "Colori")
    combo(g, "Tema", "", ["Come il sistema", "Chiaro", "Scuro"], ["system", "light", "dark"], conf["theme"], put("theme", win.app.theme))

    oled_page(win, d, pages["oled"], lambda title, text=None: group("oled", title, text), Adw)

    # --- server MPD ---
    g = group("mpd", "Player")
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

    if p.dac:
        dac_rows(win, d, group)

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
    r = Adw.EntryRow(title="Cartella delle radio", text=conf["radio"], show_apply_button=True)
    r.connect("apply", lambda r: (conf.__setitem__("radio", r.get_text().strip("/ ") or "RADIO"), win.kept.pop("radio", None), win.section == "radio" and win.go("radio", True)))
    g.add(r)

    # --- app ---
    info = group("app", "")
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
    if page:
        d.set_visible_page(pages[page])
    d.present(win)
    # nessuna voce gia' scelta: lo spazio premuto per la pausa cambierebbe un'impostazione
    GLib.idle_add(lambda: (d.set_focus(None), False)[1])
