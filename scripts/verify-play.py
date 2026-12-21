"""Check 64-bit LOAD alignment directly in every packaged native library."""
import struct
import sys
import zipfile
from pathlib import PurePosixPath

def check(file):
    with zipfile.ZipFile(file) as bundle:
        arches = set()
        count = 0
        for name in bundle.namelist():
            path = PurePosixPath(name)
            abi = path.parent.name
            if abi not in {"arm64-v8a", "x86_64"} or path.suffix != ".so":
                continue
            with bundle.open(name) as stream:
                head = stream.read(64)
                if head[:6] != b"\x7fELF\x02\x01":
                    raise ValueError(f"Invalid ELF64 {name}")
                offset, = struct.unpack_from("<Q",head,32)
                stride, entries = struct.unpack_from("<HH",head,54)
                stream.seek(offset)
                loads = 0
                for _ in range(entries):
                    kind, _, off, addr, _, _, _, align = struct.unpack_from("<IIQQQQQQ",stream.read(stride))
                    if kind == 1:
                        loads += 1
                        if align < 16384 or (addr-off)%16384:
                            raise ValueError(f"{name} has incompatible LOAD alignment {align}")
                if not loads:
                    raise ValueError(f"No LOAD segments in {name}")
                arches.add(abi)
                count += 1
        if "arm64-v8a" not in arches:
            raise ValueError("Missing arm64 libraries")
        print(f"16 KB ELF alignment passed for {count} native libraries in {sorted(arches)}")

if __name__ == "__main__":
    check(sys.argv[1])
