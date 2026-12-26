# Stato vecchio all'apertura e cambio di rete: prima con la versione pubblicata, poi con quella nuova.
import os
src=open('e2e/run2.py').read(); i=src.index("say(sh('adb install"); j=src.index("home(); shot('home-mpd')")
exec(src[:i])
NEW='mpdphone/build/outputs/apk/release/mpdphone-release.apk'
# MPD chiude il collegamento dei comandi dopo 10 secondi di silenzio, come quando il telefono dorme
sh('mpc stop; pkill mpd; sleep 1; echo \'connection_timeout "10"\' >> /tmp/t/mpd.conf; (cd /tmp/t && mpd mpd.conf); sleep 2; mpc play 1; mpc pause')
def prova(v):
    say('===',v); sh(f'adb shell am force-stop {PK}'); sh(f'adb shell am start -W -n {PK}/.MainActivity'); time.sleep(5); home(); ck(v+': Deezer all inizio','Deezer' in texts())
    post('/play',{'type':'playlist','id':2}); time.sleep(3); r=[]
    for i in range(8): time.sleep(7); t=texts(); r.append(('Deezer' in t, any('Canzone Deezer' in x for x in t)))
    say(r); shot(v); ck(v+': Deezer c e ancora',sum(a and b for a,b in r)>=6 and r[-1]==(True,True))
sh('curl -sL -o /tmp/old.apk https://github.com/dmd79/casa-android/releases/latest/download/MpdPhone.apk; ls -l /tmp/old.apk; adb install -r /tmp/old.apk')
exec(src[i:j].replace('adb install -r '+NEW,'adb install -r /tmp/old.apk'))
prova('vecchia'); say(sh('adb install -r '+NEW)); prova('nuova')
say(sh('adb logcat -d -s AndroidRuntime:E'))
