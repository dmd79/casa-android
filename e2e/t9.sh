S=$1; python3 e2e/oled.py & python3 e2e/ctrl.py & sleep 1; F=~/.config/mpd-casa/conf.json
curl -s -H 'Content-Type: application/json' -d '{"ids":[102,104,105]}' http://127.0.0.1:6611/api/play >/dev/null; avvia; xdotool key ctrl+q; sleep 2
k=0; while read -r l; do k=$((k+1)); python3 - $l <<'P'
import json,os,sys
f=os.path.expanduser('~/.config/mpd-casa/conf.json'); d=json.load(open(f)); d.update(view='spec',sp_mode='both',sp_type=1,sp_color='auto',sp_look='led')
for a in sys.argv[1:]:
    q,v=a.split('=')
    d[q]=int(v) if v.isdigit() else {'true':True,'false':False}.get(v,v)
json.dump(d,open(f,'w'))
P
avvia; [ $k = 5 ] && { xdotool mousemove 530 450; sleep .3; xdotool click 3; sleep 1.5; }; [ $k = 6 ] && { xdotool mousemove 760 330; sleep .3; xdotool mousedown 1; sleep 1.2; xdotool mouseup 1; sleep 1.5; }; import -window root $S/$k.png; echo "$k $(ps -o %cpu= -C python3 | sort -n | tail -1) $(grep -ciE 'trace|error|critical' shots/log.txt)"; grep -iE 'trace|error|critical' shots/log.txt | head -3; xdotool key Escape; sleep .5; xdotool key ctrl+q; sleep 2; done <<'L'
sp_look=led
sp_look=round sp_color=rainbow sp_bars=16
sp_look=vfd
sp_type=14 sp_dial=light
sp_color=flow
view=text ly_spec=true ly_center=true
L
