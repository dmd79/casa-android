# Stato vecchio all'apertura e cambio di rete: prima con la versione pubblicata, poi con quella nuova.
import os
src=open('e2e/run2.py').read(); i=src.index("say(sh('adb install"); j=src.index("home(); shot('home-mpd')")
exec(src[:i])
NEW='mpdphone/build/outputs/apk/release/mpdphone-release.apk'
def get(p): return U.urlopen(B+p,timeout=5).read()
def cnt(): return sum(1 for p,b in blog() if b.get('cmd')=='next')
def centre(t):
    for s,b in nodes():
        if s==t and b[3]-b[1]>4: return (b[0]+b[2])//2,(b[1]+b[3])//2
def start(): sh(f'adb shell am start -W -n {PK}/.MainActivity')
def prova(v):
    say('===',v); mpc('clear'); mpc('add /'); mpc('play 1'); time.sleep(1); mpc('pause'); post('/command',{'cmd':'stop'}); time.sleep(1)
    sh(f'adb shell am force-stop {PK}'); start(); time.sleep(6); home()
    # in riproduzione, per avere il tasto a posizione nota
    p=centre('Brano successivo') or centre('Successivo') or centre('Avanti')
    say(texts()); say('tasto',p)
    if not p: shot('senza-tasto'); return
    get('/mute'); time.sleep(.5)
    sh('adb shell input keyevent 3'); time.sleep(1)
    post('/play',{'type':'playlist','id':2}); time.sleep(3)      # come dall'orologio
    a=cnt(); m=mpc('-f %position% current')
    sh(f'adb shell "am start -n {PK}/.MainActivity >/dev/null; sleep 0.4; input tap {p[0]} {p[1]}"'); time.sleep(5); shot('avanti-'+v)
    ck(v+': avanti va a Deezer',cnt()==a+1); ck(v+': MPD resta fermo','[playing]' not in mpc()); ck(v+': si vede Deezer',any('Canzone Deezer' in x for x in texts())); say(dz()['state'],m,texts())
sh('curl -sL -o /tmp/old.apk https://github.com/dmd79/casa-android/releases/latest/download/MpdPhone.apk; ls -l /tmp/old.apk; adb install -r /tmp/old.apk')
exec(src[i:j].replace('adb install -r '+NEW,'adb install -r /tmp/old.apk'))
prova('vecchia'); say(sh('adb install -r '+NEW)); prova('nuova')
# rete: via il Wi-Fi e ritorno, senza modalita' aereo
start(); time.sleep(3); home(); say(sh('adb shell dumpsys connectivity | grep "Active default"')); sh('adb shell svc wifi disable'); time.sleep(12); shot('senza-wifi'); say(sh('adb shell dumpsys connectivity | grep "Active default"')); ck('rete mobile: Deezer c\'e\'','Deezer' in texts())
sh('adb shell svc wifi enable'); time.sleep(25); shot('wifi-torna'); ck('Wi-Fi tornato: Deezer c\'e\'','Deezer' in texts()); ck('collegato',len(texts())>3 and not any('collegamento' in x for x in texts()))
say(sh('adb logcat -d -s AndroidRuntime:E'))
