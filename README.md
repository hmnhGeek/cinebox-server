<p align="center">
  <img src="docs/wordmark.png" alt="CineBox" width="320">
</p>

# CineBox Server

CineBox is a personal, self-hosted movie library with a cinematic interface. This repository is the backend: a Spring Boot service that scans your media folders, keeps a catalogue in an encrypted local database, and serves the library, artwork and video streams to the web interface.

The web interface lives in the companion repository, [cinebox](https://github.com/hmnhGeek/cinebox).

## Features

- Catalogue sync that indexes collections of movies in place. Your media files are never copied or moved.
- Search by title, tags, genres, studios, actors and directors.
- Technical information for each movie (codecs, resolution, audio, duration) read with ffprobe.
- Video previews generated with ffmpeg.
- Actor profiles with encrypted-at-rest images.
- Continue watching, with remembered playback positions.
- Metadata management with NFO read and write-back, and optional TMDB import.
- Optional chat assistant (Groq) for natural-language search and recommendations.
- Library database encrypted with SQLCipher (AES-256).

## Requirements

- Java 21
- Maven (the included wrapper `mvnw` is enough)
- `ffmpeg` and `ffprobe` available on `PATH`, or in a folder named by `CINEBOX_FFMPEG_DIR`

## Running locally

```bash
./mvnw spring-boot:run
```

The API is served on port 8080 under `/api/v1`. To build a jar instead:

```bash
./mvnw -DskipTests package
```

## Configuration

Settings are read from `application.properties` and can be overridden with environment variables.

| Variable | Purpose | Default |
|---|---|---|
| `CINEBOX_DB_PATH` | Location of the SQLite database file | `./data/cinebox.db` |
| `CINEBOX_DB_ENCRYPTION` | `on` or `off`. `off` is for development only | `on` |
| `CINEBOX_DB_KEY` | Database key. If unset, a key file under `~/.cinebox` is used and created on first run | unset |
| `CINEBOX_PROFILE_STORAGE_PATH` | Folder for encrypted actor profile images | `./data/person-profiles` |
| `CINEBOX_FFMPEG_DIR` | Folder containing `ffmpeg` and `ffprobe` | search `PATH` |
| `GROQ_MODEL` | Model used by the optional assistant | `openai/gpt-oss-120b` |

The assistant's API key and the TMDB key are entered in the web interface and stored by the application. They are never read from files or environment variables and are never sent to the browser.

## Security notes

- The server has no built-in sign-in. Run it on a network you trust and do not expose it to the internet.
- Keep your database key file private. Without it the database cannot be opened.

## Contributing

Issues and pull requests are welcome. Please keep changes focused and add an entry to `CHANGELOG.md` with each commit.

## Licence

Released under the [MIT License](LICENSE). FFmpeg is not part of this repository; it is a separate program with its own licence.

The CineBox name, logo and artwork are **not** covered by the MIT licence and are reserved. See [BRAND.md](BRAND.md) for what you may and may not do, and [SECURITY.md](SECURITY.md) to report a vulnerability.

This product uses the TMDB API for the optional import but is not endorsed or certified by TMDB.
