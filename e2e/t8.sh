S=$1; python3 e2e/oled.py & python3 e2e/ctrl.py & sleep 1; g() { sleep 1; import -window root $S/$1.png; }; k() { xdotool key $1; sleep ${2:-2}; }; c() { xdotool mousemove $1 $2; sleep .4; xdotool click 1; sleep 1.5; }
ls -l /tmp/t/*.png; curl -s -o /dev/null -w 'copertina %{http_code} %{size_download}\n' http://127.0.0.1:6611/cover/1.png
curl -s -H 'Content-Type: application/json' -d '{"ids":[102,104,105]}' http://127.0.0.1:6611/api/play >/dev/null; avvia; k ctrl+comma 3; c 530 68; sleep 3; g 3; c 600 501; g 4; k Escape; k Escape; k ctrl+q
F=~/.config/mpd-casa/conf.json; for m in only both over; do python3 -c "
import json; f='$F'; d=json.load(open(f)); d.update(view='spec',sp_mode='$m'); json.dump(d,open(f,'w'))"; avvia; g $m; k ctrl+q; done; cat shots/log.txt
