"""Protocollo MPD, lettura delle risposte e sequenze di comandi. Senza interfaccia."""
import re
import socket
import threading
from dataclasses import dataclass


class MpdError(Exception):
    """Risposta ACK: il comando e' arrivato ma e' stato rifiutato (il collegamento resta buono)."""

    def __init__(self, code, text):
        super().__init__(text)
        self.code = code


ACK = re.compile(r"ACK \[(\d+)@\d+\] \{[^}]*\} ?(.*)")


def quote(cmd):
    cmd = [str(c) for c in cmd]
    if any("\n" in c or "\r" in c for c in cmd):
        raise ValueError("a capo non ammesso")
    return cmd[0] + "".join(' "' + c.replace("\\", "\\\\").replace('"', '\\"') + '"' for c in cmd[1:])


class Mpd:
    """Un collegamento a MPD; una richiesta per volta."""

    def __init__(self, host, port, password="", connect=5, read=8):
        self.lock = threading.Lock()
        self.sock = socket.create_connection((host, port), connect)
        try:
            self.sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            self.f = self.sock.makefile("rb")
            hi = self._line()
            if not hi.startswith("OK MPD"):
                raise OSError("non è un MPD")
            self.version = hi[6:].strip()
            if password:
                self.cmd("password", password)
            self.sock.settimeout(read)
        except BaseException:
            self.close()
            raise

    def close(self):
        # shutdown sblocca anche chi sta aspettando una risposta (idle)
        for f in (lambda: self.sock.shutdown(socket.SHUT_RDWR), self.sock.close):
            try:
                f()
            except OSError:
                pass

    def _line(self):
        b = self.f.readline(65536)
        if not b.endswith(b"\n"):
            raise OSError("collegamento chiuso")
        return b[:-1].decode("utf-8", "replace")

    @staticmethod
    def _fail(line):
        m = ACK.match(line)
        raise MpdError(int(m[1]) if m else -1, (m[2] if m else "") or line)

    @staticmethod
    def _pair(line):
        k, s, v = line.partition(": ")
        return (k, v) if s else (line.rstrip(":"), "")

    def _send(self, text):
        self.sock.sendall((text + "\n").encode())

    def cmd(self, *c):
        with self.lock:
            self._send(quote(c))
            r = []
            while True:
                line = self._line()
                if line == "OK":
                    return r
                if line.startswith("ACK "):
                    self._fail(line)
                r.append(self._pair(line))

    def batch(self, cmds):
        """Piu' comandi in un colpo solo; una lista di risposte per ciascuno."""
        if not cmds:
            return []
        with self.lock:
            self._send("command_list_ok_begin\n" + "\n".join(quote(c) for c in cmds) + "\ncommand_list_end")
            tutte, r = [], []
            while True:
                line = self._line()
                if line == "OK":
                    return tutte
                if line == "list_OK":
                    tutte.append(r)
                    r = []
                elif line.startswith("ACK "):
                    self._fail(line)
                else:
                    r.append(self._pair(line))

    def picture(self, kind, uri, limit=8 << 20):
        """Immagine a pezzi ("albumart" = file nella cartella, "readpicture" = dentro il brano)."""
        with self.lock:
            o = bytearray()
            while True:
                self._send(quote([kind, uri, len(o)]))
                size = n = 0
                while True:
                    line = self._line()
                    if line == "OK":
                        return None
                    if line.startswith("ACK "):
                        if line.startswith(("ACK [50@", "ACK [5@")):
                            return None
                        self._fail(line)
                    k, v = self._pair(line)
                    if k == "size":
                        size = int(v)
                    if k == "binary":
                        n = int(v)
                        break
                if size > limit or n > limit:
                    raise OSError("immagine troppo grande")
                b = self.f.read(n)
                if len(b) < n:
                    raise OSError("collegamento chiuso")
                o += b
                self._line()
                end = self._line()
                if end != "OK":
                    self._fail(end)
                if n == 0 or len(o) >= size:
                    return bytes(o) or None


def num(v, base=0.0):
    try:
        return float(v)
    except (TypeError, ValueError):
        return base


@dataclass
class Status:
    state: str = "stop"  # play, pause, load (Deezer carica il brano), stop
    volume: int | None = None
    elapsed: float = 0.0
    duration: float = 0.0
    random: bool = False
    repeat: bool = False
    single: bool = False
    pos: int = -1
    song_id: str | None = None
    length: int = 0
    next: int = -1
    consume: bool = False
    oneshot: bool = False  # si ferma da solo dopo questo brano
    xfade: int = 0

    @property
    def going(self):
        return self.state in ("play", "load")


