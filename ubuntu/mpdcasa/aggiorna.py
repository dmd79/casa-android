"""Aggiornamento dell'app: scarica il pacchetto, lo controlla e lo fa installare al sistema.

La password la chiede Ubuntu (pkexec): l'app non la vede.
"""
import os
import shutil
import subprocess
import tempfile
import urllib.request

RELEASE = "https://github.com/dmd79/casa-android/releases/latest/download/"
PACCHETTO = "mpd-telecomando"
ENV = {**os.environ, "LC_ALL": "C"}


class Fallito(Exception):
    pass


def puo():
    """Vero se il sistema sa installare un pacchetto chiedendo la password."""
    return bool(shutil.which("pkexec") and os.path.exists("/usr/bin/apt-get"))


def versione(timeout=15):
    """(numero, nome) dell'ultima pubblicata; None se non risponde."""
    try:
        with urllib.request.urlopen(RELEASE + "mpd-ubuntu-versione.txt", timeout=timeout) as r:
            n, _, name = r.read(200).decode().strip().partition(" ")
            return int(n), name
    except (OSError, ValueError):
        return None


def scarica(cartella, passo):
    """Scarica il pacchetto; passo(percentuale) mentre arriva."""
    f = os.path.join(cartella, "MPD-Ubuntu.deb")
    try:
        with urllib.request.urlopen(RELEASE + "MPD-Ubuntu.deb", timeout=20) as r, open(f, "wb") as o:
            tot, n = int(r.headers.get("Content-Length") or 0), 0
            while b := r.read(65536):
                o.write(b)
                n += len(b)
                if tot:
                    passo(n * 100 // tot)
    except (OSError, ValueError) as e:
        raise Fallito("Scaricamento non riuscito: controlla Internet e riprova") from e
    if tot and n != tot:
        raise Fallito("Lo scaricamento si è interrotto: riprova")
    return f


def controlla(f, attuale):
    """Dev'essere proprio questa app, intera e piu' nuova. Torna la versione."""
    r = subprocess.run(["dpkg-deb", "-f", f, "Package", "Version"], capture_output=True, text=True, env=ENV, check=False)
    d = dict(x.split(": ", 1) for x in r.stdout.splitlines() if ": " in x)
    if r.returncode or d.get("Package") != PACCHETTO or subprocess.run(["dpkg-deb", "-c", f], capture_output=True, env=ENV, check=False).returncode:
        raise Fallito("Il file scaricato non è valido: riprova")
    if subprocess.run(["dpkg", "--compare-versions", d["Version"], "gt", attuale], env=ENV, check=False).returncode:
        raise Fallito("GitHub ha ancora la versione che hai già: riprova tra qualche minuto")
    return d["Version"]


def installa(f):
    """Vero se installato, falso se la password non e' stata data."""
    r = subprocess.run(["pkexec", "/usr/bin/apt-get", "install", "-y", "-q", "--no-remove", "-o", "DPkg::Lock::Timeout=60", f],
                       stdin=subprocess.DEVNULL, capture_output=True, text=True, env=ENV, check=False)
    if r.returncode == 126:
        return False
    if r.returncode:
        t = [x for x in (r.stderr + r.stdout).splitlines() if x.startswith("E:")]
        if any("lock" in x for x in t):
            raise Fallito("Ubuntu sta installando altro: riprova tra poco")
        raise Fallito("Installazione non riuscita: " + (t[-1][3:] if t else "password errata o sistema senza permessi" if r.returncode == 127 else f"errore {r.returncode}"))
    return True


def tutto(attuale, dice):
    """dice(testo) racconta a che punto e'. Vero se la versione nuova e' installata."""
    d = tempfile.mkdtemp(prefix="mpd-telecomando-")
    try:
        os.chmod(d, 0o755)  # apt legge il file con un altro utente
        ultimo = [-1]

        def passo(p):
            if p != ultimo[0]:
                ultimo[0] = p
                dice(f"Scarico… {p}%")
        dice("Scarico…")
        f = scarica(d, passo)
        os.chmod(f, 0o644)
        v = controlla(f, attuale)
        dice(f"Installo la {v}: scrivi la password nella finestra di Ubuntu")
        return installa(f)
    finally:
        shutil.rmtree(d, ignore_errors=True)


def riapri():
    """Riapre l'app appena questa si e' chiusa."""
    subprocess.Popen(["/bin/sh", "-c", 'while kill -0 "$1" 2>/dev/null; do sleep 0.2; done; exec /usr/bin/mpd-telecomando', "sh", str(os.getpid())],
                     stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
