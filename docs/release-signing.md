# Release signing

Android only installs an update when it is signed with the same key as the app already on the phone. Without a key of
its own, a release APK is signed with the debug key of whatever machine built it, and GitHub Actions makes a new one on
every run: a phone then refuses the next build ("App not installed") until Zalỏ is uninstalled, which deletes the login
and the saved chat history.

With a release key in the repository's secrets, CI signs every release APK with it, so each one installs over the last.

## Make the key (once, on your computer)

`keytool` comes with Java. Android Studio has one in its `jbr/bin` folder.

```bash
keytool -genkeypair -v -keystore zaloo-release.jks -alias zaloo -keyalg RSA -keysize 4096 -validity 10000
```

It asks for a password (use a long one) and for a name and organization, which can be anything.

**Keep `zaloo-release.jks` and its password safe, in two places** (for example a password manager and an offline
copy). If the key is lost, the next build cannot update the app on anyone's phone. Never commit it to the repository.

## Put it in GitHub (once)

Turn the key into text:

```bash
base64 -w0 zaloo-release.jks > zaloo-release.jks.b64
```

On macOS: `base64 -i zaloo-release.jks -o zaloo-release.jks.b64`. On Windows (PowerShell):
`[Convert]::ToBase64String([IO.File]::ReadAllBytes("zaloo-release.jks")) | Set-Content -NoNewline zaloo-release.jks.b64`

In the repository on GitHub: **Settings → Secrets and variables → Actions → New repository secret**, add:

| Name | Value |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | the whole content of `zaloo-release.jks.b64` |
| `RELEASE_KEYSTORE_PASSWORD` | the password you chose |
| `RELEASE_KEY_ALIAS` | `zaloo` |

`RELEASE_KEY_PASSWORD` is only needed if the key has a password different from the keystore's (not the case with the
command above). Delete `zaloo-release.jks.b64` afterwards.

The next CI run then prints "Release APKs are signed with the release key", and the *Release APK signer* step shows the
key's SHA-256 fingerprint: it stays the same in every run.

## Switching over

Phones that have a build signed with a debug key cannot update to the first release-signed build: uninstall Zalỏ once,
then install it. From then on, every release APK from CI installs over the previous one.

## Building a signed release yourself

```bash
RELEASE_KEYSTORE=/path/to/zaloo-release.jks RELEASE_KEYSTORE_PASSWORD=... RELEASE_KEY_ALIAS=zaloo ./gradlew assembleRelease
```

Without `RELEASE_KEYSTORE`, `assembleRelease` signs with your machine's debug key, as before.
