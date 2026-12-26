"""Testi: da Deezer (tramite il ponte) e da lrclib.net, a cui si mandano solo titolo, artista, album e durata."""
import json
import re
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass, field

from . import NOME
from .deezer import DzError
from .mpd import num

BASE = "https://lrclib.net/api"
TIME = re.compile(r"\[(\d+):(\d+)(?:[.:](\d+))?\]")


@dataclass
class Found:
    lines: list = field(default_factory=list)  # (millisecondi, verso); vuoto = senza tempi
    plain: str = ""
    source: str = ""


def lrc(text):
    r = []
    for row in text.splitlines():
        v = TIME.sub("", row).strip()
        for m in TIME.finditer(row):
            r.append(((int(m[1]) * 60 + int(m[2])) * 1000 + int((m[3] or "0").ljust(3, "0")[:3]), v))
    return sorted(r, key=lambda x: x[0])


def at(lines, secs):
    """Verso in corso; -1 prima del primo."""
    ms, r = secs * 1000 + 150, -1
    for i, (t, _) in enumerate(lines):
        if t > ms:
            break
        r = i
    return r


def guess(rows, secs, duration):
    return -1 if duration <= 0 or not rows else max(0, min(rows - 1, int(rows * secs / duration)))


def plain_title(t):
    """Titolo senza le aggiunte dei dischi: "(feat. X)", "- 2011 Remaster"."""
    return re.sub(r"\s+-\s+.*$", "", re.sub(r"\s*[(\[][^)\]]*[)\]]", "", t)).strip() or t


def _get(path, **q):
    u = f"{BASE}{path}?" + urllib.parse.urlencode({k: v for k, v in q.items() if v})
    try:
        with urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": f"MPD Ubuntu {NOME} (https://github.com/dmd79/casa-android)"}), timeout=12) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise OSError(f"errore {e.code}") from None
    except ValueError:
        raise OSError("risposta non valida") from None


def _found(j):
    if j.get("instrumental"):
        return Found([], "brano strumentale", "lrclib.net")
    lines, plain = lrc(j.get("syncedLyrics") or ""), j.get("plainLyrics") or ""
    if not lines and not plain.strip():
        return None
    return Found(lines, plain if plain.strip() else "\n".join(v for _, v in lines), "lrclib.net")


def web(song, secs):
    title, artist = song.title, song.artist.split(", ")[0]
    if not artist.strip() and " - " in title:  # le radio mandano "Artista - Titolo"
        artist, title = title.split(" - ", 1)
    if not artist.strip() or not title.strip():
        return None
    plain = None
    if secs > 0 and (j := _get("/get", track_name=title, artist_name=artist, album_name=song.album, duration=int(secs))):
        if plain := _found(j):
            if plain.lines:
                return plain
    for t in dict.fromkeys((title, plain_title(title))):
        l = [x for x in _get("/search", track_name=t, artist_name=artist) or [] if not secs or abs(num(x.get("duration")) - secs) <= 6]
        for j in sorted(l, key=lambda x: (not x.get("syncedLyrics"), abs(num(x.get("duration")) - secs))):
            if f := _found(j):
                if f.lines:
                    return f
                plain = plain or f
                break
    return plain


_kept = {}


def find(song, secs, api):
    """Chiamata bloccante. None = nessuno ha il testo; OSError = rete assente."""
    key = (song.file, song.title)
    if key in _kept:
        return _kept[key]
    dz = None
    if song.file.startswith("deezer:") and api:
        try:
            j = api.call("/lyrics/" + song.file.rsplit("/", 1)[1])
            dz = Found([(int(v["ms"]), v.get("text") or "") for v in j.get("lines") or []], j.get("text") or "", "Deezer")
        except (DzError, OSError):
            pass
    r = dz
    if not (dz and dz.lines):
        try:
            w = web(song, 0 if song.stream else secs)
        except OSError:
            if dz is None:
                raise
            return dz
        r = w if w and (w.lines or not dz) else dz
    if len(_kept) > 50:
        _kept.clear()
    _kept[key] = r
    return r
