"""Impostazioni e scelta del player."""
import socket
import threading
from concurrent.futures import ThreadPoolExecutor

from gi.repository import Adw, GLib, Gtk

from . import NOME, VERSIONE
from .conf import label as name_of
from .deezer import Api, DzError
from .mpd import Mpd, MpdError, status
from .player import address, why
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


def settings(win):
    conf, p = win.conf, win.p
    d = Adw.PreferencesDialog(title="Impostazioni", search_enabled=False)
    page = Adw.PreferencesPage()
    d.add(page)

    g = Adw.PreferencesGroup(title="Player")
    g.set_header_suffix(button("list-add-symbolic", "Aggiungi player", lambda: edit_player(win, None, fill)))
    page.add(g)
    rows = []

    def fill():
        for r in rows:
            g.remove(r)
        rows.clear()
        first = None
        for s in conf["servers"]:
            on = conf.server["id"] == s["id"]
            r = Adw.ActionRow(title=E(name_of(s)), subtitle=E(f"{s['host']}:{s['port']}" + (f" · {p.info}" if on and p.info else " · collegato" if on else "")))
            c = Gtk.CheckButton(active=on, group=first, valign=Gtk.Align.CENTER)
            first = first or c
            c.connect("toggled", lambda c, s=s: c.get_active() and conf["active"] != s["id"] and (conf.__setitem__("active", s["id"]), p.start(), GLib.timeout_add(900, lambda: (fill(), False)[1])))
            r.add_prefix(c)
            r.set_activatable_widget(c)
            r.add_suffix(button("document-edit-symbolic", "Modifica", lambda s=s: edit_player(win, s, fill)))
            g.add(r)
            rows.append(r)
    fill()

    outs = Adw.PreferencesGroup(title="Uscite audio", visible=False)

    def show_outs(l, err):
        cur = {}
        for k, v in l or []:
            if k == "outputid":
                cur = {"id": v}
            cur[k] = v
            if k == "outputenabled":
                r = Adw.SwitchRow(title=E(cur.get("outputname", "?")), active=v == "1")
                r.connect("notify::active", lambda r, _, i=cur["id"]: p.do(lambda m, on=r.get_active(): m.cmd("enableoutput" if on else "disableoutput", i)))
                outs.add(r)
                outs.set_visible(True)
    if p.ready:
        p.fetch(lambda m: m.cmd("outputs"), show_outs)

    look = Adw.PreferencesGroup(title="Aspetto e comandi")
    page.add(look)
    themes = ["system", "light", "dark"]
    r = Adw.ComboRow(title="Tema", model=Gtk.StringList.new(["Come il sistema", "Chiaro", "Scuro"]), selected=themes.index(conf["theme"]) if conf["theme"] in themes else 0)
    r.connect("notify::selected", lambda r, _: (conf.__setitem__("theme", themes[r.get_selected()]), win.app.theme()))
    look.add(r)
    r = Adw.SpinRow.new_with_range(5, 60, 5)
    r.set_title("Avanti e indietro veloce")
    r.set_subtitle("Secondi per ogni pressione delle frecce ← →")
    r.set_value(conf["seek"])
    r.connect("notify::value", lambda r, _: conf.__setitem__("seek", int(r.get_value())))
    look.add(r)

    mus = Adw.PreferencesGroup(title="Musica")
    page.add(mus)
    r = Adw.SwitchRow(title="Copertine", active=conf["covers"])
    r.connect("notify::active", lambda r, _: conf.__setitem__("covers", r.get_active()))
    mus.add(r)
    r = Adw.ActionRow(title="Copertine salvate", subtitle=win.art.size())
    b = Gtk.Button(label="Svuota", valign=Gtk.Align.CENTER)
    b.connect("clicked", lambda *_, r=r: (win.art.clear(), r.set_subtitle(win.art.size())))
    r.add_suffix(b)
    mus.add(r)
    r = Adw.EntryRow(title="Cartella delle radio", text=conf["radio"], show_apply_button=True)
    r.connect("apply", lambda r: (conf.__setitem__("radio", r.get_text().strip("/ ") or "RADIO"), win.kept.pop("radio", None), win.section == "radio" and win.go("radio", True)))
    mus.add(r)
    r = Adw.ActionRow(title="Archivio di MPD", subtitle=f"{p.stats.get('songs', '?')} brani · {p.stats.get('albums', '?')} album · MPD {p.stats.get('version', '?')}")
    b = Gtk.Button(label="Aggiorna", valign=Gtk.Align.CENTER)
    b.connect("clicked", lambda *_: (p.do(lambda m: m.cmd("update")), win.toast("MPD rilegge le cartelle")))
    r.add_suffix(b)
    mus.add(r)

    page.add(outs)

    info = Adw.PreferencesGroup(title="App")
    page.add(info)
    ver = Adw.ActionRow(title=f"MPD per Ubuntu {NOME}", subtitle="")
    b = Gtk.Button(label="Cerca aggiornamenti", valign=Gtk.Align.CENTER)

    def checked(r):
        ver.set_subtitle("GitHub non risponde" if not r else f"C'è la versione {r[1] or r[0]}" if r[0] > VERSIONE else "È l'ultima versione")
        if r and r[0] > VERSIONE:
            b.set_label("Scarica")
    b.connect("clicked", lambda *_: win.app.download() if win.app.new else (ver.set_subtitle("Controllo…"), win.app.check(checked)))
    ver.add_suffix(b)
    info.add(ver)
    if p.log:
        x = Adw.ExpanderRow(title="Registro Deezer", subtitle="Ultime volte che il ponte non ha risposto")
        for t in p.log:
            x.add_row(Adw.ActionRow(title=E(t)))
        info.add(x)
    d.present(win)
    # nessuna voce gia' scelta: lo spazio premuto per la pausa cambierebbe un'impostazione
    GLib.idle_add(lambda: (d.set_focus(None), False)[1])
