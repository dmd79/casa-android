"""Copertine: da MPD (cartella o brano) e da Deezer (internet), salvate in ~/.cache/mpd-casa."""
import hashlib
import os
import threading
import urllib.request
from collections import OrderedDict

from gi.repository import Gdk, GdkPixbuf, Gio, GLib

from . import mpd
from .conf import CACHE
from .mpd import MpdError

SMALL, BIG = 176, 900


class Art:
    def __init__(self, player, conf):
        self.p, self.conf = player, conf
        self.mem = OrderedDict()
        self.none, self.asked = set(), {}
        self.todo = []
        self.cv = threading.Condition()
        for f in (self._mpd, self._web, self._web, self._web):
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
            k, src, big = self._take(False)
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
        try:
            l = [e for e in os.scandir(CACHE) if e.name.endswith(".jpg")]
            n = sum(e.name.endswith('_s.jpg') for e in l)
            return f"{n} {'copertina' if n == 1 else 'copertine'} · {sum(e.stat().st_size for e in l) / 1048576:.1f} MB".replace(".", ",")
        except OSError:
            return "vuota"

    def clear(self):
        try:
            for e in os.scandir(CACHE):
                if "_s.jpg" in e.name or "_b.jpg" in e.name:
                    os.unlink(e.path)
        except OSError:
            pass
        self.forget()
