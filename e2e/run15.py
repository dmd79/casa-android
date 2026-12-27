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
        sh('adb shell input swipe 227 300 227 190 300'); time.sleep(.8)
    say('NON TROVATO',t,[s for s,_ in nodes() if s]); shot('perso')
    global lost; lost+=1
    if lost>6: say(sh('adb logcat -d -s AndroidRuntime:E')); raise SystemExit(1)
    return False
def back(): sh('adb shell input keyevent 4'); time.sleep(1.2)
def mpc(c=''): return sh('mpc '+c)
def ck(name,b): say('ok  ' if b else 'FAIL',name)
def texts(): return [s for s,_ in nodes() if s]

T=[None]
sh('adb shell svc wifi disable'); time.sleep(6); say('rete:',[x.strip()[:200] for x in sh('adb shell dumpsys connectivity').split('\n') if 'Active default network' in x or 'NetworkAgentInfo{' in x][:4])
def tel(m):
    if T[0]: T[0].kill(); T[0].wait(); T[0]=None
    if m: T[0]=sp.Popen(['python3','e2e/tel.py',m])
    time.sleep(.5)
def req():
    """Quante volte l'app ha chiesto di accendere il Wi-Fi."""
    d=sh('adb shell dumpsys connectivity'); l=[x.strip()[:260] for x in d.split('\n') if PK in x and 'WIFI' in x and re.search(r'\bREGISTER',x)]
    return len(l), l
def live():
    d=sh('adb shell dumpsys connectivity'); return any(PK in x and 'TRANSPORT' in x.upper() and 'WIFI' in x and 'REQUEST' in x and 'uid' in x.lower() for x in d.split('NetworkRequestInfo')[0].split('\n'))
def close(): sh(f'adb shell am force-stop {PK}'); time.sleep(2)
def openapp(): sh(f'adb shell am start -W -n {PK}/.MainActivity')
def watch(sec):
    seen=[]; t=time.time()
    while time.time()-t<sec:
        for x in texts():
            if x not in seen: seen.append(x)
        time.sleep(.5)
    return seen
tel('casa')
sh('adb shell settings put global stay_on_while_plugged_in 7; adb shell svc power stayon true; adb shell settings put global hide_error_dialogs 1')
for _ in range(60):
    d=[x for x in sh('adb shell dumpsys connectivity').split('\n') if 'Active default network' in x]
    if d and 'none' not in d[0]: break
    time.sleep(3)
say(sh('adb install -r mpd/build/outputs/apk/release/mpd-release.apk')); sh(f'adb shell pm grant {PK} android.permission.POST_NOTIFICATIONS'); sh('adb logcat -c')
sh('adb shell input keyevent 224; adb shell wm dismiss-keyguard'); sh(f'adb shell am start -W -n {PK}/.MainActivity')

for _ in range(40):
    if 'Aggiungi a mano' in texts(): break
    time.sleep(3)
tap('Aggiungi a mano'); time.sleep(1); tap('Indirizzo')
for c in '⌫'*8+'10.0.2.2': tap(c,1)
tap('OK'); mpc('play 1'); tap('Prova e salva',8); time.sleep(6); say(open('/tmp/tel.log').read()[-200:] if os.path.exists('/tmp/tel.log') else 'nessun canale'); ck('a casa: collegato passando dal telefono','Pausa' in texts() and os.path.exists('/tmp/tel.log')); say([x.strip()[:300] for x in sh('adb shell dumpsys connectivity').split('\n') if PK in x][:8]); shot('casa'); r0,l=req(); say('richieste Wi-Fi',r0,l[-3:])
close(); tel('via'); openapp(); v=watch(40); shot('via'); r,l=req(); say(v); ck('fuori casa: lo dice',any('fuori casa' in x for x in v)); ck('fuori casa: Wi-Fi mai chiesto',r==r0 and not any('Wi-Fi' in x for x in v)); say(r,l[-3:]); say('canali',open('/tmp/tel.log').read().count('via canale'))
tel('casa'); v=watch(25); ck('tornato a casa: si collega da solo','Pausa' in texts()); shot('torna'); r,l=req(); ck('ancora niente Wi-Fi',r==r0)
tel('via'); v=watch(15); r,l=req(); ck('uscito di casa mentre suona: niente Wi-Fi',r==r0 and any('fuori casa' in x for x in v)); shot('esce')
close(); tel('muto'); openapp(); v=watch(60); r,l=req(); say(v); ck('telefono che non risponde: un tentativo Wi-Fi',r==r0+1); shot('muto')
r1=r; tel('casa'); v=watch(25); ck('il telefono riprende a rispondere: si torna da lui','Pausa' in texts()); r,l=req(); ck('senza altro Wi-Fi',r==r1)
close(); tel(None); openapp(); v=watch(60); r,l=req(); say(v); ck('senza telefono: un tentativo Wi-Fi',r==r1+1); shot('assente'); r1=r
# Wi-Fi funzionante e telefono bloccato: resta sul Wi-Fi, senza rimbalzare; poi il telefono torna
sh('adb shell svc wifi enable'); time.sleep(12); close(); tel('muto'); openapp(); v=watch(75); say([x for x in v if '/' not in x]); ck('Wi-Fi e telefono bloccato: resta collegato','Pausa' in texts() and not any('non collegato' in x for x in v)); shot('wifi')
say(sh('adb logcat -d -s AndroidRuntime:E')[-1500:]); tel(None)
