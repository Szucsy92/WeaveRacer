import orbsim,sys,statistics as S
def agg(cfg,ov=None,seeds=3,secs=50,player='pursuit'):
    rows=[]
    for lv in ('EASY','NORMAL','HARD'):
        for sd in range(1,seeds+1):
            for v0 in (0.0,(orbsim.LEVELS[lv][2]-orbsim.BASE)*orbsim.LEVELS[lv][1]+60):
                rows.append(orbsim.run(cfg,lv,sd,v0,secs,player=player,overrides=ov))
    m=lambda k:S.mean(r[k] for r in rows)
    return dict(lost=sum(r['lost'] for r in rows),gap=m('gapavg'),gmin=min(r['gapmin'] for r in rows),close=m('close'),mid=m('mid'),far=m('far'),
      beside=m('beside'),behind=m('behind'),abr=max(r['abreast'] for r in rows),passes=sum(r['passes'] for r in rows),rate_hi=m('rate_hi'),devnear=m('devnear'),rmax=max(r['rmax'] for r in rows),
      amax=max(r['amax'] for r in rows),tn=m('tn'),tf=m('tf'),wedges=sum(r['wedges'] for r in rows),startles=sum(r['startles'] for r in rows),n=len(rows))
B3=dict(b3=True,mood=False,cone=True,zig0=9.0,zig1=10.0,rmin=0.95,rmax=1.22,flee_in=1.4,flee_out=1.9,wind_in=20.0,wind_out=17.0,g_wind=19.0,g_drift=1.3,g_flee=20.0,wa_flee=2.0,hard=1.0,startle=0.0,track=0.55)
N=dict(B3,cone=False,hard=0.0,wa_flee=1.0)
N=dict(B3,cone=False,hard=0.0,wa_flee=1.0)
N=dict(B3,cone=False,hard=0.0,wa_flee=1.0)
N=dict(B3,cone=False,hard=0.0,wa_flee=1.0)
CASES=[("cap.9","new",dict(N,lead=1.2,lead_cap=0.9),'lazy'),("cap1.2","new",dict(N,lead=1.5,lead_cap=1.2),'lazy'),("cap.9","new",dict(N,lead=1.2,lead_cap=0.9),'pursuit')
]
if __name__=="__main__":
  for name,cfg,ov,pl in CASES:
      print(name,pl,{k:round(v,2) for k,v in agg(cfg,ov,player=pl).items()})
