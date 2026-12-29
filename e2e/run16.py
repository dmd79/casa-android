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
say(texts()[:30]); tab('In coda'); shot('coda'); ck('schede',all(t in texts() for t in('In coda','Deezer','Cartelle','Playlist','Radio','Cerca','Impostazioni'))); ck('barra',all(t in texts() for t in('Stop','Precedente','Successivo','Testo','Altro')))
tab('Cartelle'); shot('cartelle'); at('NAS',400); shot('cartella'); say(texts()[7:20]); at('Suona'); shot('dove-va'); back(); back()
tab('Playlist'); shot('playlist'); at('Mia lista'); shot('lista'); ck('playlist aperta','Brano di prova numero 2' in texts()); at('Suona'); at('Sostituisci e suona'); time.sleep(2); ck('playlist suona','#1/2' in mpc('status'))
mpc('clear'); mpc('add a.mp3 b01.mp3 b02.mp3 b03.mp3')
tab('Radio'); time.sleep(2); shot('radio'); say(texts()[7:16]); ck('preferita','Preferita del telecomando' in texts())
at('Radio Uno',400); time.sleep(3); say(mpc('status').split('\n')[:2]); ck('radio chiesta','127.0.0.1:9' in mpc('-f %file% playlist'))
at('Aggiungi stazione'); time.sleep(1)
for s,b in nodes():
    if s=='Nome della radio': sh(f'adb shell input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}')
time.sleep(1); sh('adb shell input text nuova'); time.sleep(3); shot('cerca-radio'); at('Radio Nuova'); time.sleep(2); ck('radio salvata',sent('/api/radio/salva') and 'Radio Nuova' in texts())
mpc('clear'); mpc('add a.mp3 b01.mp3 b02.mp3 b03.mp3')
tab('Deezer'); time.sleep(3); shot('deezer'); say(texts()[7:24]); at('Lista Deezer 1'); time.sleep(2); shot('dz-lista'); at('Canzone Deezer 2'); at('Riproduci'); time.sleep(4)
ck('deezer suona',dz()['state']=='playing'); shot('dz-suona')
at('Canzone Deezer 2',1950); time.sleep(3); shot('player'); say(texts()); ck('mix in vista','Avvia mix' in texts() and 'Playlist' in texts()); ck('spia','Bit perfect' in texts())
c1=cov(); at('Stop',1950); time.sleep(4); shot('player-fermo'); c2=cov(); ck('copertina uguale %s %s'%(c1,c2),c1==c2 and bool(c1)); ck('resta la canzone','Canzone Deezer 2' in texts() and dz()['state']=='stopped')
at('Play o pausa'); time.sleep(4); ck('riparte',dz()['state']=='playing')
at('Bit perfect'); shot('percorso'); at('Chiudi')
at('Playlist'); time.sleep(2); shot('aggiungi'); at('Lista Deezer 1'); time.sleep(2); ck('aggiunta a playlist',any(l[0]=='/playlist/add' for l in blog()))
at('Avvia mix'); time.sleep(3); ck('mix',any(l[0]=='/play' and l[1].get('type')=='mix' for l in blog()))
at('Testo',1950); time.sleep(3); shot('testo'); at('Spettro sotto la copertina'); shot('spettro'); at('Altro'); shot('altro'); back(); at('Torna agli elenchi'); ck('torna agli elenchi','In coda' in texts() and 'Impostazioni' in texts()); 
tab('In coda'); time.sleep(2); shot('coda-dz')
for t in('Sorgenti',):
    tab('Impostazioni'); time.sleep(3); shot('imp-aspetto'); sez(t); shot('imp-sorgenti'); say(texts()[7:30])
def scrivi(l,v):
    for s,b in nodes():
        if s==l: sh(f'adb shell input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1); sh(f'adb shell input text "{v}"'); time.sleep(.6); return
    say('campo?',l,texts())
at('Aggiungi cartella'); scrivi('Nome, per esempio Music','Due'); scrivi('Indirizzo del NAS','1.1.1.1'); scrivi('Cartella condivisa, per esempio /music','/x'); shot('nas'); at('Salva e prova'); time.sleep(2); shot('nas-errore'); ck('errore del NAS',any('il NAS non risponde' in t for t in texts())); at('Annulla')
premi('Cambia account'); scrivi('Email','a@b.it'); scrivi('Password','sbagliata'); at('Collega'); time.sleep(2); shot('deezer-no'); ck('accesso rifiutato',any('non ha accettato' in t for t in texts())); at('Annulla')
sez('Audio'); shot('imp-audio'); premi('Volume'); at('Regolabile'); shot('avviso-volume'); ck('avviso volume','Volume regolabile?' in texts() and not sent('"volume": "regolabile"')); at('Usa regolabile'); time.sleep(3); ck('volume chiesto',sent('"volume": "regolabile"'))
premi('Avvia prova'); time.sleep(2); shot('prova'); ck('prova','nessun campione diverso' in texts() or scrolla('nessun campione diverso') is not None)
sez('Telecomando'); shot('imp-tasti'); at('Acquisisci tutti i tasti'); time.sleep(1); shot('wizard'); time.sleep(7); shot('wizard-fine'); ck('tasti',sum('/api/tasto ' in l for l in web())==3)
sez('Display'); time.sleep(3); shot('imp-display'); say(texts()[7:30]); at('Aumenta'); time.sleep(3); ck('sensibilita via porta 80',sent('save_sens') or sent('sens_vu')); premi('In stop'); at('Mai'); shot('avviso-oled'); ck('avviso oled','Display sempre acceso?' in texts()); at('Annulla')
sez('Rete'); shot('imp-rete'); premi('Applica'); shot('avviso-rete'); at('Applica',800,1900); time.sleep(8); shot('rete-trovata'); ck('rete da confermare',not sent('/api/rete/conferma') and any('Vuoi tenere' in t for t in texts())); at('Conferma'); time.sleep(4); ck('rete confermata',sent('/api/rete/conferma'))
sez('Sistema'); shot('imp-sistema'); say(texts()[7:40]); premi('Mostra registro'); time.sleep(1); ck('registro',scrolla('Aggiorna registro',4) is not None); premi('Cerca aggiornamenti di sistema'); time.sleep(2); shot('so'); ck('so chiede',any('3 pacchetti' in t for t in texts()) and not sent('/api/so/installa')); at('Annulla'); premi('Spegni'); shot('avviso-spegni'); ck('spegni chiede',not sent('/api/spegni')); at('Annulla')
sez('Telefono'); shot('imp-telefono'); say(texts()[7:40])
sh('adb shell settings put system font_scale 1.0; adb shell cmd uimode night yes'); time.sleep(3); shot('scuro-telefono'); tab('In coda'); time.sleep(2); shot('scuro-coda'); tab('Deezer'); time.sleep(2); shot('scuro-deezer'); sh('adb shell cmd uimode night no')
# come con moOde: niente sulla porta 80
sh('sudo pkill -f web80.py'); time.sleep(9); tab('Impostazioni'); time.sleep(2); shot('senza'); ck('senza pure-bit niente Rete','Rete' not in texts() and 'Sistema' not in texts() and 'Telefono' in texts()); sez('Audio'); ck('uscite','Uscita prova' in texts()); tab('Radio'); time.sleep(2); ck('radio di MPD','Radio Due' in texts())
say(sh('adb logcat -d -s AndroidRuntime:E')); say([l for l in web() if 'password' in l.lower()][:2])
