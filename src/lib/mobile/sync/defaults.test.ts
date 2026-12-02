import { describe, expect, it } from 'vitest';
import { deviceModel } from './defaults';
import { ago, formatBytes, host, route } from './status';

describe('mobile sync helpers', () => {
  it('reads the device model from an Android WebView user agent', () => {
    expect(deviceModel('Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/UQ1A.240205.004; wv) AppleWebKit/537.36')).toBe('Pixel 8');
    expect(deviceModel('Mozilla/5.0 (Linux; Android 13; SM-X710) AppleWebKit/537.36')).toBe('SM-X710');
    expect(deviceModel('Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36')).toBeNull();
    expect(deviceModel('Mozilla/5.0 (Windows NT 10.0; Win64; x64)')).toBeNull();
  });

  it('formats hosts, routes, sizes and times', () => {
    expect(host('https://quire.example.com/')).toBe('quire.example.com');
    const s = { state: 'idle', serverUrl: 'https://a.dev', lanUrl: 'https://lan.a.dev', deviceName: 'P', lastSync: 1, message: null, pending: 0, via: 'https://lan.a.dev/' };
    expect(route(s)).toBe('LAN');
    expect(route({ ...s, via: 'https://a.dev' })).toBe('Internet');
    expect(route({ ...s, via: null })).toBeNull();
    expect(formatBytes(1.2 * 1024 ** 3)).toBe('1.2 GB');
    expect(formatBytes(4 * 1024 ** 3)).toBe('4 GB');
    expect(formatBytes(300 * 1024 ** 2)).toBe('300 MB');
    expect(ago(1000 - 120_000 + 0, 1000)).toBe('2 min ago');
    expect(ago(null)).toBe('not yet');
  });
});
