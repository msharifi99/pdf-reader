# Spike S1: HTTPS from the Fidibook (Android 4.2, API 17)

`S1.java` calls each URL three ways and prints one line per attempt:

- `platform-default`: `HttpsURLConnection` as the app would get it with no setup.
- `tls12+system-roots`: TLS 1.1/1.2 switched on (API 16–19 ship them off), system trust store.
- `tls12+bundled-roots`: TLS 1.1/1.2 on, trusting only `roots.pem` (ISRG Root X1/X2, GTS Root R1/R3/R4, taken from Mozilla's bundle via `certifi`).

It runs as a plain dex under `dalvikvm` from `adb shell`, so it uses the same `javax.net.ssl` stack as the app without installing anything.

## Steps

```powershell
adb devices                                   # the Fidibook must be listed; turn on Wi-Fi on it
sh sync/spikes/s1/build.sh                    # only if S1.java changed; s1.jar is committed
adb push sync/spikes/s1/s1.jar /data/local/tmp/
adb push sync/spikes/s1/roots.pem /data/local/tmp/
adb shell date                                # TLS fails if the clock is years off; note it
adb shell "dalvikvm -cp /data/local/tmp/s1.jar S1 /data/local/tmp/roots.pem https://homelab.rebbin.dev/ https://homelab-internal.rebbin.dev/" > s1-result.txt
```

Until the Quire Server is deployed, `homelab.rebbin.dev` and `homelab-internal.rebbin.dev` stand in for the `quire.` names. They serve the same certificate chains (public: Cloudflare edge, Google Trust Services WE1 → GTS Root R4; LAN: Caddy, Let's Encrypt YE2 → Root YE → ISRG Root X2 → X1). After deployment, rerun with `https://quire.homelab.rebbin.dev/healthz https://quire.homelab-internal.rebbin.dev/healthz`.

The internal hostname only resolves on the home network: run that line with the Fidibook on home Wi-Fi.

## Reading the result

Any `OK tls12+bundled-roots` line for both hosts means S1 passes, and the e-ink client uses that setup. A `FAIL` with `CertPathValidatorException` means a root is missing. A `FAIL` with `SSLHandshakeException`/`handshake failure` means no shared protocol or cipher. Then the fallback from the PRD (Risk 1, an LAN-only HTTP listener) applies.
