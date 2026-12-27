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
    if lost>6: say(sh('adb logcat -d -s AndroidRuntime:E')); raise SystemExit(1)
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

def senza(): return [x for x in texts() if 'testo' in x and len(x)<60]
mpc('stop'); home(); tap('Deezer'); time.sleep(3); tap('Lista Deezer 2'); time.sleep(3); tap('Canzone Deezer 5'); time.sleep(1.5); shot('menu'); tap('Aggiungi a playlist',1); time.sleep(3); shot('scelta'); t=texts(); say(t); ck('solo le mie','Lista Deezer 1' in t and 'Lista Deezer 3' in t)
tap('Lista Deezer 1',1); time.sleep(1); shot('fatto'); say(blog()[-1]); ck('aggiunto',blog()[-1]==['/playlist/add',{'playlist':1,'track':105}]); ck('conferma',any('aggiunto a Lista Deezer 1' in x for x in texts()))
post('/play',{'ids':[104,105]}); time.sleep(3); tap('Volume e opzioni',1); time.sleep(1.5); shot('opzioni'); tap('Aggiungi a playlist',1); time.sleep(3); tap('Lista Deezer 3',1); time.sleep(.8); shot('doppio'); say(texts()); ck('brano in corso',blog()[-1]==['/playlist/add',{'playlist':3,'track':104}])
say(sh('adb logcat -d -s AndroidRuntime:E'))
