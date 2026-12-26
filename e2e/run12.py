# Ordine del menu e vibrazione della pressione lunga su una cartella.
src=open('e2e/run.py').read(); i=src.index("tap('Menu',1); shot('menu')"); exec(src[:i])

def senza(): return [x for x in texts() if 'testo' in x and len(x)<60]
post('/play',{'ids':[104,105]}); time.sleep(4); tap('Menu',1); time.sleep(1); tap('Aggiungi a playlist'); time.sleep(3); shot('scelta'); t=texts(); say(t); ck('solo le mie','Lista Deezer 1' in t and 'Lista Deezer 2' not in t); tap('Lista Deezer 1'); time.sleep(.7); shot('fatto'); ck('brano in corso',blog()[-1]==['/playlist/add',{'playlist':1,'track':104}])
sh('adb shell input keyevent 4'); time.sleep(1.5); tap('Menu',1) if 'Coda' in texts() else None; time.sleep(1); tap('Deezer'); time.sleep(3); tap('Lista Deezer 2',6); time.sleep(3); tap('Canzone Deezer 5',8); time.sleep(1.5); tap('Aggiungi a playlist'); time.sleep(3); tap('Lista Deezer 3',5); time.sleep(1); say(blog()[-1]); ck('dal menu del brano',blog()[-1]==['/playlist/add',{'playlist':3,'track':105}]); shot('doppio')
say(sh('adb logcat -d -s AndroidRuntime:E'))
