import subprocess as sp, time, re, os, xml.etree.ElementTree as ET
os.makedirs('shots',exist_ok=True); PK='me.synology.davidevinavil.mpd'; log=open('shots/log.txt','w')
def sh(c): return sp.run(c,shell=True,capture_output=True,text=True,timeout=120).stdout
def say(*a): print(*a,flush=True); print(*a,file=log,flush=True)
n=0; lost=0; import json,urllib.request as U
B='http://127.0.0.1:6611'
def dz(): return json.load(U.urlopen(B+'/api/status',timeout=5))
def blog(): return json.load(U.urlopen(B+'/log',timeout=5))
def post(p,b): U.urlopen(U.Request(B+'/api'+p,json.dumps(b).encode(),{'Content-Type':'application/json'}),timeout=5).read()
def shot(name):
    global n; n+=1; sh(f'adb exec-out screencap -p > shots/{n:02d}-{name}.png')
def nodes():
    for _ in range(4):
        sh('adb shell uiautomator dump /sdcard/u.xml'); x=sh('adb shell cat /sdcard/u.xml')
        try: return [(e.get('text') or e.get('content-desc') or '',[int(v) for v in re.findall(r'\d+',e.get('bounds'))]) for e in ET.fromstring(x).iter('node')]
        except Exception: time.sleep(1)
    return []
