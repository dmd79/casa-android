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
for k in range(12):
    r=sh("adb shell 'echo close | nc -w 3 10.0.2.2 6600'")
    if 'OK MPD' in r: say('rete ok',k); break
    say('rete assente',k); sh('adb shell svc wifi disable; sleep 3; adb shell svc wifi enable'); time.sleep(15)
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
mpc('play 1'); tap('Salva e usa'); time.sleep(5)
def web(): return open('/tmp/web80.log').read().split('\n')[:-1]
def sent(x): return any(x in l for l in web())
def box(t,top=0,bot=2400): return [c for s,c in nodes() if s==t and c[3]-c[1]>4 and c[1]>=top and c[3]<=bot]
def at(t,top=0,bot=2400,w=1.6):
    for k in range(4):
        b=box(t,top,bot)
        if b: sh(f'adb shell input tap {(b[0][0]+b[0][2])//2} {(b[0][1]+b[0][3])//2}'); time.sleep(w); return True
        time.sleep(1)
    say('manca',t,texts()[:12]); return False
def scrolla(t,volte=9):
    for k in range(volte):
        b=box(t,420,1930)
        if b: return b[0]
        sh('adb shell input swipe 540 1700 540 1000 500'); time.sleep(.8)
    say('non lo trovo',t,texts()[:12])
def premi(t):
    b=scrolla(t)
    if b: sh(f'adb shell input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.6)
def tab(t): at(t,0,400)
def cov(): return [c for s,c in nodes() if s=='Copertina' and c[3]-c[1]>300]
def sez(t):
    for k in range(5):
        b=[c for c in box(t,300,560) if c[2]-c[0]>40]
        if b and b[0][0]>=0 and b[0][2]<1060: sh(f'adb shell input tap {(b[0][0]+b[0][2])//2} {(b[0][1]+b[0][3])//2}'); time.sleep(2.5); return
        sh('adb shell input swipe 900 440 400 440 300' if k<3 else 'adb shell input swipe 300 440 900 440 300'); time.sleep(.8)
    say('sezione?',t,texts()[:30])
tab('Deezer'); time.sleep(3); at('Lista Deezer 1'); time.sleep(2); at('Canzone Deezer 2'); at('Riproduci'); time.sleep(4); ck('deezer suona',dz()['state']=='playing')
import json as J
def stato(t,s):
    x=J.load(U.urlopen('http://127.0.0.1:8080/state'))
    for c in ['set_type:%d'%t]+['next_screen']*((s-x['full_spectrum'])%3): U.urlopen(U.Request('http://127.0.0.1:8080/cmd',J.dumps(dict(action='pipe',command=c)).encode(),{'Content-Type':'application/json'})).read(); time.sleep(.6)

def viva(): return sh('adb shell pidof '+PK).strip()!=''
def riapri():
    sh(f'adb shell am start -W -n {PK}/.MainActivity'); time.sleep(6)
def foglio(voce,nome):
    at('Canzone Deezer 2',1700,2400,2.5)
    b=[c for q,c in nodes() if q=='Spettro' and c[3]-c[1]>120 and c[2]-c[0]>400]; say('spettro',b)
    x,y=((b[0][0]+b[0][2])//2,(b[0][1]+b[0][3])//2) if b else (540,1700)
    sh(f'adb shell input swipe {x} {y} {x} {y} 900'); time.sleep(2.5); say(texts()[:14])
    for k in range(8):
        c=box(voce,1200,2330)
        if c: break
        sh('adb shell input swipe 540 2100 540 1500 300'); time.sleep(.7)
    shot(nome+'-prima')
    if not c: say('manca voce',voce,texts()[-15:]); return
    p=sh('adb shell pidof '+PK).strip(); sh(f'adb shell input tap {(c[0][0]+c[0][2])//2} {(c[0][1]+c[0][3])//2}'); time.sleep(5)
    q=sh('adb shell pidof '+PK).strip(); shot(nome); ck(f'{nome} non si chiude',p==q and p!='')
    if p!=q: say(sh('adb logcat -d -s AndroidRuntime:E')[-6000:]); sh('adb logcat -c'); riapri()
at('Canzone Deezer 2',1700,2400,2.5); [sh(f'adb shell input tap {(c[0]+c[2])//2} {(c[1]+c[3])//2}') for q,c in nodes() if q=='Spettro sotto la copertina'][:1]; time.sleep(2); say([(q,c) for q,c in nodes() if q in('Spettro','Copertina')]); shot('player0'); sh('adb shell input keyevent 4'); time.sleep(1); tab('In coda')
for t,s in((1,0),(10,2),(15,0),(19,1)):
    stato(t,s); time.sleep(1.5); foglio('Display OLED',f'dis-{t}'); say([x for x in texts() if 'Lama' in x or 'Arco' in x or 'Pieno' in x]); sh('adb shell input keyevent 4') if 'Close sheet' in texts() else None; time.sleep(1); tab('In coda')
foglio('Tutte le impostazioni','tutte')
