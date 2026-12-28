mkdir -p /tmp/t/music/RADIO /tmp/t/pl; cd /tmp/t
ffmpeg -v error -y -f lavfi -i "gradients=s=900x900:c0=0x993C1D:c1=0x3C3489:n=2" -frames:v 1 cover.jpg
for i in $(seq 1 60); do ffmpeg -v error -y -f lavfi -i "sine=frequency=$((i*20+200)):duration=242" -ac 1 -b:a 32k -metadata title="Brano di prova numero $i" -metadata artist="Artista" -metadata album="Album" music/b$(printf %02d $i).mp3; done
ffmpeg -v error -y -i music/b01.mp3 -i cover.jpg -map 0:a -map 1:v -c copy -disposition:v attached_pic -metadata title="Un titolo molto lungo per vedere come scorre" music/a.mp3
ffmpeg -v error -y -f lavfi -i "sine=frequency=300:duration=355" -ac 1 -b:a 32k -metadata title="Bohemian Rhapsody - Remastered 2011" -metadata artist="Queen" -metadata album="A Night at the Opera" music/vero.mp3
for n in "Radio Uno" "Radio Due"; do printf '[playlist]\nNumberOfEntries=1\nFile1=http://127.0.0.1:9/x\nTitle1=%s\nLength1=-1\nVersion=2\n' "$n" > "music/RADIO/$n.pls"; done
printf 'b02.mp3\nb03.mp3\n' > "pl/Mia lista.m3u"; printf 'b04.mp3\n' > "pl/Altra lista.m3u"
D="music/NAS/100% + album #1"; mkdir -p "$D/CD 2"; for i in 05 06 07; do cp music/b$i.mp3 "$D/"; done; cp music/b08.mp3 "$D/CD 2/"
cat > mpd.conf <<E
music_directory "/tmp/t/music"
playlist_directory "/tmp/t/pl"
db_file "/tmp/t/db"
log_file "/tmp/t/log"
bind_to_address "0.0.0.0"
port "6600"
audio_output {
 type "null"
 name "Uscita prova"
 mixer_type "software"
}
E
mpd mpd.conf; sleep 1; mpc update --wait; mpc add a.mp3; for i in $(seq -w 1 60); do mpc add b$i.mp3; done; mpc volume 42; mpc play 1; mpc
for i in 0 1 2 3 4 5 6 7; do ffmpeg -v error -y -f lavfi -i "color=c=0x$(printf '%02x%02x%02x' $((40+i*25)) $((200-i*20)) $((90+i*15))):s=500x500" -frames:v 1 /tmp/t/c$i.png; done
cd - >/dev/null
# client Deezer senza Android, contro il ponte finto
M=https://repo.maven.apache.org/maven2; curl -sSfLo /tmp/j.jar $M/org/json/json/20240303/json-20240303.jar; curl -sSfLo /tmp/c.jar $M/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.8.1/kotlinx-coroutines-core-jvm-1.8.1.jar
sed 's/6611),R/6612),R/' e2e/ponte.py > /tmp/p2.py; nohup python3 /tmp/p2.py 127.0.0.1 >/tmp/p2.log 2>&1 &
kotlinc -cp /tmp/j.jar:/tmp/c.jar mpd/src/main/java/me/synology/davidevinavil/mpd/DzApi.kt e2e/D.kt -include-runtime -d /tmp/d.jar 2>&1 | grep -i error
mkdir -p shots; java -cp /tmp/d.jar:/tmp/j.jar:/tmp/c.jar DKt | tee shots/client.txt; pkill -f /tmp/p2.py
nohup python3 e2e/ponte.py 10.0.2.2 >/tmp/ponte.log 2>&1 &
sleep 1; curl -s http://127.0.0.1:6611/api/status
# passaggio dal telefono: prova del Mux, poi il lato telefono per l'orologio simulato
kotlinc mpdphone/src/main/java/me/synology/davidevinavil/mpd/Mux.kt e2e/M.kt -include-runtime -d /tmp/m.jar 2>&1 | grep -i error
java -cp /tmp/m.jar MKt prova | tee shots/mux.txt
nohup java -cp /tmp/m.jar MKt >/tmp/peer.log 2>&1 &
sleep 1
