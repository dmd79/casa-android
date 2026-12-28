g() { sleep 1; import -window root $1; }
c() { xdotool mousemove $1 $2; sleep .2; xdotool click ${3:-1}; sleep 1.5; }
Q() { curl -s http://127.0.0.1:6611/api/queue | python3 -c "import json,sys;j=json.load(sys.stdin);print(j['state'],'in corso',(j['track'] or {}).get('id'),'posto',j['index'],[t['id'] for t in j['queue']])"; }
S=$1; curl -s -H 'Content-Type: application/json' -d '{"ids":[130,131,132],"index":1}' http://127.0.0.1:6611/api/play >/dev/null
avvia; Q; c 80 112; c 450 28; xdotool type queen; sleep 2; c 585 72; c 290 180; sleep 2; c 470 72; sleep 6; g $S/1.png; c 580 72; sleep 6; g $S/2.png; c 290 180 3; g $S/3.png; xdotool key Escape; sleep 1; c 606 28; g $S/4.png; c 315 72; c 290 130 3; g $S/5.png; xdotool key Escape; sleep 1; xdotool key ctrl+1; sleep 1; g $S/6.png; Q
PYTHONPATH=/usr/share/mpd-telecomando python3 - <<'P'
import gi
from mpdcasa.deezer import releases, Item
for n,i in (("Queen",412),("altro",11)):
    l=releases(Item("artist",i,n)); print(n,len(l),"album",sum(x.kind=="album" for x in l),[(x.title[:30],x.kind,x.date) for x in l[:5]], {x.kind for x in l})
try: print(releases(Item("artist",999999999999,"x")))
except Exception as e: print("inesistente:",type(e).__name__,e)
P
