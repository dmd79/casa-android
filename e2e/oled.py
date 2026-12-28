# mpd_oled finto: stessa pipe, stesso file di stato, stesso difetto (se arrivano due comandi insieme prende solo il primo)
import os,time
P='/tmp/mpd_oled_ctrl'; F='/tmp/state'
try: os.unlink(P)
except OSError: pass
os.mkfifo(P); os.chmod(P,0o666); fd=os.open(P,os.O_RDWR|os.O_NONBLOCK)
D=[1,0,1,1,50,30,20,50,30,20,420,3.0,2.0,1.5,1.2,1.0]
def rd(): return [float(x) for x in open(F).read().split()]
def wr(): open(F,'w').write(' '.join([str(int(x)) for x in S[:11]]+['%.2f'%x for x in S[11:]])+'\n')
S=D; wr(); L=open('/tmp/oled.log','w',buffering=1)
while True:
    time.sleep(.03)
    try: b=os.read(fd,63)
    except BlockingIOError: continue
    l=b.decode().split('\n'); c=l[0]; L.write(c+(' PERSI '+str(l[1:-1]) if len(l)>2 else '')+'\n')
    i=2 if S[1]==0 else 3
    if c.startswith('set_type:'): S[0]=int(c[9:])
    elif c=='next_screen': S[1]=(S[1]+1)%3
    elif c=='prev_screen': S[1]=(S[1]+2)%3
    elif c=='bars_up' and S[0]<5: S[i]=min(2,S[i]+1)
    elif c=='bars_down' and S[0]<5: S[i]=max(0,S[i]-1)
    elif c.startswith('sens_vu:'): S[10]=int(c[8:])
    elif c=='sens_reload': S[:]=rd()
    elif c.startswith('eq:'): S[11:]=[float(x) for x in c[3:].split(',')]
    else: continue
    time.sleep(.5); wr()
