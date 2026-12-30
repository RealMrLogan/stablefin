import asyncio,time,sys
RATE='/tmp/rate'
def rate():
    try: return float(open(RATE).read())
    except Exception: return 1e9
t0=time.time(); free=[0.0]
def log(*a): print('%6.1f'%(time.time()-t0),*a,flush=True)
async def pump_up(r,w):
    try:
        while d:=await r.read(65536):
            for l in d.split(b'\r\n'):
                if l.startswith((b'GET ',b'POST ',b'DELETE ')):
                    s=l.decode()
                    if 'Images' in s: continue
                    import re
                    m=re.search(r'hls1/main/(-?\d+)\.ts',s); b=re.search(r'VideoBitrate=(\d+)',s)
                    log('REQ',('piece %s at %s'%(m[1],b[1])) if m else s[:110])
            if rate()<0: break
            w.write(d); await w.drain()
    except Exception: pass
    finally: w.close()
async def pump_down(r,w):
    try:
        while d:=await r.read(16384):
            while rate()==0: await asyncio.sleep(.2)
            if rate()<0: break
            now=time.time(); free[0]=max(free[0],now)+len(d)*8/rate()
            await asyncio.sleep(max(0,free[0]-now)); w.write(d); await w.drain()
    except Exception: pass
    finally: w.close()
async def conn(r,w):
    if rate()<0: w.close(); return
    try: r2,w2=await asyncio.open_connection('127.0.0.1',8096)
    except Exception: w.close(); return
    await asyncio.gather(pump_up(r,w2),pump_down(r2,w))
async def main():
    s=await asyncio.start_server(conn,'0.0.0.0',8097); await s.serve_forever()
asyncio.run(main())
