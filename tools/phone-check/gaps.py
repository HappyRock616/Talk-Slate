"""Reads `adb logcat -v epoch -s StreamPerf` from stdin: would playback have run dry?"""
import re,sys
t0=None;end=0;stalls=[];audio=0;low=1e9
for l in sys.stdin:
    m=re.search(r'^\s*([\d.]+).*pocket send audio=(\d+)ms',l)
    if not m:continue
    t=float(m[1])*1000;a=int(m[2])
    if t0 is None:t0=end=t
    else:
        low=min(low,end-t)
        if t>end+1:stalls.append((round((t-t0)/1000,1),round(t-end)));end=t
    end+=a;audio+=a;last=t
print(f'audio {audio/1000:.1f}s, sent over {(last-t0)/1000:.1f}s, pauses {len(stalls)} {stalls[:10]}, least audio in hand {low/1000:.2f}s')
