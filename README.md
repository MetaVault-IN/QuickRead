# Glass Reader

An open-source, fully offline document viewer for Android with an Apple-style "liquid glass" interface.

**Opens:** PDF (including password-protected), Word (.docx), Excel (.xlsx), PowerPoint (.pptx), HTML, text/Markdown/CSV/JSON/XML, and images.

## Privacy
- **One permission:** access to files (the "All files access" switch on Android 11+, one dialog on Android 8-10).
- **No INTERNET permission**, so the app cannot go online.
- HTML is shown with JavaScript and network loads disabled.
- PDF passwords are used on-device only and never stored.

## Build the APK with GitHub (no computer tools needed)
1. Create a new repository on GitHub.
2. Upload **everything** in this folder, including the hidden `.github` folder, and commit to `main`.
3. Open the **Actions** tab. The **Build APK** workflow starts by itself (or press *Run workflow*).
4. When it turns green, open the run and download **GlassReader-apk** under *Artifacts*.
5. Unzip it and install `app-debug.apk` on your phone (allow "install unknown apps" when asked).

If the build fails, open the failed step in Actions and send the red error text to get it fixed.

## Notes
- Word/Excel/PowerPoint are shown as clean text, tables and slide text (no images or exact layout).
- Password-protected Office files are not supported. Only PDFs can be unlocked.
- Licence: MIT. PDF unlock uses PdfBox-Android (Apache-2.0).
