# Spike S2: dump MuPDF chapter indices (fz_location.chapter, what the e-ink app sees) for the fixture books.
# Same MuPDF version as the e-ink app (1.27.1). Laid out at the Fidibook's page size.
# Run: uv run --with pymupdf==1.27.1 python sync/spikes/s2/mupdf.py  -> writes sync/spikes/s2/out/mupdf.json
import json, os, re, sys
import pymupdf

DIR = "public/fixtures/reflow/"
BOOKS = ["epub2.epub", "epub3.epub", "publisher-styles.epub", "mobi.mobi", "azw3.azw3", "fb2.fb2", "fb2.fbz"]
out = {"mupdf_version": pymupdf.mupdf_version}
for name in BOOKS:
    try:
        if name.endswith(".fbz"):  # MuPDF has no FBZ handler: unzip the .fb2 (the e-ink app would have to do the same)
            import zipfile
            z = zipfile.ZipFile(DIR + name)
            doc = pymupdf.open(stream=z.read(next(n for n in z.namelist() if n.endswith(".fb2"))), filetype="fb2")
        else:
            doc = pymupdf.open(DIR + name)
        doc.layout(width=758 * 72 / 212, height=1024 * 72 / 212, fontsize=10)
        chapters = []
        for c in range(doc.chapter_count):
            t = ""
            for p in range(doc.chapter_page_count(c)):
                t += doc[(c, p)].get_text()
            t = re.sub(r"\s+", " ", t).strip()
            chapters.append({"i": c, "pages": doc.chapter_page_count(c), "chars": len(t), "head": t[:64]})
        out[name] = chapters
    except Exception as e:
        out[name] = {"error": str(e)}
os.makedirs("sync/spikes/s2/out", exist_ok=True)
json.dump(out, open("sync/spikes/s2/out/mupdf.json", "w", encoding="utf-8"), ensure_ascii=False, indent=1)
print("ok", pymupdf.mupdf_version)
