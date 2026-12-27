"""Richieste a deezer-ponte (API.md nel repo pleezer). Senza interfaccia."""
import http.client
import json
import socket
import urllib.parse
import urllib.request
from dataclasses import dataclass, field

from .mpd import Song, Status, num


class DzError(Exception):
    """Errore detto dal ponte: il testo si mostra cosi' com'e'."""


@dataclass(frozen=True)
class Item:
    type: str
    id: int
    title: str
    artist: str = ""
    album: str = ""
    cover: str | None = None
    secs: int = 0
    tracks: int | None = None
    available: bool = True
    mine: bool = False
    kind: str = ""  # album, single, ep, compile (dal catalogo)
    date: str = ""  # anno-mese-giorno di uscita


def item(j, tipo="track"):
    t = j.get("tracks")
    return Item(j.get("type") or tipo, int(j.get("id") or 0), j.get("title") or "", j.get("artist") or "", j.get("album") or "",
                j.get("cover") or None, int(num(j.get("duration"))), t if isinstance(t, int) else None, j.get("available") is not False, bool(j.get("mine")))


def song(t, index=-1, secs=0):
    """Brano dell'app per una voce di Deezer; in coda l'id e' la posizione ("d12")."""
    return Song(f"deezer:{t.type}/{t.id}", t.title, " · ".join(x for x in (t.artist, t.album) if x), f"d{index}" if index >= 0 else None,
                index, t.secs or secs, t.artist, t.album, t.cover)


@dataclass
class State:
    state: str = "offline"
    version: int | None = None
    status: Status = field(default_factory=Status)
    song: Song | None = None
    track: int | None = None
    audio: str | None = None
    resume: str | None = None
    reason: str | None = None
    flow: bool = False
    add_top: bool = False  # il ponte sa aggiungere in cima (dalla 1.6)

    @property
    def active(self):
        return self.state in ("playing", "paused", "loading")


def state(j):
    t, i, n = j.get("track"), int(num(j.get("index"))), int(num(j.get("length")))
    r = j.get("repeat") or "none"
    s = State(j.get("state") or "offline", j.get("version"), reason=j.get("reason"), flow=bool(j.get("flow")), add_top=bool(j.get("add_top")))
    s.status = Status({"playing": "play", "paused": "pause", "loading": "load"}.get(s.state, "stop"), None, num(j.get("elapsed")), num(j.get("duration")),
                      bool(j.get("shuffle")), r != "none", r == "one", i if n else -1, f"d{i}", n)
    if t:
        s.song = song(item(t), i, int(s.status.duration))
        s.track = int(t.get("id") or 0)
        rate, bits, kb = num(t.get("sample_rate")), t.get("bits"), t.get("bitrate")
        s.audio = " · ".join(x for x in ((t.get("codec") or "").upper(), f"{rate / 1000:.1f} kHz".replace(".", ",") if rate else "",
                                         f"{bits} bit" if bits else "", f"{int(kb)} kbit/s" if kb else "") if x) or None
    if j.get("resume"):
        s.resume = f"{j['resume'].get('title') or ''} · {int(num(j['resume'].get('index'))) + 1} di {n}"
    return s


CATALOG = "https://api.deezer.com"  # pubblico: non serve l'account, e il ponte non c'entra


def releases(artist):
    """Album, singoli ed EP di un artista, dal piu' recente. Chiamata bloccante."""
    url, r, seen = f"{CATALOG}/artist/{artist.id}/albums?limit=100", [], set()
    for _ in range(6):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "MPD Ubuntu"}), timeout=12) as f:
                j = json.load(f)
        except ValueError:
            raise OSError("risposta non valida") from None
        if "error" in j:
            raise DzError("Deezer: " + str(j["error"].get("message") or "errore"))
        for x in j.get("data") or []:
            d = x.get("release_date") or ""
            k = ((x.get("title") or "").lower(), d, x.get("record_type"))
            if k not in seen:  # la stessa uscita c'e' spesso due volte (versione esplicita e no)
                seen.add(k)
                r.append(Item("album", int(x["id"]), x.get("title") or "", artist.title, cover=x.get("cover_big") or None, kind=x.get("record_type") or "", date="" if d.startswith("0000") else d))
        url = j.get("next") or ""
        if not url.startswith(CATALOG):
            break
    return sorted(r, key=lambda i: i.date, reverse=True)


class Api:
    def __init__(self, host, port):
        self.host, self.port = host, port
        self.wait = None  # collegamento in attesa di un cambiamento

    def call(self, path, body=None, timeout=20, waiting=False):
        c = http.client.HTTPConnection(self.host, self.port, timeout=4)
        try:
            c.connect()
            c.sock.settimeout(timeout)
            if waiting:
                self.wait = c.sock
            c.request("GET" if body is None else "POST", "/api" + path, None if body is None else json.dumps(body),
                      {"Connection": "close", **({} if body is None else {"Content-Type": "application/json"})})
            r = c.getresponse()
            text = r.read()
            try:
                j = json.loads(text)
            except ValueError:
                raise (DzError(f"Deezer: errore {r.status}") if r.status >= 400 else OSError("risposta non valida")) from None
            if r.status >= 400 or j.get("ok") is False:
                raise DzError(j.get("error") or f"Deezer: errore {r.status}")
            return j
        except http.client.HTTPException as e:
            raise OSError(str(e) or "collegamento chiuso") from None
        finally:
            if waiting:
                self.wait = None
            c.close()

    def stop_waiting(self):
        s = self.wait
        if s:
            try:
                s.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass

    def status(self, version=None, wait=25):
        if version is None:
            return state(self.call("/status", timeout=6))
        return state(self.call(f"/status?version={version}&wait={wait}", timeout=wait + 10, waiting=True))

    def items(self, path):
        return [item(x) for x in self.call(path).get("items") or []]

    def search(self, q, tipo, limit=50):
        return self.items(f"/search?q={urllib.parse.quote(q, safe='')}&type={tipo}&limit={limit}")

    def queue(self):
        return [song(item(x), i) for i, x in enumerate(self.call("/queue").get("queue") or [])]

    def post(self, path, **body):
        return state(self.call(path, body))
