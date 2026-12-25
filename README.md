# POCO Chess AI

Android chess-position assistant for POCO X6 Pro (Android 16).

## Goal

Capture a chessboard from another app with explicit Android screen-capture consent, recognize the board and pieces, build a FEN position, analyze it locally with Stockfish, and show the best move in a floating overlay with a from-to arrow.

## Architecture

- **app** — Android UI, permissions, foreground capture service, overlay.
- **chess** — move, square, and suggestion domain models.
- **vision** — board detection, perspective correction, square and piece classification, FEN generation.
- **engine** — Stockfish UCI process and analysis models.

## Development status

Early scaffold only. The repository currently contains:
- a minimal launcher activity;
- chess move and square models with UCI coordinate parsing;
- a chess-engine interface and a parser for UCI `bestmove` responses;
- a placeholder model for recognized board positions.

Not implemented yet: screen capture, board/piece recognition, FEN generation, the Stockfish binary/process, and the floating move-arrow overlay. The app does not currently analyze a live chessboard.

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
