// Debug APKs without symlinks. `tauri android build` links libquire_lib.so into jniLibs with a symlink, which Windows
// refuses unless Developer Mode is on. This does the same steps with plain copies:
//   frontend build -> cargo (per ABI) -> copy .so + assets -> gradle (its own rust task skipped).
// Usage: node scripts/android/build.mjs [x86_64] [arm64] [--release-profile]   (default: both ABIs)
import { spawnSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';

const root = resolve(import.meta.dirname, '../..');
const tauri = join(root, 'src-tauri');
const droid = join(tauri, 'gen/android');
const win = process.platform === 'win32';

const home = process.env.ANDROID_HOME ?? join(process.env.LOCALAPPDATA ?? '', 'Android/Sdk');
const ndk = process.env.NDK_HOME ?? join(home, 'ndk/23.2.8568313');
const abis = { x86_64: { triple: 'x86_64-linux-android', dir: 'x86_64', gradle: 'X86_64' }, arm64: { triple: 'aarch64-linux-android', dir: 'arm64-v8a', gradle: 'Arm64' } };
const wanted = process.argv.slice(2).filter((a) => a in abis);
const todo = wanted.length ? wanted : Object.keys(abis);

const run = (cmd, args, opts = {}) => {
  const r = spawnSync(cmd, args, { stdio: 'inherit', shell: win, cwd: root, ...opts, env: { ...process.env, ANDROID_HOME: home, NDK_HOME: ndk, ...(opts.env ?? {}) } });
  if (r.status !== 0) process.exit(r.status ?? 1);
};

// merged config (tauri.conf.json + tauri.android.conf.json, objects merged, arrays replaced): what the CLI puts in assets
const merge = (a, b) => (b && typeof b === 'object' && !Array.isArray(b) && a && typeof a === 'object' && !Array.isArray(a) ? Object.fromEntries([...new Set([...Object.keys(a), ...Object.keys(b)])].map((k) => [k, k in b ? merge(a[k], b[k]) : a[k]])) : b);
const readJson = (p) => JSON.parse(readFileSync(p, 'utf8'));
const conf = merge(readJson(join(tauri, 'tauri.conf.json')), readJson(join(tauri, 'tauri.android.conf.json')));

run('npm', ['run', 'build:release']);

const bin = join(ndk, 'toolchains/llvm/prebuilt', win ? 'windows-x86_64' : 'linux-x86_64', 'bin');
const ext = win ? '.cmd' : '';
for (const name of todo) {
  const { triple, dir } = abis[name];
  const T = triple.replaceAll('-', '_');
  const cc = join(bin, `${triple}29-clang${ext}`);
  run('cargo', ['build', '--manifest-path', join(tauri, 'Cargo.toml'), '--lib', '--target', triple, '--features', 'tauri/custom-protocol'], {
    env: { [`CC_${T}`]: cc, [`AR_${T}`]: join(bin, win ? 'llvm-ar.exe' : 'llvm-ar'), [`CARGO_TARGET_${T.toUpperCase()}_LINKER`]: cc },
  });
  const jni = join(droid, 'app/src/main/jniLibs', dir);
  mkdirSync(jni, { recursive: true });
  cpSync(join(tauri, 'target', triple, 'debug/libquire_lib.so'), join(jni, 'libquire_lib.so'));
}

const assets = join(droid, 'app/src/main/assets');
mkdirSync(join(assets, 'resources'), { recursive: true });
writeFileSync(join(assets, 'tauri.conf.json'), JSON.stringify(conf));
cpSync(join(tauri, 'resources/dictionary.sqlite'), join(assets, 'resources/dictionary.sqlite'));

const gradlew = join(droid, win ? 'gradlew.bat' : 'gradlew');
for (const name of todo) {
  const g = abis[name].gradle;
  run(gradlew, [`assemble${g}Debug`, `-x`, `rustBuild${g}Debug`, '--console=plain', '-q'], { cwd: droid });
  const apk = join(droid, `app/build/outputs/apk/${name === 'arm64' ? 'arm64' : name}/debug/app-${name === 'arm64' ? 'arm64' : name}-debug.apk`);
  console.log(existsSync(apk) ? `APK: ${apk}` : `built ${g} (look in app/build/outputs/apk)`);
}
