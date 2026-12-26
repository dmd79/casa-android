# Ordine del menu e vibrazione della pressione lunga su una cartella.
src=open('e2e/run.py').read(); i=src.index("tap('Menu',1); shot('menu')"); exec(src[:i])
tap('Menu',1); time.sleep(1); shot('menu'); t=texts(); sh('adb shell input swipe 227 330 227 200 400'); time.sleep(1); shot('menu2')
for x in texts():
    if x not in t: t.append(x)
say(t); o=[x for x in t if x in('Cartelle','Deezer','Playlist','Radio','Volume','Casuale')]; say(o); ck('ordine',o[:5]==['Cartelle','Deezer','Playlist','Radio','Volume'])
def vib(): return [x.strip()[:260] for x in sh('adb shell dumpsys vibrator_manager').split('\n') if PK in x]
sh('adb shell input swipe 227 200 227 330 300'); time.sleep(1); tap('Cartelle'); time.sleep(3); shot('cartelle'); d=[(s,b) for s,b in nodes() if s in('NAS','RADIO','CD 2') or 'album' in s]; say(d)
a=len(vib()); b=d[0][1]; x,y=(b[0]+b[2])//2,(b[1]+b[3])//2; sh(f'adb shell input swipe {x} {y} {x} {y} 900'); time.sleep(1.5); shot('premuto'); v=vib(); say(texts()); say(v[-3:])
ck('chiede dove mettere','Aggiungi in coda' in texts()); ck('vibrazione chiesta',len(v)>a)
a=len(vib()); sh('adb shell input keyevent 4'); time.sleep(1.5); sh('adb shell input keyevent 4'); time.sleep(1.5); say(texts()); tap('Deezer'); time.sleep(3); v=vib(); say(v[-2:]); ck('vibra scegliendo Deezer',len(v)>a)
tap('Lista Deezer 2',6); time.sleep(2); tap('Canzone Deezer 5',8); time.sleep(1.5); shot('brano'); say(texts()); ck('voce mix','Avvia mix' in texts()); tap('Avvia mix'); time.sleep(3); say(blog()[-1]); ck('mix',blog()[-1]==['/play',{'type':'mix','id':105}]); shot('mix'); ck('suona',dz()['track']['title']=='Canzone Deezer 5' and dz()['length']==11)
tap('Brano successivo',1); time.sleep(2); k=dz()['track']['id']; tap('Menu',1); time.sleep(1); sh('adb shell input swipe 227 330 227 220 400'); time.sleep(1); shot('menu-mix'); say(texts()); tap('Avvia mix'); time.sleep(3); ck('mix da quello in corso',blog()[-1]==['/play',{'type':'mix','id':k}]); shot('mix2')
say(sh('adb logcat -d -s AndroidRuntime:E'))
