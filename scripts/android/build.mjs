// Debug APKs without symlinks. `tauri android build` links libquire_lib.so into jniLibs with a symlink, which Windows
// refuses unless Developer Mode is on. This does the same steps with plain copies:
//   frontend build -> cargo (per ABI) -> copy .so + assets -> gradle (its own rust task skipped).
// Usage: node scripts/android/build.mjs [x86_64] [arm64] [--release] [--aab]   (default: both ABIs, debug APKs)
//   --release  release Rust profile + R8 + signed with the keystore (docs/mobile/BUILD.md); APK per ABI
//   --aab      also a universal release bundle (implies --release)
// Each APK is built with only its own ABI's .so in jniLibs (stale libs from other ABIs used to be packaged).
import { spawnSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';

const root = resolve(import.meta.dirname, '../..');
const tauri = join(root, 'src-tauri');
const droid = join(tauri, 'gen/android');
const win = process.platform === 'win32';

const home = process.env.ANDROID_HOME ?? join(process.env.LOCALAPPDATA ?? '', 'Android/Sdk');
const ndk = process.env.NDK_HOME ?? join(home, 'ndk/23.2.8568313');
const abis = { x86_64: { triple: 'x86_64-linux-android', dir: 'x86_64', gradle: 'X86_64' }, arm64: { triple: 'aarch64-linux-android', dir: 'arm64-v8a', gradle: 'Arm64' } };
const aab = process.argv.includes('--aab');
const release = aab || process.argv.includes('--release');
const prof = release ? 'release' : 'debug';
const P = release ? 'Release' : 'Debug';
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
  const { triple } = abis[name];
  const T = triple.replaceAll('-', '_');
  const cc = join(bin, `${triple}29-clang${ext}`);
  run('cargo', ['build', '--manifest-path', join(tauri, 'Cargo.toml'), '--lib', ...(release ? ['--release'] : []), '--target', triple, '--features', 'tauri/custom-protocol'], {
    env: { [`CC_${T}`]: cc, [`AR_${T}`]: join(bin, win ? 'llvm-ar.exe' : 'llvm-ar'), [`CARGO_TARGET_${T.toUpperCase()}_LINKER`]: cc },
  });
}
const jniRoot = join(droid, 'app/src/main/jniLibs');
const stage = (names) => {
  rmSync(jniRoot, { recursive: true, force: true });
  for (const name of names) {
    const { triple, dir } = abis[name];
    mkdirSync(join(jniRoot, dir), { recursive: true });
    cpSync(join(tauri, 'target', triple, prof, 'libquire_lib.so'), join(jniRoot, dir, 'libquire_lib.so'));
  }
};

const assets = join(droid, 'app/src/main/assets');
mkdirSync(join(assets, 'resources'), { recursive: true });
writeFileSync(join(assets, 'tauri.conf.json'), JSON.stringify(conf));
cpSync(join(tauri, 'resources/dictionary.sqlite'), join(assets, 'resources/dictionary.sqlite'));

// Gradle needs every Tauri plugin that has an Android part. `tauri android build` writes these two git-ignored files; this
// script skips the CLI, so add the plugins it hasn't listed yet (a new plugin crate shows up in `cargo metadata`).
{
  const meta = spawnSync('cargo', ['metadata', '--format-version', '1', '--manifest-path', join(tauri, 'Cargo.toml'), '--filter-platform', abis.x86_64.triple], { shell: win, encoding: 'utf8', maxBuffer: 1 << 28 });
  if (meta.status !== 0) process.exit(meta.status ?? 1);
  const settingsFile = join(droid, 'tauri.settings.gradle');
  const buildFile = join(droid, 'app/tauri.build.gradle.kts');
  let settings = readFileSync(settingsFile, 'utf8');
  let build = readFileSync(buildFile, 'utf8');
  for (const pkg of JSON.parse(meta.stdout).packages.filter((p) => p.name.startsWith('tauri-plugin-'))) {
    const dir = join(pkg.manifest_path, '..', 'android');
    if (!existsSync(dir) || settings.includes(`include ':${pkg.name}'`)) continue;
    settings += `include ':${pkg.name}'
project(':${pkg.name}').projectDir = new File(${JSON.stringify(dir)})
`;
    build = build.slice(0, build.lastIndexOf('}')) + `  implementation(project(":${pkg.name}"))\n}`;
    console.log(`gradle: added ${pkg.name}`);
  }
  writeFileSync(settingsFile, settings);
  writeFileSync(buildFile, build);
}

const gradlew = join(droid, win ? 'gradlew.bat' : 'gradlew');
const skipRust = Object.values(abis).flatMap((a) => [`rustBuild${a.gradle}${P}`]).concat(`rustBuildUniversal${P}`).flatMap((t) => ['-x', t]);
const unsigned = release && !existsSync(join(droid, 'keystore.properties')) && !process.env.QUIRE_KEYSTORE;
if (unsigned) console.warn('No keystore.properties: the release APK will be unsigned (see docs/mobile/BUILD.md).');
for (const name of todo) {
  stage([name]);
  const g = abis[name].gradle;
  run(gradlew, [`assemble${g}${P}`, ...skipRust, '--console=plain', '-q'], { cwd: droid });
  const apk = join(droid, `app/build/outputs/apk/${name}/${prof}/app-${name}-${prof}${release && unsigned ? '-unsigned' : ''}.apk`);
  console.log(existsSync(apk) ? `APK: ${apk} (${(statSync(apk).size / 1048576).toFixed(1)} MB)` : `built ${g} (look in app/build/outputs/apk)`);
}
if (aab) {
  stage(todo);
  run(gradlew, [`bundleUniversal${P}`, ...skipRust, '--console=plain', '-q'], { cwd: droid });
  console.log(`AAB: ${join(droid, 'app/build/outputs/bundle/universal' + P + '/app-universal-' + prof + '.aab')}`);
}
