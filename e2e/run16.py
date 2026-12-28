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

def cover(hold=False): sh('adb shell input swipe 540 900 540 900 900' if hold else 'adb shell input tap 540 900'); time.sleep(3)
def olog(): return open('/tmp/oled.log').read().split('\n')[:-1]
def st(): return [int(float(x)) for x in open('/tmp/state').read().split()]
mpc('stop'); home(); post('/play',{'ids':[102,104,105]}); time.sleep(3); tap('Canzone Deezer 2'); time.sleep(3); shot('copertina'); ck('senza spettro non lo chiede',not any(x[0]=='spettro' for x in blog()))
cover(); shot('solo'); ck('spettro chiesto',['spettro',32] in blog()); cover(); shot('insieme'); cover(); shot('sopra')
sh('adb shell input keyevent 3'); time.sleep(3); ck('app chiusa: spettro chiuso',['spettro chiuso',32] in blog()[-3:]); say(blog()[-4:]); sh(f'adb shell am start -W -n {PK}/.MainActivity'); time.sleep(4); ck('riaperta: riparte',blog()[-1]==['spettro',32]); shot('riaperta')
cover(True); shot('opzioni'); say(texts()); tap('Stile',1); time.sleep(1); shot('stili'); tap('VU con picchi',1); time.sleep(1); tap('Colore',1); tap('Ambra',1); shot('opzioni2'); back(); time.sleep(3); shot('vu'); ck('VU chiesto',['spettro',2] in blog())
cover(); time.sleep(1); shot('copertina2'); ck('tornata la copertina',blog()[-1][0]=='spettro chiuso')
home(); tap('Deezer'); time.sleep(3); tap('Lista Deezer 1'); time.sleep(3); say(texts()[:8]); ck('12 brani','12 brani' in ' '.join(texts()))
tap('Volume e opzioni',1); time.sleep(1.5); tap('Aggiungi a playlist',1); time.sleep(3); tap('Lista Deezer 1',1); time.sleep(8); say(texts()[:8]); ck('playlist aperta si aggiorna','13 brani' in ' '.join(texts())); shot('playlist')
back(); time.sleep(1); tap('Lista Deezer 3'); time.sleep(3); tap('Volume e opzioni',1); time.sleep(1.5); tap('Aggiungi a playlist',1); time.sleep(3); tap('Lista Deezer 3',1); time.sleep(8); ck('si aggiorna anche dopo un errore','13 brani' in ' '.join(texts())); shot('playlist3')
home(); tap('Canzone Deezer 2'); time.sleep(3)
def agg(x,name):
    tap('Volume e opzioni',1); time.sleep(1.5); tap('Aggiungi a playlist',1); time.sleep(3); b=[c for t,c in nodes() if t==x][0]
    sh(f'adb shell input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.2); shot(name); t=texts(); say([v for v in t if 'Lista' in v]); return t
ck('dice aggiunto','aggiunto a Lista Deezer 4' in agg('Lista Deezer 4','aggiunto')); time.sleep(4); ck('poi sparisce',not any('aggiunto a' in x for x in texts())); ck('dice che c e gia',"c'è già in Lista Deezer 3" in agg('Lista Deezer 3','gia'))
home(); tap('Impostazioni',1); time.sleep(1); shot('impostazioni'); tap('Display OLED'); time.sleep(4); shot('oled'); say(texts())
tap('Stile',1); time.sleep(1); tap('Invertito con picchi',1); time.sleep(4); shot('oled2'); ck('stile',st()[0]==4)
tap('Schermata',1); time.sleep(1); tap('Tutto spettro',1); time.sleep(4); ck('schermata',st()[1]==2); tap('Barre',1); time.sleep(1); tap('32',1); time.sleep(4); ck('barre',st()[3]==2); shot('oled3')
open('/tmp/mpd_oled_ctrl','w').write('next_screen\n'); time.sleep(4); ck('segue il telecomando','Normale' in texts())
sh('adb shell input swipe 540 1900 540 900 400'); time.sleep(2); shot('oled4'); say(texts())
b=[c for t,c in nodes() if t=='Alti']
if b: sh(f'adb shell input tap 800 {b[0][3]+70}'); time.sleep(4)
say(olog()[-3:]); ck('equalizzatore',any(x.startswith('eq:') for x in olog())); tap('Accendi',2); time.sleep(3); ck('salvaschermo',olog()[-1]=='screensaver'); ck('nessun comando perso',not any('PERSI' in x for x in olog())); say(olog())
sp.run('pkill -f e2e/ctrl.py',shell=True); time.sleep(5); shot('spento'); ck('display spento','Il display non risponde sulla porta 8080 del player' in texts())
say(sh('adb logcat -d -s AndroidRuntime:E'))
