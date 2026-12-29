#!/bin/sh
# Crea MPD-Ubuntu.deb (vale per tutti i computer: e' Python). Uso: ubuntu/build.sh [cartella di uscita]
# A ogni modifica aumentare VERSIONE e NOME in mpdcasa/__init__.py: e' il numero che l'app confronta.
set -e
out=$(realpath "${1:-.}")
cd "$(dirname "$0")"
val() { sed -n "s/^$1 = \"\{0,1\}\([^\"]*\)\"\{0,1\}$/\1/p" mpdcasa/__init__.py; }
nome=$(val NOME); num=$(val VERSIONE); id=$(val APP_ID)
[ -n "$nome" ] && [ -n "$num" ]
d=$(mktemp -d); trap 'rm -rf "$d"' EXIT
s="$d/usr/share"
install -d "$d/DEBIAN" "$d/usr/bin" "$s/mpd-telecomando/mpdcasa" "$s/applications" "$s/icons/hicolor/scalable/apps" "$s/doc/mpd-telecomando"
install -m644 mpdcasa/*.py "$s/mpd-telecomando/mpdcasa/"
(cd icone && find . -name '*.svg' -exec install -Dm644 {} "$s/mpd-telecomando/icone/{}" \;)
install -m644 "icone/hicolor/scalable/apps/$id.svg" "$s/icons/hicolor/scalable/apps/"
install -m644 mpd-telecomando.desktop "$s/applications/$id.desktop"
install -m644 copyright "$s/doc/mpd-telecomando/"
cat > "$d/usr/bin/mpd-telecomando" <<'X'
#!/bin/sh
export PYTHONPATH=/usr/share/mpd-telecomando PYTHONDONTWRITEBYTECODE=1
exec /usr/bin/python3 -P -m mpdcasa "$@"
X
chmod 755 "$d/usr/bin/mpd-telecomando"
cat > "$d/DEBIAN/control" <<X
Package: mpd-telecomando
Version: $nome
Architecture: all
Maintainer: Davide <dmd79@users.noreply.github.com>
Installed-Size: $(du -sk "$d/usr" | cut -f1)
Depends: python3 (>= 3.11), python3-gi, gir1.2-gtk-4.0, gir1.2-adw-1 (>= 1.5), libgtk-4-1 (>= 4.14), librsvg2-common, pkexec | policykit-1
Section: sound
Priority: optional
Homepage: https://github.com/dmd79/casa-android
Description: telecomando per MPD (moOde) e Deezer
 Comanda il player di casa: coda, cartelle, playlist, radio, ricerca e volume,
 Deezer tramite deezer-ponte, testi sincronizzati e tasti multimediali.
X
dpkg-deb --root-owner-group -Zxz --build "$d" "$out/MPD-Ubuntu.deb" >/dev/null
echo "$num $nome" > "$out/mpd-ubuntu-versione.txt"
echo "MPD-Ubuntu.deb $nome ($num)"
