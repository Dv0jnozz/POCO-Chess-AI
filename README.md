# Chess AI

Android chess-position assistant for Android 16.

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
- Stable recognized positions are passed to a live game-state tracker. It identifies the mover from successive board changes, tracks side-to-move and common castling/en-passant/halfmove state, and dispatches a FEN to Stockfish only when the tracked turn matches the detected player color.
- If capture starts in the middle of a game, the first screenshot alone cannot reveal whose turn it is or the earlier castling history; the app waits for a subsequent stable move before enabling automatic analysis and conservatively starts with no castling rights.
- This is an initial implementation, not yet validated on the POCO X6 Pro or a range of Chess.com themes. Missed/ambiguous multi-square transitions are rejected rather than guessed. Legal-move validation and a visual arrow remain follow-up work.


### Player-side setting

The main screen now lets the player explicitly choose White or Black. This preference is stored locally and supplied to the live game-state tracker, so the tracker no longer needs to infer the user's side from board-piece distribution. The choice controls which side-to-move triggers Stockfish analysis; it does not replace board recognition or move tracking.


## Current recognition troubleshooting

The compact overlay now reports short live states in the best-move row (board search, piece recognition, waiting for a turn, and analysis) instead of leaving an unexplained dash. ChessQ Lite V4 uses per-square logits with class order documented by its model publisher; recognition confidence thresholds were relaxed so a single uncertain square does not reject an otherwise valid full-board prediction. This is a calibration change, not proof of recognition accuracy on every Chess.com theme. Device validation is still required.


### POCO X6 Pro capture profile

The first live-capture calibration target is a 1220x2712 portrait display. The screen frame is resized to a maximum analysis width of 420 pixels; board geometry uses a coarse-to-fine search constrained to boards occupying at least 72% of the analysis frame width. The capture service logs the actual ImageReader dimensions and detected board rectangle/confidence so a device test can distinguish capture-size mismatch from board-localization failure. These settings are calibration aids, not a claim that piece recognition is already validated on-device.
