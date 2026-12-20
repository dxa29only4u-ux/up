# Gofile Uploader 0.2.0
Android uploader for Gofile Free and account uploads.

## Speed experiments
- Select Automatic (Gofile global routing), Singapore, Hong Kong, or Tokyo.
- 1 MiB stream buffer and HTTP chunked transfer mode reduce local write overhead.
- Compare regions using the same file and network. For Indonesia, Singapore is a useful candidate, but Automatic may still be faster.

## Important technical limit
Gofile exposes a single multipart upload request per file; its public upload API does not document parallel byte-range/chunk upload or resumable offsets. Therefore this app does NOT split one file into parallel connections. Increasing thread count would not safely accelerate a single file. For multiple separate files, a future version can upload several files concurrently.

## Build
Requires JDK 17, Android SDK 35 and Gradle 8.9. Run `gradle assembleDebug`. GitHub Actions builds a debug APK artifact on push or manual dispatch.

## Security and limits
The optional API token is stored locally in app preferences in this initial GitHub bootstrap. Do not share your device or token. Use guest mode by leaving it blank. Gofile controls account size and file limits.
