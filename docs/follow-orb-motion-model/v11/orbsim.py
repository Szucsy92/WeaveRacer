import math, random
from world import trees_near
PI=math.pi
BASE=8.4
LEVELS={'EASY':(0.57,140.0,13.0),'NORMAL':(0.63,110.0,14.0),'HARD':(0.69,80.0,15.0)}
def wrap(a):
    while a>PI: a-=2*PI
    while a<-PI: a+=2*PI
    return a
def sm01(x):
    x=min(1.0,max(0.0,x)); return x*x*(3-2*x)
def clamp(x,a,b): return a if x<a else b if x>b else x
def curve(p,t,ph):
    if p==1: return 0.80*math.sin(0.55*t+ph)+0.25*math.sin(1.30*t+ph*1.7)
    if p==2: return 0.70*math.sin(0.18*t+ph)+0.35*math.sin(0.47*t+ph*0.6)+0.10*math.sin(1.7*t)
    return 0.45*math.sin(0.31*t+ph)+0.30*math.sin(0.77*t+ph*0.5)+0.18*math.sin(1.9*t+ph*1.9)
class O: pass

# ---- configurations -------------------------------------------------------------------------------
CUR=dict(mood=False,cone=False,zig0=17.0,zig1=9.0,wa=1.2,devc=0.35,cruise=15.0,hard=0.0,startle=0.10,rmax=1.22,rmin=0.85)
NEW=dict(mood=True, cone=True, zig0=9.0, zig1=10.0,wa=1.2,devc=0.35,cruise=13.0,hard=1.0,startle=0.12,rmax=1.22,rmin=0.85,
         track=0.55,lure_gap=0.8,lure_max=5.5,cr_min=4.0,cr_span=6.0,rec_min=3.5,rec_add=4.0,wa_near=2.0,panic=0.45)

def keep_out(o,keep,st,clear=0.70):
    near=trees_near(o.x,o.z,8.0,keep); touched=False
    for _ in range(48):
        any_=False
        for (tx,tz,cx,cz) in near:
            ddx=o.x-tx; ddz=o.z-tz
            if ddx*ddx+ddz*ddz>25: continue
            ax=cx+clear; az=cz+clear
            if ddx==0 and ddz==0: ddx=0.01*math.cos(o.h); ddz=-0.01*math.sin(o.h)
            e=math.hypot(ddx/ax,ddz/az)
            if e>=1: continue
            any_=True; touched=True
            o.x=tx+ddx/e; o.z=tz+ddz/e
            dl=math.hypot(ddx,ddz); ux=ddx/dl; uz=ddz/dl
            vx=-math.sin(o.h)*o.v; vz=-math.cos(o.h)*o.v; vn=vx*ux+vz*uz
            if vn<0:
                vx-=vn*ux; vz-=vn*uz
                if not o.slid:
                    o.slid=True
                    if math.hypot(vx,vz)<0.2*o.v:
                        tx_=-uz; tz_=ux; awx=o.x-o.rx; awz=o.z-o.rz; tw=tx_*awx+tz_*awz
                        if abs(tw)>0.15*math.hypot(awx,awz): sg=1.0 if tw>=0 else -1.0
                        else: sg=1.0 if (-tx_*math.cos(o.h)+tz_*math.sin(o.h))*o.bias>=0 else -1.0
                        tgt=math.atan2(-(tx_*sg),-(tz_*sg))
                    else: tgt=math.atan2(-vx,-vz)
                    o.snap=clamp(o.snap+wrap(tgt-o.h)*0.35,-1.2,1.2); o.om*=0.75
        if not any_: break
    return touched

def prep(o,near,margin):
    out=[]
    for (tx,tz,cx,cz) in near:
        ax=cx+margin; az=cz+margin
        e2=((o.x-tx)/ax)**2+((o.z-tz)/az)**2
        out.append((tx,tz,ax,az,1.0 if e2>=1.0 else e2*0.81))
    return out

