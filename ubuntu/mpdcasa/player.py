"""
Motore dell'app: collegamento a MPD e al ponte Deezer, stato di chi suona, comandi.
La rete sta sempre fuori dal filo della finestra; i segnali arrivano nel filo della finestra.
"""
import http.client
import json
import queue as q
import socket
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

from gi.repository import GLib, GObject

from . import mpd
from .conf import label
from .deezer import Api, DzError, State
from .mpd import Mpd, MpdError, Status
from .purebit import PbError, chiama

OFF = "Disconnesso"
_direct = urllib.request.build_opener(urllib.request.ProxyHandler({}))  # il player e' in casa: niente proxy


def why(e, s=None):
    h = s["host"] if s else "player"
    if isinstance(e, MpdError):
        return "password errata" if e.code == 3 else "serve la password" if e.code == 4 else str(e)
    if isinstance(e, DzError):
        return str(e)
    if isinstance(e, socket.gaierror):
        return f"nome non trovato: {h}"
    if isinstance(e, TimeoutError):
        return f"{h}: nessuna risposta"
    if isinstance(e, ConnectionError) or getattr(e, "errno", None) in (101, 113):
        return f"{h} non raggiungibile"
    return str(e)[:100] or "errore di rete"


def address(host):
    """IPv4 se c'e' (il ponte ascolta solo li'); si trova una volta per collegamento."""
    l = socket.getaddrinfo(host, None, type=socket.SOCK_STREAM)
    return next((a for a in l if a[0] == socket.AF_INET), l[0])[4][0]


class Session:
    """Un collegamento al player: comandi, attesa delle novita', Deezer. Se cade una parte, cade tutto e si ricomincia."""

    def __init__(self, server):
        self.server = server
        ip = address(server["host"])
        self.ip = ip
        self.dead = threading.Event()
        self.lots = None  # tante copertine insieme (pure-bit 0.4.32): None = da provare
        self.ready = None  # copertine da pure-bit: None = da provare
        self.m = self.b = None
        self.api = Api(ip, server["dz_port"]) if server["deezer"] else None
        try:
            self.m = Mpd(ip, server["port"], server["password"])
            self.b = Mpd(ip, server["port"], server["password"], read=None)
        except BaseException:
            self.close()
            raise

    def cover(self, uri, small):
        """La copertina gia' preparata da pure-bit; None se il player non e' pure-bit o non ce l'ha: allora si chiede a MPD."""
        if self.ready is False:
            return None
        h = f"[{self.ip}]" if ":" in self.ip else self.ip
        try:
            with _direct.open(f"http://{h}/api/copertina?" + urllib.parse.urlencode({"u": uri, **({"p": 1} if small else {})}), timeout=20 if self.ready else 4) as r:
                self.ready = r.headers.get("Server", "").startswith("pure-bit")
                return r.read(12 << 20) if self.ready and r.headers.get_content_maintype() == "image" else None
        except urllib.error.HTTPError as e:
            self.ready = (e.headers.get("Server") or "").startswith("pure-bit")
            e.close()
        except (OSError, http.client.HTTPException):
            self.ready = self.ready or False
        return None

    def covers(self, voci):
        """Tante copertine piccole in una richiesta: "u:brano" o "d:cartella". Per ognuna l'immagine, b"" se non c'e', None se non e' ancora pronta.

        None al posto dell'elenco se il player non lo sa fare."""
        if self.lots is False:
            return None
        h = f"[{self.ip}]" if ":" in self.ip else self.ip
        q = urllib.request.Request(f"http://{h}/api/miniature", json.dumps({"v": voci, "p": 1}).encode(), {"Content-Type": "application/json"})
        try:
            with _direct.open(q, timeout=20 if self.lots else 4) as r:
                if not r.headers.get("Server", "").startswith("pure-bit"):
                    self.lots = False
                    return None
                b = r.read(48 << 20)
        except urllib.error.HTTPError as e:
            e.close()
            self.lots = False
            return None
        except (OSError, http.client.HTTPException) as e:
            if self.lots:
                raise OSError(str(e)) from e
            self.lots = False
            return None
        l, i = [], 0
        for _ in voci:
            n = int.from_bytes(b[i:i + 4], "big", signed=True)
            i += 4
            l.append(None if n < 0 else b[i:i + n])
            i += max(0, n)
        if i != len(b):
            raise OSError("risposta incompleta")
        self.lots = True
        return l

    def web(self, path, body=None, wait=20):
        """Comandi e stato della pagina web di pure-bit (porta 80)."""
        return chiama(self.ip, path, body, wait)

    def alive(self):
        """Il player c'e' ancora? Prima di dare la colpa a Deezer o allo spettro."""
        if self.dead.is_set():
            return False
        try:
            Mpd(self.ip, self.server["port"], self.server["password"], connect=3, read=3).close()
            return True
        except MpdError:
            return True
        except OSError:
            self.close()
            return False

    def extra(self, read=30):
        return Mpd(self.ip, self.server["port"], self.server["password"], read=read)

    def close(self):
        self.dead.set()
        for m in (self.m, self.b):
            if m:
                m.close()
        if self.api:
            self.api.stop_waiting()


