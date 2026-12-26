# Ordine del menu e vibrazione della pressione lunga su una cartella.
src=open('e2e/run.py').read(); i=src.index("tap('Menu',1); shot('menu')"); exec(src[:i])

def senza(): return [x for x in texts() if 'testo' in x and len(x)<60]
post('/play',{'ids':[104,105,106],'index':1}); time.sleep(3); post('/command',{'cmd':'stop'}); time.sleep(3); tap('Menu',1); tap('Deezer'); time.sleep(3); shot('riprendi'); t=texts(); say(t); ck('voce','Riprendi' in t and 'Canzone Deezer 5 · 2 di 3' in t); tap('Riprendi'); time.sleep(3); shot('ripreso'); ck('riprende',dz()['state']=='playing' and dz()['track']['id']==105); ck('torna al player','Pausa' in texts())
say(sh('adb logcat -d -s AndroidRuntime:E'))