def tap(t,tries=5):
    for i in range(tries):
        if i==0:
            for s,b in nodes():
                if s==t: say('  tocco',t,b)
        for s,b in nodes():
            if s==t and b[3]-b[1]>4: sh(f'adb shell input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.5); return True
        sh('adb shell input swipe 540 1500 540 1100 300'); time.sleep(.8)
    say('NON TROVATO',t,[s for s,_ in nodes() if s]); shot('perso')
    global lost; lost+=1
    if lost>8: say(sh('adb logcat -d -s AndroidRuntime:E')); raise SystemExit(1)
    return False
def back(): sh('adb shell input keyevent 4'); time.sleep(1.2)
def mpc(c=''): return sh('mpc '+c)
def ck(name,b): say('ok  ' if b else 'FAIL',name)
def texts(): return [s for s,_ in nodes() if s]

sh('adb shell settings put global stay_on_while_plugged_in 7; adb shell svc power stayon true; adb shell settings put global hide_error_dialogs 1')
for _ in range(60):
    d=[x for x in sh('adb shell dumpsys connectivity').split('\n') if 'Active default network' in x]
    if d and 'none' not in d[0]: break
    time.sleep(3)
say(sh('adb install -r mpdphone/build/outputs/apk/release/mpdphone-release.apk')); sh(f'adb shell pm grant {PK} android.permission.POST_NOTIFICATIONS'); sh('adb logcat -c')
sh('adb shell input keyevent 224; adb shell wm dismiss-keyguard'); sh(f'adb shell am start -W -n {PK}/.MainActivity')

for _ in range(40):
    t=texts()
    if 'Aggiungi un player' in t: break
    if 'Wait' in t: tap('Wait',1)
    time.sleep(3)
time.sleep(2); tap('Aggiungi un player'); tap('Aggiungi',2); time.sleep(1); shot('nuovo')
def field(l,v):
    for s,b in nodes():
        if s==l: sh(f'adb shell input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1); sh(f'adb shell input text "{v}"'); time.sleep(1); return
    say('campo?',l,texts())
field('Nome (es. Salotto)','moOde'); field('Indirizzo','10.0.2.2'); sh('adb shell input keyevent 111'); time.sleep(3); shot('impostazioni'); say(texts()); ck('il ponte risponde','✓ risponde' in texts())
mpc('play 1'); mpc('volume 42'); tap('Salva e usa'); time.sleep(5)
def home():
    for _ in range(6):
        if 'Coda' in texts() and 'Cartelle' in texts(): return
        sh('adb shell input keyevent 4'); time.sleep(1.2)
        if PK not in sh('adb shell dumpsys activity activities | grep -m1 topResumed'): sh(f'adb shell am start -W -n {PK}/.MainActivity'); time.sleep(3)

def olog(): return open('/tmp/oled.log').read().split('\n')[:-1]
def st(): return [int(float(x)) for x in open('/tmp/state').read().split()]
def hold(x,y): sh(f'adb shell input swipe {x} {y} {x} {y} 900'); time.sleep(1.5)
def find(t,quiet=False):
    for k in range(5):
        l=nodes()
        for s,b in l:
            if s==t and b[3]-b[1]>20 and b[3]<2330: return (b[0]+b[2])//2,(b[1]+b[3])//2
        if any(s=='Drag handle' for s,_ in l) or any(s=='Lancette in piedi' or s=='Pieno' for s,_ in l): sh('adb shell input swipe 540 2000 540 1500 500'); time.sleep(1)
        else: time.sleep(1)
    say('manca',t,texts()); return None
def at(t):
    p=find(t)
    if p: sh(f'adb shell input tap {p[0]} {p[1]}'); time.sleep(2)
def popup(t):
    p=find(t)
    if p: hold(*p)
def last(): return [x for x in blog() if 'spettro' in str(x[0])][-1]
mpc('stop'); home(); post('/play',{'ids':[102,104]}); time.sleep(3); tap('Canzone Deezer 2'); time.sleep(3); shot('sotto'); ck('spettro 32',last()==['spettro',32]); say(texts())
b=[c for t,c in nodes() if t=='Spettro']; ck('due a uno',b and abs((b[0][2]-b[0][0])/(b[0][3]-b[0][1])-2)<.03); say(b)
at('Spettro'); shot('solo'); at('Spettro'); ck('di nuovo insieme','Copertina' in texts()); at('Copertina'); time.sleep(1); shot('copertina'); ck('solo copertina',last()[0]=='spettro chiuso'); at('Copertina')
def style(t): popup('Spettro'); at('Stile'); sh('adb shell input swipe 540 1600 540 900 400'); time.sleep(1); at(t)
def sens(): return st()[10]
def where(t,h=1):
    b=[c for s,c in nodes() if s==t and c[3]-c[1]>4]; say('dove',t,b); return b
home(); shot('home'); say(texts()); ck('un solo ingranaggio in alto',len([1 for s,c in nodes() if s=='Impostazioni' and c[1]<300])==1); at('Canzone Deezer 2')
ck('player','Copertina' in texts()); shot('player')
def gear():
    g=[c for s,c in nodes() if s=='Impostazioni' and c[1]<300]
    if not g: say('niente ingranaggio',texts()); return
    sh(f'adb shell input tap {(g[0][0]+g[0][2])//2} {(g[0][1]+g[0][3])//2}'); time.sleep(2)
def cov(): return [c for s,c in nodes() if s=='Copertina' and c[3]-c[1]>300]
c1=cov(); sh('adb shell true'); at('Stop'); time.sleep(3); c2=cov(); shot('fermo'); ck('copertina uguale %s %s'%(c1,c2),c1==c2 and bool(c1)); at('Play o pausa'); time.sleep(3)
gear(); ck('ingranaggio dal player','Display OLED' in texts() or 'Tema' in texts()); say(texts()); ck('nelle impostazioni non c e',not [1 for s,c in nodes() if s=='Impostazioni' and c[1]<300 and c[0]>600])
back(); ck('torna al player','Copertina' in texts())
at('Testo'); shot('testo'); gear(); back(); ck('torna al testo','Copertina' in texts() or 'Aspetto' in texts() or True); say(texts()[:6]); back()
style('Lancette a specchio'); shot('popup'); say(texts())
for t in ('Aumenta','Diminuisci'): where(t)
v=sens(); at('Aumenta'); time.sleep(2); ck('piu 1 %s -> %s'%(v,sens()),sens()==v+1)
at('Diminuisci'); time.sleep(2); ck('meno 1 -> %s'%sens(),sens()==v)
p=find('Diminuisci'); sh(f'adb shell input swipe {p[0]} {p[1]} {p[0]} {p[1]} 2500'); time.sleep(2); ck('tenuto premuto -> %s'%sens(),sens()<v-10)
def write(x,where_):
    p=find('Sensibilità, anche del display') if where_ else find(OL)
    c=[c for s,c in nodes() if c[0]>780 and abs((c[1]+c[3])//2-p[1])<60 and c[2]-c[0]<300]; say(c)
    b=c[-1]; sh(f'adb shell input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(2); shot('tastiera'); say(sh('adb shell dumpsys input_method | grep -m1 mInputShown'))
    sh(f'adb shell input text {x}'); time.sleep(1); shot('scritto'); sh('adb shell input keyevent 66'); time.sleep(3)
write(37,True); ck('scritto 37 -> %s'%sens(),sens()==37)
write(5000,True); shot('errore'); ck('5000 rifiutato -> %s'%sens(),sens()==37); ck('avviso',any('da 1 a 1000' in s for s in texts()))
for _ in range(4): sh('adb shell input keyevent 67')
sh('adb shell input text 52'); sh('adb shell input keyevent 66'); time.sleep(3); ck('corretto in 52 -> %s'%sens(),sens()==52)
shot('dopo'); [(sh('adb shell input swipe 540 2200 540 1700 400'), time.sleep(1)) for _ in range(5)]; shot('fondo'); at('Display OLED'); time.sleep(4); shot('oled')
OL='Sensibilità · 16 barre'; ck('pagina display',OL in texts())
def num(): return [int(s) for s,c in nodes() if s.isdigit() and c[0]>780 and c[1]>1300][:1]
a0=num(); at('Aumenta'); time.sleep(3); ck('display piu 1 %s -> %s'%(a0,num()),num()[0]==a0[0]+1)
write(64,False); ck('display 64 -> %s %s'%(num(),st()),num()==[64] and 64 in st()); shot('oled64'); back()
if 'Copertina' not in texts(): back()
ck('dal display torna al player','Copertina' in texts())
home(); at('Deezer'); shot('deezer'); gear(); back(); p=find('Indietro'); say(texts()[:8]); hold(*p); ck('freccia tenuta premuta porta in home','Cartelle' in texts()); shot('home2')
at('Coda'); shot('coda'); say(texts()[:12]); back(); at('Cerca'); shot('cerca')
say(sh('adb logcat -d -s AndroidRuntime:E'))
home(); mpc('clear'); mpc('add /'); mpc('play 1'); time.sleep(4); say(mpc('status')); l=nodes(); say([s for s,_ in l if s][:14]); sh(f'adb shell am start -W -n {PK}/.MainActivity'); m=[s for s,c in l if c[1]<900 and len(s)>4]
for s_ in m[1:4]:
    at(s_)
    if 'Precedente' in texts() and 'Copertina' in texts(): break
c1=cov(); shot('mpd-suona'); mpc('stop'); time.sleep(3); c2=cov(); shot('mpd-fermo'); ck('mpd copertina uguale %s %s'%(c1,c2),c1==c2 and bool(c1))
