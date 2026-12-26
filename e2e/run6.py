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
    if lost>6: post('/play',{'type':'playlist','id':2}); time.sleep(3); sh('adb shell input keyevent 3'); time.sleep(5); nt=sh('adb shell dumpsys notification --noredact'); ck('notifica sul telefono','Canzone Deezer' in nt); ck('sessione non attiva',not re.search(PK+r'[^\n]*\n(?:[^\n]*\n){0,8}?\s*active=true',sh('adb shell dumpsys media_session')))
sh('adb shell cmd statusbar expand-notifications'); time.sleep(3); shot('tendina'); k=dz()['index']; say([x for x in texts() if x]); post('/command',{'cmd':'next'}); time.sleep(3); shot('tendina2'); ck('la tendina segue',any('Canzone Deezer 4' in x or 'Canzone Deezer 3' in x for x in texts()))
[tap(x,1) for x in ('Pausa','Pause') if x in texts()][:1]; time.sleep(2); say(dz()['state']); ck('pausa dalla tendina',dz()['state']=='paused'); sh('adb shell cmd statusbar collapse')
say(sh('adb logcat -d -s AndroidRuntime:E')); raise SystemExit(1)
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
mpc('stop'); home(); post('/play',{'ids':[102,104,105]}); time.sleep(3); tap('Canzone Deezer 2'); time.sleep(3); shot('player'); tap('Testo',1); time.sleep(8); shot('testo'); a=[x for x in texts() if 'Verso' in x]; say(a); ck('testo Deezer',len(a)>3)
time.sleep(30); shot('testo2'); b=[x for x in texts() if 'Verso' in x]; say(b); ck('segue il brano',a[0]!=b[0])
v=[(t,c) for t,c in nodes() if 'Verso' in t][-1]; k=int(v[0].split()[4]); sh(f'adb shell input tap 400 {(v[1][1]+v[1][3])//2}'); time.sleep(1.5); e=dz()['elapsed']; say(k*4,e); ck('tocco sul verso',abs(e-k*4)<5); time.sleep(2); shot('toccato')
post('/command',{'cmd':'jump','index':2}); time.sleep(10); say(senza()); ck('non trovato','testo non trovato' in texts()); shot('nontrovato')
post('/play',{'ids':[106,108]}); time.sleep(12); t=[x for x in texts() if 'Riga' in x]; shot('senzatempi'); time.sleep(25); u=[x for x in texts() if 'Riga' in x]; say(t,u); ck('senza tempi scorre',t and u and t[0]!=u[0])
post('/command',{'cmd':'next'}); time.sleep(14); t=texts(); ck('Deezer senza tempi, presi da lrclib',not any('Riga' in x for x in t) and len(t)>3 and not any('testo' in x for x in t))
mpc('clear'); mpc('add vero.mp3'); mpc('play'); time.sleep(12); t=texts(); say(senza(),len(t)); ck('testo MPD da lrclib',any('lrclib' in x for x in t) or len(t)>9); mpc('seek 180'); time.sleep(4); t2=texts(); ck('MPD segue',len(t2)>9 and t2[4:8]!=t[4:8])
say(sh('adb logcat -d -s AndroidRuntime:E'))