def look(o,keep,hstar,cone,wish,cap,C,gap):
    v=max(o.v,4.0); L=min(10.0+1.8*v,34.0)
    near2=prep(o,trees_near(o.x,o.z,L+6,keep),0.80)
    waE=C['wa']+(C['wa_flee'] if C.get('b3') and o.beh==2 else 0.0)+(C['wa_near']*(1-sm01((gap-10)/12)) if C['cone'] else 0.0)
    bj=-1e18; best=(0.0,L)
    for c in (-1.0,-0.7,-0.45,-0.25,-0.1,0.0,0.1,0.25,0.45,0.7,1.0):
        omc=c*cap; x=o.x; z=o.z; h=o.h; free=L; k=0; hmid=None
        while k<L:
            k+=1
            om=o.om+(omc-o.om)*min(1.0,(k/v)/0.5)
            hm=h+om/v*0.5; x+=-math.sin(hm); z+=-math.cos(hm); h+=om/v
            if hmid is None and k>=L*0.5: hmid=h
            hit=False
            for (tx,tz,ax,az,thr) in near2:
                ddx=x-tx
                if ddx>5 or ddx<-5: continue
                ddz=z-tz
                if ddz>5 or ddz<-5: continue
                if (ddx/ax)**2+(ddz/az)**2<thr: hit=True; break
            if hit: free=k-1; break
        if hmid is None: hmid=h
        dev=max(abs(wrap(h-hstar))-(cone if C['cone'] else C['devc']),0.0)
        if C['cone']: dev=max(dev,0.8*max(abs(wrap(hmid-hstar))-cone,0.0))
        J=8.0*min(1.0,free/L)-waE*dev-0.6*abs(omc-wish)/cap-0.5*abs(omc-o.goal)/cap
        if J>bj: bj=J; best=(omc,free)
    return best

