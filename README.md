# Notebringer

**Notebringer** (`com.notebringer.app`) is a local-first, offline-first Android note-taking app built with Kotlin and Jetpack Compose for tablets (with active stylus/S Pen) and phones. It combines low-latency Jetpack Ink handwriting, page management, and PDF annotation/export with an **AI-Chat Smart Paste engine** for clean offline rendering of GitHub-Flavored Markdown, syntax-highlighted code blocks, tables, and KaTeX math.

---

## Core Features

### Handwriting, Stylus & Canvas Engine
- **Jetpack Ink (`androidx.ink:1.0.0`) Two-Phase Rendering:** Low-latency wet ink via `InProgressStrokes` paired with finalized immutable `Stroke` rendering via `CanvasStrokeRenderer` inside unified per-page coordinate boxes (`1 inch = 72 pt`).
- **Brushes & Favorites:** Pen, Fountain Pen, Highlighter (composited behind content blocks and opaque ink), and Marker presets with size/opacity/color controls, HSV/Hex custom picker, and persistent favorites (`vault/brush_presets.json`).
- **Erasers & Selection:** Whole-stroke and partial/area erasers (`StrokeEraserEngine`), freehand Lasso selection to move, proportionally resize, recolor, duplicate, or delete strokes (`LassoEngine`), and deep per-note Undo/Redo history (`EditorHistoryManager`).
- **Hold-to-Snap Shape Recognition:** Pausing at the end of a stroke automatically snaps lines, arrows, circles/ellipses, rectangles/squares, and triangles (`ShapeSnapRecognizer`) while keeping one-tap Undo back to the raw hand-drawn stroke.
- **Stylus Ergonomics:** Persistent Stylus-Only Drawing Mode (fingers pan and pinch-zoom smoothly while only the stylus writes) and configurable stylus primary side-button actions (**Hold to Erase**, **Lasso Select**, or anchor-clamped **Floating Quick Palette**).

### AI-Chat Smart Paste Engine (Offline)
- **Clipboard Normalizer (`AiClipboardNormalizer`):** Converts `\( ... \)` and `\[ ... \]` delimiters from ChatGPT/Gemini/Claude pastes into `$ ... $` and `$$ ... $$` outside code fences/inline code, cleans invisible Unicode characters, supports rich HTML fallback, and builds plain-text projections indexed by Room FTS4.
- **Bundled Offline KaTeX Math:** Bundles local KaTeX assets and `.woff2` fonts under `app/src/main/assets/katex/` with strict offline `shouldInterceptRequest` allowlisting (zero remote CDN calls), rendered through a single shared mutex-serialized `SharedLatexBitmapRenderer` with byte-bounded caching.
- **GFM Markdown, Tables & Code Blocks:** Pure-Kotlin `MarkdownMathParser` and native Compose renderers for H1–H6 headings, nested lists, interactive task checkboxes, blockquotes, horizontal rules, bordered horizontally scrollable tables (`MarkdownTableCard`), and syntax-highlighted monospace code cards with one-tap Copy (`CodeSyntaxHighlighter` / `CodeBlockCard`).
- **Flow & Floating Blocks:** Insert pasted AI notes into sequential `FLOW` layout or as draggable, resizable `FLOATING` cards anywhere on the canvas with an instant Rendered / Raw Markdown+LaTeX edit toggle (`RichContentBlockOverlay`).

### Pages, Multimedia & Organization
- **Page Modes & Templates:** Switch per note between **Individual Pages** (`PAGED`) and **Infinite Vertical Scroll** (`INFINITE`), with `Blank`, `Narrow Ruled`, `Wide Ruled`, `Square Grid`, `Isometric Grid`, `Dotted`, and `Cornell` templates plus Light, Sepia, Dark, and AMOLED paper themes with display-time ink adaptation (`InkColorAdapter`).
- **Page Sorter:** Drag-and-drop page reordering, jump-to-page, insert blank page before/after any slide, duplicate page, per-page template/theme overrides, and compact WebP thumbnails.
- **Audio Bookmarks, Images, Scanning & Smart Links:**
  - Timestamp-synced voice recordings (`.m4a`) linked to ink strokes created during recording; tapping a linked stroke jumps playback directly to that moment (`AudioNoteRecorder` / `AudioNotePlayer`).
  - Image import (`2048 px` capped WebP in the vault) with non-destructive crop and 90° rotation (`ImageImportManager` / `ImageCropDialog`).
  - Google ML Kit Document Scanner integration (`DocumentScannerHelper`) from both Library and Editor.
  - Toggleable `SmartLinkDetector` for URLs, formatted phone numbers, and calendar dates outside code/math spans.
- **Library & Privacy:** Nested folders, color tags, Trash bin with restore/empty, Group-by-Date sorting, FTS4 full-text search, and Biometric/PIN note locking (`NoteLockManager`) that masks locked thumbnails in the library grid.

