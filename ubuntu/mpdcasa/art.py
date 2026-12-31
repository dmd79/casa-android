"""Copertine: da MPD (cartella o brano) e da Deezer (internet), salvate in ~/.cache/mpd-casa."""
import hashlib
import json
import os
import shutil
import threading
import time
import urllib.request
from collections import OrderedDict

from gi.repository import Gdk, GdkPixbuf, Gio, GLib

from . import mpd
from .conf import CACHE
from .mpd import MpdError
from .purebit import PbError, mila

SMALL, BIG = 176, 900
LOTTO = 24


class Art:
    def __init__(self, player, conf):
        self.p, self.conf = player, conf
        self.mem = OrderedDict()
        self.none, self.asked = set(), {}
        self.todo, self.slow = [], []  # slow = quelle da chiedere a MPD, una alla volta
        self.cv = threading.Condition()
        self.ahead, self.count, self.go = "", None, threading.Event()  # a che punto e' lo scaricamento di tutte
        for f in (self._fast, self._fast, self._fast, self._mpd, self._ahead, self._web, self._web, self._web):
            threading.Thread(target=f, daemon=True).start()

    @staticmethod
    def key(song):
        """La copertina vale per tutto l'album: indirizzo dell'immagine, o cartella e album (in una cartella ce ne possono essere tanti)."""
        if song is None or song.stream and not song.cover:
            return None
        return song.cover or (None if song.file.startswith("deezer:") else "dir:" + (song.file.rsplit("/", 1)[0] if "/" in song.file else song.file) + ("\0" + song.album if song.album else ""))

    def path(self, k, big):
        s = "" if k.startswith("http") else (self.conf.server or {}).get("id", "")
        return os.path.join(CACHE, hashlib.sha1(f"{s}|{k}".encode()).hexdigest() + ("_b.jpg" if big else "_s.jpg"))

    def want(self, k, src, big, done):
        """done(texture) subito se c'e' gia', se no quando arriva; src = brano, o None per una cartella."""
        if not k or not self.conf["covers"]:
            return
        t = self.mem.get((k, big))
        if t:
            self.mem.move_to_end((k, big))
            done(t)
            return
        with self.cv:
            if k in self.none:
                return
            if (k, big) in self.asked:
                self.asked[k, big].append(done)
                # chiesta di nuovo: e' a schermo adesso, passa davanti
                for x in self.todo:
                    if x[0] == k and x[2] == big:
                        self.todo.remove(x)
                        self.todo.append(x)
                        break
                return
            self.asked[k, big] = [done]
            self.todo.append((k, src, big))
            self.cv.notify_all()

    def _take(self, web):
        with self.cv:
            while True:
                for i in range(len(self.todo) - 1, -1, -1):
                    if self.todo[i][0].startswith("http") == web:
                        return self.todo.pop(i)
                self.cv.wait()

    def _slow(self, x):
        with self.cv:
            self.slow.append(x)
            self.cv.notify_all()

    def _fast(self):
        """Prima il disco, poi pure-bit, che ne manda tante insieme; quello che resta tocca a _mpd."""
        while True:
            lotto = [self._take(False)]
            time.sleep(0.01)  # le righe compaiono insieme: si chiedono insieme
            with self.cv:
                for i in range(len(self.todo) - 1, -1, -1):
                    if len(lotto) == LOTTO:
                        break
                    if not self.todo[i][0].startswith("http"):
                        lotto.append(self.todo.pop(i))
            s, l = self.p.s, []
            for x in lotto:
                k, src, big = x
                if pix := self._disk(k, big):
                    self._done(k, big, pix)
                elif not big:
                    l.append(x)
                elif s and src and (d := s.cover(src, False)) and (pix := self._save(k, d, True)):
                    self._done(k, big, pix)
                else:
                    self._slow(x)
            if not l:
                continue
            try:
                r = s.covers([f"u:{src}" if src else f"d:{k[4:]}" for k, src, _ in l]) if s else None
            except OSError:  # rete: si riprova la prossima volta che compare
                for k, _, big in l:
                    self._done(k, big, None)
                continue
            for x, d in zip(l, r or [None] * len(l)):
                if d == b"":
                    self._done(x[0], False, None, True)
                elif d and (pix := self._save(x[0], d, False, True)):
                    self._done(x[0], False, pix)
                else:
                    self._slow(x)

    def _done(self, k, big, pix, missing=False):
        def go():
            with self.cv:
                l = self.asked.pop((k, big), [])
                if missing:
                    self.none.add(k)
            if pix:
                t = Gdk.Texture.new_for_pixbuf(pix)
                self.mem[k, big] = t
                while len(self.mem) > 400:
                    self.mem.popitem(last=False)
                for f in l:
                    f(t)
            return False
        GLib.idle_add(go)

    def _disk(self, k, big):
        try:
            return GdkPixbuf.Pixbuf.new_from_file(self.path(k, big))
        except GLib.Error:
            return None

    def _save(self, k, data, big, small=False):
        r = None
        try:
            os.makedirs(CACHE, exist_ok=True)
            pix = GdkPixbuf.Pixbuf.new_from_stream(Gio.MemoryInputStream.new_from_bytes(GLib.Bytes.new(data)), None)
            for b, px in ((False, SMALL),) if small else ((False, SMALL), (True, BIG)):
                z = px / min(pix.get_width(), pix.get_height())
                x = pix.scale_simple(max(1, round(pix.get_width() * z)), max(1, round(pix.get_height() * z)), GdkPixbuf.InterpType.BILINEAR) if z < 1 else pix
                if x.get_has_alpha():
                    x = x.composite_color_simple(x.get_width(), x.get_height(), GdkPixbuf.InterpType.NEAREST, 255, 64, 0xFFFFFFFF, 0xFFFFFFFF)
                f = self.path(k, b)
                tmp = f"{f}.{threading.get_ident()}"
                x.savev(tmp, "jpeg", ["quality"], ["88"])
                os.replace(tmp, f)
                if b == big:
                    r = x
        except (GLib.Error, OSError):
            pass
        return r

    def _web(self):
        while True:
            k, _, big = self._take(True)
            pix = self._disk(k, big)
            if not pix:
                try:
                    with urllib.request.urlopen(k, timeout=15) as r:
                        pix = self._save(k, r.read(12 << 20), big)
                except (OSError, ValueError):
                    pass
            self._done(k, big, pix)

    def _mpd(self):
        m = s = None
        while True:
            with self.cv:
                while not self.slow:
                    self.cv.wait()
                k, src, big = self.slow.pop()
            pix, missing = self._disk(k, big), False
            if not pix:
                try:
                    if s is None or s is not self.p.s:
                        if m:
                            m.close()
                        m, s = None, self.p.s
                        if s:
                            m = s.extra()
                            try:
                                m.cmd("binarylimit", 1 << 20)
                            except MpdError:
                                pass
                    if m:
                        src = src or self._first(m, k[4:])
                        modi = ("readpicture", "albumart") if "\0" in k else ("albumart", "readpicture")
                        ready = s.cover(src, not big) if src else None
                        data = ready or (m.picture(modi[0], src) or m.picture(modi[1], src)) if src else None
                        pix = self._save(k, data, big, ready and not big) if data else None
                        missing = not pix
                except MpdError:
                    missing = True
                except OSError:  # rete: si riprova la prossima volta che compare
                    if m:
                        m.close()
                    m = s = None
            self._done(k, big, pix, missing)

    def _ahead(self):
        """Tutte le copertine della libreria, se scelto: solo da pure-bit, che le ha gia' pronte."""
        while True:
            pausa = 300
            with self.cv:
                self.none.clear()  # nel frattempo possono essere arrivate
            s = self.p.s
            if not self.conf["covers_pre"] or not self.conf["covers"]:
                self.ahead = ""
            elif not s or self.p.dac is None:
                self.ahead, pausa = "Aspetto il player" if not s else "Serve pure-bit 0.4.26 sul player", 10
            else:
                try:
                    self._all(s)
                except PbError:
                    self.ahead = "Serve pure-bit 0.4.26 sul player"
                except (OSError, ValueError, KeyError, TypeError):
                    self.ahead, pausa = "Interrotto: riprovo tra poco", 20
            self.go.wait(pausa)
            self.go.clear()

    def _all(self, s):
        l = json.loads(s.web("/api/copertine", wait=60))["copertine"]
        f = os.path.join(CACHE, "tutte-" + hashlib.sha1((self.conf.server or {}).get("id", "").encode()).hexdigest()[:12] + ".json")
        try:
            with open(f, encoding="utf-8") as x:
                have = json.load(x)
        except (OSError, ValueError):
            have = {}
        n = perse = 0
        pronte = {}  # arrivate a gruppi
        manca = [x["u"] for x in l if have.get(x["u"]) != x["v"] or not all(os.path.exists(self.path("dir:" + k, False)) for k in x["k"])] if self.conf["covers_pre"] != "all" else []

        def presa(u, grandi):
            if not grandi and s.lots is not False and u not in pronte:
                pronte.clear()
                i = manca.index(u) if u in manca else 0
                voci = manca[i:i + LOTTO]
                del manca[:i + LOTTO]
                pronte.update(zip(voci, s.covers([f"u:{x}" for x in voci]) or []) if voci else [])
            return pronte.pop(u, None) or s.cover(u, not grandi)

        def note():
            os.makedirs(CACHE, exist_ok=True)
            with open(f + ".nuovo", "w", encoding="utf-8") as x:
                json.dump(have, x)
            os.replace(f + ".nuovo", f)
        for i, x in enumerate(l):
            self.count = (i - perse, len(l))
            if not self.conf["covers_pre"] or not self.conf["covers"] or s is not self.p.s:
                break
            keys = ["dir:" + k for k in x["k"]]
            grandi = self.conf["covers_pre"] == "all"
            for k in keys[1:]:  # le cartelle usano solo la miniatura; la 1.25 salvava anche la grande
                if os.path.exists(p := self.path(k, True)):
                    os.unlink(p)
            if have.get(x["u"]) != x["v"] or not all(os.path.exists(self.path(k, False)) for k in keys) or grandi and not os.path.exists(self.path(keys[0], True)):
                self.ahead = f"Scarico: {i} di {len(l)}"
                data = presa(x["u"], grandi)
                if not data or not self._save(keys[0], data, False, not grandi):
                    if s.dead.is_set():
                        raise OSError
                    perse += 1
                    continue
                for k in keys[1:]:
                    shutil.copyfile(self.path(keys[0], False), self.path(k, False) + ".c")
                    os.replace(self.path(k, False) + ".c", self.path(k, False))
                with self.cv:
                    self.none.difference_update(keys)
                have[x["u"]] = x["v"]
                n += 1
                if not n % 50:
                    note()
                time.sleep(0.005)
        else:
            self.count = (len(l) - perse, len(l))
            self.ahead = "Tutte pronte" + (f", {perse} non riuscite" if perse else "")
        if n:
            note()

    def _first(self, m, path, depth=0):
        r = m.cmd("lsinfo", path)
        for x in mpd.songs(r):
            if not x.stream:
                return x.file
        if depth < 2:
            for d in mpd.dirs(r)[:3]:
                if f := self._first(m, d.path, depth + 1):
                    return f
        return None

    def forget(self):
        """Player cambiato: le cartelle con lo stesso nome possono avere altre copertine."""
        with self.cv:
            self.none.clear()
        self.mem.clear()

    def size(self):
        """Quante e quanto occupano. Possono essere migliaia di file: si chiama fuori dal ciclo della finestra."""
        n = grandi = byte = 0
        try:
            for e in os.scandir(CACHE):
                if e.name.endswith(".jpg"):
                    n += e.name.endswith("_s.jpg")
                    grandi += e.name.endswith("_b.jpg")
                    try:
                        byte += e.stat().st_size
                    except OSError:
                        pass
        except OSError:
            pass
        m = byte / 1048576
        peso = (f"{m:.1f} MB" if m < 10 else f"{m:.0f} MB" if m < 1000 else f"{m / 1024:.1f} GB").replace(".0 ", " ").replace(".", ",")
        if self.conf["covers_pre"] and self.count:  # la stessa copertina serve all'album e alla sua cartella: contano gli album
            quante = f"{mila(self.count[0])} di {mila(self.count[1])} album"
        else:
            quante = f"{mila(n)} {'immagine' if n == 1 else 'immagini'}"
        return quante + (f", {mila(grandi)} anche grandi" if grandi else "") + f" · {peso}"

    def clear(self):
        try:
            for e in os.scandir(CACHE):
                if "_s.jpg" in e.name or "_b.jpg" in e.name or e.name.startswith("tutte-"):
                    os.unlink(e.path)
        except OSError:
            pass
        self.count = None
        self.forget()
