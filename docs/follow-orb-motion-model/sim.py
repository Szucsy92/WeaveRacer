import math, random, sys
from world import trees_near
PI=math.pi
TRAIL=True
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

class Orb: pass

def free_run(o,keep,h,rng):
    dx=-math.sin(h); dz=-math.cos(h); rx_=math.cos(h); rz_=-math.sin(h)
    clear=rng
    for (tx,tz,cx,cz) in trees_near(o.x,o.z,rng+4,keep):
        rx=tx-o.x; rz=tz-o.z; ah=rx*dx+rz*dz
        if ah<=0.6 or ah>=clear: continue
        lat=rx*rx_+rz*rz_
        if abs(lat)<max(cx,cz)+0.7: clear=ah
    return clear

def dart(o,keep,minTurn=0.6,maxDev=1.1,aw=6.0):
    away=math.atan2(-(o.x-o.rx),-(o.z-o.rz))
    best=away; bs=-1e9
    dev0=abs(wrap(o.h-away)); tm=0.0 if dev0<0.4 else minTurn
    for k in range(-12,12):
        h=o.h+k*(PI/12); dev=abs(wrap(h-away))
        if dev>maxDev or dev>dev0+0.25 or abs(wrap(h-o.h))<tm: continue
        sc=free_run(o,keep,h,14.0)-dev*aw
        if sc>bs: bs=sc; best=h
    o.snap=wrap(best-o.h); o.om*=0.4
    o.bias=1.0 if o.snap>=0 else -1.0; o.biasT=1.2

def keep_out(o,keep,st,clear=0.70):
    pushed=False
    near=trees_near(o.x,o.z,8.0,keep)
    for _ in range(48):
        any_=False
        for (tx,tz,cx,cz) in near:
            ddx=o.x-tx; ddz=o.z-tz
            if ddx*ddx+ddz*ddz>25: continue
            ax=cx+clear; az=cz+clear
            if ddx==0 and ddz==0: ddx=0.01*math.cos(o.h); ddz=-0.01*math.sin(o.h)
            e=math.hypot(ddx/ax,ddz/az)
            if e>=1: continue
            any_=True; pushed=True
            o.x=tx+ddx/e; o.z=tz+ddz/e
            dl=math.hypot(ddx,ddz); ux=ddx/dl; uz=ddz/dl
            vx=-math.sin(o.h)*o.v; vz=-math.cos(o.h)*o.v
            vn=vx*ux+vz*uz
            if vn<0:
                vx-=vn*ux; vz-=vn*uz
                if not o.slid:
                    o.slid=True
                    if math.hypot(vx,vz)<0.2*o.v:
                        tx_=-uz; tz_=ux
                        awx=o.x-o.rx; awz=o.z-o.rz; tw=tx_*awx+tz_*awz
                        if abs(tw)>0.15*math.hypot(awx,awz): sg=1.0 if tw>=0 else -1.0
                        else: sg=1.0 if (-tx_*math.cos(o.h)+tz_*math.sin(o.h))*o.bias>=0 else -1.0
                        tgt=math.atan2(-(tx_*sg),-(tz_*sg))
                    else: tgt=math.atan2(-vx,-vz)
                    o.snap=clamp(o.snap+wrap(tgt-o.h)*0.35,-1.2,1.2); o.om*=0.75
        if not any_: break
    return pushed

def common_plan(o,t,dt,gap,zig=1.0):
    ramp=sm01(o.age/2.5)
    mood=1+0.2*math.sin(0.13*t+o.ph)+0.1*math.sin(0.37*t+2*o.ph)
    wish=(curve(o.plan,t,o.ph)*mood*0.45+0.05*math.sin(2.3*t+o.ph*2.1)+0.03*math.sin(3.9*t+o.ph))*ramp*zig
    o.planF+=(wish-o.planF)*min(1,dt*2.1)


def prep(o,near,margin):
    out=[]
    for (tx,tz,cx,cz) in near:
        ax=cx+margin; az=cz+margin
        e2=((o.x-tx)/ax)**2+((o.z-tz)/az)**2
        thr2=1.0 if e2>=1.0 else e2*0.81   # already inside the margin: only getting deeper counts as a hit
        out.append((tx,tz,ax,az,thr2))
    return out

