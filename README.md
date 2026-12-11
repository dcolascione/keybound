# Keybound — hardware-backed Android client identities

A native Android 12+ app for multiple hardware-backed client identities in the **system KeyChain**. Each identity has its own hardware key, CSR, original Android attestation, and CA-issued certificate. No MDM, work profile, root, device-admin receiver, or runtime libraries.

## GitHub Actions signing

The **Keybound** workflow runs on every push to `main` and can also be
dispatched manually from `main`. It assembles an unsigned APK in one job
smoke-tests the Device Support UI in an Android emulator, then signs in a
separate job that does not check out or run repository build code.

Install [Keybound.apk](https://github.com/dcolascione/keybound/releases/latest/download/Keybound.apk)
from [GitHub Releases](https://github.com/dcolascione/keybound/releases/latest).
The checksum and attestation bundle are separate downloads. The first passing
build of each app version is published; later builds of that version do not
replace its release assets.

For a one-time setup, create `apk-release` in **Settings → Environments** and
restrict deployments to the `main` branch. Use the original release keystore
so the APK can update existing installations. From an authenticated terminal:

```sh
repo=dcolascione/keybound
base64 -w0 "$KEYSTORE" | gh secret set KEYBOUND_KEYSTORE_B64 -R "$repo" -e apk-release
gh secret set KEYBOUND_STORE_PASSWORD -R "$repo" -e apk-release
```

Set `KEYBOUND_KEY_PASSWORD` the same way if it differs from the store password.
Set the environment variable `KEYBOUND_KEY_ALIAS` in GitHub's environment
settings only if the store has more than one key. The signing job rejects an
APK unless its signing certificate matches the original Keybound certificate.

### Verify an APK against a source commit

Use a recent GitHub CLI. Replace `EXPECTED_COMMIT` with the full commit hash you
expect, obtained separately from the downloaded APK:

```sh
gh attestation verify Keybound.apk \
  --repo dcolascione/keybound \
  --signer-workflow dcolascione/keybound/.github/workflows/signed-apk.yml \
  --source-ref refs/heads/main \
  --source-digest "$EXPECTED_COMMIT" \
  --deny-self-hosted-runners
```

Add `--bundle Keybound.apk.sigstore.json` to supply the downloaded attestation
bundle rather than fetch it from GitHub. The attestation covers the bytes
**after** APK signing and binds their digest to the GitHub workflow and source
commit. It is evidence from the builder, not an independent reproducible-build
proof or a claim that the code is safe. The Android signing certificate and
the GitHub provenance attestation answer different questions; neither
substitutes for the other.

## Upgrade from an earlier version

Install `Keybound.apk` over the existing app. **Do not uninstall.** This release uses the same package and signing certificate. It adopts `keybound-personal-v1` without moving, replacing, or regenerating its key, preferences, or enrollment files. New identities get unique aliases and separate storage.

Existing authentication-policy mappings, including the optional Chrome mapping from 0.1.x, are retained. Adding an identity expands the policy through Android's approval screen. It retains all mappings except Keybound’s exact synthetic URI for a key explicitly deleted in this version and still absent at policy creation. Android can delete keys orphaned by a replacement policy.

## Version 0.4.7

The experimental Conscrypt option for new StrongBox RSA identities is off by
default. Certificate import applies the same checks with or without it: the
CSR requests client-auth usages, but an issued certificate may omit those
extensions or include other usages. See [RSA compatibility](#rsa-compatibility-with-conscrypt-experimental).

## Version 0.4.5

Updated the P-256 warning copy in both views. No key behavior changed.

## Version 0.4.4

The P-256 warning reads “Treat P-256 as broken. Use another key type.”
No key or cryptographic behavior changed.

## Version 0.4.3: renewal, RSA, and key use

- An issued certificate can be renewed even if the original attestation PEM or
  challenge is lost. First install preserves original evidence before replacing
  it; exporting an enrollment bundle still requires verifiable evidence. The
  CSR, installation, and picker still check the actual hardware key.
- New StrongBox RSA keys authorize prehashed PKCS#1 signing as well as the
  SHA-256 operations. No unpadded RSA or decrypt purpose, no software fallback,
  and no assumption that StrongBox supports SHA-384/512. Old keys remain
  unchanged. Chrome’s named PSS support and platform Conscrypt’s private-key
  cipher path differ; a signing check does not establish TLS interoperability.
- New **Key use** controls: unlock-only (Android 15+) and a configurable
  window after PIN, pattern, password, or strong biometric. Both default off
  and changing either requires a new identity. With recent authentication
  enabled, the key is created first; use **Authenticate for this key** and
  then **Create CSR**. Existing TLS sessions may outlast the signing window.
- An advisory is shown for new and existing P-256 identities. The December
  2026 NSA guidance urges migration away from weaker curves but does not
  publicly demonstrate a practical P-256 break. Existing keys are not disabled.

## Device Support

Open **☰ → Device Support** for cryptographic test results for TEE, StrongBox, and software.
Keybound runs these checks in the background on first launch and repeats them
after an app or Android update. **Refresh** reruns the checks on demand. Tap a
column heading to sort, use **Filters** to narrow algorithm, operation, PQ
category or key size, and tap a profile for its per-backend results.
**Export JSON** saves the complete report, independent of the current filter.

The tests use disposable, app-private Android Keystore keys and check both
hardware backing and a round-trip operation. They never change KeyChain
identities or picker grants. The table shows only profiles actually tested.
The JSON separates Android-advertised names without a matching test profile
under `not_tested`; these are neither passes nor failures. This is not a
complete hardware capability inventory or an
attestation, certificate-enrollment, or TLS compatibility test. The four
enrollment choices are unchanged.

## Default for new identities in 0.4.2

**RSA-2048 — StrongBox** is preselected on devices that advertise StrongBox.
Other devices still preselect **P-256 — TEE**. You can pick another supported
option, and existing identities are never converted or re-keyed.

## RSA-2048 / StrongBox in 0.4.1

Choose **Add identity → RSA-2048 — StrongBox**. The key is newly generated in
StrongBox and cannot be exported; Keybound refuses fallback, checks the returned
algorithm, modulus and exponent, and checks the StrongBox security level and
matching attestation. This update leaves existing P-256 and ML-DSA identities
unchanged. The CSR uses SHA-256 with PKCS#1 v1.5. The key also permits
RSA-PSS/SHA-256 for TLS 1.3 and Keybound checks that signature locally.
No decrypt purpose, unpadded RSA, or additional digests are authorized.
Import the issued client certificate before testing selection and HTTPS.
The in-app signing check is not a handshake; an Android TLS client that needs
raw RSA rather than a provider-backed RSA-PSS operation may not work.
Physical phone, Chrome and K-9 compatibility have not been tested.

## Post-quantum enrollment

In **Add identity**, select **ML-DSA-65 — TEE**. The option
requires Android 17 (API 37) and the hardware Keystore feature version 500
(KeyMint 5) or later. This does not mean StrongBox support. The option is
disabled when the device does not advertise the minimum prerequisites.

This creates a separate, non-exportable key in the Android TEE using the same
KeyChain approval and attestation flow. The app rejects a different key
algorithm, missing or mismatched attestation, an unexpected security level, or
a signing failure. It never falls back to software or replaces an existing EC key.
The enrollment bundle still contains the CSR, attestation and metadata; the CA
must verify the attestation independently.

Test on a supported handset: create the identity, verify the CSR with
`openssl req -in phone.csr -verify -noout` (OpenSSL 3.5+), verify the hardware
attestation on your CA, and import the issued client certificate. Test picker
signing and an actual mTLS handshake separately. Require client authentication
on your HTTPS test endpoint and check that it received this client's public
key. A successful CSR, certificate import or picker test does not demonstrate
mTLS support in K-9, Chrome, or your Android build. This does not migrate your
CA signing key or your server's own certificate to PQC.

The unsigned APK is not an in-place upgrade. Sign it with the original
Keybound signing key before installing over an existing copy. Do not uninstall
the current app to work around a signing mismatch.

## TLS signing fix in 0.3.2

Earlier versions authorized SHA-256 signing only. Android Conscrypt hashes TLS messages itself and calls NONEwithECDSA for hardware-backed EC keys. Version 0.3.2 authorizes both DIGEST_SHA256 (CSR signing) and DIGEST_NONE (TLS prehashed signing) at key generation.

Existing keys cannot gain this authorization. Install the update over the existing app, add a new identity using the same desired CN/subject, export its CSR, have the CA issue a new certificate, and import it into the new identity. Creating a CSR or importing another certificate into the old identity does not repair the key. Old identities are preserved and marked TLS incompatible when DIGEST_NONE is missing. Verify the replacement in the target app before retiring the old identity.

Generation now requires a successful TLS-style signing check before it reports success: hash a fresh message in software, sign that digest using NONEwithECDSA with the hardware key, then verify using SHA256withECDSA over the original message. The picker test also checks this path. This preserves the non-exportable hardware key; DIGEST_NONE means the signing operation does not hash its input again, not that TLS omits hashing.

References: Android KeyGenParameterSpec.Builder.setDigests documentation and Android 35 Conscrypt CryptoUpcalls.ecSignDigestWithPrivateKey:
- https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder#setDigests(java.lang.String...)
- https://android.googlesource.com/platform/prebuilts/fullsdk/sources/+/refs/heads/androidx-constraintlayout-release/android-35/com/android/org/conscrypt/CryptoUpcalls.java

## Workflow

1. **Approve Keybound in Android**, once, as the personal credential-management app.
2. **Add identity.** Enter an optional local label, the **Username / Common Name (CN)** your server expects, and optional device/subject fields, choose StrongBox or TEE, and optionally enter a fresh CA-provided attestation challenge. Android asks you to approve the additional identity. Approval creates its hardware key and first CSR together.
3. The **CSR ready** dialog shows the requested subject and SANs and offers **Export CSR**. Alternatively, select the identity and export its enrollment bundle, which also contains attestation and challenge metadata.
4. Have your CA sign the CSR. With Easy-RSA:

   ```sh
   ./easyrsa import-req phone.csr phone
   ./easyrsa sign-req client phone
   cat pki/issued/phone.crt pki/ca.crt > phone-chain.pem
   ```

5. Select the intended identity and **Import issued certificate**. Review and confirm the subject, issuer, expiry, and public-key match.
6. **Test system certificate picker**, selecting this identity in Android, then use it in Chrome, K-9/Thunderbird, or another KeyChain-aware app. Each app receives its own Android grant.

For first enrollment, changing a username, or later certificate replacement, select the identity and **Create CSR**. Edit its desired subject and SANs and export the result. This uses the existing private key and does not replace the installed certificate. Have the CA issue a certificate with that CN, then import it.

CSR creation is not called “renewal”: the same action works before any certificate has been issued. Both Add identity and Create CSR include these fields, with a live preview:

| Field | Example | Purpose |
| --- | --- | --- |
| CN | `user` | Exact login username |
| OU | Device name and model from Android | Human-readable device description |
| DNS SAN | `host.example.com` | Device hostname; comma-separated names accepted |
| Email SAN | `user@example.com` | Optional email identities |
| O, C, ST, L | Organization, `US`, state, city | Optional standard subject fields |

New identity device descriptions are populated from Android Settings.Global.DEVICE_NAME and Build.MANUFACTURER / Build.MODEL, falling back to the available model information. The result is editable and bounded to the OU limit. No device name is treated as a DNS hostname automatically.

CN/email and organization/location fields offer values from saved identities when tapped or typed. Country suggestions additionally include the configured device-locale country, not an inferred physical location. “Suggest from an Android account” opens the system account chooser; after selection, the user can choose its full name or email local part for CN, or its address for email SAN. These are suggestions, not an assumption about the server username. No account enumeration, contacts/location permission, Google Play Services dependency, or developer-specific defaults are used. Existing identities keep their saved fields.

The creation form explains StrongBox versus TEE. StrongBox uses dedicated secure hardware with stronger isolation and physical-attack resistance, generally lower performance and tighter resource limits. TEE uses a hardware-isolated environment on the main processor. Both options require hardware-backed, non-exportable keys. StrongBox is disabled if the feature is not advertised, and TEE is visibly selected instead. Runtime generation still verifies the selected security level and never silently falls back. A different backing requires a new identity/key.

The Keybound label is local. When omitted, it defaults to CN plus OU. The CSR carries the certificate fields in its signed subject and PKCS#9 extensionRequest; it does not request CA privileges or arbitrary extensions. DNS SANs accept ASCII hostnames (punycode for international names), not URLs, wildcards, or IP literals. Email SANs accept unquoted ASCII addresses. There may be at most 16 SANs in total. OU/O are limited to 64 characters, ST/L to 128, and C to two ASCII letters.

If your service depends on the requested subject or SANs, configure your CA to preserve them. The Easy-RSA example above is a basic signing flow, not a guarantee that all requested fields are copied. Inspect the issued certificate. Keybound displays requested and issued subjects/SANs together during import and in the identity details. Android and other certificate viewers choose their own presentation and may show only CN.

## Identity list and lifecycle

The main screen lists every identity with its label, requested CSR CN, hardware backing, certificate expiry, and stage:

- **Approval needed**: Android has not authorized this identity, or the app's role was revoked.
- **Ready to create**: an approved draft without a key; use Finish creating identity.
- **Key created**: the key exists but a CSR has not yet been saved, such as after an interruption.
- **CSR ready**: waiting for the CA-issued certificate.
- **Certificate installed**: a currently valid certificate is associated with the key.
- **CSR ready · certificate active**: a new CSR exists while the existing certificate remains active.
- **Expired** / **Expired · CSR ready**: the installed certificate has expired.
- **Certificate not yet valid** or **Check failed**: the current certificate/state needs attention.

The selected identity's details show both its requested subject/SANs and installed certificate subject/SANs, so editing a CSR does not imply the active certificate changed. Export/import requests retain their original identity across Activity recreation and changes in the selected row. Result dialogs and import confirmation survive Activity recreation in the same process. Drafts and approval requests are recorded before key generation.

There is no application-imposed identity count limit; device hardware and Android resources still apply. Deletion removes only the selected identity. Approval-policy aliases are retained after deletion to avoid an unnecessary policy replacement.

## Certificate input and verification

- `.crt`, `.cer`, `.pem`, and `.p7b` extensions are all acceptable; the contents determine the format.
- PEM X.509, DER X.509, and PEM/DER PKCS#7 certificate files are accepted.
- Explanatory text around PEM blocks, such as Easy-RSA/OpenSSL output, is accepted. Unknown PEM objects and private-key blocks are rejected.
- Input is limited to 1 MiB and 12 certificates. PEM boundaries and base64 are scanned in one pass without a backtracking regex.
- Import matches the selected identity's public key, rejects CA certificates as the client leaf, checks validity and client-auth/digital-signature usages when present, orders supplied certificates, and checks signatures and CA constraints on supplied links.
- Import calls `setKeyPairCertificate(null, alias, certs, true)` to associate the certificate with that identity's existing key and enable user selection.

Local certificate-link validation does not establish CA trust. A partial or leaf-only chain may be imported; supply intermediates for TLS interoperability.

## Hardware and attestation

Keys are generated through `DevicePolicyManager.generateKeyPair`. `KeyInfo` must report exactly the requested StrongBox or TEE level, and the private key must be non-exportable. There is no automatic fallback to another hardware level or software.

The attestation leaf must match the key, its challenge must match the request, and its reported attestation/keymaster levels must match the requested hardware. Original attestation is retained before associating an issued certificate. A CSR is signed with JCA `SHA256withECDSA` or `ML-DSA-65`, depending on its key, and its signature is self-verified. CSR export checks its stored public-key fingerprint against the current key and recreates an unbound legacy CSR when necessary.

Your CA must independently validate attestation trust roots, revocation, fresh challenge, public-key binding, application identity, authorization lists, and any boot/patch policy. Metadata is not independent proof.

Keep Keybound installed and retain its credential-management role. Android can remove managed identities on role revocation, manager replacement, or uninstallation. Exported bundles contain no private keys and cannot restore one. Migrating to a new phone requires a new key and certificate.

## HTTPS probe

The selected identity's HTTPS probe performs a HEAD request without following redirects. It retains platform server trust and hostname verification, and reports whether that identity's client certificate was sent. It does not add private server CAs to the trust store. As an app targeting Android 35, it does not opt into user-added server CA trust. A probe result does not establish Chrome/K-9 interoperability; actual app testing is separate.

## Build

JDK 17+, Android SDK platform 35, and build-tools 35.0.0 are required. The PKI test script additionally requires OpenSSL and Python 3 with `cryptography`.

```sh
./gradlew assembleDebug
./gradlew assembleRelease    # unsigned; configure release signing separately
```

The delivered release uses the SDK-only build:

```sh
export JAVA_HOME=/path/to/jdk-17
export ANDROID_SDK_ROOT=/path/to/android-sdk
export KEYBOUND_KEYSTORE=/private/path/keybound-release.p12
export KEYBOUND_PASSWORD_FILE=/private/path/password.txt
./scripts/build-sdk.sh
```

Do not commit the APK signing keystore or password. The APK signing key is separate from the hardware-backed client keys. A differently signed build cannot update the installed app.

## Validation

- `scripts/test-pki.sh`: actual CSR implementation verified by OpenSSL and Python cryptography, exact subject/SAN decoding, input validation, unchanged public key across CSR recreation, certificate formats/validation, malformed-input bounds, and rejection of private-key objects.
- `scripts/test-session.sh`: actual Application and catalog code with desktop Android stubs; result retention/export actions, unique aliases, separate storage/preferences, legacy layout preservation, additive policy updates, cancellation without key generation, and approval/export binding to the intended alias.
- `tests/EnvironmentHarness.java`: device-description fallback, manufacturer/model deduplication, unavailable data, control-character filtering and Unicode-safe OU limits (compile against SDK android.jar, run on JVM).
- SDK compilation, DEX generation, alignment, and release signature verification.

No Android device or emulator was available. These tests do not establish device UI behavior or hardware/KeyChain interoperability. Physical-device checks still required: upgrade preserves the original key, add a second identity, approve the expanded policy, generate/attest both hardware variants as available, import each certificate into its own identity, rotate during dialogs/file selection, and authenticate from Chrome/K-9.

## References

- https://developer.android.com/reference/android/security/KeyChain
- https://developer.android.com/reference/android/app/admin/DevicePolicyManager
- https://developer.android.com/privacy-and-security/security-key-attestation
- https://android.googlesource.com/platform/packages/apps/KeyChain/+/refs/tags/android-15.0.0_r2/src/com/android/keychain/KeyChainService.java

### RSA compatibility with Conscrypt (experimental)

For a **new** RSA-2048 StrongBox identity, optionally check **Try Conscrypt TLS
1.3 compatibility**. It authorizes the no-padding bridge some Conscrypt builds
use for externally formatted PSS signatures, with the hardware key restricted
to the Android `SIGN` purpose. It does not add Android decrypt/encrypt purposes.
An app granted access can nonetheless perform raw RSA with this key; use it
only as a dedicated mTLS client credential, never for encryption. Keybound's
CSR requests `keyUsage=critical,digitalSignature` and
`extendedKeyUsage=clientAuth`; these are requested, not required to be the only usages.
Certificate import uses the same checks with or without the workaround.
Existing aliases and Android's certificate picker grants are unchanged.

The local nonce probe checks the raw signing bridge, not the TLS handshake.
To check the Android platform TLS provider end to end, use a trusted HTTPS
endpoint that requires this client certificate and select **Require TLS 1.3
for the HTTPS test**. Then test IMAP and SMTP in the actual mail app separately.
Device firmware may reject the required authorization; no hardware fallback
is attempted.

## Certificate wizard and pending requests

Use **Add identity** or an existing identity’s **Certificate wizard**. Choose a CA-issued certificate or a self-signed client certificate, add optional subject fields or subject alternative names from the relevant menu, then review before creating it. Self-signed certificates use the same hardware-backed key; the server must explicitly trust the exported public certificate.

For a CA request, export the CSR or enrollment bundle and send it separately, then choose **Mark CSR as sent**. Its status changes to **Awaiting signed certificate**. Enable the one-time 24-hour reminder in **Menu → Settings** and allow Android notifications. Android may deliver it later under background restrictions. Importing a matching certificate or explicitly aborting clears the reminder. Aborting leaves the key and any installed certificate intact; it does not contact the CA.
