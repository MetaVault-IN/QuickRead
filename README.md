# QuickRead

A free, open-source document viewer for Android phones and tablets. Fast, light on battery and fully offline.

## What it opens
- PDF files, including password-protected PDFs
- Word (.docx), Excel (.xlsx) and PowerPoint (.pptx)
- HTML, text, Markdown, CSV, JSON and XML
- Images

## Why QuickRead
- **One permission only:** access to files
- **No internet permission:** the app cannot go online, and this is enforced in the manifest
- **No ads, no accounts, no tracking**
- **Light on battery:** no background work, no animations running in the background, and the document list is remembered between launches
- **Small:** no extra fonts or large assets, and the release build is shrunk
- **Phones and tablets:** adapts to wide screens with a grid and a centered reader
- Light and dark themes, search, recent files and starred files
- PDF passwords are used on your device only and never saved
- HTML pages are shown with scripts and network loads turned off

## Download and install
1. Open the [Releases page](https://github.com/MetaVault-IN/QuickRead/releases) and download **QuickRead.apk**.
2. Open it and allow "Install unknown apps" if your phone asks.
3. Open the app and switch on file access.

Needs Android 8.0 or newer.

## Build it yourself
1. Fork or upload this project to your own GitHub repository.
2. Open the **Actions** tab. The **Build QuickRead APK** workflow starts by itself.
3. When it turns green, download **QuickRead-apk** under Artifacts.
4. To publish a release: create a release with a tag such as `v1.1.0`. The workflow builds the app and attaches `QuickRead.apk` to that release automatically.

## Notes
- Word, Excel and PowerPoint files show as text, tables and slide text. Images and the exact page layout aren't shown.
- Password-protected Office files aren't supported yet. Only PDFs can be unlocked.
- PDF unlock uses PdfBox-Android (Apache-2.0).

## Credits
- **Created and published by:** [MetaVault-IN](https://github.com/MetaVault-IN)
- **Design and code:** written with [Claude](https://claude.ai) by Anthropic

## Licence
MIT. Feedback and bug reports are welcome in the Issues tab.


## What's new in 1.2
- Read PDF, DOCX, XLSX, PPTX, ODT, RTF, HTML, CSV and TXT, with search inside every document (PDF matches are highlighted).
- Three tabs: Library, Recent, Tools. Settings is at the top right.
- A three-dots menu on every document: Rename, Share, Info, Edit information.
- Nine free offline PDF tools: Merge, Split, Compress, PDF to Word, Word to PDF, JPG to PDF, PDF to JPG, Protect, Unlock.
- Results are saved in Documents/QuickRead (pictures in Pictures/QuickRead).
