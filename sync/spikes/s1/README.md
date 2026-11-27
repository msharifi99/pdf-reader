# Spike S1: HTTPS from the Fidibook (Android 4.2, API 17)

`S1.java` calls each URL three ways and prints one line per attempt:

- `platform-default`: `HttpsURLConnection` as the app would get it with no setup.
- `tls12+system-roots`: TLS 1.1/1.2 switched on (API 16–19 ship them off), system trust store.
- `tls12+bundled-roots`: TLS 1.1/1.2 on, trusting only `roots.pem`: ISRG Root X1, ISRG Root X2, GTS Root R1, GTS Root R3, GTS Root R4, in that order, taken from Mozilla's bundle via `certifi`. The file has no comment lines because Android 4.2's PEM parser rejects them ("Unsupported encoding").

It runs as a plain dex under `dalvikvm` from `adb shell`, so it uses the same `javax.net.ssl` stack as the app without installing anything.

## Steps

From Git Bash (`MSYS_NO_PATHCONV=1` stops it from rewriting the device paths):

```sh
export MSYS_NO_PATHCONV=1
adb devices                                   # the Fidibook must be listed, with Wi-Fi on (it switches Wi-Fi off when idle)
sh sync/spikes/s1/build.sh                    # only if S1.java changed; s1.jar is committed
adb push sync/spikes/s1/s1.jar sync/spikes/s1/roots.pem /data/local/tmp/
adb shell date                                # TLS fails if the clock is years off; note it
adb shell "mkdir -p /data/local/tmp/dalvik-cache; ANDROID_DATA=/data/local/tmp dalvikvm -cp /data/local/tmp/s1.jar S1 /data/local/tmp/roots.pem https://quire.homelab.rebbin.dev/healthz https://quire.homelab-internal.rebbin.dev/healthz"
```

`ANDROID_DATA` points `dalvikvm` at a writable dalvik-cache; without it the class isn't found. The internal hostname only resolves on the home network.

## Reading the result

Any `OK tls12+bundled-roots` line for both hosts means S1 passes, and the e-ink client uses that setup. A `FAIL` with `CertPathValidatorException` means a root is missing. A `FAIL` with `SSLHandshakeException`/`handshake failure` means no shared protocol or cipher. Then the fallback from the PRD (Risk 1, an LAN-only HTTP listener) applies.