def step(o,t,dt,runner,fast,keep,C,st):
    rx,rz,rh=o.rx,o.rz,o.rh
    gap=math.hypot(o.x-rx,o.z-rz); o.slid=False
    catchD=8.0*(1+0.5*fast); o.age+=dt
    cap=0.85*1.5*clamp(o.v/runner,0.7,1.3)
    live=1+0.04*math.sin(0.53*t+0.7)+0.02*math.sin(1.31*t+2.2)
    cruise=C['cruise']+3.5*fast*(1 if not C['mood'] else 0.85)+2.5*sm01((o.age-1)/8)+1.5*math.sin(0.17*t+o.ph)
    goal=cruise
    if C.get('b3'):
        b=o.beh
        if b==2 and gap>C['flee_out']*catchD: b=1
        elif b!=2 and gap<C['flee_in']*catchD: b=2
        elif b==1 and gap>C['wind_in']: b=0
        elif b==0 and gap<C['wind_out']: b=1
        o.beh=b
        goal=[C['g_wind'],C['g_drift']*catchD,C['g_flee']+3.0*fast][b]
    if C['mood'] and not C.get('b3'):
        o.moodT-=dt
        if o.mood==0:
            if o.moodT<=0 and 1.15*catchD<gap<30 and o.ghost<=0 and o.escT<=0:
                o.mood=1; o.moodT=C['lure_max']
            elif o.moodT<=0: o.moodT=1.0
        elif o.mood==1:
            if gap<catchD*C.get('abort',1.0):
                o.boost=max(o.boost,C['startle']); o.mood=2; o.moodT=C['rec_min']; st['startles']+=1
            elif o.moodT<=0: o.mood=0; o.moodT=C['cr_min']+C['cr_span']*o.rnd.random()
        else:
            if o.moodT<=0 and gap>=(cruise+C['rec_add'])*0.95: o.mood=0; o.moodT=C['cr_min']+C['cr_span']*o.rnd.random()
        goal=cruise if o.mood==0 else (C['lure_gap']*catchD if o.mood==1 else cruise+C['rec_add'])
    elif not C.get('b3'):
        if gap<catchD: o.boost=max(o.boost,clamp((catchD-gap)/catchD,0,1)*C['startle'])
    aw=clamp((gap-22)/18,0,1); o.assist+=(aw-o.assist)*min(1,dt*(0.25 if aw>o.assist else 0.12))
    o.boost*=math.exp(-1.1*dt if not C['mood'] else -0.8*dt)
    rmin=C['rmin'] if not(C['mood'] and o.mood==1) else C.get('lure_rmin',0.85); rmax=C['rmax']+(0.03 if (C['mood'] and o.mood==2) else 0)
    ratio=clamp(1+0.025*(goal-gap),rmin,rmax)
    if C['mood'] and gap<C['panic']*catchD: ratio=max(ratio,1.08)
    ratio*=live*(1+o.boost)*(1-0.10*o.assist)*(1-0.18*min(1,abs(o.om)/cap))
    target=runner*clamp(ratio,0.7,rmax+0.08)
    o.v+=clamp((target-o.v)*min(1,dt/0.5),-5.0*dt,3.5*dt)
    # --- route
    o.escT=max(0,o.escT-dt)
    if o.blend<0 and t>=o.nextSw:
        o.planB=(o.plan+1+o.rnd.randrange(2))%3; o.phB=o.rnd.random()*2*PI; o.blend=0.0
    mix=0.0
    if o.blend>=0:
        o.blend+=dt; mix=sm01(o.blend/4.5)
        if o.blend>=4.5: o.plan=o.planB; o.ph=o.phB; o.blend=-1; mix=0; o.nextSw=t+6+7.5*o.rnd.random()
    route=(1-mix)*curve(o.plan,t,o.ph)+(mix*curve(o.planB,t,o.phB) if mix>0 else 0)
    mood_=1+0.2*math.sin(0.13*t+o.ph)+0.1*math.sin(0.37*t+2*o.ph)
    ramp=sm01(o.age/2.5)
    zig=sm01((gap-C['zig0'])/C['zig1'])
    if C.get('b3'): zig=[1.0,0.35,0.0][o.beh]
    if C['mood'] and not C.get('b3') and o.mood==2: zig=min(zig,0.25)
    wish=(route*mood_*0.45+0.05*math.sin(2.3*t+o.ph*2.1)+0.03*math.sin(3.9*t+o.ph))*ramp*zig
    o.planF+=(wish-o.planF)*min(1,dt*2.1)
    awayH=math.atan2(-(o.x-rx),-(o.z-rz)); dA=wrap(o.h-awayH)
    flexMax=0.5+0.4*clamp((22-gap)/10,0,1)
    flex=1-flexMax*sm01((abs(dA)-0.5)/0.7) if o.planF*dA>0 else 1.0
    plan=o.planF*flex*(1-0.28*o.assist)
    # --- target heading and cone
    hstar=awayH; cone=C['devc']+0.0
    if C['cone']:
        arg=C['track']*gap/max(o.v,4.0)
        cone=max(0.22,math.asin(min(arg,1.0)))
        cone=cone+(PI-cone)*sm01((arg-0.9)/0.4)
        beta=wrap(awayH-rh)
        if abs(beta)>0.35:
            r=min(0.8*(abs(beta)-0.35),0.7*cone); hstar=awayH-(1 if beta>0 else -1)*r
    if C.get('lead') and not C['cone']:
        beta=wrap(awayH-rh); ex=abs(beta)-0.35
        if ex>0: hstar=awayH-(1 if beta>0 else -1)*min(C['lead']*ex,C.get('lead_cap',0.6))
    dev_s=wrap(o.h-hstar)
    pull=-2.0*dev_s*sm01((abs(dev_s)-(cone if C['cone'] else 0.35))/(0.4 if C['cone'] else 0.6))
    o.o_cone=cone
    # --- steering
    if o.ghost>0:
        o.ghost-=dt; o.h=awayH; o.v+=(runner*0.7-o.v)*min(1,dt*4.0)
    else:
        planGain=0.25+0.75*sm01(1-o.escT/1.0) if o.escT>0 else 1.0
        o.planT-=dt
        if o.planT<=0:
            o.planT=0.2
            om_,fr=look(o,keep,hstar,cone,plan*planGain+pull,cap,C,gap); o.goal=om_; o.free=fr
        budget=max(0.25*cap,cap-abs(o.snapV))
        g=clamp(o.goal,-budget,budget)
        if C['hard']>0:
            ex=abs(dev_s)-cone
            if ex>0:
                share=C['hard']*sm01((o.free-6)/10)
                if g*dev_s>0: g*=(1-share)
                g+=-(1 if dev_s>0 else -1)*share*min(cap,3.0*ex)
                g=clamp(g,-budget,budget)
        o.om=clamp(o.om+clamp((g-o.om)*min(1,dt/0.25),-3*dt,3*dt),-cap,cap)
        o.h+=o.om*dt
    steps=max(1,math.ceil(dt/0.016)); hh=dt/steps
    for _ in range(steps):
        o.x+=-math.sin(o.h)*o.v*hh; o.z+=-math.cos(o.h)*o.v*hh
        if o.ghost<=0 and keep_out(o,keep,st): st['contacts']+=1
    o.stuckT+=dt
    if o.stuckT>=0.4*(1-0.3*fast):
        moved=math.hypot(o.x-o.px,o.z-o.pz); exp_=o.v*o.stuckT
        o.px=o.x; o.pz=o.z; o.stuckT=0.0
        need=0.6 if gap<catchD*1.5 else 0.32
        if o.ghost<=0 and moved<need*exp_ and (o.escT<=0 or moved<0.15*exp_):
            st['wedges']+=1; o.ghost=1.5; o.escT=1.0
    if o.snap!=0 or o.snapV!=0:
        want=clamp(o.snap*3.0,-1.8,1.8); o.snapV+=(want-o.snapV)*min(1,dt*8)
        d=o.snapV*dt
        if o.ghost<=0:
            room=max(0,(cap-abs(o.om))*dt); d=clamp(d,-room,room); o.snapV=d/dt
        o.h+=d; o.snap-=d
        if abs(o.snap)<1e-3 and abs(o.snapV)<1e-2: o.snap=0; o.snapV=0
    if o.ghost<=0 and keep_out(o,keep,st): st['contacts']+=1

