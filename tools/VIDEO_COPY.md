# RoadPulse 2.1 AVC conversion investigation

## Physical evidence

Samsung SM-E156B (Android 16, API 36), December 13 2026. The pre-renumbering test build (code 4) app failed while opening an imported 3840 x 2160 AVC stream at approximately 21.81 fps. UID-filtered Logcat reported sizeAndRate.support failures for both c2.mtk.avc.decoder and c2.android.avc.decoder, followed by java.lang.IllegalArgumentException at MediaCodec.native_configure in DefaultCodec.configureCodec. Android media metrics recorded -22 (invalid argument). DefaultCodec in Media3 1.11.1 maps this decoder configuration exception to ERROR_CODE_DECODING_FORMAT_UNSUPPORTED (3003). A synthetic replay directly logged 3003. The production UI had discarded the cause.

The phone reported about 10 GiB free. Its MediaTek decoder advertises up to 2560 x 1440, while the Android software decoder advertises up to 1920 x 1088. Despite that limit the software decoder accepted a synthetic 4K AVC stream. The hardware encoder accepted 1280 x 720 AVC at 25 fps and 3.5 Mbps. The observed failure preceded encoding. No R8 access violation was observed.

## Handling

Media3 now tries lower-priority decoders on initialization failure. Codec advertisements are logged and never used as an absolute veto. Encoder selection prefers hardware and permits compatible alternatives at the exact target size. A named mid-stream decoder failure or encoder failure can trigger one fresh export excluding the failed codec. No retry sends the large original. Video dimensions, orientation as displayed, video duration within 1 ms, one AVC track and original companion files are required before the upload callback. Existing small-video bypass rules remain in place. Such inputs may contain audio.

The previous catch-all included the following operations. Cancellation and the explicit insufficient-storage check already had separate paths. API/network errors occur outside preparation.

| Stage | Possible failures |
| --- | --- |
| READ | Retriever/extractor initialization, file access, missing or malformed dimensions, rotation, track MIME or duration, no video track, invalid values, resource release |
| PREPARE | Recording-state update, unavailable app storage |
| CACHE | Cache path, usable space, directory and file creation, failed partial file removal |
| EXPORT | Worker thread or event loop, media loader, decoder/encoder configuration or runtime, frame processing, muxing, I/O, export start and cancellation cleanup |
| VERIFY | Output unreadable or empty, additional tracks, wrong codec, dimensions or orientation, duration mismatch |
| ATTACH | Missing metadata, reading or copying GPS/IMU companions, disk full, mismatched copy size |

New handling also reports a stalled muxer, overall timeout, and linkage/reflection errors. Code names, codec names, sizes, stage, exception types and stack locations are recorded. Paths, source titles, account information, coordinates and raw exception messages are intentionally omitted.

## Collecting diagnostics

Open the patched app on an authorized USB phone. From PowerShell run the following in SOURCE.

~~~powershell
powershell.exe -NoProfile -File .\tools\Capture-RoadPulseCopy.ps1
~~~

Use -Serial if multiple devices are connected. Start monitoring before reproducing the issue. Stop with Ctrl+C. The timestamped file in Downloads contains RoadPulseCopy events for the current Android user's app UID. A retry in the regular app may upload when conversion succeeds. Use only clips you intend to submit. This logger does not initiate any upload or clear logs.

## Regression evidence

A disposable shell probe loaded the APK code and resources without installing anything. It used a local callback, a synthetic AVC input and synthetic sidecars in an isolated directory on the authorized phone. The probe supplied a test context without captioning services. This tests the conversion path outside the normal application UI and worker.

- The earlier optimized test binary reproduced the generic error on the synthetic 4K file.
- Both patched builds fell back to c2.android.avc.decoder and used c2.mtk.avc.encoder. The 1,900,000 microsecond landscape input produced 1280 x 720 with the same duration, 28 video frames and minimum timestamp separation of 66,656 microseconds. The 90 degree variant retained its rotation and duration.
- A remuxed 4K clip near 21.81 fps with 270 degree rotation and synthetic AAC produced a single AVC track. Both builds preserved the 2,613,300 microsecond video duration and 270 degree rotation. Minimum frame separation was 45,822 microseconds.
- The original synthetic input SHA-256 remained 00763cb48ee6f5e8f5395bbd8464438b993c29ee4ca2073c6be5e96d0a1b1a6a. Synthetic metadata, GPS and IMU companions compared byte-for-byte. Both builds bypassed 1280 x 720 and rejected simulated low storage before the callback. Debug cancellation propagated. No conversion cache files remained.
- No actual user video was copied or inspected. The original 440 MB import, full-length thermal performance, timeout path, real sensor accuracy and production network behavior are unverified. The app's normal upload and retention rules still apply after successful preparation.
