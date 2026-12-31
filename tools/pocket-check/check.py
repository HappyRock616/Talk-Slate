"""Checks a Pocket TTS export on the desktop, with the steps the phone engine takes.

  python check.py <model folder> <voice.safetensors> <out folder>

Needs numpy and onnxruntime. Speaks a sentence with the exported and the shortened
cache (the two must match exactly) and compares decoder batch sizes with one frame
at a time, which is how Kyutai decodes.
"""
import os,sys
from pocket import *
model,voice,out=sys.argv[1:4]
f=lambda n:os.path.join(model,n)
tok=Tok(f('tokenizer.model'));raw=open(f('flow_lm_main_int8.onnx'),'rb').read()
short,n=patch(raw,1000,512);full,_=patch(raw,512,1000)
text,flow,a,b,dec_=[sess(x) for x in(f('text_conditioner.onnx'),f('flow_lm_flow.onnx'),full,short,f('mimi_decoder.onnx'))]
S="The quick brown fox jumps over the lazy dog, and then it settles down for a long afternoon nap in the sun."
x,eos,ids=gen(a,flow,text,tok,voice_state(a,voice),S);y,_,_=gen(b,flow,text,tok,voice_state(b,voice),S)
same=x.shape==y.shape and bool((x==y).all());print(len(x),'frames; short cache identical:',same)
one=dec(dec_,x,[1]);wav(os.path.join(out,'check.wav'),one)
for k in(2,4,8):print(k,'frames at once:',round(snr(one,dec(dec_,x,[k])),1),'dB against one')
sys.exit(not same)
