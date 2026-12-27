# Ordine del menu e vibrazione della pressione lunga su una cartella.
src=open('e2e/run.py').read(); i=src.index("tap('Menu',1); shot('menu')"); exec(src[:i])

def senza(): return [x for x in texts() if 'testo' in x and len(x)<60]
post('/play',{'ids':[102,104,105]}); time.sleep(4); tap('Menu',1); time.sleep(1); tap('Testo'); time.sleep(8); shot('testo'); a=[x for x in texts() if 'Verso' in x]; say(a); ck('testo Deezer',len(a)>1)
say('fine')