def rollout_pick(o,keep,gap,hAway,wish,cap,runner,P):
    v=max(o.v,4.0); L=P['L0']+P['L1']*v
    near=trees_near(o.x,o.z,L+6,keep); near2=prep(o,near,P['margin'])
    cand=[-1,-.7,-.45,-.25,-.1,0,.1,.25,.45,.7,1]
    bj=-1e9; best=None
    for c in cand:
        omc=c*cap
        x=o.x; z=o.z; h=o.h; free=L; ds=1.0; k=0
        while k*ds<L:
            k+=1
            tsec=(k*ds)/v
            om=o.om+(omc-o.om)*min(1.0,tsec/P['lag']) if P['lag']>0 else omc
            hm=h+om/v*ds*0.5
            x+=-math.sin(hm)*ds; z+=-math.cos(hm)*ds; h+=om/v*ds
            hit=False
            for (tx,tz,ax,az,thr2) in near2:
                ddx=x-tx
                if ddx>5 or ddx<-5: continue
                ddz=z-tz
                if ddz>5 or ddz<-5: continue
                if (ddx/ax)**2+(ddz/az)**2<thr2: hit=True; break
            if hit: free=(k-1)*ds; break
        devE=abs(wrap(h-hAway))
        J=P['wf']*min(1.0,free/L)-P['wa']*max(0.0,devE-0.35)-P['wp']*abs(omc-wish)/cap-P['ws']*abs(omc-o.omGoal)/cap
        if J>bj: bj=J; best=(omc,free)
    return best


def rollout_pick2(o,keep,gap,hAway,wish,cap,runner,P):
    L=P['L0']+P['L1']*max(o.v,4.0)
    near=trees_near(o.x,o.z,L+6,keep); near2=prep(o,near,P['margin'])
    c1s=[-1,-.6,-.3,0,.3,.6,1]; c2s=[-.5,0,.5]; sfs=P['sfs']
    bj=-1e9; best=None
    for sf in sfs:
        v=max(o.v,4.0)*sf
        for c1 in c1s:
            for c2 in c2s:
                x=o.x; z=o.z; h=o.h; free=L; ds=1.0; k=0
                om1=c1*cap; om2=(c1+c2)*cap
                om2=clamp(om2,-cap,cap)
                while k*ds<L:
                    k+=1; tsec=(k*ds)/v
                    tgt=om1 if k*ds<L*0.5 else om2
                    om=o.om+(tgt-o.om)*min(1.0,tsec/P['lag'])
                    hm=h+om/v*ds*0.5
                    x+=-math.sin(hm)*ds; z+=-math.cos(hm)*ds; h+=om/v*ds
                    hit=False
                    for (tx,tz,ax,az,thr2) in near2:
                        ddx=x-tx
                        if ddx>5 or ddx<-5: continue
                        ddz=z-tz
                        if ddz>5 or ddz<-5: continue
                        if (ddx/ax)**2+(ddz/az)**2<thr2: hit=True; break
                    if hit: free=(k-1)*ds; break
                devE=abs(wrap(h-hAway))
                J=(P['wf']*min(1.0,free/L)-P['wa']*max(0.0,devE-0.35)-P['wp']*abs(om1-wish)/cap
                   -P['ws']*abs(om1-o.omGoal)/cap-P['wsf']*(1-sf)-0.15*abs(c2))
                if J>bj: bj=J; best=(om1,free,sf)
    return best

