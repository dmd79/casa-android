# Player di prova sulla porta 80: risponde come serve all'app e scrive ogni richiesta in /tmp/web80.log
import json,time,threading,subprocess,urllib.request as U
from http.server import ThreadingHTTPServer,BaseHTTPRequestHandler
from urllib.parse import urlparse,parse_qs
L=open('/tmp/web80.log','w',buffering=1); lock=threading.Lock()
A=dict(play='Play / pausa',stop='Stop',radio='Radio preferita')
S=dict(versione='9.9',nome='prova',dac='DAC di prova',dac_id='U20',schede=[dict(id='U20',nome='DAC di prova')],formati=dict(S32_LE=[44100,48000,96000,192000]),audio=dict(volume='fisso',dsd='auto',buffer_mb=64,dac=''),
 display=dict(spegni_stop=120,spegni_pausa=600),aspetto=dict(radio='RADIO/Radio Uno.pls'),mpd=True,deezer='collegato',cartelle=[dict(nome='Music',tipo='nfs',server='10.0.0.2',percorso='/music',utente='')],
 tasti=dict(play=['nec:1'],stop=[],radio=[]),azioni=A,servizi=dict(MPD='active',Deezer='active',Display='inactive'),rete=dict(fisso=True,ip='10.0.2.2/24',router='10.0.2.1',dns='10.0.2.1',attesa=None),
 aggiornamento=dict(esito='aggiornato alla 9.9',chiave=False),so=dict(nome='Sistema di prova',nucleo='6.1',protetta=False,protetta_ora=False),temperatura=48,acceso=93784,corrente='regolare',errori_dac=0,ssh=True,prova=dict(corso=False,righe=[],esito=None))
R=[dict(n='Radio Uno',p='RADIO/Radio Uno.pls',c='http://10.0.2.2:6611/cover/1.png'),dict(n='Radio Due',p='RADIO/Radio Due.pls',c=None)]
def mpc(*a): return subprocess.run(['mpc',*a],capture_output=True,text=True).stdout
def dz(p): return json.load(U.urlopen('http://127.0.0.1:6611/api'+p,timeout=5))
def voce(t,i): return dict(uri=f"deezer:track/{t['id']}",t=t['title'],s=f"{t['artist']} · {t['album']}",a=t['artist'],al=t['album'],d=200,id=i,c=t.get('cover'),radio=False)
ultimo=['mpd']
def ora():
    d=dz('/status'); b=dict(dac=True,fisso=True,volume=None,errore=None,deezer=True,riprendi=d.get('resume'),perfetto=None,perche='',uscita=None)
    if d['state'] in('playing','paused','loading'):
        ultimo[0]='dz'; t=d['track'] or {}
        return b|dict(chi='deezer',stato=dict(playing='play',paused='pause',loading='load')[d['state']],pos=d['elapsed'] or 0,durata=200,indice=d['index'],totale=d['length'],casuale=False,ripeti=0,coda=f"d{d['length']}{t.get('id')}",brano=voce(t,d['index']) if t else None,audio='FLAC · 44,1 kHz · 16 bit',perfetto=True,perche='nessuna modifica',uscita=dict(formato='S32_LE',frequenza=44100))
    st=mpc('status','%state%').strip(); f=mpc('current','-f','%file%').strip()
    if st in('playing','paused'): ultimo[0]='mpd'
    if st not in('playing','paused') and d.get('resume') and ultimo[0]=='dz':
        q=dz('/queue')['queue']; i=d['resume']['index']
        return b|dict(chi='deezer',stato='stop',pos=9,durata=200,indice=i,totale=len(q),casuale=False,ripeti=0,coda=f'd{len(q)}fermo',brano=voce(q[i],i),audio='')
    r='://' in f
    return b|dict(chi='mpd',stato={'playing':'play','paused':'pause'}.get(st,'stop'),pos=0,durata=0,indice=0,totale=1,casuale=False,ripeti=0,coda='m1',audio='MP3 · 44,1 kHz',perfetto=False if st=='playing' else None,perche='brano compresso con perdita',uscita=dict(formato='S32_LE',frequenza=44100),
        brano=dict(uri=f,t='Brano in onda' if r else f,s='Artista · Radio Uno' if r else '',a='Artista',al='',d=0,id=1,c='http://10.0.2.2:6611/cover/3.png' if r else None,radio=r))
