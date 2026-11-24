# Text Viewer

A small Android text reader for `.txt`, `.md`, logs, JSON/XML and source code files.
It has no dependencies outside the Android framework, asks for no permissions and
contains no ads or network code.

## What it does

- **Opens text files from any file manager.** The app registers for `ACTION_VIEW`
  on `text/*`, JSON, XML, Markdown and `application/octet-stream` (which is what many
  file managers report for source files), plus a name-extension fallback. Pick
  **Text Viewer** in the "Open with" chooser, or set it as the default for text files.
- **Shows recent files when launched from the home screen.** Opening the app normally
  shows the recently opened files list. Tap a row to read it, tap the folder icon or
  long-press and choose **Show in file manager** to open its folder in the system Files
  app, or remove the entry from the list.
- **Reads with a sensible character set.** UTF-8 (with or without BOM), UTF-16 with BOM,
  and Windows-1252 fallback. CRLF line endings are normalized.
- **Minimal, typography-first design** in light and dark themes: paper-white or near-black
  backgrounds, neutral chrome, no coloured action bar, generous margins and a slim
  two-line document header inspired by writing apps such as iA Writer.
- **Markdown preview.** `.md` files open in a rendered preview with headings, emphasis,
  inline and fenced code, lists, task lists, quotes, rules, links, **tables** and
  **Mermaid diagrams**. Switch back to the raw Markdown from the overflow menu. The
  preview runs in an offline WebView with bundled Marked, DOMPurify and Mermaid assets;
  images are shown as alt text and network loading is disabled.
- **Immersive reading.** The document header hides while you scroll down and comes back
  when you scroll up.
- **Viewer controls**: pinch to zoom (remembered), word wrap for raw text, reload,
  share the text, selectable text, monospace font, light/dark theme following the system.
- **Syntax highlighting** for Java, Kotlin, Groovy, Python, JavaScript/TypeScript, C/C++,
  C#, Go, Rust, Swift, shell, PHP, Ruby, Lua, SQL, JSON, XML/HTML, CSS, YAML, INI/TOML,
  Makefiles and Markdown. Colours follow the light/dark theme and can be toggled from
  the viewer menu. Highlighting is applied to files up to 250 KB.
- **Works offline and survives permission loss.** A copy of each recent file (up to 2 MB)
  is cached in the app's private storage, so an entry still opens if the original
  content permission has expired.
- Handles text shared from other apps via `ACTION_SEND` (`text/plain`).

Android has no standard API to highlight one file in a file manager, so **Show in file
manager** opens the file's containing folder in the system Files app where supported.

Files larger than 2 MB are shown up to the first 2 MB, with a notice, so the UI stays responsive.

## Install

The signed APK is here:

```
dist/TextViewer-1.4.apk
```

Either copy it to the phone and tap it (allow "install unknown apps" for your file
manager if asked), or use adb:

```bash
adb install -r dist/TextViewer-1.4.apk
```

To make it the default handler for text files: open any `.txt` file, choose
**Text Viewer**, then **Always**.

The APK is signed with a local debug key (`keystore/debug.keystore`, password `android`),
which is fine for personal use. Replace the key in `app/build.gradle` if you publish it.

## Project layout

```
app/src/main/
  AndroidManifest.xml            activities + intent filters
  java/com/markoutte/textviewer/
    MainActivity.java            recent files screen + file picker
    ViewerActivity.java          reader, open/share intents
    TextLoader.java              file reading, charset + binary detection
    SyntaxHighlighter.java       language detection and colour spans
    MarkdownPreviewHtml.java     offline HTML wrapper for the Markdown preview
    WrapHorizontalScrollView.java viewport-aware wrap measurement
    ObservableWebView.java       scroll-aware WebView for the preview
    RecentStore.java             recent list + cached copies
    RecentEntry.java             recent list model
    RecentAdapter.java           list adapter
    ThemeUtil.java               light/dark theme selection
    Util.java                    display names, MIME types, formatting
  res/                           layouts, menus, themes, icons
  assets/                        bundled preview CSS/JS, Marked, DOMPurify, Mermaid
build.sh                         standalone command line build
dist/TextViewer-1.4.apk          built APK
keystore/debug.keystore          signing key used by both build paths
```

## Rebuild

### Android Studio / Gradle (normal PC)

Open the project folder in Android Studio (Gradle wrapper included), or run:

```bash
./gradlew assembleDebug
# or a signed release using the bundled debug key
./gradlew assembleRelease
```

Requirements: JDK 17+, Android SDK Platform 34, Build Tools 34.0.0.

### Standalone build (this machine)

`build.sh` uses `aapt2`, `javac`, `d8`, `zipalign` and `apksigner` directly and does
not need Gradle:

```bash
./build.sh
```

The script expects the toolchain under `~/toolchain` (as set up here) and can be
pointed elsewhere with `JAVA_HOME`, `ANDROID_JAR`, `AAPT2`, `ZIPALIGN`, `D8_JAR` and
`APKSIGNER_JAR`. It creates `dist/TextViewer-1.4.apk` and verifies the signature.

## Notes

- minSdk 21 (Android 5.0), targetSdk 34 (Android 14).
- The APK is about 1.1 MB because the Mermaid rendering engine is bundled for offline use.
- Bundled preview assets: Marked (MIT), DOMPurify (Apache-2.0 / MPL-2.0) and Mermaid (MIT).
- No AndroidX, no Kotlin, no third-party libraries.
- The recent list stores file names, content URIs and the cached text; "Clear recents"
  removes both the list and the cached copies.
- `allowBackup` is disabled so cached text is not copied into cloud backups.
