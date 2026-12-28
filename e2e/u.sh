set -x; export DEBIAN_FRONTEND=noninteractive
apt-get update -q >/dev/null; apt-get install -yq xvfb bubblewrap xdotool imagemagick dbus-x11 dbus mpd mpc ffmpeg curl git libglib2.0-bin procps fonts-ubuntu yaru-theme-icon >/dev/null 2>&1
sh ubuntu/build.sh /tmp; apt-get install -yq /tmp/MPD-Ubuntu.deb 2>&1 | tail -5; dpkg -l | grep -E "libadwaita|libgtk-4-1|python3-gi " ; python3 --version
bash e2e/mpd.sh > /dev/null 2>&1; (python3 e2e/ponte.py 127.0.0.1 >/dev/null 2>&1 &) ; sleep 1; mkdir -p shots
export DISPLAY=:77 GSK_RENDERER=cairo; (Xvfb :77 -screen 0 1060x720x24 >/dev/null 2>&1 &); sleep 1; eval $(dbus-launch --sh-syntax)
mkdir -p ~/.config/mpd-casa; echo '{"servers":[{"id":"a1","name":"Salotto","host":"127.0.0.1","port":6600,"password":"","deezer":true,"dz_port":6611}],"active":"a1"}' > ~/.config/mpd-casa/conf.json
avvia() { (mpd-telecomando > shots/log.txt 2>&1 &) ; sleep 8; }
. e2e/t10.sh shots; cat shots/log.txt