@dataclass(frozen=True)
class Song:
    file: str
    title: str
    sub: str = ""
    id: str | None = None
    pos: int = -1
    secs: int = 0
    artist: str = ""
    album: str = ""
    cover: str | None = None  # indirizzo dell'immagine (Deezer)

    @property
    def stream(self):
        return "://" in self.file


@dataclass(frozen=True)
class Entry:
    """Cartella, playlist o radio: nome da mostrare e percorso."""
    name: str
    path: str


def status(p):
    m = dict(p)
    el, _, du = m.get("time", "").partition(":")
    vol = int(num(m.get("volume"), -1))
    return Status(m.get("state", "stop"), vol if vol >= 0 else None, num(m.get("elapsed", el)), num(m.get("duration", du)),
                  m.get("random") == "1", m.get("repeat") == "1", m.get("single") == "1",
                  int(num(m.get("song"), -1)), m.get("songid"), int(num(m.get("playlistlength"))),
                  int(num(m.get("nextsong"), -1)), m.get("consume", "0") != "0", m.get("single") == "oneshot", int(num(m.get("xfade"))))


def songs(p):
    r, cur = [], {}
    for k, v in list(p) + [("file", None)]:
        if k in ("file", "directory", "playlist"):
            if cur.get("file"):
                r.append(_song(cur))
            cur = {}
            if k != "file" or v is None:
                continue
        if k in cur:
            if k in ("Artist", "AlbumArtist"):
                cur[k] += ", " + v
        else:
            cur[k] = v
    return r


def _song(m):
    f, name = m["file"], m.get("Name")
    title = (m.get("Title") or "").strip() or name or (f.split("://", 1)[1] if "://" in f else f.rsplit("/", 1)[-1].rsplit(".", 1)[0])
    artist = m.get("Artist") or m.get("AlbumArtist") or ""
    second = m.get("Album") or (name if name and name != title else "")
    return Song(f, title, " · ".join(x for x in (artist, second) if x and x.strip()), m.get("Id"), int(num(m.get("Pos"), -1)),
                int(num(m.get("duration") or m.get("Time"))), artist, m.get("Album", ""))


def _sorted(l):
    return sorted(l, key=lambda e: e.name.lower())


def dirs(p):
    return _sorted(Entry(v.rsplit("/", 1)[-1], v) for k, v in p if k == "directory")


def playlists(p):
    return _sorted(Entry(re.sub(r"\.(pls|m3u8?)$", "", v.rsplit("/", 1)[-1]), v) for k, v in p if k == "playlist")


# --- sequenze di comandi ----------------------------------------------------

REPLACE, END, START = "replace", "end", "start"


def toggle(s, stream):
    if s.state == "pause":
        return [["pause", "0"]]
    if s.state != "play":
        return [["play"]]
    # una radio in pausa riprenderebbe da vecchi dati: si ferma e poi si ricollega
    return [["stop"]] if stream else [["pause", "1"]]


def repeat(s):
    """Ripetizione: no, coda, brano, no."""
    if not s.repeat:
        return [["repeat", "1"], ["single", "0"]]
    if not s.single:
        return [["single", "1"]]
    return [["repeat", "0"], ["single", "0"]]


def put(m, how, add, start=0):
    """
    Mette musica nella coda e dice quante voci sono entrate. Si aggiunge sempre
    prima in fondo: se qualcosa non riesce, la coda resta com'era.
    """
    old = status(m.cmd("status")).length
    try:
        add()
    except MpdError:
        n = status(m.cmd("status")).length
        if n > old:
            m.cmd("delete", f"{old}:{n}")
        raise
    now = status(m.cmd("status")).length
    if now <= old:
        raise MpdError(0, "elenco vuoto")
    if how == REPLACE:
        m.batch(([["delete", f"0:{old}"]] if old else []) + [["play", max(0, min(start, now - old - 1))]])
    elif how == START and old:
        m.cmd("move", f"{old}:{now}", 0)
    return now - old


def put_folder(m, path, how):
    return put(m, how, lambda: m.cmd("add", path))


def put_playlist(m, path, how):
    return put(m, how, lambda: m.cmd("load", path))


def put_songs(m, files, how, start=0):
    def add():
        for i in range(0, len(files), 200):
            m.batch([["add", f] for f in files[i:i + 200]])
    return put(m, how, add, start)