### PDF Pipeline & Local-First Vault
- **PDF Import & Annotation:** Import local PDFs into `vault/notes/<noteId>/source.pdf` (`PdfImportManager`), render pages safely via `PdfBackgroundRenderer`, annotate on top, and insert blank pages between PDF slides.
- **Multi-Layer PDF Export:** Composites paper/PDF backgrounds, vector `StaticLayout` Markdown/tables/code blocks, high-DPI KaTeX formula snapshots, images, and `CanvasStrokeRenderer` strips (`PdfExportCoordinator`, `OffscreenBlockPdfRenderer`, `OffscreenLatexSnapshotter`, `StrokePdfDrawer`), with smart pagination, custom page-range parsing (`1-3, 5`), Print-Friendly dark-to-light theme inversion, SAF export, and system Share intent.
- **Backup, Folder Sync & 4 GB RAM Optimization:** Streaming full-vault ZIP export (`PRAGMA wal_checkpoint(TRUNCATE)` + SHA-256 verification + Zip-Slip-safe staged restore via `VaultBackupManager`), incremental SAF directory sync (`VaultFolderSyncExporter`), adaptive `MemoryProfile` (`LOW` tier below `4.5 GiB` RAM), `RGB_565` library thumbnails, and `onTrimMemory` cache trimming.

---

## Tech Stack & Project Layout

- **Language & UI:** Kotlin `2.1.10`, Jetpack Compose (BOM `2025.04.01`), Material 3, Adaptive Icons
- **Architecture:** MVVM + Repository Pattern, Coroutines & Flow, Hilt (`2.55`), Room (`2.7.1`, WAL + FTS4), Kotlin Serialization (`1.8.0`), KSP
- **SDK Targets:** `minSdk = 26` (Android 8.0), `compileSdk = 35`, `targetSdk = 35`
- **Key Dependencies:** All 10 `androidx.ink:*:1.0.0` modules pinned identically, `androidx.biometric:1.1.0`, `com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1`

```text
Notebringer/
├── .github/workflows/build-apk.yml   # GitHub Actions CI: unit tests + debug/release ABI APKs
├── gradle/libs.versions.toml         # Version catalog (AGP 8.9.1, Kotlin 2.1.10, Ink 1.0.0)
├── scripts/
│   ├── build_release_apk.ps1         # Local Windows PowerShell test + release APK builder
│   └── fetch_katex.ps1               # Helper script for offline KaTeX bundle maintenance
├── keystore.properties.example       # Template for release signing configuration
└── app/src/
    ├── main/assets/katex/            # Bundled offline KaTeX JS/CSS and .woff2 fonts
    ├── main/res/                     # Adaptive launcher icon + custom 24dp tool VectorDrawables
    ├── main/java/com/notebringer/app/
    │   ├── core/                     # MemoryProfile (LOW/STANDARD tablet RAM tiers)
    │   ├── data/                     # audio, backup, ink, local (Room/vault), markdown, media, pdf, repository, security
    │   ├── di/                       # Hilt database module
    │   ├── domain/model/             # Library filters, folder tree builder, date grouping
    │   └── ui/                       # backup, editor (canvas/blocks/history/sorter/viewport), library, navigation, pdf, theme
    ├── test/                         # JVM unit tests (ink geometry, parsers, backup manifest, memory tiers, pagination)
    └── androidTest/                  # Instrumentation tests (Room FTS/DAOs, InkFileCodec round-trips)
```

---

## Building APKs

### Option A — GitHub Actions (Cloud Build)
1. Push to `main` or manually run **Build Notebringer APK** from the **Actions** tab ([`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml)).
2. Download the **`notebringer-apks`** artifact from the completed workflow run (contains `arm64-v8a`, `armeabi-v7a`, and `universal` splits for debug and release).
   - Without signing secrets configured, install the signed **debug** APK (`app-arm64-v8a-debug.apk` or `app-universal-debug.apk`).
   - To produce signed release APKs in CI, configure repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`.

### Option B — Local Build (Windows / Android Studio)
- **Requirements:** **JDK 17 or JDK 21** (AGP `8.9.1` / Gradle `8.11.1` do not support JDK 25+), Android SDK `platforms;android-35`, and `build-tools;35.0.0`.
- Opening the project in **Android Studio** automatically generates `local.properties` (`sdk.dir`) and the Gradle wrapper.
- From PowerShell, you can provision a one-time release keystore and build with:
  ```powershell
  .\scripts\build_release_apk.ps1 -InitKeystore
  ```
  Or run tests + release build directly once `local.properties` and `gradlew.bat` are present:
  ```powershell
  .\scripts\build_release_apk.ps1
  ```
