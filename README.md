# Text Viewer

A small Android viewer and editor for `.txt`, `.md`, logs, JSON/XML, images and
binary files. It contains no ads. Files are opened through Android's document picker;
local images, links and HTML resources require an explicit opt-in to local storage
access from the viewer menu. External network resources are blocked by default and
can be allowed temporarily for the current document via the warning icon.

## What it does

- **Opens known text files from any file manager.** Only text/source MIME types and
  known text extensions (`.txt`, Markdown, JSON/XML/YAML, common code formats, etc.) are
  registered, plus image types and a few binary extensions (`.bin`, `.dat`) for the image
  preview and hex view. `application/octet-stream` is deliberately not claimed, so the
  app is not offered for arbitrary unknown files. Pick **Text Viewer** in the "Open with"
  chooser, or set it as the default for text files.
- **Simple home screen.** Launching the app shows a single **Open a file** action and
  the app version and build timestamp. The recent-files list has been removed.
- **Reads with a sensible character set.** UTF-8 (with or without BOM), UTF-16 with BOM,
  and Windows-1252 fallback. CRLF line endings are normalized.
- **Minimal, typography-first design** in light and dark themes: paper-white or near-black
  backgrounds, neutral chrome, no coloured action bar, generous margins and a slim
  two-line document header inspired by writing apps such as iA Writer.
- **HTML preview.** `.html`, `.htm` and `.xhtml` files open in a WebView preview with
  JavaScript enabled in an isolated synthetic origin; relative CSS/JS/images are served
  only from the document's folder after explicit local storage access, with no direct
  `file://` access from page scripts. Use the preview/edit word in the document info
  to view or edit the source.
- **CSV / TSV preview.** `.csv`, `.tsv` and `.tab` files open as an interactive table
  with automatic separator detection (comma, semicolon, tab, pipe or custom), configurable
  quotes, header row, trimming and empty-row skipping. Click column headers to sort
  ascending/descending, filter columns, select one or more columns for charts, and open
  line or frequency bar charts with multi-column comparison and X-axis selection.
- **Graphviz DOT preview.** `.dot` and `.gv` files render as interactive graphs with
  Graphviz layout and Vis.js pan, zoom, drag and layout switching (Graphviz,
  hierarchical, force-directed, circular). Edit the DOT source with the same
  preview/edit toggle.
- **todo.txt view.** `todo.txt`, `done.txt`, `*.todo.txt`, `*.todotxt` and `*.todo`
  open as an interactive task list: check or uncheck tasks, edit any task line inline,
  filter, sort and search. Changes update the source immediately and are saved
  automatically when the file is writable.
- **Markdown preview.** `.md` files open in a rendered preview with headings, emphasis,
  inline and fenced code (highlighted with highlight.js), lists, task lists, quotes,
  rules, links, **tables**, **KaTeX math** (`$…$`, `$$…$$`, `\(…\)`, `\[…\]`),
  front matter stripping, sanitized inline HTML such as `<details>` and `<kbd>`, and
  **Mermaid diagrams**. GFM task-list checkboxes can be toggled directly in editable
  Markdown files and are saved with the document when you use Save. Use the edit
  button to switch to the raw Markdown. The preview runs in an offline WebView with
  bundled assets. Links are clickable and relative images next to a Markdown document
  load when storage access is available (each image is limited to 6 MB). Network
  loading is disabled.
- **Editing.** Ordinary text and source files open in a smooth scrolling read view
  with syntax highlighting; use the edit button to switch to the editor. Files with a
  rich preview open in preview mode and use the same button to switch to their source. The binary editor keeps
  the hex view's offsets, byte colours and ASCII column: tap a byte in either
  column to edit or delete it, or use **Insert byte** / **Append byte**. Save writes to the original document
  when the provider grants write access; otherwise Android offers **Save as**.
  The menu also provides **Save as** explicitly. Unsaved changes are confirmed
  before closing or reloading, and preview reflects the current edits. Text saves
  preserve the original encoding, BOM and line-ending styles by line position;
  unrepresentable characters are rejected. Files that cannot be decoded and
  encoded without loss are not editable. Saving checks for external changes, although document
  providers do not guarantee atomic writes. No autosave is performed.
- **Image preview.** PNG, JPEG, GIF, WebP, BMP, ICO and SVG files open as an image with
  pinch zoom and panning; SVG can be switched to its source with the edit button.
  Images up to 6 MB are shown.
- **Binary hex view.** Files that are not text open in a hex preview with an
  offset column, hex bytes, an ASCII panel, colours for null, whitespace, printable,
  control and non-ASCII bytes, **go to offset** (`4096`, `0x1f0`, `2KiB`) and
  text/hex search. The first 1 MB is shown.
- **Immersive reading.** The document header hides when you scroll down and returns
  when you scroll up, anywhere in the document. Pinch zoom scales around the gesture's
  focal point, so the text under your fingers stays in place instead of the viewport
  staying pinned to the top edge.
- **Viewer controls**: pinch to zoom (remembered), word wrap for raw text, optional
  line numbers, reload, share the text, selectable text, monospace font, light/dark
  theme following the system.
