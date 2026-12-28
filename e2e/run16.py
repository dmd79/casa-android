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
at('Spettro sopra la copertina'); shot('sopra'); at('Spettro sotto la copertina')
popup('Spettro'); shot('popup'); at('LED tondi'); at('Arcobaleno'); shot('popup2'); back(); ck('popup chiuso','Drag handle' not in texts()); shot('tondi')
popup('Spettro'); at('Fluorescente'); at('16'); at('Automatico'); back(); shot('vfd'); ck('16 barre',last()==['spettro',16])
popup('Spettro'); at('Stile'); at('Lancette a specchio'); time.sleep(1); at('Classico chiaro'); shot('popup3'); back(); shot('lancette'); ck('VU',last()==['spettro',2])
popup('Copertina'); shot('popupcop'); ck('popup copertina','Mostra le copertine' in texts()); back(); popup('Canzone Deezer 2'); shot('popuptit'); ck('popup titolo','Avvia mix' in texts()); back()
at('Canzone Deezer 2'); time.sleep(3); shot('testo'); sh('adb shell input swipe 500 900 500 900 900'); time.sleep(1.5); shot('popuptesto'); ck('popup testo','Grandezza del testo' in texts()); at('Grande'); at('Al centro'); at('Sì'); back(); time.sleep(2); shot('testo2'); at('Spettro sotto la copertina'); shot('ritorno'); ck('tornato','Copertina' in texts())
home(); tap('Impostazioni',1); tap('Display OLED'); time.sleep(4); tap('Stile',1); time.sleep(1); sh('adb shell input swipe 540 1600 540 900 400'); time.sleep(1); at('Lancette in piedi'); time.sleep(3); shot('oled'); ck('lancette sul display',st()[0]==10)
say(sh('adb logcat -d -s AndroidRuntime:E'))
