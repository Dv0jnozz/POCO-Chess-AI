# POCO Chess AI

Android chess-position assistant for POCO X6 Pro (Android 16).

## Goal

Capture a chessboard from another app with explicit Android screen-capture consent, recognize the board and pieces, build a FEN position, analyze it locally with Stockfish, and show the best move in a floating overlay with a from-to arrow.

## Architecture

- **app** — Android UI, permissions, foreground capture service, overlay.
- **vision** — board detection, perspective correction, square and piece classification, FEN generation.
- **engine** — Stockfish UCI process and analysis models.

## Development status

Initial project setup. Screen capture, board recognition, Stockfish integration, and move-arrow overlay are planned; they are not yet implemented.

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
