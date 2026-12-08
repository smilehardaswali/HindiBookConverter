# Hindi Book Converter — clean Android starter

This is a clean native Kotlin + Jetpack Compose Android project.

## What this starter currently does
- Opens the Android system document picker for PDF files.
- Reads the selected PDF's display name.
- Uses Android `PdfRenderer` to count pages.
- Works offline after installation.

## What is not implemented yet
This is a buildable foundation, not the finished converter. It does **not** yet extract PDF text, detect embedded fonts, convert Kruti Dev / DevLys / Chanakya / Walkman text to Unicode, export DOCX/EPUB/TXT, or optimize PDFs. Those features need to be added and tested in separate steps using the user's actual sample PDFs and validated font mappings.

## Build locally
- Android Studio with Android SDK Platform 35
- JDK 17
- Gradle 8.9 (the GitHub workflow downloads/sets this up)

Open the project folder in Android Studio and build `app` > `assembleDebug`.

## GitHub Actions
The workflow at `.github/workflows/android-apk.yml` builds a debug APK and uploads it as an artifact named `HindiBookConverter-debug-apk`.
