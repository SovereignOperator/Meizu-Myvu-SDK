import re, subprocess, time, sys, os, wave, struct
def sh(*a, t=90):
    try: return subprocess.run(['adb',*a],capture_output=True,text=True,timeout=t,errors='replace').stdout
    except subprocess.TimeoutExpired: return ''
os.makedirs('shots',exist_ok=True)
log=open('shots/result.txt','w')
def say(*a):
    print(*a,flush=True); print(*a,file=log,flush=True)
n=[0]
def shot(name):
    n[0]+=1
    with open(f'shots/{n[0]:02d}-{name}.png','wb') as o: subprocess.run(['adb','exec-out','screencap','-p'],stdout=o,timeout=60)
def nodes():
    x=''
    for _ in range(5):
        sh('shell','rm','-f','/sdcard/u.xml'); sh('shell','uiautomator','dump','/sdcard/u.xml')
        x=sh('shell','cat','/sdcard/u.xml')
        if '<node' in x: break
        time.sleep(1)
    return [(m[0],m[1],(int(m[2])+int(m[4]))//2,(int(m[3])+int(m[5]))//2) for m in re.findall(r'<node [^>]*?text="([^"]*)"[^>]*?class="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x)]
def texts(): return [t for t,*_ in nodes() if t]
def tap(label, exact=False):
    for t,c,x,y in nodes():
        if (t==label if exact else t.lower().startswith(label.lower())) and 'Button' in c:
            sh('shell','input','tap',str(x),str(y)); return True
    return False
def swipe(d=900): sh('shell','input','swipe','540','1700','540',str(1700-d),'400'); time.sleep(1)
def caption_block():
    t=texts()
    i=next((k for k,x in enumerate(t) if x.startswith('Listening') or x.startswith('Starting') or x.startswith('Getting') or 'aptions are' in x or 'speech' in x.lower() and 'phone' in x.lower()),None)
    return t[i:i+2] if i is not None else t[-6:]
P='dev.myvu.sample'
def crash(): return 'FATAL EXCEPTION' in sh('logcat','-d','-s','AndroidRuntime:E')
def beeps(f):
    w=wave.open(f); r=w.getframerate(); ch=w.getnchannels(); out=[]; step=int(r*0.05); i=0
    while True:
        b=w.readframes(step)
        if len(b)<step*2*ch: break
        v=struct.unpack('<%dh'%(len(b)//2),b); a=sum(abs(x) for x in v)/len(v)
        if a>60: out.append(round(i*0.05,2))
        i+=1
    ev=[]
    for t in out:
        if not ev or t-ev[-1][1]>0.4: ev.append([t,t])
        else: ev[-1][1]=t
    return round(i*0.05,1),ev
def speak(tag):
    rec=subprocess.Popen(['parecord','--device=phone.monitor','--file-format=wav','--rate=16000','--channels=1',f'shots/{tag}-phone.wav'])
    time.sleep(1)
    pl=subprocess.Popen(['paplay','--device=speech','speech.wav']); t0=time.time(); k=0
    while pl.poll() is None and time.time()-t0<60:
        time.sleep(2.2); k+=1; shot(f'{tag}-{time.time()-t0:04.1f}s')
    time.sleep(3); shot(tag+'-end'); say(f'[{tag}] on screen at the end:',caption_block())
    rec.terminate(); time.sleep(1)
    try: say(f'[{tag}] sounds the phone made (length, [start,end]):',beeps(f'shots/{tag}-phone.wav'))
    except Exception as e: say('sound check failed',e)
def begin(apk,tag):
    sh('uninstall',P); say(tag,'install:',sh('install','-g',apk,t=180).strip()[-60:]); sh('logcat','-c')
    sh('shell','am','start','-W','-n',P+'/.MainActivity'); time.sleep(4)
def getlog(tag):
    for _ in range(4):
        if tap('Show details'): break
        swipe()
    time.sleep(1)
    for _ in range(5): swipe(1300)
    t=[x for x in texts() if 'captions' in x.lower() and len(x)>60]
    say(f'[{tag}] app log:\n'+('\n'.join(t)).replace('&#10;','\n')[-2500:])
new=sys.argv[1]; old=sys.argv[2]
def status(t): return next((x for x in t if x.startswith(('Listening','Starting','Getting','Captions are','Speech','The speech','This phone has','This phone\'s','Your phone'))),'?')
def sounds(tag):
    a=sh('shell','dumpsys','audio'); i=a.find('PlaybackActivityMonitor'); part=a[i:i+30000]
    ev=[l.strip()[:190] for l in part.splitlines() if 'usage=' in l and ('new' in l or 'player' in l.lower())]
    say(f'[{tag}] sounds other apps started:',len(ev)); [say('   ',e) for e in ev[-12:]]
begin(new,'new'); shot('start'); say(sh('push','speech.raw','/data/local/tmp/speech.raw').strip()[-80:])
sh('shell','chmod','644','/data/local/tmp/speech.raw'); say(sh('shell','run-as '+P+' sh -c "mkdir -p files; cp /data/local/tmp/speech.raw files/speech.raw; ls -la files"').strip())
tap('Start captions'); time.sleep(9); t0=time.time(); tapped=False
def dialog():
    if any(x=='Download' for x in texts()): say('dialog -> tap',tap('Download',exact=True)); return True
    return False
for k in range(7):
    if dialog(): tapped=True; break
    say(k,status(texts())); tap('Stop captions'); time.sleep(1); tap('Start captions'); time.sleep(6)
shot('pack'); time.sleep(40); say('after download:',texts()[-9:]); shot('after-pack')
for attempt in range(4):
    dialog(); tap('Stop captions'); time.sleep(1.5); sounds('before'); tap('Start captions'); t0=time.time()
    while time.time()-t0<30: shot(f'try{attempt}-{time.time()-t0:04.1f}s'); time.sleep(1.2)
    t=texts(); st=status(t); words=t[t.index(st)+1] if st in t and t.index(st)+1<len(t) else ''
    say(f'[new] try {attempt}:',st,'|',words)
    if words and words!='Quick tests': break
    time.sleep(20)
sounds('new'); tap('Smooth'); time.sleep(1); shot('style'); tap('Stop captions'); time.sleep(1); getlog('new'); shot('details'); say('crash:',crash())
begin(old,'old build 6'); tap('Start captions'); time.sleep(25); shot('old'); say('[old]',status(texts())); sounds('old'); tap('Stop captions')
for f in ('shots/new-phone.wav',):
    try: say('beeps in the phone sound:',beeps(f))
    except Exception as e: say('no phone sound recorded',e)
open('shots/logcat.txt','w').write(sh('logcat','-d')[-200000:])
