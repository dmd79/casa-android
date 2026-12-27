# telefono finto. argomento: casa = inoltra al player, via = "telefono fuori casa", muto = non risponde
import socket,struct,sys,threading,time
M=sys.argv[1]; L=open('/tmp/tel.log','a',buffering=1)
def rd(s,n):
    b=b''
    while len(b)<n:
        x=s.recv(n-len(b))
        if not x: raise OSError
        b+=x
    return b
def serve(c):
    k=threading.Lock(); S={}
    def tx(t,i,b=b''):
        with k: c.sendall(struct.pack('>bii',t,i,len(b))+b)
    def pump(i,s):
        try:
            while (b:=s.recv(8000)): tx(2,i,b)
        except OSError: pass
        try: tx(3,i)
        except OSError: pass
    try:
        while True:
            t,i,n=struct.unpack('>bii',rd(c,9)); b=rd(c,n)
            if t==0:
                L.write(f'{M} canale {time.time():.0f}\n')
                if M!='muto': tx(0,0)
            elif t==1:
                if M=='via': tx(3,i,b'telefono fuori casa'); continue
                h,p=b.decode().split('\n'); s=socket.create_connection(('127.0.0.1',int(p))); S[i]=s; threading.Thread(target=pump,args=(i,s),daemon=True).start()
            elif t==2 and i in S: S[i].sendall(b)
            elif t==3 and i in S: S.pop(i).close()
    except OSError: pass
    for s in S.values(): s.close()
    c.close()
s=socket.socket(); s.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1); s.bind(('0.0.0.0',6614)); s.listen(20)
while True: c,_=s.accept(); threading.Thread(target=serve,args=(c,),daemon=True).start()
