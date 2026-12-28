S=$1; python3 e2e/oled.py & python3 e2e/ctrl.py & sleep 1
curl -s -H 'Content-Type: application/json' -d '{"ids":[102,104,105]}' http://127.0.0.1:6611/api/play >/dev/null; avvia; xdotool key ctrl+q; sleep 2
k=0; while read -r l; do k=$((k+1)); python3 - $l <<'P'
import json,os,sys
f=os.path.expanduser('~/.config/mpd-casa/conf.json'); d=json.load(open(f)); d.update(view='spec',sp_mode='both',sp_type=14,sp_color='auto')
for a in sys.argv[1:]:
    q,v=a.split('=')
    d[q]=int(v) if v.isdigit() else v
json.dump(d,open(f,'w'))
P
avvia; [ $k = 1 ] && { xdotool mousemove 530 450; sleep .3; xdotool click 3; sleep 1.5; }
[ $k = 5 ] && for i in $(seq 40); do xdotool mousemove $((420+i%8*25)) $((130+i%12*35)) click 3; sleep .$((i%5+1)); xdotool key Escape; sleep .$((i%4)); done
sleep 1; import -window root $S/$k.png; echo "$k cpu $(ps -o %cpu= -C python3 | sort -n | tail -1) errori $(grep -ciE 'trace|error|critical|segm' shots/log.txt) finestra $(xdotool search --name MPD | wc -l)"; grep -iE 'trace|error|critical' shots/log.txt | head -3; xdotool key Escape; sleep .5; xdotool key ctrl+q; sleep 2; done <<'L'
sp_type=14
sp_type=13 sp_lamp=blue sp_base=dial
sp_type=10 sp_dial=dark sp_lamp=green sp_base=brass
sp_type=11 sp_lamp=off
sp_type=14
L
