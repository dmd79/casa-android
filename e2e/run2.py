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
home(); shot('home-mpd'); say(texts()); ck('voce Deezer in home','Deezer' in texts())
tap('Deezer'); time.sleep(3); shot('sezione'); say(texts()); ck('playlist','Lista Deezer 1' in texts())
tap('Lista Deezer 2'); time.sleep(3); shot('lista'); say(texts()); tap('Casuale') if False else None
r=[b for s,b in nodes() if s.strip()=='Riproduci']; b=r[0]; sh(f'adb shell input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(4); shot('lista-suona'); say(texts()); ck('suona la playlist',dz()['track']['title']=='Canzone Deezer 2'); ck('MPD fermo','[playing]' not in mpc())
tap('Canzone Deezer 5'); time.sleep(1.5); shot('brano'); say(texts()); tap('Riproduci'); time.sleep(3); say(blog()[-1]); ck('da qui',dz()['track']['title']=='Canzone Deezer 5')
home(); shot('home-dz'); tap('Canzone Deezer 5'); time.sleep(3); shot('adesso'); say(texts()); ck('in riproduzione Deezer','Deezer' in texts())
tap('Play o pausa',1); ck('pausa',dz()['state']=='paused'); tap('Play o pausa',1); ck('riprende',dz()['state']=='playing')
e=dz()['elapsed']; tap('Avanti di 10 secondi',1); time.sleep(1); ck('avanti 10',dz()['elapsed']-e>9); tap('Volume e opzioni',1); time.sleep(1.5); shot('opzioni'); say(texts()); ck('niente volume','Opzioni' in texts() and not any('Volume' in x for x in texts())); tap('Casuale: no',1); time.sleep(1); ck('casuale',dz()['shuffle'])
tap('Coda',1); time.sleep(3); shot('coda'); say(texts()); ck('coda Deezer',any('Canzone Deezer' in x for x in texts()))
home(); b=[b for x,b in nodes() if x=='Deezer'][-1]; sh(f'adb shell input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(3); tap('Cerca su Deezer',1); time.sleep(1); sh('adb shell input text "prova"'); sh('adb shell input keyevent 66'); time.sleep(3); shot('cerca'); say(texts()); ck('brani trovati','Canzone Deezer 1' in texts())
tap('Album',1); time.sleep(2); shot('cerca-album'); ck('album trovati','Album D1' in texts()); tap('Album D1'); time.sleep(3); shot('album'); say(texts()); tap(' In coda',1) if ' In coda' in texts() else tap('In coda',1); time.sleep(2); say(blog()[-1]); ck('album in coda',blog()[-1]==['/add',{'type':'album','id':51}])
sh('adb shell input keyevent 4'); time.sleep(1.5); ck('ricerca ritrovata','Album D1' in texts()); shot('ritorno')
tap('Artisti',1); time.sleep(2); tap('Artista D',1); time.sleep(3); shot('artista'); ck('artista',any('Canzone Deezer' in x for x in texts())); sh('adb shell input keyevent 4'); time.sleep(1.5)
shot('artisti')
for _ in range(1): sh('adb shell input tap 700 200'); time.sleep(1); [sh('adb shell input keyevent 67') for _ in range(8)]; sh('adb shell input text "errore"'); sh('adb shell input keyevent 66'); time.sleep(3)
shot('errore'); say(texts()); ck('errore del ponte mostrato','Deezer non risponde alla ricerca' in texts())
sh('adb shell input keyevent 3'); time.sleep(4); nt=sh('adb shell dumpsys notification --noredact'); ck('notifica Deezer','Canzone Deezer' in nt and 'moOde · Deezer' in nt); sh('adb shell cmd statusbar expand-notifications'); time.sleep(3); shot('tendina'); sh('adb shell cmd statusbar collapse')
mpc('play 2'); time.sleep(4); nt=sh('adb shell dumpsys notification --noredact'); ck('notifica torna a MPD','Brano di prova' in nt); ck('Deezer fermato',dz()['state']=='stopped')
sh(f'adb shell am start -W -n {PK}/.MainActivity'); time.sleep(3); home(); shot('home-mpd2'); sh('pkill -f e2e/ponte.py'); time.sleep(12); shot('senza-ponte'); ck('senza ponte sparisce','Deezer' not in texts()); ck('MPD va avanti',any('Brano di prova' in x for x in texts())); sp.Popen('python3 e2e/ponte.py 10.0.2.2',shell=True); time.sleep(20); ck('il ponte torna da solo','Deezer' in texts()); tap('Impostazioni',1); tap('Player',2); [tap(x,1) for x in ('Modifica',) if x in texts()]; time.sleep(3); sh('adb shell input swipe 540 1700 540 700 300'); time.sleep(1); shot('problemi'); say(texts()); ck('motivo visibile',any('Ultimi problemi' in x for x in texts()))
[sh('adb shell input keyevent 4') or time.sleep(1) for _ in range(2)]; home(); tap('Impostazioni',1); sh('adb shell input swipe 540 1700 540 500 300'); time.sleep(2); shot('impostazioni'); ck('voce orologio','Orologio senza Wi-Fi' in texts()); tap('Orologio senza Wi-Fi',2); time.sleep(2); shot('permesso'); say(texts())
say(sh('adb logcat -d -s AndroidRuntime:E'))
