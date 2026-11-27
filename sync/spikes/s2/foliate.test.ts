// @vitest-environment happy-dom
// Spike S2: dump foliate-js section (spine) indices and their opening text for the fixture books.
// Run: npx vitest run --config sync/spikes/s2/vitest.config.ts  -> writes sync/spikes/s2/out/foliate.json
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { it } from 'vitest';
import { BlobReader, TextWriter, BlobWriter, ZipReader } from '@zip.js/zip.js';

// happy-dom lacks these; foliate's EPUB parser only asks about the default namespace.
const D = Node.prototype as any;
D.lookupNamespaceURI = function (this: any, p: string | null) { return p ? null : (this.documentElement ?? this).namespaceURI ?? null; };
D.lookupPrefix = () => null;

const DIR ='public/fixtures/reflow/';
const BOOKS = ['epub2.epub', 'epub3.epub', 'publisher-styles.epub', 'mobi.mobi', 'azw3.azw3', 'fb2.fb2', 'fb2.fbz'];
const text = (doc: Document) => (doc.body?.textContent ?? doc.documentElement?.textContent ?? '').replace(/\s+/g, ' ').trim();
const sha1 = async (s: string) => new Uint8Array(await crypto.subtle.digest('SHA-1', new TextEncoder().encode(s)));

async function open(name: string): Promise<any> {
  const blob = new Blob([readFileSync(DIR + name)]);
  if (name.endsWith('.epub')) {
    const entries = await new ZipReader(new BlobReader(blob)).getEntries();
    const map = new Map(entries.map((e: any) => [e.filename, e]));
    const get = (n: string, w: any) => (map.get(n) as any)?.getData?.(w) ?? null;
    const { EPUB } = await import('foliate-js/epub.js');
    return new EPUB({
      entries, sha1,
      loadText: (n: string) => get(n, new TextWriter()),
      loadBlob: (n: string, t?: string) => get(n, new BlobWriter(t)),
      getSize: (n: string) => (map.get(n) as any)?.uncompressedSize ?? 0,
    }).init();
  }
  if (name.endsWith('.mobi') || name.endsWith('.azw3')) {
    const { MOBI } = await import('foliate-js/mobi.js');
    const { unzlibSync } = await import('foliate-js/vendor/fflate.js');
    return new MOBI({ unzlib: unzlibSync }).open(new File([blob], name));
  }
  const { makeFB2 } = await import('foliate-js/fb2.js');
  if (name.endsWith('.fbz')) {
    const entries = await new ZipReader(new BlobReader(blob)).getEntries();
    return makeFB2(await (entries.find((e: any) => e.filename.endsWith('.fb2')) as any).getData(new BlobWriter()));
  }
  return makeFB2(blob);
}

it('dump foliate sections', async () => {
  const out: Record<string, unknown> = {};
  for (const name of BOOKS) {
    try {
      const book = await open(name);
      const sections = [];
      for (const [i, s] of book.sections.entries()) {
        const doc = s.createDocument ? await s.createDocument() : null;
        const t = doc ? text(doc) : '';
        sections.push({ i, id: String(s.id ?? ''), linear: s.linear ?? null, chars: t.length, head: t.slice(0, 64) });
      }
      out[name] = sections;
    } catch (e) {
      out[name] = { error: String(e) };
    }
  }
  mkdirSync('sync/spikes/s2/out', { recursive: true });
  writeFileSync('sync/spikes/s2/out/foliate.json', JSON.stringify(out, null, 1));
}, 60_000);
