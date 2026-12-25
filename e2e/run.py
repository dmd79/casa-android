import subprocess as sp, time, re, os, xml.etree.ElementTree as ET
os.makedirs('shots',exist_ok=True); PK='me.synology.davidevinavil.launcher'; log=open('shots/log.txt','w')
def sh(c): return sp.run(c,shell=True,capture_output=True,text=True,timeout=120).stdout
def say(*a): print(*a,flush=True); print(*a,file=log,flush=True)
n=0; lost=0
def shot(name):
    global n; n+=1; sh(f'adb exec-out screencap -p > shots/{n:02d}-{name}.png')
def nodes():
    for _ in range(4):
        sh('adb shell uiautomator dump /sdcard/u.xml'); x=sh('adb shell cat /sdcard/u.xml')
        try: return [(e.get('text') or e.get('content-desc') or '',[int(v) for v in re.findall(r'\d+',e.get('bounds'))]) for e in ET.fromstring(x).iter('node')]
        except Exception: time.sleep(1)
    return []
def tap(t,tries=5):
    for i in range(tries):
        if i==0:
            for s,b in nodes():
                if s==t: say('  tocco',t,b)
        for s,b in nodes():
            if s==t and b[3]-b[1]>4: sh(f'adb shell input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.5); return True
        sh('adb shell input swipe 227 300 227 190 300'); time.sleep(.8)
    say('NON TROVATO',t,[s for s,_ in nodes() if s]); shot('perso')
    global lost; lost+=1
    if lost>6: say(sh('adb logcat -d -s AndroidRuntime:E')); raise SystemExit(1)
    return False
def back(): sh('adb shell input keyevent 4'); time.sleep(1.2)
def mpc(c=''): return sh('mpc '+c)
def ck(name,b): say('ok  ' if b else 'FAIL',name)
def texts(): return [s for s,_ in nodes() if s]

sh('adb shell settings put global stay_on_while_plugged_in 7; adb shell svc power stayon true; adb shell settings put global hide_error_dialogs 1')
say(sh('adb install -r launcher/build/outputs/apk/release/launcher-release.apk')); sh('adb logcat -c')
sh('adb shell input keyevent 224'); sh(f'adb shell am start -W -n {PK}/.MainActivity')
for _ in range(40):
    if 'Le mie app' in texts(): break
    time.sleep(3)
time.sleep(2); shot('vuota'); say(texts())
def pick(slot,app):
    for i in range(6):
        r=[b for s,b in nodes() if s==str(slot)]
        if r and 60<r[0][1]<400: break
        sh('adb shell input swipe 227 300 227 200 300'); time.sleep(1)
    b=r[0]; sh(f'adb shell input tap 200 {(b[1]+b[3])//2}'); time.sleep(2.5); 
    if slot==1: shot('scelta'); say(texts())
    tap(app,14); time.sleep(1.5)
pick(1,'Settings'); pick(2,'Alarm'); pick(3,'Timer'); pick(4,'Contacts')
for _ in range(3): sh('adb shell input swipe 227 150 227 380 200')
time.sleep(1.5); shot('piena'); say(texts())
D='adb shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE --es operation '
say(sh(D+f'add-tile --ecn component {PK}/.AppsTile')); time.sleep(6); S='adb shell am broadcast -a com.google.android.wearable.app.DEBUG_SYSUI --es operation show-tile --ei index 0'
sh('adb shell input keyevent 224; adb shell input keyevent 3'); time.sleep(3); say(sh(S)); time.sleep(8); shot('scheda'); say(texts())
def top(): return sh('adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity"').strip()
def show(): sh('adb shell input keyevent 3'); time.sleep(2); sh(S); time.sleep(5)
P={'1':(156,88),'2':(298,88),'3':(81,227),'4':(373,227),'5':(156,366),'6':(298,366)}
def hit(n): x,y=P[n]; sh(f'adb shell input tap {x} {y}'); time.sleep(4)
hit('1'); t=top(); say(t); ck('posto 1 apre Impostazioni','settings' in t.lower()); shot('aperta')
show(); hit('4'); t=top(); say(t); ck('posto 4 apre Contatti','contacts' in t.lower())
show(); hit('5'); ck('posto 5 apre la scelta','Posto 5' in texts()); show(); hit('6'); say(top(),texts()); ck('posto vuoto apre la scelta','Posto 6' in texts()); shot('posto6'); tap('Stopwatch',14); time.sleep(4); shot('scheda-dopo'); say(top(),texts())
show(); shot('scheda-6'); hit('6'); t=top(); say(t); ck('posto 6 apre il cronometro',PK not in t and 'home' not in t.lower())
sh(f'adb shell am start -W -n {PK}/.MainActivity'); time.sleep(3); pick(1,'Contacts'); t=texts(); [sh('adb shell input swipe 227 330 227 150 400') for _ in range(2)]; time.sleep(1.5); t+=texts(); say(t); ck('scambio','Settings' in t and 'Contacts' in t); [sh('adb shell input swipe 227 150 227 380 200') for _ in range(3)]; time.sleep(1); shot('scambio')
pick(2,'Lascia vuoto'); say(texts()); ck('svuotato','Alarm' not in texts()); show(); shot('scheda-scambio')
say(sh('adb logcat -d -s AndroidRuntime:E'))
