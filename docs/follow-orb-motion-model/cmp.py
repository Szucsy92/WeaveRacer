import sys,json
from multiprocessing import Pool
import sim
def job(a):
    m,l,s,v,p=a
    return sim.run(m,l,s,v,params=p)
def go(configs,levels,seeds):
    jobs=[]
    for name,(m,p) in configs.items():
        for l in levels:
            for s in range(1,seeds+1):
                for v in (0.0,(sim.LEVELS[l][2]-sim.BASE)*sim.LEVELS[l][1]+60):
                    jobs.append((m,l,s,v,p,name))
    with Pool(4) as pool: res=pool.map(job2,jobs)
    out={}
    for name,l,r in res: out.setdefault((name,l),[]).append(r)
    print("%-10s %-7s %4s %5s %6s %5s %6s %5s %5s %5s %5s %6s %7s"%("cfg","level","lost","wedge","contct","bays","behind","pass","rmax","rmin","amax","gapmin","gapavg"))
    for (name,l),rs in sorted(out.items(),key=lambda x:(x[0][1],x[0][0])):
        n=len(rs)
        print("%-10s %-7s %4d %5d %6d %5d %6.2f %5d %5.2f %5.2f %5.1f %6.1f %7.1f"%(name,l,sum(r['lost'] for r in rs),sum(r['wedges'] for r in rs),sum(r['contacts'] for r in rs),sum(r['bays'] for r in rs),
          sum(r['behind'] for r in rs)/n,sum(r['passes'] for r in rs),max(r['rmax'] for r in rs),min(r['rmin'] for r in rs),max(r['amax'] for r in rs),min(r['gap'][1] for r in rs),sum(r['gap'][0] for r in rs)/n))
def job2(a):
    m,l,s,v,p,name=a
    return name,l,sim.run(m,l,s,v,params=p)
