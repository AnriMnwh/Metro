# Releases

## Versioning

- The git tag equals `versionName` — supports SemVer (e.g. `1.0.0`, `1.3.2`) or CalVer (`2026.12.1`).
- For SemVer `major.minor.patch`, `versionCode = major × 10,000 + minor × 100 + patch`.
- For CalVer `year.month.n`, `versionCode = (year − 2000) × 100,000 + month × 1,000 + n`.
- Pass the version via `-PmetroVersion=<tag>`. Without it, a local build defaults to `<year>.<month>.999-dev`.
- The release asset is `Metro-<version>.apk`.

`app/build.gradle.kts` computes both values and rejects a malformed `metroVersion`.

## Signing

Every build type that is installed on a device uses the same key, because local builds, benchmark builds and the
Obtainium build share one application id (`app.metro.launcher`). With different keys every switch would need an
uninstall, which loses Metro's pins and settings.

| Build type | Signed with |
|---|---|
| `release` | Metro release key; unsigned (`app-release-unsigned.apk`) when no key is configured |
| `debug` | Metro release key when configured, else the default debug key |
| `benchmarkRelease`, `nonMinifiedRelease` | Metro release key when configured, else the default debug key |

The key is read from a properties file:

```properties
storeFile=metro-release.jks
storePassword=…
keyAlias=metro
keyPassword=…
```

- Locally: point `METRO_KEYSTORE_PROPERTIES` at your `keystore.properties` file, or place a git-ignored `keystore.properties` at the repository root. `storeFile` is resolved relative to the properties file.
- `*.jks`, `*.keystore`, `*.p12` and `keystore.properties` are git-ignored.

Create a PKCS12 RSA-4096 keystore once with `keytool`:

```bash
keytool -genkeypair -v -storetype PKCS12 -keystore metro-release.jks \
  -alias metro -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=com.irana.metro, O=Metro"
```

Back up the keystore and its password safely outside your workstation. A lost key means existing installs cannot be updated in place.

## CI secrets

| Secret | Value |
|---|---|
| `METRO_KEYSTORE_B64` | `base64` of `metro-release.jks` |
| `METRO_KEYSTORE_PASSWORD` | store password |
| `METRO_KEY_ALIAS` | `metro` |
| `METRO_KEY_PASSWORD` | key password (the same as the store password for PKCS12) |

## Workflows

- `.github/workflows/ci.yml`: on every push and pull request, `:app:testDebugUnitTest` and `:app:lintDebug`.
- `.github/workflows/release.yml`: on a release tag (`*.*.*`):
  1. validates the tag format;
  2. installs the SDK 37 platform and build-tools;
  3. restores the key from the secrets and builds `:app:assembleRelease -PmetroVersion=<tag>`;
  4. checks that the APK has exactly one signer whose certificate SHA-256 equals the keystore's, and that
     `aapt2 dump badging` reports `versionName` = tag and the expected `versionCode`;
  5. publishes `Metro-<tag>.apk` and its `.sha256` with `gh release create --generate-notes`.

## Cutting a release

```bash
git tag -a 1.0.0 -m "Metro 1.0.0"
git push origin 1.0.0
```

Verify a local release build:

```bash
./gradlew :app:assembleRelease -PmetroVersion=1.0.0
"$ANDROID_HOME/build-tools/37.0.0/aapt2" dump badging app/build/outputs/apk/release/app-release*.apk | head -n 1
"$ANDROID_HOME/build-tools/37.0.0/apksigner" verify --print-certs app/build/outputs/apk/release/app-release.apk
```

## Obtainium

Add `https://github.com/AnriMnwh/Metro` as the source in Obtainium and set **Filter APKs by Regular Expression** to `Metro-.*\.apk`. Each release publishes one signed unified APK (`Metro-<version>.apk`).
