"""Change the fixed 16-bit message inside an exported generator, without exporting it again.

  python set_message.py <generator_base.pth> <in.onnx> <out.onnx> --old 0x4D54 --new 0x7473

With a fixed message, AudioSeal's message layer comes down to one constant: the
sum of 16 vectors, one for each bit. The export holds it once, as 128 fp16
numbers. This works that constant out for both messages from Meta's checkpoint,
finds the old one in the file and writes the new one in its place. Nothing else
in the file changes: same graph, same weights, same length. It stops unless the
old constant is there exactly once.
"""

import argparse
import hashlib
import sys

import numpy as np
import torch
from audioseal import AudioSeal

GENERATOR_SHA256 = "7a845b5fbe9364a63a3909d8ab3fe064d13a76ae4c2e983573e08c69b7b51748"


def constant(gen, value):
    """The message layer's output for one message, as the export stores it."""
    bits = torch.tensor([[int(b) for b in format(value, "016b")]])
    with torch.no_grad():
        out = gen.msg_processor(torch.zeros(1, gen.msg_processor.hidden_size, 1), bits)
    return out.numpy().astype(np.float16).tobytes()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("checkpoint")
    ap.add_argument("src")
    ap.add_argument("dst")
    ap.add_argument("--old", type=lambda s: int(s, 16), required=True)
    ap.add_argument("--new", type=lambda s: int(s, 16), required=True)
    args = ap.parse_args()
    if hashlib.sha256(open(args.checkpoint, "rb").read()).hexdigest() != GENERATOR_SHA256:
        sys.exit(f"{args.checkpoint}: not the pinned generator_base.pth")
    gen = AudioSeal.load_generator(args.checkpoint, nbits=16).eval()
    old, new = constant(gen, args.old), constant(gen, args.new)
    data = open(args.src, "rb").read()
    if data.count(old) != 1:
        sys.exit(f"{args.src}: the constant for 0x{args.old:04X} is there {data.count(old)} times, expected once")
    at = data.index(old)
    data = data[:at] + new + data[at + len(old):]
    open(args.dst, "wb").write(data)
    print(f"0x{args.old:04X} -> 0x{args.new:04X}: {len(new)} bytes at {at}")
    print(hashlib.sha256(data).hexdigest())


if __name__ == "__main__":
    main()
