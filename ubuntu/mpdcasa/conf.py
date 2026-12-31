"""Impostazioni, in ~/.config/mpd-casa/conf.json (leggibile solo dall'utente: puo' contenere la password di MPD)."""
import json
import os
import uuid

DIR = os.path.join(os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config"), "mpd-casa")
CACHE = os.path.join(os.environ.get("XDG_CACHE_HOME") or os.path.expanduser("~/.cache"), "mpd-casa")
FILE = os.path.join(DIR, "conf.json")
BASE = {"servers": [], "active": None, "theme": "system", "seek": 10, "covers": True, "covers_pre": "",  # copertine; tutte scaricate in anticipo
         "radio": "RADIO", "size": [1060, 720],
        "center": True, "queue_start": "last", "queue_at": 0.0,  # coda: centrata sul brano, o dall'ultimo punto ("last") o dall'inizio ("top")
        "view": "song", "fit": True, "hide_bar": False, "panel_text": False, "hide": [],
        "folder": "", "tree": 230, "dz_icons": True, "menu": "v",  # menu delle impostazioni di lato (v) o in alto (h), solo per questa app
        "sp_mode": "both", "sp_type": 1, "sp_bars": 32, "sp_color": "auto", "sp_alpha": 85, "sp_look": "led", "sp_dial": "light", "sp_lamp": "warm", "sp_base": "black", "sp_panel": False,
        "ly_size": 1, "ly_center": False}  # vista all'avvio, copertina intera o che riempie, testo nel pannello, voci spente; ultima cartella e larghezza dell'albero; Deezer a icone o a elenco; spettro: sotto o sopra la copertina, o da solo, stile, barre, colore, opacita' sopra la copertina, anche nel pannello; testi: grandezza, al centro


class Conf:
    def __init__(self):
        self.d = dict(BASE)
        try:
            with open(FILE, encoding="utf-8") as f:
                d = json.load(f)
            if d.get("ly_spec"):  # fino alla 1.17 pannello e vista del testo erano due voci con lo stesso nome
                d["sp_panel"] = True
            if d.get("covers_all"):  # nella 1.25 c'era solo tutto o niente
                d.setdefault("covers_pre", "small")
            self.d.update({k: v for k, v in d.items() if k in BASE and isinstance(v, type(BASE[k]) if BASE[k] is not None else (str, type(None)))})
        except (OSError, ValueError, AttributeError):
            pass

    def __getitem__(self, k):
        return self.d[k]

    def __setitem__(self, k, v):
        if self.d.get(k) != v:
            self.d[k] = v
            self.write()

    def write(self):
        os.makedirs(DIR, mode=0o700, exist_ok=True)
        with os.fdopen(os.open(FILE + ".tmp", os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w", encoding="utf-8") as f:
            json.dump(self.d, f, ensure_ascii=False, indent=1)
        os.replace(FILE + ".tmp", FILE)

    @property
    def server(self):
        l = self.d["servers"]
        return next((s for s in l if s["id"] == self.d["active"]), l[0] if l else None)

    def save(self, s):
        s = {"id": uuid.uuid4().hex[:8], "name": "", "host": "", "port": 6600, "password": "", "deezer": True, "dz_port": 6611, **s}
        l = self.d["servers"]
        self.d["servers"] = [s if x["id"] == s["id"] else x for x in l] if any(x["id"] == s["id"] for x in l) else l + [s]
        self.d["active"] = s["id"]
        self.write()

    def delete(self, ident):
        self.d["servers"] = [s for s in self.d["servers"] if s["id"] != ident]
        if self.d["active"] == ident:
            self.d["active"] = self.d["servers"][0]["id"] if self.d["servers"] else None
        self.write()


def label(s):
    return (s["name"] or s["host"]) if s else "nessun player"
