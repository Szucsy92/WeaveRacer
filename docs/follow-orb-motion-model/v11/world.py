import math
M32=0xFFFFFFFF
def s32(v):
    v&=M32
    return v-(1<<32) if v>>31 else v
def hsh(x,z,salt=0):
    h=s32(x*374761393+z*668265263+salt*982451653)
    hu=h&M32
    h=s32((h^(hu>>13))*1274126177)
    hu=h&M32
    return ((h^(hu>>16))&M32)/4294967295.0
CELL=6.0
R=[0.827,0.485,0.914]; G=[0.8,0.9,1.15]; PC=0.16
_cache={}
def tree(gx,gz,keep):
    if hsh(gx,gz)>keep: return None
    k=(gx,gz)
    if k not in _cache:
        x=gx*CELL+hsh(gx,gz,1)*CELL; z=gz*CELL+hsh(gx,gz,2)*CELL
        if x*x+z*z<144: _cache[k]=None
        else:
            sc=0.75+hsh(gx,gz,3)*0.9
            fx=math.floor(x); fz=math.floor(z)
            sp=min(2,max(0,int(hsh(fx,fz,200)*3.0)))
            rx=R[sp]*G[sp]*sc*(0.86+hsh(fx,fz,310)*0.30)+PC
            rz=R[sp]*G[sp]*sc*(0.86+hsh(fx,fz,311)*0.30)+PC
            _cache[k]=(x,z,rx,rz)
    return _cache[k]
def trees_near(x,z,r,keep):
    out=[]
    gx0=int(math.floor((x-r)/CELL))-1; gx1=int(math.floor((x+r)/CELL))+1
    gz0=int(math.floor((z-r)/CELL))-1; gz1=int(math.floor((z+r)/CELL))+1
    for gx in range(gx0,gx1+1):
        for gz in range(gz0,gz1+1):
            t=tree(gx,gz,keep)
            if t and abs(t[0]-x)<=r and abs(t[1]-z)<=r: out.append(t)
    return out
if __name__=="__main__":
    print(hsh(1,2,3),0.3958342600138472, hsh(-5,17,9),0.7275680230761804)
    n=0
    for i in range(-13,14):
        for j in range(-13,14):
            if tree(i,j,0.57): n+=1
    print(n,"want 426"); t=tree(-13,-13,0.57); print(t[0],"want -76.54528863787309")
