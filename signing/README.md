# Release APK signing

`yosra-release.jks` is the release-signing keystore for YosraVpn. The key alias is `yosra`. Release APKs are signed with APK Signature Scheme v2 and v3; the signing script also enables the v4 signature sidecar (`.idsig`).

Set the keystore password in the `YOSRA_KEYSTORE_PASS` GitHub Actions secret. The password is not stored in this repository. For local use, export the secret value or provide a mode-600 password file to the script.

Sign an unsigned APK from the repository root:

```sh
YOSRA_KEYSTORE_PASS='<keystore password>' \
  signing/sign-release.sh path/to/unsigned.apk path/to/signed.apk
```

Alternatively, keep the password out of the shell history and use a file:

```sh
signing/sign-release.sh --password-file /path/to/password-file \
  path/to/unsigned.apk path/to/signed.apk
```

The script locates `zipalign` and `apksigner` in an installed Android SDK. If they are unavailable, it downloads Android build-tools 35 into the local cache. It verifies the signed APK and prints the signer certificate DN and SHA-256 fingerprint.
