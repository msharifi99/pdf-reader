import { describe, expect, it } from 'vitest';
import { parsePairLink } from './pairLink';

const link = (server: string, code: string) => `quire://pair?server=${encodeURIComponent(server)}&code=${code}`;

describe('parsePairLink', () => {
  it('accepts a good link and normalises server and code', () => {
    expect(parsePairLink(link('https://quire.example.com/', 'K7QM-2XWP'))).toEqual({ server: 'https://quire.example.com', code: 'K7QM2XWP' });
    expect(parsePairLink(link('http://192.168.1.5:8080', 'k7qm 2xwp'))).toEqual({ server: 'http://192.168.1.5:8080', code: 'K7QM2XWP' });
  });
  it('rejects other schemes and hosts', () => {
    expect(parsePairLink(link('https://a.b', 'K7QM2XWP').replace('quire:', 'https:'))).toBeNull();
    expect(parsePairLink(link('https://a.b', 'K7QM2XWP').replace('//pair', '//open'))).toBeNull();
    expect(parsePairLink('not a url')).toBeNull();
    expect(parsePairLink(link('https://a.b', 'K7QM2XWP').replace('//pair', '//pairing'))).toBeNull();
    expect(parsePairLink(link('https://a.b', 'K7QM2XWP').replace('//pair', '//evil.example/pair'))).toBeNull();
  });
  it('rejects servers that are not http(s) URLs', () => {
    for (const s of ['javascript:alert(1)', 'file:///etc/passwd', 'quire.example.com', 'https://user:pw@a.b', '']) expect(parsePairLink(link(s, 'K7QM2XWP'))).toBeNull();
  });
  it('rejects codes outside the pairing alphabet or of the wrong length', () => {
    for (const c of ['K7QM2XW0', 'K7QMOXWP', 'K7QM1XWP', 'K7QMIXWP', 'K7QMLXWP', 'K7QMUXWP', 'K7QM2XW', 'K7QM2XWPP', 'K7QM2X<P']) expect(parsePairLink(link('https://a.b', c))).toBeNull();
  });
  it('rejects missing parameters', () => {
    expect(parsePairLink('quire://pair')).toBeNull();
    expect(parsePairLink('quire://pair?code=K7QM2XWP')).toBeNull();
    expect(parsePairLink('quire://pair?server=https%3A%2F%2Fa.b')).toBeNull();
  });
});
