# POCO Chess AI

Android chess-position assistant for POCO X6 Pro (Android 16).

## Goal

Capture a chessboard from a supported chess app with explicit Android screen-capture consent, recognize the board and pieces, build a FEN position, analyze it locally with Stockfish, and show the best move in a floating overlay with a from-to arrow.

The recognition pipeline is designed around the visible board, not the game mode: human-vs-human and human-vs-bot games should follow the same path. Chess.com is the first visual calibration target; support for other apps, board themes, piece sets, and board orientations will be expanded and tested separately.

## Architecture

- **app** — Android UI, permissions, foreground capture service, overlay.
- **chess** — move, square, and suggestion domain models.
- **vision** — board geometry detection, square sampling, piece classification, position tracking, and FEN generation.
- **engine** — Stockfish UCI process and analysis models.

## Development status

The repository currently contains:
- a launcher activity with explicit Android screen-capture consent;
- a foreground `MediaProjection` service and virtual display;
- a first app-independent, axis-aligned 8x8 board geometry detector based on alternating square colors;
- chess move and square models with UCI coordinate parsing;
- a local Stockfish UCI integration and floating analysis panel.

Still to implement and integrate: live frame-to-bitmap processing, robust board localization across layouts and themes, piece classification, legal position reconstruction/FEN state tracking, automatic analysis after stable board changes, and the from-to arrow overlay. The geometry detector is an initial stage, not a complete recognizer. The app does not yet automatically recognize a live chessboard.

A single screenshot cannot reveal all FEN state (for example castling rights and en-passant history). The app will need to track the game from a known starting position or recover move history where possible, and reject uncertain detections rather than silently analyzing a guessed position.

## Build requirements

- Android Studio
- JDK 17
- Android Gradle Plugin 8.7.x
- Android SDK 35 (Android 16 devices are supported at runtime)

Open the repository in Android Studio and sync Gradle.

## Privacy

Screen capture requires explicit user consent. The design target is on-device processing; captured frames and positions are not uploaded.

## License

TBD.


## Live board recognition (in progress)

- Screen capture now crops the detected 8x8 board and runs an on-device ChessQ Lite V4 classifier.
- The classifier predicts an empty square or one of the 12 piece/color classes for each square.
- Low-confidence predictions and positions without exactly one king of each color are rejected.
- A position is only logged as stable after three matching sampled frames.
- The model is fetched during CI rather than committed to the repository. It adds roughly 35 MB to the APK and is licensed under PolyForm Noncommercial 1.0.0; this build is for permitted personal/noncommercial use only. Commercial distribution requires separate permission.
- **Not complete yet:** reliable turn/player tracking, move-history state (castling/en-passant counters), legal-position validation, and automatic Stockfish dispatch/arrow display. A recognized piece map is not yet a complete FEN and is not sent to Stockfish.