def oled(p,b=None): return json.load(U.urlopen(U.Request('http://127.0.0.1:8080'+p,json.dumps(b).encode() if b else None,{'Content-Type':'application/json'}),timeout=6))
class E(Exception): pass
def post(p,d):
    if p=='/api/display': oled('/cmd',d); return {}
    if p=='/api/display/spegni': S['display'].update(d)
    elif p=='/api/audio': S['audio'].update(d)
    elif p=='/api/cartelle/salva':
        if d['server']=='1.1.1.1': S['cartelle']=[c for c in S['cartelle'] if c['nome']!=d['nome']]+[{k:d[k] for k in('nome','tipo','server','percorso','utente')}]; raise E('salvata, ma il NAS non risponde')
        S['cartelle'].append(d); return dict(messaggio='Collegata: 3 elementi. Aggiorno la libreria.')
    elif p=='/api/cartelle/togli': S['cartelle']=[c for c in S['cartelle'] if c['nome']!=d['nome']]
    elif p=='/api/tasto':
        time.sleep(1)
        if d['azione']=='stop': raise E('nessun tasto ricevuto')
        S['tasti'][d['azione']].append('rc5:7'); return dict(codice='rc5:7',messaggio='')
    elif p=='/api/tasto/togli': S['tasti'][d['azione']]=[]
    elif p=='/api/deezer/collega':
        if d['password']!='giusta': raise E("Deezer non ha accettato l'accesso, o non risponde")
        S['deezer']='collegato'
    elif p=='/api/aspetto': S['aspetto'].update(d)
    elif p=='/api/radio/salva': R.append(dict(n=d['nome'],p=f"RADIO/{d['nome']}.pls",c=d['immagine'] or None))
    elif p=='/api/radio/togli': R[:]=[r for r in R if r['p']!=d['p']]
    elif p=='/api/prova': S['prova'].update(corso=False,esito=True,righe=['44100 Hz 16 bit: 88200 campioni, 0 diversi'])
    elif p=='/api/rete': S['rete'].update(fisso=d['fisso'],ip=d['ip'],attesa=dict(prima='x',ip=d['ip']))
    elif p=='/api/rete/conferma': S['rete']['attesa']=None
    elif p=='/api/so/cerca': return dict(quanti=3,elenco=['a','b','c'],peso='12 MB',nucleo=True)
    elif p=='/api/ssh': S['ssh']=d['attivo']
    return {}
class H(BaseHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def log_message(s,*a): pass
    def out(s,c,o):
        b=json.dumps(o,ensure_ascii=False).encode(); s.send_response(c); s.send_header('Content-Type','application/json'); s.send_header('Content-Length',str(len(b))); s.end_headers(); s.wfile.write(b)
    def do_GET(s):
        u=urlparse(s.path); q={k:v[0] for k,v in parse_qs(u.query).items()}; p=u.path
        if p!='/api/ora': L.write('GET '+s.path+'\n')
        try: s.out(200,ora() if p=='/api/ora' else S if p=='/api/stato' else dict(radio=R) if p=='/api/radio' else dict(stazioni=[dict(n='Radio Nuova',u='https://x.y/z',i='',s='IT · MP3 · 128 kbit/s')]) if p=='/api/radio/cerca' else oled('/state')|dict(spegni=S['display']) if p=='/api/display' else dict(righe='riga 1\nriga 2') if p=='/api/registro' else {'pure-bit':1} if p=='/api/backup' else 1/0)
        except ZeroDivisionError: s.out(404,dict(errore='non trovato'))
    def do_POST(s):
        d=json.loads(s.rfile.read(int(s.headers['Content-Length']))); L.write('POST '+s.path+' '+json.dumps(d,ensure_ascii=False)+'\n')
        try: s.out(200,dict(ok=True,**post(s.path,d)))
        except E as e: s.out(409,dict(errore=str(e)))
ThreadingHTTPServer(('0.0.0.0',80),H).serve_forever()