- **Show whitespace.** An optional viewer mode draws spaces as centred dots, tabs as
  arrows and hard line endings as pilcrows, without changing the underlying text or its
  selection. Handy for spotting mixed indentation and trailing spaces.
- **Syntax highlighting** for Java, Kotlin, Groovy, Python, JavaScript/TypeScript, C/C++,
  C#, Go, Rust, Swift, shell, PHP, Ruby, Lua, SQL, JSON, XML/HTML, CSS, YAML, INI/TOML,
  Makefiles and Markdown. Colours follow the light/dark theme and can be toggled from
  the viewer menu. Highlighting is applied to files up to 250 KB.
- **Works offline by default.** Preview assets are bundled and network loads are blocked
  unless the user explicitly enables external resources for the current document via
  the warning icon shown when external references are detected.
- **Text-only file association.** MIME registration is limited to text formats and a
  whitelist of source-code extensions.
- Handles text shared from other apps via `ACTION_SEND` (`text/plain`); shared text
  is shown as plain text and is never auto-rendered as HTML.

Files larger than 2 MB are shown up to the first 2 MB, with a notice, so the UI
stays responsive. Partially loaded files cannot be edited or saved; binary editing
is limited to 1 MB. Larger images remain viewable up to the 6 MB image limit.

## Install

The signed APK is here:

```
dist/TextViewer-1.7.apk
```

Either copy it to the phone and tap it (allow "install unknown apps" for your file
manager if asked), or use adb:

```bash
adb install -r dist/TextViewer-1.7.apk
```

To make it the default handler for text files: open any `.txt` file, choose
**Text Viewer**, then **Always**.

Release builds are unsigned by default. To sign one, configure a dedicated release
key outside version control; see "Signing a release" below. Do not publish an APK
signed with a debug keystore.

## Project layout

```
app/src/main/
  AndroidManifest.xml            activities + intent filters
  java/com/markoutte/textviewer/
    MainActivity.java            home screen + file picker
    ViewerActivity.java          reader, open/share intents
    TextLoader.java              file reading, charset + binary detection
    SyntaxHighlighter.java       language detection and colour spans
    PreviewHtml.java             offline HTML wrappers for the Markdown, todo, image and hex previews
    DocumentKind.java            picks the preview from file name and file signature
    DocumentEncoding.java        preserves text encoding and handles hex editing
    RelatedImages.java           scoped access to user-selected nearby images
    RelativeImagePath.java       validates relative resource paths
    WrapHorizontalScrollView.java viewport-aware wrap measurement
    WhitespaceLayout.java        optional space/tab/line-end markers
    ObservableWebView.java       scroll-aware WebView for the preview
    ThemeUtil.java               light/dark theme selection
    Util.java                    display names, MIME types, formatting
  res/                           layouts, menus, themes, icons
  assets/                        bundled preview CSS/JS (Markdown, todo.txt, hex), Marked, DOMPurify, Mermaid, KaTeX, highlight.js
build.sh                         standalone command line build
ASSETS.md                        bundled JS versions and SHA-256 hashes
dist/TextViewer-1.7.apk          locally built APK (not committed)
keystore.properties              optional local release signing config (gitignored)
```

## Rebuild

### Android Studio / Gradle (normal PC)

Open the project folder in Android Studio (Gradle wrapper included), or run:

```bash
./gradlew assembleDebug
# or assembleRelease; see "Signing a release" to provide a release key
./gradlew assembleRelease
```

Requirements: JDK 17+, Android SDK Platform 34, Build Tools 34.0.0.

Run the hex view tests with `node --test app/src/test/js/hex.test.js`.

### Signing a release

Release builds are unsigned unless a signing config is supplied. Create a
`keystore.properties` file in the project root (it is gitignored):

```properties
storeFile=keystore/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Alternatively, set `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`,
`RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` in the environment. Keep the
release keystore outside version control and never use a debug keystore as the
release identity.

### Standalone build (this machine)

`build.sh` uses `aapt2`, `javac`, `d8`, `zipalign` and `apksigner` directly and does
not need Gradle:

```bash
./build.sh
```

The script expects the toolchain under `~/toolchain` (as set up here) and can be
pointed elsewhere with `JAVA_HOME`, `ANDROID_JAR`, `AAPT2`, `ZIPALIGN`, `D8_JAR` and
`APKSIGNER_JAR`. It creates `dist/TextViewer-1.7.apk` and verifies the signature.

## Notes

- minSdk 21 (Android 5.0), targetSdk 34 (Android 14).
- The APK is a few MB because the Mermaid and KaTeX engines are bundled for offline use.
- No AndroidX, no Kotlin and no build-time third-party dependencies.
- Preview assets: Marked, DOMPurify, Mermaid, KaTeX and highlight.js are bundled locally.
- `allowBackup` is disabled.
- For security, external `file://` locations are rejected; the viewer only opens
  provider-backed `content://` documents from other apps.
- Release builds are unsigned by default; see "Signing a release".
