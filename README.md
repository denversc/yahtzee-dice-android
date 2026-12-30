# Yahtzee Dice Android App

A Kotlin and Jetpack Compose Android app for rolling 5 standard 6-sided dice and playing
pass-and-play Yahtzee with official scoring rules.

## Install

Download the latest release APK from the
[GitHub Releases](https://github.com/denversc/yahtzee-dice-android/releases) page, or add it to
[Obtainium](https://obtainium.imranr.dev/) for automatic updates:

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.yahtzeedice.app%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fdenversc%2Fyahtzee-dice-android%22%2C%22author%22%3A%22denversc%22%2C%22name%22%3A%22Yahtzee%20Dice%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22-release%5C%5C%5C%5C.apk%24%5C%22%2C%5C%22allowedSigningCertHashes%5C%22%3A%5C%22AA%3A36%3AF4%3A1F%3A4C%3A16%3A4D%3AE8%3AD4%3AF1%3A0C%3A5E%3A8C%3A96%3A2A%3A30%3AC0%3A47%3A78%3ADD%3A53%3A54%3A94%3AE1%3A32%3AE4%3A19%3AA6%3AC5%3A5C%3AA5%3A08%5C%22%7D%22%7D"><img src="docs/assets/badge_obtainium.png" alt="Get it on Obtainium" height="64"></a>

## APK Verification

Official release APKs (`yahtzee-dice-v<version>-release.apk`) from
https://github.com/denversc/yahtzee-dice-android/releases are signed with:

- **DN:** `CN=denversc, OU=denversc, O=denversc, L=Unknown, ST=Unknown, C=Unknown`
- **SHA-256:** `aa36f41f4c164de8d4f10c5e8c962a30c04778dd535494e132e419a6c55ca508`

### Verifying with apksigner

You can verify a downloaded APK's signature with:

```bash
apksigner verify --print-certs yahtzee-dice-v<version>-release.apk
```

which will output something like this:

```text
V3.0 Signer: certificate DN: CN=denversc, OU=denversc, O=denversc, L=Unknown, ST=Unknown, C=Unknown
V3.0 Signer: certificate SHA-256 digest: aa36f41f4c164de8d4f10c5e8c962a30c04778dd535494e132e419a6c55ca508
V3.0 Signer: certificate SHA-1 digest: 8d54b5b67a24a1183a075bf3a6831b1fe16aebc6
V3.0 Signer: certificate MD5 digest: 65643f96b9ed7ae06d6288eeb3cb3d01
```

If the "DN" and "SHA-256 digest" are equal to the values above then this verifies that it was signed
by the official release signing key.

### Verifying with GitHub build provenance attestation

Official release and debug APKs also include GitHub build provenance attestations, which you can
verify with the GitHub CLI (https://cli.github.com/):

```bash
gh attestation verify yahtzee-dice-v<version>-release.apk --repo denversc/yahtzee-dice-android
```

which will output something like this on success:

```text
Loaded digest sha256:e034b9d8a37f8ed462b50f7223e744803b3a8954e9c074e34b4f0fcc6dfcf8a0 for file://yahtzee-dice-v1.0.0-release.apk
Loaded 1 attestation from GitHub API

The following policy criteria will be enforced:
- Predicate type must match:................ https://slsa.dev/provenance/v1
- Source Repository Owner URI must match:... https://github.com/denversc
- Source Repository URI must match:......... https://github.com/denversc/yahtzee-dice-android
- Subject Alternative Name must match regex: (?i)^https://github\.com/denversc/yahtzee-dice-android/
- OIDC Issuer must match:................... https://token.actions.githubusercontent.com

✓ Verification succeeded!

The following 1 attestation matched the policy criteria

- Attestation #1
  - Build repo:..... denversc/yahtzee-dice-android
  - Build workflow:. .github/workflows/release.yml@refs/heads/main
  - Signer repo:.... denversc/yahtzee-dice-android
  - Signer workflow: .github/workflows/release.yml@refs/heads/main
```
