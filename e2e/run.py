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
tap('OK'); mpc('play 1'); mpc('volume 42'); tap('Prova e salva',8); time.sleep(6); shot('mpd'); say(texts()); ck('MPD come prima','Pausa' in texts() and 'Deezer' not in texts()); ck('passa dal telefono',open('/tmp/peer.log').read().count('canale')>0); say(open('/tmp/peer.log').read()[-200:])
tap('Menu',1); shot('menu'); say(texts()); ck('voce Deezer','Deezer' in texts()); tap('Deezer'); time.sleep(3); shot('sezione'); say(texts()); ck('playlist',any('Lista Deezer' in t for t in texts()))
tap('Lista Deezer 2',6); time.sleep(2); shot('lista'); say(texts()); tap('Riproduci',3); time.sleep(4); shot('player-dz'); t=texts(); say(t)
ck('player mostra Deezer','Deezer' in t and 'Canzone Deezer 2' in t and 'Pausa' in t); ck('MPD fermo','[playing]' not in mpc()); ck('play giusto',blog()[-1]==['/play',{'type':'playlist','id':2,'shuffle':False}])
def crown(n):
    for _ in range(abs(n)): sh('adb shell input rotaryencoder scroll --axis SCROLL,%s'%('-1.0' if n>0 else '1.0'))
e=dz()['elapsed']; crown(3); time.sleep(.3); shot('corona'); time.sleep(2); e2=dz()['elapsed']; say(e,e2); ck('corona avanza',e2-e>15); ck('volume MPD intatto','42' in mpc('volume')); time.sleep(3)
tap('Pausa',1); ck('pausa',dz()['state']=='paused'); time.sleep(1); ck('icona play','Riproduci' in texts()); tap('Riproduci',1); ck('riprende',dz()['state']=='playing')
tap('Brano successivo',1); time.sleep(2); ck('successivo',dz()['index']==1); shot('successivo'); ck('titolo nuovo','Canzone Deezer 3' in texts())
post('/command',{'cmd':'next'}); time.sleep(2); ck('cambio da fuori','Canzone Deezer 4' in texts())
tap('Coda',1); time.sleep(3); shot('coda'); say(texts()); ck('coda Deezer',any('Canzone Deezer 5'==t for t in texts())); tap('Canzone Deezer 5'); time.sleep(3); ck('salta dalla coda',dz()['index']==3); sh('adb shell input keyevent 4'); time.sleep(1.5)
tap('Menu',1); t=texts(); [sh('adb shell input swipe 227 330 227 150 400') for _ in range(2)]; time.sleep(1); t+=texts(); say(t); ck('niente Volume','Volume' not in t); tap('Ripeti',5); time.sleep(1); ck('ripeti',dz()['repeat']=='all'); [sh('adb shell input swipe 227 120 227 400 200') for _ in range(5)]
tap('Deezer',2); time.sleep(1.5); tap('Preferiti'); time.sleep(2); tap('Aggiungi in coda'); time.sleep(2); ck('in coda',dz()['length']==32); shot('aggiunto'); tap('Canzone Deezer 1',8); time.sleep(1); shot('brano'); tap('Riproduci da qui'); time.sleep(3); say(blog()[-1]); ck('da qui',dz()['track']['title']=='Canzone Deezer 1' and dz()['length']==19)
def svc(): return 'isForeground=true' in sh(f'adb shell dumpsys activity services {PK}')
def notif(): x=sh('adb shell dumpsys notification --noredact'); return x
ck('notifica fissa',svc()); sh('adb shell input keyevent 3'); time.sleep(8); ck('titolo notifica','Canzone Deezer 1' in notif()); mpc('play 2'); time.sleep(8); ck('passa a MPD in sottofondo',svc() and 'Brano di prova' in notif() and dz()['state']=='stopped')
post('/play',{'type':'album','id':51}); time.sleep(8); ck('torna a Deezer in sottofondo',svc() and 'Canzone Deezer 5' in notif())
sh(f'adb shell am start -W -n {PK}/.MainActivity'); time.sleep(4); shot('riaperta'); ck('riaperta su Deezer','Canzone Deezer 5' in texts())
tap('Menu',1); tap('Deezer'); time.sleep(1); tap('Flow'); time.sleep(3); ck('flow',dz()['flow'])
U.urlopen(B+'/offline').read(); time.sleep(4); shot('spento'); say(texts()); ck('Deezer spento: torna MPD','Deezer' not in texts()); U.urlopen(B+'/online').read()
sh("pkill -f e2e/ponte.py"); time.sleep(12); tap('Menu',1); shot('menu-senza'); ck('senza ponte la voce sparisce','Deezer' not in texts()); sh('adb shell input keyevent 4'); time.sleep(1); mpc('stop'); time.sleep(2); tap('Riproduci',1); time.sleep(2); ck('MPD funziona senza ponte','[playing]' in mpc())
sp.Popen('python3 e2e/ponte.py 10.0.2.2',shell=True); time.sleep(20); tap('Menu',1); ck('il ponte torna da solo','Deezer' in texts())
say(sh('adb logcat -d -s AndroidRuntime:E'))
