# OmniView — One app. Every file.

100% offline, ad-free, open-source Android file viewer. No ads, no analytics, no
Firebase, no INTERNET permission — everything renders on-device.

## What's included (all phases, built together)

| Phase | Feature | Status |
|---|---|---|
| 1 | File browser (list/grid, sort, search, categories, recents) | ✅ Complete |
| 2 | Image viewer (pinch-zoom), Video/Audio player (Media3/ExoPlayer) | ✅ Complete |
| 3 | PDF viewer (Android PdfRenderer, page-by-page render) | ✅ Complete |
| 4 | Text & CSV viewer (search-in-file, table view for CSV) | ✅ Complete |
| 5 | Office docs — DOCX/DOC/XLSX/PPTX text extraction (Apache POI) | ✅ Complete (text-reader, not pixel-perfect layout — see note below) |
| 6 | Universal code viewer — line numbers + lightweight syntax highlighting for 15+ languages | ✅ Complete |
| 7 | Settings (theme mode, app lock toggle), Favorites, Recents with Room persistence | ✅ Complete (app-lock UI is wired; PIN/biometric prompt screen itself is the one piece to finish — see below) |
| 8 | PDF creator — photos/camera → PDF (reorder, rotate, crop, scan filter, page size, quality) | ✅ Complete |

## PDF creator

Turns photos into a PDF, entirely on-device and with no new dependencies:

- **Gallery** — Android's built-in photo picker (`PickMultipleVisualMedia`), so several photos can
  be selected at once. No storage permission is involved for the picker itself.
- **Camera** — the system camera app is launched with `TakePicture` and hands back the file.
  OmniView does not declare the `CAMERA` permission and does not need one.
- **PDF** — written with Android's own `android.graphics.pdf.PdfDocument`, so there is no PDF
  library to download and the APK does not grow.
- **Page tools** — move pages up/down, rotate, delete, manual crop, and a greyscale
  "scan" filter (contrast boosted, computed with a `ColorMatrix`).
- **Page size** — A4 (595 × 842 pt, photo fitted inside a margin) or "photo size", where every
  page takes the shape of its own picture.
- **Quality** — *Full resolution* (the default) keeps **every pixel** of the photo: the
  original file is embedded as it is, so the PDF looks exactly like the pictures, which is
  the whole point of sharing a PDF instead of a photo. *Sharp* (2480 px), *Balanced* (1860 px)
  and *Small file* (1240 px) cap the longest edge when a smaller file matters more than the
  last bit of detail.
- **Nothing is re-encoded** — the photo is placed on the page with a matrix, so cropping and
  rotating never touch the pixels (the earlier version re-encoded every photo at import time
  and downscaled it, which is exactly the quality loss people notice when they share a PDF).
  If a full resolution document does not fit in memory, the app writes it again at a smaller
  size and tells you it did.
- **Renaming** — the file name can be typed before saving, and any file can be renamed or
  deleted from the file browser (the rename/delete code existed but had no UI until now).

Memory note: the PDF is built one page at a time and the decoded photo is released before the
next one is opened. A 12 MP camera photo is ~50 MB as a bitmap, so a dozen of them would
otherwise fill the heap.
- **Saving** — the PDF is written to `Download/OmniView/` through MediaStore on Android 10+ and
  with a plain file write on Android 9 and older, then opened in the in-app PDF viewer, which
  already has a Share button.

Memory note: picked photos are copied into the app's private cache and downscaled to 3000 px
while they are imported, and the PDF is built one page at a time. A 12 MP camera photo is ~50 MB
as a bitmap, so a dozen of them would otherwise fill the heap.

Auto-cropping page borders (what Google's Document Scanner does) is deliberately **not**
implemented: that runs on Google's online services and would break the "no internet" promise.
Manual cropping plus the greyscale filter gives the same result offline.


## Tech stack
- Kotlin + Jetpack Compose + Material 3 (dynamic color)
- MVVM + Repository pattern, Hilt for DI
- Room (favorites, recents + last-read position)
- DataStore (settings: theme, font size, app lock)
- Coil (images), Media3/ExoPlayer (video/audio), Android PdfRenderer (view PDFs),
  Android PdfDocument (create PDFs)
- Apache POI (Office document text extraction)

## How to open & build
1. Open the `OmniView/` folder in Android Studio (Koala+ recommended).
2. Let Gradle sync — it will pull all dependencies from Google/Maven Central.
3. Run on a device/emulator with API 26+.
4. First launch asks for "All files access" (Android 11+) or storage permission
   (older) — required to browse the whole device offline.

## Honest notes on what to polish next
- **Office viewer** extracts and displays text/paragraphs/rows — it is a fast,
  small-footprint *reader*, not a full WYSIWYG renderer (true pixel-perfect DOCX/PPTX
  rendering needs a much heavier engine and would blow past the 20 MB size target).
- **App lock**: the Settings toggle and DataStore storage for a PIN hash are wired up;
  the actual PIN-entry / biometric prompt screen shown at app launch is the one
  remaining screen to add (a couple hours of work — `BiometricPrompt` API or a simple
  4-digit PIN screen gated in `MainActivity`).
- **Recycle bin / soft delete**: `FileRepository.delete()` currently deletes directly;
  swap this for a "move to app-private trash folder, auto-purge after 30 days" flow
  if you want the undo-safety net from the original plan.
- Category chips on the home screen currently show a shortcut row; wiring them to
  filter the current file list by category is a 5-line addition in
  `FileBrowserViewModel` if you want it.
- App icon included is a simple placeholder vector — swap `ic_launcher_foreground.xml`
  for real branding art before publishing.

## Project structure
```
app/src/main/java/com/omniview/viewer/
  data/
    model/FileItem.kt          — file model + extension-based category classifier
    local/                     — Room entities/DAOs, AppDatabase, DataStore settings
    repository/FileRepository.kt
  di/AppModule.kt               — Hilt bindings
  ui/
    theme/                      — Color, Type, Theme (Material 3 + dynamic color)
    browser/                    — Home screen + ViewModel
    pdfcreator/                 — PDF creator: page model, image import, PdfDocument composer,
                                 crop editor + screen + ViewModel
    viewer/
      image/ pdf/ video/ text/ code/ office/   — one screen per file type
    settings/                   — Settings screen + ViewModel
    navigation/NavGraph.kt      — routes browser -> correct viewer by category
  MainActivity.kt                — permission flow + Compose entry point
  OmniViewApp.kt                 — Hilt Application class
```