def step_gen(o,t,dt,runner,fast,keep,lv,st,AV,SP,ZIG,P):
    gap=math.hypot(o.x-o.rx,o.z-o.rz); o.slid=False
    catchD=8.0*(1+0.5*fast); o.age+=dt
    zig=sm01((gap-17.0)/9.0) if ZIG else 1.0
    live=1+0.09*math.sin(0.53*t+0.7)+0.05*math.sin(1.31*t+2.2)+0.03*math.sin(2.9*t)
    aw=clamp((gap-22)/18,0,1); o.assist+=(aw-o.assist)*min(1,dt*(0.25 if aw>o.assist else 0.12))
    cap=0.85*1.5*clamp(o.v/runner,0.7,1.3)
    if SP=='old':
        goal=15.0+3.5*fast+2.5*sm01((o.age-1)/8)+2.5*math.sin(0.17*t+o.ph)+1.2*math.sin(0.41*t+1.9*o.ph)
        dg=gap-goal
        band=1-clamp(dg*((0.057*(1+0.9*fast)) if dg<0 else 0.035),-(0.33+0.17*fast),0.12)
        if gap<catchD: o.boost=max(o.boost,clamp((catchD-gap)/catchD,0,1)*0.38*(1+0.5*fast))
        o.boost*=math.exp(-1.1*dt)
        target=runner*live*band*(1+o.boost)*(1-0.11*o.assist)*(1-0.10*min(1,abs(o.om)/1.7))
        floorV=runner*(0.97+0.08*fast) if gap<goal*0.9 else 0.0
        o.v+=(max(target,floorV)-o.v)*min(1,dt*2.5)
    else:
        goalgap=15.0+3.5*fast+2.5*sm01((o.age-1)/8)+1.5*math.sin(0.17*t+o.ph)
        ratio=clamp(1+P['kg']*(goalgap-gap),P['rlo'],P['rhi'])
        if gap<catchD: o.boost=max(o.boost,clamp((catchD-gap)/catchD,0,1)*0.10)
        o.boost*=math.exp(-1.1*dt)
        ratio*=(1+0.04*math.sin(0.53*t+0.7)+0.02*math.sin(1.31*t+2.2))*(1+o.boost)*(1-0.10*o.assist)
        ratio*=1-P['bend']*min(1,abs(o.om)/cap)
        target=runner*clamp(ratio,0.7,P['rhi']+0.08)*(o.sfT if AV=='roll2' else 1.0)
        dv=(target-o.v)*min(1,dt/0.5); dv=clamp(dv,-P['adec']*dt,P['aacc']*dt); o.v+=dv
    o.biasT=max(0,o.biasT-dt)
    ramp=sm01(o.age/2.5)
    mood=1+0.2*math.sin(0.13*t+o.ph)+0.1*math.sin(0.37*t+2*o.ph)
    wish=(curve(o.plan,t,o.ph)*mood*0.45+0.05*math.sin(2.3*t+o.ph*2.1)+0.03*math.sin(3.9*t+o.ph))*ramp*zig
    o.planF+=(wish-o.planF)*min(1,dt*2.1)
    awayH=math.atan2(-(o.x-o.rx),-(o.z-o.rz)); dA=wrap(o.h-awayH)
    flexMax=0.5+0.4*clamp((22-gap)/10,0,1)
    flex=1-flexMax*sm01((abs(dA)-0.5)/0.7) if o.planF*dA>0 else 1.0
    plan=o.planF*flex*(1-0.28*o.assist)
    pull=-2.0*dA*sm01((abs(dA)-0.35)/0.6)
    if o.ghost>0:
        o.ghost-=dt; o.h=awayH; o.v+=(runner*0.7-o.v)*min(1,dt*4.0)
    elif AV=='old':
        dx=-math.sin(o.h); dz=-math.cos(o.h); rx0=math.cos(o.h); rz0=-math.sin(o.h)
        look=8+o.v*1.1
        obs=[]
        for (tx,tz,cx,cz) in trees_near(o.x,o.z,math.hypot(look+8,12),keep):
            rx=tx-o.x; rz=tz-o.z; ah=rx*dx+rz*dz
            if ah<-3 or ah>look+8 or abs(rx*rx0+rz*rz0)>12: continue
            obs.append((tx,tz,max(cx,cz)))
        n0=len(obs); extra=[]
        for i in range(n0):
            for j in range(i+1,n0):
                a=obs[i]; b=obs[j]; d=math.hypot(a[0]-b[0],a[1]-b[1])
                if d<1e-6 or d>=a[2]+b[2]+1.6: continue
                mx=(a[0]+b[0])/2; mz=(a[1]+b[1])/2; rho=d/2+max(a[2],b[2])
                if math.hypot(mx-o.x,mz-o.z)<rho: continue
                extra.append((mx,mz,rho))
        tL=tR=0.0
        for (ox_,oz_,orr) in obs+extra:
            rx=ox_-o.x; rz=oz_-o.z; ah=rx*dx+rz*dz
            if ah<=0.2 or ah>look: continue
            reach=orr+1.15; lat=rx*rx0+rz*rz0; miss=reach-abs(lat)
            if miss<=0: continue
            if abs(lat)<0.25:
                if o.biasT<=0:
                    o.bias=1.0 if free_run(o,keep,o.h+0.35,14.0)>=free_run(o,keep,o.h-0.35,14.0) else -1.0; o.biasT=1.2
                left=o.bias>0
            else: left=lat>0
            need=2*(miss+0.3)*o.v/(ah*ah+4)
            if left: tL=max(tL,need)
            else: tR=max(tR,need)
        avoid=tL-0.4*tR if tL>=tR else -(tR-0.4*tL)
        ps=1-min(1,max(tL,tR))
        budget=max(0.25*cap,cap-abs(o.snapV))
        g=clamp((plan+pull)*ps+avoid,-budget,budget)
        o.om=clamp(o.om+clamp(g-o.om,-3*dt,3*dt),-cap,cap)
        o.h+=o.om*dt
    else:
        o.planT-=dt
        if o.planT<=0:
            o.planT=P['replan']
            if AV=='roll2':
                omc,free,sf=rollout_pick2(o,keep,gap,awayH,plan+pull,cap,runner,P); o.sfT=sf
            else:
                omc,free=rollout_pick(o,keep,gap,awayH,plan+pull,cap,runner,P)
            o.omGoal=omc; o.free=free
            if free<5.0 and o.v>3.0: st['bays']+=1
        g=clamp(o.omGoal,-cap,cap)
        o.om+=clamp((g-o.om)*min(1,dt/P['tau']),-3*dt,3*dt)
        o.om=clamp(o.om,-cap,cap); o.h+=o.om*dt
    steps=max(1,math.ceil(dt/0.016)); hh=dt/steps
    for _ in range(steps):
        o.x+=-math.sin(o.h)*o.v*hh; o.z+=-math.cos(o.h)*o.v*hh
        if o.ghost<=0 and keep_out(o,keep,st): st['contacts']+=1
    o.stuckT+=dt
    if o.stuckT>=0.4*(1-0.3*fast):
        moved=math.hypot(o.x-o.px,o.z-o.pz); exp_=o.v*o.stuckT
        o.px=o.x; o.pz=o.z; o.stuckT=0.0
        need=0.6 if gap<catchD*1.5 else 0.32
        if o.ghost<=0 and moved<need*exp_:
            st['wedges']+=1; o.ghost=1.5
    if AV=='old' and o.cool<=0 and gap<catchD and o.ghost<=0:
        dart(o,keep); o.boost=max(o.boost,0.24 if SP=='old' else 0.06); o.cool=2.0; st['darts']+=1
    o.cool=max(0,o.cool-dt)
    if o.snap!=0 or o.snapV!=0:
        want=clamp(o.snap*3.0,-1.8,1.8); o.snapV+=(want-o.snapV)*min(1,dt*8)
        d=o.snapV*dt
        if o.ghost<=0:
            room=max(0,(cap-abs(o.om))*dt); d=clamp(d,-room,room); o.snapV=d/dt
        o.h+=d; o.snap-=d
        if abs(o.snap)<1e-3 and abs(o.snapV)<1e-2: o.snap=0; o.snapV=0
    if o.ghost<=0 and keep_out(o,keep,st): st['contacts']+=1

