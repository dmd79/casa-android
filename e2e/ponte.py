# Ponte Deezer finto per le prove: segue API.md; comanda un MPD vero per l'esclusione.
import json,threading,time,subprocess,sys,random
from http.server import ThreadingHTTPServer,BaseHTTPRequestHandler
from urllib.parse import urlparse,parse_qs
H='http://'+(sys.argv[1] if len(sys.argv)>1 else '127.0.0.1')+':6611'; MPC=['mpc','-p',sys.argv[2] if len(sys.argv)>2 else '6600']
T=[dict(type='track',id=100+i,title=f'Canzone Deezer {i}',artist='Artista D',album=f'Album D{i//5}',album_id=50+i//5,cover=f'{H}/cover/{i//5}.png',duration=200,available=i!=3) for i in range(40)]
T[8].update(title='Bohemian Rhapsody',artist='Queen',album='A Night at the Opera')
PL=[dict(type='playlist',id=i,title=f'Lista Deezer {i}',artist='io',cover=f'{H}/cover/{i}.png',tracks=12,mine=i!=2) for i in range(1,7)]
AL=[dict(type='album',id=50+i,title=f'Album D{i}',artist='Artista D',cover=f'{H}/cover/{i}.png',tracks=5) for i in range(8)]
L=threading.Condition(); S=dict(state='stopped',version=1,index=0,shuffle=False,repeat='none',flow=False,reason=None); Q=[]; pos=[0.0,time.time()]; log=[]
def el(): return min(200,pos[0]+(time.time()-pos[1] if S['state']=='playing' else 0))
def st():
    if S['state']=='offline': return dict(ok=True,state='offline')
    t=Q[S['index']] if Q and S['state']!='stopped' else None
    res=dict(resume=dict(index=S['index'],elapsed=9,title=Q[S['index']]['title'],artist='x')) if Q and S['state']=='stopped' else {}
    return dict(ok=True,**S,**res,elapsed=el() if t else None,duration=200.0 if t else None,length=len(Q),track=t and dict(id=t['id'],title=t['title'],artist=t['artist'],album=t['album'],cover=t['cover'],codec='flac',bitrate=900,sample_rate=44100,bits=16))
def bump(): S['version']+=1; L.notify_all()
def setp(s): pos[:]=[s,time.time()]
X={}
def tracks(b):
    if 'ids' in b: return [next(t for t in T if t['id']==i) for i in b['ids']]
    t=b['type']
    if t=='track': return [x for x in T if x['id']==b['id']]
    if t=='album': return [x for x in T if x['album_id']==b['id']]
    if t=='playlist': return T[b['id']:b['id']+12]+[T[i-100] for i,q in X.get(b['id'],[]) if time.time()>q]   # il catalogo e' in ritardo di 2 s
    if t=='favorites': return T[:20]
    if t=='mix': return [x for x in T if x['id']==b['id']]+random.sample(T[20:],10)
    if t=='flow': return random.sample(T,10)
    raise ValueError('tipo non valido')
def mpdplaying(): return '[playing]' in subprocess.run(MPC,capture_output=True,text=True).stdout
def start():
    subprocess.run(MPC+['pause'],capture_output=True) if mpdplaying() else None
    S.update(state='loading',reason=None); setp(0); bump()
    def go():
        time.sleep(.6)
        with L:
            if S['state']=='loading': S['state']='playing'; setp(0); bump()
    threading.Thread(target=go).start()
def watch():
    while True:
        time.sleep(.3)
        if S['state'] in('playing','loading') and mpdplaying():
            time.sleep(.2)
            if mpdplaying():
                with L: S.update(state='stopped'); bump()
threading.Thread(target=watch,daemon=True).start()
mute=[0]
class R(BaseHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def log_message(s,*a): pass
    def out(s,c,o,ct='application/json'):
        b=o if isinstance(o,bytes) else json.dumps(o).encode()
        s.send_response(c); s.send_header('Content-Type',ct); s.send_header('Content-Length',str(len(b))); s.end_headers(); s.wfile.write(b)
    def do_GET(s):
        u=urlparse(s.path); q={k:v[0] for k,v in parse_qs(u.query).items()}; p=u.path
        if p.startswith('/cover/'):
            return s.out(200,open('/tmp/t/c%d.png'%(int(p[7:-4])%8),'rb').read(),'image/png')
        if p=='/api/spectrum':
            import math
            n=int(q['bars']); s.send_response(200); s.send_header('Connection','close'); s.end_headers(); s.close_connection=True; log.append(['spettro',n]); k=0
            try:
                while 1:
                    k+=1; t=time.time(); b=max(0,math.sin(t*6.2))**6
                    s.wfile.write(bytes(int(min(255,255*(.1+.45*abs(math.sin(t*(2+i%5)+i*1.7))+b*.5*(1-i/n))*(1.1-.7*i/n))) for i in range(n))); time.sleep(.033)
            except OSError: log.append(['spettro chiuso',n]); return
        if p=='/log': return s.out(200,log)
        if p=='/mute': mute[0]+=1; return s.out(200,{})
        if p=='/offline':
            with L: S['state']='offline'; bump(); return s.out(200,{})
        if p=='/online':
            with L: S['state']='stopped'; bump(); return s.out(200,{})
        p=p.removeprefix('/api')
        if p=='/status':
            if 'version' in q:
                g=mute[0]
                with L: L.wait_for(lambda:S['version']!=int(q['version']),min(50,float(q.get('wait',25))))
                if mute[0]!=g: time.sleep(70); s.close_connection=True; return
            return s.out(200,st())
        if p=='/queue': return s.out(200,dict(st(),queue=Q))
        if p.startswith('/lyrics/'):
            if int(p[8:]) in (106,108): return s.out(200,dict(ok=True,text='\n'.join(f'Riga {i} senza tempi' for i in range(1,61)),lines=[]))
            if int(p[8:])%2: return s.out(404,dict(ok=False,error='Deezer non ha il testo di questo brano'))
            v=[dict(ms=i*4000,text=f'Verso di prova numero {i} del testo finto') for i in range(1,45)]; return s.out(200,dict(ok=True,text='x',lines=v))
        if S['state']=='offline': return s.out(503,dict(ok=False,error='pleezer è spento'))
        if p=='/my/playlists': return s.out(200,dict(ok=True,items=PL))
        if p=='/my/albums': return s.out(200,dict(ok=True,items=AL))
        if p=='/my/tracks': return s.out(200,dict(ok=True,items=T[:20]))
        if p=='/search':
            if q['q']=='errore': return s.out(502,dict(ok=False,error='Deezer non risponde alla ricerca'))
            return s.out(200,dict(ok=True,items=dict(track=T[:10],album=AL,playlist=PL,artist=[dict(type='artist',id=7,title='Artista D',artist='',cover=f'{H}/cover/2.png')])[q['type']]))
        for k in('album','playlist','artist'):
            if p.startswith(f'/{k}/'): return s.out(200,dict(ok=True,items=T[:10] if k=='artist' else tracks(dict(type=k,id=int(p.split('/')[2])))))
        s.out(404,dict(ok=False,error='percorso sconosciuto'))
    def do_POST(s):
        b=json.loads(s.rfile.read(int(s.headers.get('Content-Length',0))) or '{}'); p=s.path.removeprefix('/api'); log.append([p,b])
        if s.headers.get('Content-Type')!='application/json': return s.out(415,dict(ok=False,error='serve application/json'))
        if p=='/playlist/add': X.setdefault(b['playlist'],[]).append((b['track'],time.time()+2))
        if p=='/playlist/add': return s.out(200,dict(ok=True)) if b['playlist']!=3 else s.out(409,dict(ok=False,error="il brano c'è già in questa playlist"))
        with L:
            if p=='/play':
                Q[:]=tracks(b); 
                if b.get('shuffle'): random.shuffle(Q)
                S.update(index=b.get('index',0),flow=b.get('type')=='flow',shuffle=bool(b.get('shuffle'))); start()
            elif p=='/add': Q.extend(tracks(b)); bump()
            elif p=='/command':
                c=b['cmd']
                if c=='toggle': c='pause' if S['state']=='playing' else 'resume'
                if c=='pause': setp(el()); S['state']='paused'; bump()
                elif c=='resume' and S['state']=='stopped': start()
                elif c=='resume': e=el(); S['state']='playing'; setp(e); bump()
                elif c=='stop': S['state']='stopped'; bump()
                elif c in('next','previous','jump'): S['index']=b['index'] if c=='jump' else max(0,min(len(Q)-1,S['index']+(1 if c=='next' else -1))); start()
                elif c=='seek': setp(float(b['seconds'])); bump()
                elif c=='repeat': S['repeat']=b['mode']; bump()
                elif c=='shuffle':
                    if S['flow']: return s.out(409,dict(ok=False,error='con Flow non si può'))
                    S['shuffle']=b['on']; bump()
                else: return s.out(400,dict(ok=False,error='comando sconosciuto'))
            r=st()
        s.out(200,r)
ThreadingHTTPServer(('0.0.0.0',6611),R).serve_forever()
