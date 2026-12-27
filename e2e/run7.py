# Ordine del menu e vibrazione della pressione lunga su una cartella.
src=open('e2e/run.py').read(); i=src.index("tap('Menu',1); shot('menu')"); exec(src[:i])

def senza(): return [x for x in texts() if 'testo' in x and len(x)<60]
post('/play',{'ids':[102,104,105]}); time.sleep(4); tap('Menu',1); time.sleep(1); tap('Testo'); time.sleep(8); shot('testo'); a=[x for x in texts() if 'Verso' in x]; say(a); ck('testo Deezer',len(a)>1)
time.sleep(24); shot('testo2'); b=[x for x in texts() if 'Verso' in x]; say(b); ck('segue il brano',a[0]!=b[0])
crown(8) if 'crown' in globals() else [sh('adb shell input rotaryencoder scroll --axis SCROLL,-1.0') for _ in range(8)]; time.sleep(1); shot('corona'); c=[x for x in texts() if 'Verso' in x]; say(c); time.sleep(8); shot('ritorno'); say([x for x in texts() if 'Verso' in x])
post('/play',{'ids':[106,108]}); time.sleep(12); t=[x for x in texts() if 'Riga' in x]; shot('senzatempi'); time.sleep(25); u=[x for x in texts() if 'Riga' in x]; say(t,u); ck('senza tempi scorre',t and u and t[0]!=u[0])
post('/command',{'cmd':'next'}); time.sleep(14); t=texts(); ck('Deezer senza tempi, presi da lrclib',not any('Riga' in x for x in t) and len(t)>3 and not any('testo' in x for x in t))
[sh('adb shell input keyevent 4') or time.sleep(1.5) for _ in range(2)]; say(texts()); 
if 'Menu' in texts() and 'Coda' in texts(): tap('Menu',1); time.sleep(1)
tap('Deezer'); time.sleep(3); say(texts()); shot('sezione-mix'); ck('mix nella sezione','Avvia mix' in texts()); tap('Avvia mix'); time.sleep(3); ck('mix parte',blog()[-1][1].get('type')=='mix'); shot('home'); say(texts()); post('/command',{'cmd':'next'}); time.sleep(2); q=dz()['track']['id']; tap('Avvia mix',1); time.sleep(3); ck('mix dalla home',blog()[-1]==['/play',{'type':'mix','id':q}]); shot('home2'); tap('Menu',1); time.sleep(1); tap('Testo'); time.sleep(3)
mpc('clear'); mpc('add vero.mp3'); mpc('play'); time.sleep(12); t=texts(); say(senza(),len(t)); ck('testo MPD da lrclib',len(t)>3 and 'testo non trovato' not in t and 'testo non raggiungibile' not in t); mpc('seek 180'); time.sleep(4); t2=texts(); ck('MPD segue',len(t2)>3 and t2!=t)
say(sh('adb logcat -d -s AndroidRuntime:E'))
