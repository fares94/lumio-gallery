# Lumio Gallery (Phase 1-3)

Android gallery app: Kotlin + Jetpack Compose + Material 3 (dynamic color).

## Included
- Floating bottom nav: Pictures / Albums / Collections / Menu
- Pictures grid grouped by day, PINCH-TO-ZOOM (2-7 columns)
- Albums screen (Essential + Other albums), PINCH-TO-ZOOM (1-4 columns), search
- Album view (any album / collection), PINCH-TO-ZOOM (2-7 columns)
- Photo/video viewer: swipe, pinch + double-tap zoom, video playback, details, favourite, share, delete
- Multi-select: Share / Favourite / Delete (to system recycle bin)
- Recycle bin: restore / delete forever
- Collections (Screenshots, Videos, Favourites, GIFs, Panoramas), Shot types
- Column counts are remembered between launches

## Not yet (next phases)
Editor (crop, rotate, filters, draw, text, resize), Collage, GIF maker, Save as PDF,
Private album with fingerprint lock, Edit date/location, Tags.

## Build
Push to GitHub -> Actions -> "Build APK" -> download artifact `LumioGallery-debug-apk`.
Local: `gradle assembleDebug` (Gradle 8.7, JDK 17).
