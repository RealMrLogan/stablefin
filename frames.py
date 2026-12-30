import subprocess,sys,numpy as np
f=sys.argv[1]; w,h=160,160
b=subprocess.run(['ffmpeg','-v','error','-i',f,'-vf',f'scale={w}:{h}','-vsync','0','-pix_fmt','gray','-f','rawvideo','-'],capture_output=True).stdout
t=subprocess.run(['ffprobe','-v','error','-select_streams','v','-show_entries','frame=pts_time','-of','csv=p=0',f],capture_output=True,text=True).stdout.replace(',','').split()
a=np.frombuffer(b,np.uint8).reshape(-1,h,w).astype(float); m=a.mean((1,2))
print(f,len(a),'frames; mean median',round(float(np.median(m)),1),'min',m.min().round(1),'max',m.max().round(1))
odd=[(t[i],round(float(m[i]),1)) for i in range(len(m)) if abs(m[i]-np.median(m))>8]
print(' odd frames',len(odd),odd[:40])