def run(cfg,level,seed,start_dist,secs=50.0,player='pursuit',overrides=None):
    C=dict(CUR if cfg=='cur' else NEW)
    if overrides: C.update(overrides)
    keep,accel,vmax=LEVELS[level]
    rnd=random.Random(seed*131+sum(map(ord,level)))
    o=O(); o.rnd=rnd
    o.rx=seed*1731.0; o.rz=-seed*947.0-3.0; o.rh=0.0
    dist=start_dist
    side=rnd.choice([-1,1])
    o.x=o.rx+side*1.5; o.z=o.rz-14.0; o.h=0.0
    runner=min(vmax,BASE+dist/accel); o.v=runner
    o.om=0.0;o.planF=0.0;o.snap=0.0;o.snapV=0.0;o.boost=0.0;o.assist=0.0;o.bias=1.0
    o.stuckT=0.0;o.px=o.x;o.pz=o.z;o.ghost=0.0;o.goal=0.0;o.age=0.6;o.slid=False;o.escT=0.0
    o.plan=seed%3;o.ph=rnd.random()*2*PI;o.planT=0.0;o.free=99;o.planB=0;o.phB=0;o.blend=-1;o.nextSw=9+rnd.random()*7
    o.mood=0;o.moodT=3.0+3*rnd.random();o.beh=1
    st=dict(contacts=0,wedges=0,startles=0)
    dt=1/60; steer=0.0; t=0.0; trail=[(o.x,o.z)]
    n=int(secs*60); M=dict(lost=False,sec=0)
    gaps=[];bearing_beside=0;pass_ev=0;inpass=False;maxrate=0.0;ratesN=0;rate_hi=0
    prevlam=None;prevh=o.h;prevv=o.v;amax=0.0;turn_near=[];turn_far=[];rmax=0;rmin=9
    close=mid=far=0; tmax=0.0; cone_viol=0; devnear=0; nnear=0
    nbehind=0; lamhist=[]; abr=0.0; abr_max=0.0; nflee=0
    for i in range(n):
        runner=min(vmax,BASE+dist/accel); fast=clamp((runner-BASE)/(vmax-BASE),0,1)
        dx=o.x-o.rx; dz=o.z-o.rz
        if player=='trail':
            lagn=int(0.8*math.hypot(dx,dz)/max(runner,1.0)/dt); ti=max(0,len(trail)-1-lagn); dx=trail[ti][0]-o.rx; dz=trail[ti][1]-o.rz
        want=clamp(-wrap(math.atan2(-dx,-dz)-o.rh)*2.0,-1,1)
        if player=='straight': want=0.0
        if player=='lazy': want*=0.35
        if player=='wander': want=0.6*math.sin(0.4*t)+0.3*math.sin(1.1*t+1)
        steer+=(want-steer)*(1-math.exp(-dt/(0.4 if player=='lazy' else 0.12))); o.rh-=steer*1.5*dt
        o.rx+=-math.sin(o.rh)*runner*dt; o.rz+=-math.cos(o.rh)*runner*dt; dist+=runner*dt; t+=dt
        step(o,t,dt,runner,fast,keep,C,st); trail.append((o.x,o.z))
        dx=o.x-o.rx; dz=o.z-o.rz; gap=math.hypot(dx,dz)
        if gap>45: M['lost']=True; break
        gaps.append(gap)
        lam=math.atan2(-dx,-dz); beta=wrap(lam-o.rh)
        if gap<16 and abs(beta)>0.7: bearing_beside+=1
        if gap<30 and abs(beta)>1.4:
            if not inpass: pass_ev+=1; inpass=True
        elif abs(beta)<1.0: inpass=False
        lamhist.append(lam)
        ah=dx*(-math.sin(o.rh))+dz*(-math.cos(o.rh))
        if ah<-0.17*gap: nbehind+=1
        if abs(ah)<3 and gap<14: abr+=dt; abr_max=max(abr_max,abr)
        else: abr=0.0
        if len(lamhist)>6:
            rate=abs(wrap(lam-lamhist[-7]))/(6*dt)
            if gap<16:
                nnear+=1
                if rate>1.0: rate_hi+=1
            maxrate=max(maxrate,rate if gap<16 else 0)
        if gap<16:
            if abs(wrap(o.h-lam))>0.8 and o.ghost<=0: devnear+=1
        r=o.v/runner; rmax=max(rmax,r); rmin=min(rmin,r)
        if o.ghost<=0: amax=max(amax,abs(o.v-prevv)/dt)
        prevv=o.v
        (turn_near if gap<14 else turn_far if gap>22 else []).append(abs(o.om))
        if gap<10: close+=1
        elif gap>22: far+=1
        else: mid+=1
    N=max(1,len(gaps))
    return dict(cfg=cfg,level=level,seed=seed,v0=int(start_dist),lost=M['lost'],gapavg=sum(gaps)/N,gapmin=min(gaps),gapmax=max(gaps),
        close=100*close/N,mid=100*mid/N,far=100*far/N,beside=100*bearing_beside/N,passes=pass_ev,
        abreast=abr_max,behind=100*nbehind/max(1,len(gaps)),rate_hi=100*rate_hi/max(1,nnear),devnear=100*devnear/max(1,nnear),rmax=rmax,rmin=rmin,amax=amax,
        tn=sum(turn_near)/max(1,len(turn_near)),tf=sum(turn_far)/max(1,len(turn_far)),**st)
