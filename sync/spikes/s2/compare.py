# Spike S2: side-by-side of out/foliate.json and out/mupdf.json. Run: python -I sync/spikes/s2/compare.py
import json, sys
sys.stdout.reconfigure(encoding="utf-8")

f = json.load(open("sync/spikes/s2/out/foliate.json", encoding="utf-8"))
m = json.load(open("sync/spikes/s2/out/mupdf.json", encoding="utf-8"))
for b, fs in f.items():
    ms = m.get(b)
    if isinstance(fs, dict) or isinstance(ms, dict):
        print("==", b, "ERROR", fs if isinstance(fs, dict) else "", ms if isinstance(ms, dict) else "")
        continue
    same = len(fs) == len(ms) and all(a["head"][:24].replace(" ", "") == c["head"][:24].replace(" ", "") for a, c in zip(fs, ms))
    print("==", b, "foliate", len(fs), "mupdf", len(ms), "PARITY" if same else "MISMATCH")
    for i in range(max(len(fs), len(ms))):
        a = fs[i] if i < len(fs) else {}
        c = ms[i] if i < len(ms) else {}
        print(f"  {i:>2} F {a.get('chars', '-'):>5} {a.get('linear') or '':3} {a.get('head', '')[:36]!r:40} | M {c.get('chars', '-'):>5} {c.get('head', '')[:36]!r}")