class Player(GObject.Object):
    __gsignals__ = {
        "changed": (GObject.SignalFlags.RUN_LAST, None, ()),   # stato, brano, collegamento
        "queue": (GObject.SignalFlags.RUN_LAST, None, ()),     # coda da rileggere
        "note": (GObject.SignalFlags.RUN_LAST, None, (str,)),  # avviso da mostrare
    }

    def __init__(self, conf):
        super().__init__()
        self.conf = conf
        self.lock = threading.RLock()
        self.s = None
        self.info, self.failed = "collegamento…", False
        self.cause = ""  # perche' non si e' collegati: solo nelle impostazioni
        self.m_status, self.m_song, self.m_at, self.m_audio = Status(), None, 0.0, None
        self.m_err = None
        self.stats = {}
        self.dz, self.dz_at = None, 0.0  # None = il ponte non risponde: la sezione non si mostra
        self.dac = None  # stato del DAC, solo con pure-bit
        self.again_of = {}  # musica e radio da riprendere, da pure-bit 0.4.25
        self.log = []
        self.jobs = q.Queue()
        self.again = threading.Event()
        self.turn = 0
        self.vol = None
        self._shown = None
        threading.Thread(target=self._work, daemon=True).start()

    # --- stato di chi suona ---

    @property
    def deezer(self):
        return bool(self.dz and self.dz.active)

    @property
    def status(self):
        return self.dz.status if self.deezer else self.m_status

    @property
    def song(self):
        return self.dz.song if self.deezer else self.m_song

    @property
    def audio(self):
        if self.deezer:
            return self.dz.audio
        p = (self.m_audio or "").split(":")
        if self.m_status.state == "stop" or len(p) < 3:
            return None
        return " · ".join(x for x in (f"{mpd.num(p[0]) / 1000:.1f} kHz".replace(".", ",") if mpd.num(p[0]) else "", "float" if p[1] == "f" else f"{p[1]} bit") if x)

    @property
    def ready(self):
        return self.info is None

    def now(self):
        st, at = self.status, self.dz_at if self.deezer else self.m_at
        t = st.elapsed + (time.monotonic() - at if st.state == "play" else 0)
        return min(t, st.duration) if st.duration > 0 else t

    @property
    def off(self):
        return self.info == OFF

    def blame(self, s, text):
        """Il motivo da mostrare: se il player non c'e' piu' e' uno solo."""
        return text if s and s.alive() else OFF

    def emit_later(self, name, *a):
        GLib.idle_add(lambda: (self.emit(name, *a), False)[1])

    def say(self, text):
        self.emit_later("note", text)

    # --- collegamento ---

    def start(self):
        """(Ri)comincia da capo: avvio, player cambiato, rete tornata."""
        with self.lock:
            self.turn += 1
            turn, s, self.s = self.turn, self.s, None
            self.dz, self.m_status, self.m_song = None, Status(), None
            self.info, self.failed = "collegamento…", False
        if s:
            s.close()
        self.again.set()
        self.emit_later("changed")
        threading.Thread(target=self._loop, args=(turn,), daemon=True).start()

    def retry(self):
        if self.failed:
            self.again.set()

    def _loop(self, turn):
        wait = 1
        while turn == self.turn:
            server, s = self.conf.server, None
            if not server:
                self.info, self.failed = "nessun player", True
                self.emit_later("changed")
                return
            self.again.clear()
            try:
                s = Session(server)
                self._read(s)
                self.stats = dict(s.m.cmd("stats"), version=s.m.version)
                if s.api:  # breve: se il ponte manca non si aspetta
                    try:
                        self._apply(s.api.status(), True)
                    except (OSError, DzError):
                        pass
                with self.lock:
                    if turn != self.turn:
                        return
                    self.s, self.info, self.failed, wait = s, None, False, 0.2
                self.emit_later("changed")
                self.emit_later("queue")
                for f in (self._ping, self._dac, *([self._deezer] if s.api else [])):
                    threading.Thread(target=f, args=(s,), daemon=True).start()
                self._idle(s)
            except (OSError, MpdError, ValueError) as e:
                if turn == self.turn:
                    if isinstance(e, MpdError):  # risponde ma rifiuta: password
                        self.info, self.failed = why(e, server), True
                    elif s and wait == 0.2:  # era collegato, e' caduto adesso: si riprova subito
                        self.info, self.failed = "collegamento…", False
                    else:
                        self.cause, self.info, self.failed = why(e, server), OFF, True
            finally:
                if s:
                    s.close()
                with self.lock:
                    if self.s is s:
                        self.s = None
                    if turn == self.turn:
                        self.dz = self.dac = None
                        self.again_of = {}
            if turn != self.turn:
                return
            self.emit_later("changed")
            self.again.wait(wait)
            wait = min(max(wait * 2, 1), 10)

    def _read(self, s):
        a, b = s.m.batch([["status"], ["currentsong"]])
        with self.lock:
            self.m_status, self.m_at, self.m_audio = mpd.status(a), time.monotonic(), dict(a).get("audio")
            l = mpd.songs(b)
            self.m_song = l[0] if l else None
            err, old, self.m_err = dict(a).get("error"), self.m_err, dict(a).get("error")
        if err and err != old:  # es. una radio che non risponde
            self.say("MPD: " + err[:140])
        self.emit_later("changed")

    def _idle(self, s):
        while True:
            ch = [v for k, v in s.b.cmd("idle", "player", "mixer", "playlist", "options", "output") if k == "changed"]
            self._read(s)
            if "playlist" in ch or "output" in ch:
                self.emit_later("queue")

    def _ping(self, s):
        """Si accorge se la rete e' caduta senza avvisare, e tiene aperto il collegamento dei comandi."""
        try:
            while not s.dead.wait(20):
                s.m.cmd("ping")
        except (OSError, MpdError):
            pass
        s.close()

    def _dac(self, s):
        """Stato del DAC, se il player e' pure-bit dalla 0.4.16; con gli altri si smette subito."""
        n, riprende = 0, True
        while not s.dead.is_set():
            try:
                d = json.loads(s.web("/api/dac", wait=8))
                if not isinstance(d, dict) or "blocchi" not in d:
                    return
                n = 1
            except (PbError, ValueError):
                return
            except OSError:
                if not n:
                    return
                d = None
            if s.dead.is_set():
                return
            if d:
                old, self.dac = (self.dac, self.again_of), d
                if riprende:
                    try:
                        r = json.loads(s.web("/api/riprendi", wait=8))
                        self.again_of = r if isinstance(r, dict) else {}
                    except (PbError, ValueError):
                        riprende = False  # pure-bit prima della 0.4.25
                    except OSError:
                        pass
                if old != (d, self.again_of):
                    self.emit_later("changed")
            s.dead.wait(1 if d and d["stato"] == "sblocco" else 4)

    def to_resume(self, what):
        """Titolo da riprendere ("musica" o "radio"), se non e' gia' quello che suona."""
        x, s = self.again_of.get(what), self.m_song
        if not x or not self.deezer and self.m_status.state in ("play", "pause") and s and s.stream == (what == "radio"):
            return None
        return x["t"]

    def dacdo(self, path, body, done):
        """Comando alla pagina di pure-bit."""
        def job():
            s = self._wait()
            try:
                s.web(path, body)
                d = json.loads(s.web("/api/dac")) if path == "/api/dac" else None
            except PbError as e:
                raise DzError(str(e)) from None
            if d:
                self.dac = d
                self.emit_later("changed")
            self.say(done)
        self.jobs.put(job)

    # --- Deezer ---

    def _deezer(self, s):
        v, fails = self.dz.version if self.dz else None, 0
        while not s.dead.is_set():
            t = time.monotonic()
            try:
                d = s.api.status(v)
                if s.dead.is_set():
                    return
                self._apply(d, True)
                fails = 0
                if d.version is None:
                    s.dead.wait(5)
                elif d.version == v and time.monotonic() - t < 1:
                    s.dead.wait(1)
                v = d.version
            except (OSError, DzError) as e:
                if s.dead.is_set():
                    return
                v, fails = None, fails + 1
                self.log = [time.strftime("%d/%m %H:%M:%S  ") + why(e, s.server)] + self.log[:11]
                if fails >= 2 and self.dz:
                    self.dz = None
                    if s.alive():  # se no lo dice gia' "Disconnesso"
                        self.say("Deezer non risponde: " + why(e, s.server))
                    self.emit_later("changed")
                    self.emit_later("queue")
                s.dead.wait(min(2 ** fails, 15))

    def _apply(self, d, latest):
        """latest = viene dall'attesa; la risposta a un comando non deve coprire uno stato piu' nuovo."""
        with self.lock:
            old = self.dz
            if not latest and old and old.version is not None and d.version is not None and d.version < old.version:
                return
            self.dz, self.dz_at = d, time.monotonic()
        o = old or State()
        if o.active != d.active or (o.status.length, o.status.random, o.flow) != (d.status.length, d.status.random, d.flow) or d.active and o.status.pos == d.status.pos and o.track != d.track:
            self.emit_later("queue")
        if o.active and d.state == "stopped" and d.reason:
            self.say(d.reason)
        self.emit_later("changed")

    # --- lavori ---

    def _work(self):
        while True:
            f = self.jobs.get()
            try:
                f()
            except (MpdError, DzError) as e:
                self.say(why(e))
            except OSError:
                s = self.s
                self.say(self.blame(s, "comando non riuscito"))
                if s:
                    s.close()
            except Exception as e:  # un comando sbagliato non deve fermare gli altri
                self.say(f"errore: {e}")

    def _wait(self):
        """Appena aperta l'app si aspetta di sapere chi suona."""
        for _ in range(60):
            if self.s or self.failed:
                break
            time.sleep(0.1)
        s = self.s
        if not s:
            raise MpdError(0, self.info or OFF)
        return s

    def do(self, f):
        """Comando per MPD: f(m)."""
        def job():
            s = self._wait()
            f(s.m)
            self._read(s)
        self.jobs.put(job)

    def dzdo(self, f, done=None):
        """Comando per Deezer: f(api) torna lo stato nuovo."""
        def job():
            s = self._wait()
            if not s.api or not self.dz:
                raise DzError("Deezer non risponde")
            try:
                d = f(s.api)
            except OSError as e:
                raise DzError(self.blame(s, "Deezer non risponde: " + why(e, s.server))) from None
            if isinstance(d, State):
                self._apply(d, False)
            if done:
                self.say(done)
        self.jobs.put(job)

    def ctl(self, dz, m):
        """Comando a chi sta suonando: prima lo si chiede al ponte, se no un "avanti" potrebbe finire al player sbagliato."""
        def job():
            s = self._wait()
            if s.api and self.dz:
                try:
                    self._apply(s.api.status(), False)
                except (OSError, DzError):
                    pass
            if self.deezer:
                self._apply(dz(s.api), False)
            else:
                s.m.batch(m())
                self._read(s)
        self.jobs.put(job)

    def fetch(self, f, done):
        """Letture lunghe, su un collegamento a parte: done(risultato, errore) nella finestra."""
        def run():
            r = err = s = None
            try:
                s = self._wait()
                m = s.extra()
                try:
                    r = f(m)
                finally:
                    m.close()
            except (OSError, MpdError, ValueError) as e:
                err = self.blame(s, why(e, self.conf.server)) if isinstance(e, OSError) else why(e, self.conf.server)
            GLib.idle_add(lambda: (done(r, err), False)[1])
        threading.Thread(target=run, daemon=True).start()

    def background(self, f, done):
        """Letture da internet che non passano dal player."""
        def run():
            r = err = None
            try:
                r = f()
            except DzError as e:
                err = str(e)
            except (OSError, ValueError, KeyError):
                err = "Internet non risponde"
            GLib.idle_add(lambda: (done(r, err), False)[1])
        threading.Thread(target=run, daemon=True).start()

    def dzfetch(self, f, done):
        def run():
            r = err = None
            try:
                s = self._wait()
                if not s.api:
                    raise DzError("Deezer non risponde")
                r = f(s.api)
            except DzError as e:
                err = str(e)
            except (OSError, MpdError):
                err = "Deezer non risponde"
            GLib.idle_add(lambda: (done(r, err), False)[1])
        threading.Thread(target=run, daemon=True).start()

    # --- comandi ---

    @staticmethod
    def _c(cmd, **p):
        return lambda a: a.post("/command", cmd=cmd, **p)

    def toggle(self):
        self.ctl(self._c("toggle"), lambda: mpd.toggle(self.m_status, bool(self.m_song and self.m_song.stream)))

    def next(self):
        self.ctl(self._c("next"), lambda: [["next"]])

    def prev(self):
        self.ctl(self._c("previous"), lambda: [["previous"]])

    def stop(self):
        self.ctl(self._c("stop"), lambda: [["stop"]])

    def random(self):
        self.ctl(lambda a: a.post("/command", cmd="shuffle", on=not self.dz.status.random), lambda: [["random", "0" if self.m_status.random else "1"]])

    def repeat(self):
        def dz(a):
            s = self.dz.status
            return a.post("/command", cmd="repeat", mode="all" if not s.repeat else "one" if not s.single else "none")
        self.ctl(dz, lambda: mpd.repeat(self.m_status))

    def seek(self, t):
        i = self.status.song_id
        if not i:
            return
        if i.startswith("d"):
            self.dzdo(self._c("seek", seconds=int(t)))
        else:
            self.do(lambda m: m.cmd("seekid", i, f"{t:.1f}"))

    def seek_by(self, d):
        st = self.status
        if st.duration > 0:
            self.seek(max(0.0, min(self.now() + d, max(0.0, st.duration - 2))))

    def play_id(self, i):
        if i.startswith("d"):
            self.dzdo(self._c("jump", index=int(i[1:])))
        else:
            self.do(lambda m: m.cmd("playid", i))

    def volume(self, v):
        """Trascinando il cursore arrivano molti valori: si manda solo l'ultimo."""
        first, self.vol = self.vol is None, int(v)
        if first:
            def go(m):
                v, self.vol = self.vol, None
                m.cmd("setvol", v)
            self.do(go)

    def put(self, name, how, f):
        """Mette musica nella coda di MPD e avvisa: f(m, how) dice quante voci sono entrate."""
        def go(m):
            n = f(m, how)
            quanti = "1 brano" if n == 1 else f"{n} brani"
            self.say(f"{name}: in riproduzione" if how == mpd.REPLACE else f"{quanti} in coda" if how == mpd.END else f"{quanti} all'inizio")
        self.do(go)

    def queue_list(self, done):
        if self.deezer:
            self.dzfetch(lambda a: a.queue(), done)
        else:
            self.fetch(lambda m: mpd.songs(m.cmd("playlistinfo")), done)

    # Deezer
    def dz_play(self, i, shuffle=False):
        b = {"type": i.type, "shuffle": shuffle, **({} if i.type in ("flow", "favorites") else {"id": i.id})}
        self.dzdo(lambda a: a.post("/play", **b), f"{i.title}: in riproduzione")

    def dz_from(self, l, t):
        """I brani di un elenco, partendo da quello scelto; al massimo 2000, quelli non disponibili si saltano."""
        ok = [x for x in l if x.available]
        i = ok.index(t) if t in ok else 0
        da = 0 if len(ok) <= 2000 else max(0, min(i - 200, len(ok) - 2000))
        self.dzdo(lambda a: a.post("/play", ids=[x.id for x in ok[da:da + 2000]], index=i - da), f"{t.title}: in riproduzione")

    def dz_mix(self, ident, title):
        self.dzdo(lambda a: a.post("/play", type="mix", id=ident), f"Mix da {title}")

    def dz_add(self, i, top=False):
        self.dzdo(lambda a: a.post("/add", type=i.type, **({} if i.type == "favorites" else {"id": i.id}), **({"top": True} if top else {})), f"{i.title}: aggiunto {'sopra' if top else 'sotto'}")

    def dz_resume(self):
        self.dzdo(self._c("resume"), "Deezer: riprende")

    def dz_to_playlist(self, p, track, after):
        """after() alla fine, anche dopo un errore: il brano puo' esserci gia', o essere entrato senza che arrivasse la risposta."""
        def go(a):
            try:
                a.call("/playlist/add", {"playlist": p.id, "track": track})
            finally:
                GLib.idle_add(lambda: (after(), False)[1])
                GLib.timeout_add(5000, lambda: (after(), False)[1])  # il catalogo di Deezer si aggiorna con un po' di ritardo
        self.dzdo(go, f"aggiunto a {p.title}")

    @property
    def name(self):
        return label(self.conf.server)
