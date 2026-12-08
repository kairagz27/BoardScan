# BoardScan

**Turn a game played on a physical chessboard into a shareable PGN.** BoardScan is an Android prototype that tracks moves from the rear camera or an imported MP4, saves the game and move timestamps on the device, and lets you correct the move list before reviewing it with offline Stockfish.

Kotlin · Jetpack Compose · CameraX · Room · chesslib · Stockfish (UCI)

[Sample board video](app/src/androidTest/assets/boardscan-synthetic-replay.mp4) · [Try the demo](#try-the-demo) · [Architecture](#architecture) · [Verification](#verification) · [Русский](README.ru.md)

## My contribution

I'm **[Agzam Kairbek](https://github.com/kairagz27)**, the developer and maintainer of BoardScan. I built it to save and review games with friends without entering every move by hand.

- **Board capture and calibration.** Connected a CameraX feed and an MP4 decoder to the same vision code. The app detects the board and orientation when it can, with a manual fallback for the four corners and the a1 square. [Frame sources](app/src/main/java/com/boardscan/vision/FrameSources.kt) · [Board detection](app/src/main/java/com/boardscan/vision/BoardDetector.kt)
- **Recognition constrained by chess rules.** The recognizer compares the observed squares with positions reachable through legal moves and waits for stable evidence. It does not commit a move when the board is obstructed or the evidence is ambiguous. [Move recognizer](app/src/main/java/com/boardscan/chess/MoveRecognizer.kt) · [Recognition tests](app/src/test/java/com/boardscan/chess/MoveRecognizerTest.kt)
- **Local review and export.** Wired move corrections, Room history and PGN sharing into the Android flow. Stockfish runs on-device as a separate process over UCI. [Game storage](app/src/main/java/com/boardscan/data/GameStore.kt) · [Stockfish integration](app/src/main/java/com/boardscan/engine/StockfishEngine.kt)

## Architecture

```mermaid
flowchart LR
    Cam["CameraX"] --> Vision["Board geometry + square evidence"]
    MP4["Local MP4"] --> Vision
    Vision --> Recognizer["Candidate legal moves + stability check"]
    Recognizer --> Game["Move history + correction"]
    Game --> Room[("Room: saved games and timestamps")]
    Game --> PGN["PGN export"]
    Game --> UCI["Stockfish over UCI · analysis"]
```

The app uses square occupancy and piece-color evidence to narrow legal moves from the current position. For a non-standard starting position, the user can supply missing piece types and set the side to move, castling rights and en passant target. That fallback keeps uncertain readings editable.

## Try the demo

Build with JDK 17 or 21 and Android SDK 36. Android 10+ is supported on ARM64 devices and x86_64 emulators. The first build downloads Gradle dependencies and the official Stockfish NNUE network. Analysis runs offline after installation.

```sh
./gradlew :app:assembleDebug
```

On Windows use `gradlew.bat`. The APK is at `app/build/outputs/apk/debug/app-debug.apk`.

1. Download the [synthetic board recording](app/src/androidTest/assets/boardscan-synthetic-replay.mp4) and import it into BoardScan.
2. Confirm the board setup and start the replay. The expected move list is **1. e4 e5 2. Nf3 Nc6 3. Bb5 a6**.
3. Finish the game, open the Stockfish review and export the PGN.

For a physical board, keep all four corners visible and steady. See the [Russian setup guide](README.ru.md#демо-с-физической-доской) for camera calibration and the example game.

## Verification

- The documented run passed **23 local tests**, including calibration, occlusion, camera shifts, special moves, corrections and UCI analysis.
- The shared analyzer recovered **6/6 expected half-moves** from the synthetic video. The measured confirmation interval was **400 ms from the first stable frame** with 200 ms frame sampling. It excludes decoding and UI updates, so it is not live camera latency.
- Board boundaries and orientation were detected on two photos of real chess sets. A separate parser replayed four exported PGNs and matched their moves, starting and final positions, and results.
- An Android 16 emulator was used to check app launch, video import, automatic calibration and the first replayed moves. Native Stockfish loaded its network and correctly handled mate test positions.

[Android replay test source](app/src/androidTest/java/com/boardscan/VideoReplayAndroidTest.kt) · [Stockfish Android test](app/src/androidTest/java/com/boardscan/engine/StockfishAndroidTest.kt) · [Build and license for bundled Stockfish](stockfish/README.md)

**Still to verify:** live recognition and recording on a physical Xiaomi 15, robustness across different sets and lighting, and end-to-end time from physical move to display.