MODELS={
 'old':   dict(AV='old',SP='old',ZIG=False),
 'spd':   dict(AV='old',SP='new',ZIG=False),      # old avoidance, new speed
 'spdz':  dict(AV='old',SP='new',ZIG=True),       # + zig only far
 'roll':  dict(AV='roll',SP='new',ZIG=True),      # look-ahead avoidance (what Simulation.kt orbLookAhead does)
 'roll2': dict(AV='roll2',SP='new',ZIG=True),
}
PARAMS=dict(L0=10.0,L1=1.8,lag=0.5,margin=0.80,wf=8.0,wa=1.2,wp=0.6,ws=0.5,replan=0.2,tau=0.25,
            kg=0.025,rlo=0.85,rhi=1.22,bend=0.18,adec=5.0,aacc=3.5,sfs=(1.0,0.7),wsf=0.5)
def run(model,level,seed,start_dist,secs=50.0,params=None):
    cfg=MODELS[model]; PR=dict(PARAMS); PR.update(params or {})
    keep,accel,vmax=LEVELS[level]
    rnd=random.Random(seed*131+sum(map(ord,level))%97)
    o=Orb(); o.rx=seed*1731.0; o.rz=-seed*947.0-3.0; rh=0.0; rv=0.0
    dist=start_dist
    o.x=o.rx+rnd.choice([-1,1])*3.0; o.z=o.rz-14.0; o.h=0.0
    runner=min(vmax,BASE+dist/accel); o.v=runner
    o.om=0.0;o.planF=0.0;o.snap=0.0;o.snapV=0.0;o.boost=0.0;o.assist=0.0;o.cool=0.0;o.bias=1.0;o.biasT=0.0
    o.stuckT=0.0;o.px=o.x;o.pz=o.z;o.ghost=0.0;o.omGoal=0.0;o.sfT=1.0;o.age=0.6;o.slid=False
    o.plan=seed%3;o.ph=rnd.random()*2*PI;o.planT=0.0;o.omGoal=0.0;o.free=99
    st=dict(contacts=0,wedges=0,darts=0,bays=0)
    dt=1/60; steer=0.0; t=0.0
    trail=[(o.x,o.z)]
    steps=int(secs*60)
    behind=toward=passes=0; armed=False
    gsum=0; gmin=1e9; gmax=0; ratios=[]; maxacc=0.0; prevv=o.v; maxturn=0.0
    nearT=[];farT=[]; lost=False
    prevh=o.h
    for i in range(steps):
        runner=min(vmax,BASE+dist/accel)
        fast=clamp((runner-BASE)/(vmax-BASE),0,1)
        dx=o.x-o.rx; dz=o.z-o.rz
        if TRAIL:
            lagn=int(0.8*math.hypot(dx,dz)/max(runner,1.0)/dt)
            ti=max(0,len(trail)-1-lagn); tx_,tz_=trail[ti]
            dx=tx_-o.rx; dz=tz_-o.rz
        want=clamp(-wrap(math.atan2(-dx,-dz)-rh)*2.0,-1,1)
        steer+=(want-steer)*(1-math.exp(-dt/0.12))
        rh-=steer*1.5*dt
        o.rx+=-math.sin(rh)*runner*dt; o.rz+=-math.cos(rh)*runner*dt; dist+=runner*dt
        t+=dt
        step_gen(o,t,dt,runner,fast,keep,LEVELS[level],st,cfg['AV'],cfg['SP'],cfg['ZIG'],PR)
        o.rv=runner; trail.append((o.x,o.z))
        dx=o.x-o.rx; dz=o.z-o.rz; gap=math.hypot(dx,dz)
        if gap>45: lost=True; break
        fx=-math.sin(rh); fz=-math.cos(rh); ahead=dx*fx+dz*fz
        gsum+=gap; gmin=min(gmin,gap); gmax=max(gmax,gap)
        if ahead/gap<-0.17: behind+=1
        tw=-((-math.sin(o.h))*dx+(-math.cos(o.h))*dz)/gap
        if gap<30 and tw>0.5 and o.ghost<=0: toward+=1
        if not armed and ahead>3: armed=True
        if armed and ahead<-3 and gap<30: passes+=1; armed=False
        ratios.append(o.v/runner)
        maxacc=max(maxacc,abs(o.v-prevv)/dt) if o.ghost<=0 else maxacc; prevv=o.v
        tr=abs(wrap(o.h-prevh))/dt; prevh=o.h
        if o.ghost<=0: maxturn=max(maxturn,tr)
        (nearT if gap<18 else farT if gap>24 else []).append(abs(o.om))
    n=max(1,i+1)
    return dict(model=model,level=level,seed=seed,v0=int(start_dist),lost=lost,sec=round(n/60,1),
        gap=(round(gsum/n,1),round(gmin,1),round(gmax,1)),behind=round(100*behind/n,1),toward=round(100*toward/n,1),passes=passes,
        rmax=round(max(ratios),2),rmin=round(min(ratios),2),amax=round(maxacc,1),maxturn=round(maxturn,2),
        om_near=round(sum(nearT)/max(1,len(nearT)),2),om_far=round(sum(farT)/max(1,len(farT)),2),**st)
if __name__=="__main__":
    import json
    model=sys.argv[1]; level=sys.argv[2]; seeds=int(sys.argv[3]) if len(sys.argv)>3 else 4
    for seed in range(1,seeds+1):
        for v0 in (0.0, (LEVELS[level][2]-BASE)*LEVELS[level][1]+60):
            print(json.dumps(run(model,level,seed,v0)))
