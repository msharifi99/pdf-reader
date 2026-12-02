# Android build and release

## Build & release

Needs the Android SDK (platforms 35/36, build-tools), NDK 23.2, JDK 21 and the Rust targets `aarch64-linux-android` / `x86_64-linux-android`.
`scripts/android/build.mjs` replaces `tauri android build` (whose symlink step fails without Windows Developer Mode).

```
npm run android:build                      # debug APKs, both ABIs
node scripts/android/build.mjs x86_64      # one ABI
npm run android:release                    # signed release APKs (arm64 + x86_64)
npm run android:release -- --aab           # ... plus a universal .aab for Play
```

Outputs: `src-tauri/gen/android/app/build/outputs/apk/<abi>/release/` and `.../bundle/universalRelease/`.
Every APK holds only its own ABI's `libquire_lib.so` (the script clears `jniLibs` per ABI). Release = cargo release profile
(LTO, opt-level s, stripped) + R8 on the Kotlin side (`app/proguard-rules.pro` keeps the JNI/plugin classes). armeabi-v7a is not built.

### Signing

The release keystore lives outside the repo: `%USERPROFILE%\.quire\android-release.jks` (PKCS12, alias `quire`). Back it up:
an APK signed with a different key cannot update an installed one. Create it with `keytool -genkeypair -keystore <path> -alias quire -keyalg RSA -keysize 4096 -validity 10000`.

Gradle reads the credentials from the git-ignored `src-tauri/gen/android/keystore.properties`
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) or, if absent, from the env vars `QUIRE_KEYSTORE`, `QUIRE_KEYSTORE_PASSWORD`,
`QUIRE_KEY_ALIAS`, `QUIRE_KEY_PASSWORD`. Without either, the release APK is built unsigned (`app-<abi>-release-unsigned.apk`).

### Library search on Android

Indexing runs inside the main webview (`src/lib/indexing/android.ts`), started 8 s after boot, one book at a time, in 10 ms
slices handed out by `requestIdleCallback`, paused while a book is open or the app is in the background. Desktop uses the hidden indexer window.

### Release hardening and background sync

Release builds switch WebView remote debugging off (`QuirePlugin.lockDebugging`; wry turns it on after the webview exists), debug builds keep it
(`adb forward tcp:9333 localabstract:webview_devtools_remote_<pid>`). Background sync is not a WorkManager job: the Rust sync engine lives in
the app process with the webview-hosted core, so a worker would have to boot all of it. Instead sync runs on every resume and when the network returns (and the engine's own timer while the process lives).
