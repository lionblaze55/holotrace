# Releasing

Releases are built from a commit, published on GitHub, and picked up by the app's built-in
updater.

## Making a release

1. Add a section for the new version at the top of `CHANGELOG.md` (`## 2.1.0`, then the notes).
2. Bump `versionCode` and `versionName` in `app/build.gradle.kts` and push to `main`.
3. Publish it, in one of two ways:

**From a signed build on your computer.** Run `tools/drop-release.sh`. It runs every
test, builds the signed release APK and force-pushes it to the `apk-drop` branch together with its version and the
`main` commit it was built from. The **Publish APK** workflow on that branch
(`tools/publish-apk.yml`, copied there by the script) creates the tag `v<version>` and a GitHub
release with that version's changelog section and the APK. It also builds the Linux version from the
same commit (`tools/pack-linux.sh`) and attaches that, then rebuilds the website.

**Fully on GitHub.** If the signing key is in the repository secrets (below), the **Release**
workflow does all of it whenever `versionName` changes on `main`. Without the secrets it skips
quietly.

A version that already has a release is never published twice.

## The built-in updater

`net/Updates.kt` asks `api.github.com/repos/lionblaze55/holotrace/releases/latest` for the newest release
and downloads the file for this device: the one ending in `.apk`, or in `-linux-x64.tar.gz`
(`Platform.updateFile`). For that to keep working:

- tag releases `v<versionName>`, like `v2.1.0`;
- attach one APK, signed with the same key as before, and one Linux build, each with its `.sha256` next
  to it: a download that doesn't match its checksum is thrown away;
- the release text becomes the popup's notes (the `**Install:**` footer is dropped).

It checks when the app opens (at most every 6 hours) if Settings › Check for updates when the
app opens is on, and whenever you tap Check for updates now.

Installing is different on each. Android downloads to the app's cache and hands the APK to the system's
installer through the FileProvider. Linux (`:pc`, `Updater.kt`) unpacks into `.update` inside the game's
folder, closes, and a short shell script swaps `bin` and `lib` for the new ones and starts the game. If the
swap fails, the old ones go back. So those two folders must stay the only things in the Linux download.

To try it, set `versionName` to something old, build with `./gradlew :pc:createDistributable`, and run
the result: it should offer the latest release.

## Signing

Every release must be signed with the same key, or Android refuses to install it as an update.
Keep a backup of the keystore.

| Secret / variable | What it is |
|---|---|
| `HOLOTRACE_KEYSTORE_BASE64` (secret) | The keystore, base64-encoded |
| `HOLOTRACE_KEYSTORE_PASSWORD` | Keystore password |
| `HOLOTRACE_KEY_ALIAS` | Key alias |
| `HOLOTRACE_KEY_PASSWORD` | Key password |

Locally, `./gradlew assembleRelease` reads the same names from environment variables, with
`HOLOTRACE_KEYSTORE` as the path to the file. Without them, release builds use the debug key.

The Linux version isn't signed.

## The website

`site/build.py` builds the site and the **Website** workflow publishes it to the `gh-pages` branch, which GitHub Pages serves,
whenever `site/`, `docs/`, `CHANGELOG.md` or `README.md` change, and after each release.

- Landing page: `site/pages/index.html`; shared header and footer: `site/template.html`.
- Styles: `site/assets/style.css`. Screenshots: `site/assets/shots/`, rendered with the
  [desktop preview](Desktop-preview.md) and saved as WebP.
- Wiki pages are the files in `docs/`; add new ones to the `WIKI` list in `site/build.py`.

Preview locally:

```
pip install markdown
python site/build.py
python -m http.server -d _site
```

To refresh the screenshots, render them with the desktop preview (`desktop/out/`) or the menu shots
(`shots/out/`) and save them into `site/assets/shots/` as WebP.

Don't commit films. Every version of a file stays in the repository's history for good, and three films
already make up most of its size. Put a new one on YouTube or attach it to a GitHub release, and link to
it from `site/pages/index.html`.
