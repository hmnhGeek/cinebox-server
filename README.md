<p align="center">
  <img src="docs/wordmark.png" alt="CineBox" width="320">
</p>

# CineBox Server

CineBox is a personal, self-hosted movie and photo library with a cinematic interface. This repository is the backend: a Spring Boot service that scans your media folders, keeps a catalogue in an encrypted local database, and serves the library, artwork and video streams to the web interface.

The web interface lives in the companion repository, [cinebox](https://github.com/hmnhGeek/cinebox).

## Features

- Catalogue sync that indexes collections of movies in place. Your media files are never copied or moved.
- Search by title, tags, genres, studios, actors and directors.
- Technical information for each movie (codecs, resolution, audio, duration) read with ffprobe.
- Video previews generated with ffmpeg.
- Actor profiles with encrypted-at-rest images.
- Continue watching, with remembered playback positions.
- A private wishlist per account: films found through TMDB or an approved provider, or added by hand, with where to watch them, a note and a saved link. Its pictures are encrypted and included in backups. Streaming availability is from JustWatch, through TMDB, for India unless `cinebox.wishlist.region` says otherwise.
- Metadata management with NFO read and write-back, and optional TMDB import.
- Optional chat assistant (Groq) for natural-language search and recommendations, covering movies and photos.
- Library database encrypted with SQLCipher (AES-256).

## Photos

A photo collection is one folder. Every sub-folder that holds photos is an album, found automatically. Original photos are never changed; thumbnails are cached in a hidden `.cinebox-thumbs` folder beside them. A collection whose folder cannot be reached is not shown.

- Albums carry people and tags, which search also matches.
- Actors can be known only from photos. Their portrait and banner can be uploaded or copied from their albums.
- A folder listing for choosing a collection path is answered only on the computer running the server.

### `cinebox.json`

An album folder may hold a `cinebox.json` file. CineBox reads it and keeps the result in its database; it never writes the file.

```json
{
  "version": 1,
  "title": "Summer by the lake",
  "people": ["Alex Doe"],
  "tags": ["outdoor", "summer"],
  "source": "https://example.com/album"
}
```

A name in `people` becomes an actor only when you confirm it in the web interface, unless that actor already exists.

## Install the finished app

If you only want to use CineBox, you do not need this repository. A Windows installer that bundles the server, the web interface, a Java runtime and FFmpeg is published on the [releases page](https://github.com/hmnhGeek/cinebox-installer/releases). The rest of this document is for running or changing the server from source.

## How the pieces fit

| Part | Repository | Role |
|---|---|---|
| Server (this repository) | `cinebox-server` | Scans media folders, keeps the encrypted catalogue, serves the API, artwork and video streams |
| Web interface | [`cinebox`](https://github.com/hmnhGeek/cinebox) | The React interface; calls this server's `/api/v1` |
| Installer | `cinebox-installer` | Builds the single-file Windows installer from the two above |

For the full architecture, data model and decisions, see the [CineBox design book](https://hmnhgeek.github.io/cinebox/).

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

## API documentation

The server can describe its own API with OpenAPI and show an interactive page for it. It is **off by default**: the page can send real requests, including deletes. Only a signed-in administrator can open it. Switch it on for a run:

```bash
CINEBOX_API_DOCS=true ./mvnw spring-boot:run
```

Then open http://localhost:8080/swagger-ui.html. The raw OpenAPI document is at `/v3/api-docs`. Only the `/api` endpoints are listed. Use it only on a network you trust.

On Windows PowerShell, set the variable first: `$env:CINEBOX_API_DOCS = "true"`.

## Configuration

Settings are read from `application.properties` and can be overridden with environment variables.

| Variable | Purpose | Default |
|---|---|---|
| `CINEBOX_DB_PATH` | Location of the SQLite database file | `./data/cinebox.db` |
| `CINEBOX_DB_ENCRYPTION` | `on` or `off`. `off` is for development only | `on` |
| `CINEBOX_DB_KEY` | Database key. If unset, a key file under `~/.cinebox` is used and created on first run | unset |
| `CINEBOX_PROFILE_STORAGE_PATH` | Folder for encrypted actor profile images. Studio banners go in `studio-profiles` beside it, with the same key | `./data/person-profiles` |
| `CINEBOX_FFMPEG_DIR` | Folder containing `ffmpeg` and `ffprobe` | search `PATH` |
| `CINEBOX_API_DOCS` | `true` serves the OpenAPI document and the interactive API page | `false` |
| `GROQ_MODEL` | Model used by the optional assistant | `openai/gpt-oss-120b` |

The assistant's API key and the TMDB key are entered in the web interface and stored by the application. They are never read from files or environment variables and are never sent to the browser.

## Project layout

```
src/main/java/com/webvideoplayer/player/
  controllers/    REST endpoints under /api/v1
  services/       business logic (sync, search, previews, statistics)
  repositories/   Spring Data JPA queries
  entities/       database tables
  dto/            request and response shapes
  db/             SQLite and SQLCipher setup
  ai/, tmdb/      the optional assistant and the TMDB import
  auth/           accounts, sessions and who may do what
  config/         async executor, OpenAPI description
src/test/         unit tests
```

## Tests

```bash
./mvnw -q test -Dtest=<TestClass>
```

Run individual test classes. `PlayerApplicationTests` starts the whole application, so point `CINEBOX_DB_PATH` at a throwaway file, never at your real library.

## Security notes

- The server listens on `127.0.0.1` only, so other devices cannot reach it until LAN mode is turned on. LAN mode is off at every start.
- LAN mode is turned on from the tray menu of the Windows app, which shows the address to open and a random 6-digit code. A code works for one device and changes after 5 minutes. A device stays verified for up to 7 days, or until LAN mode is turned off or CineBox quits. Wrong codes are limited.
- The same window lists the verified devices and can disconnect one or all of them. A disconnected device stops streaming and needs a new code to return.
- There is no web endpoint for turning LAN mode on or reading the code. A server started from source therefore stays on this computer.
- Requests from this computer are never asked for a code. A proxy running on it, such as `vite --host`, passes other devices off as this computer, so do not open one to the network.
- Everyone signs in. Administrators manage everything; members watch only the collections they are given. Passwords are stored as BCrypt hashes, and only a hash of each session is kept.
- The first administrator can be created only on the computer itself.
- Each administrator saves a one-time recovery code, which sets a new password from the sign-in screen on the computer CineBox runs on.
- Last resort, when the password and code are both lost: create an empty file named `reset-admin-password.txt` in the folder that holds the database and start CineBox again. It writes a temporary password for the first administrator into that file. Anyone who can write to that folder can do this.
- Each route is listed in `auth/AccessRules`; one that is not listed is for administrators only.
- LAN mode is plain HTTP. Use it on a network you trust and do not expose it to the internet.
- Keep your database key file private. Without it the database cannot be opened.

## Contributing

Issues and pull requests are welcome. Please keep changes focused and add an entry to `CHANGELOG.md` with each commit.

## Licence

Released under the [MIT License](LICENSE). FFmpeg is not part of this repository; it is a separate program with its own licence.

The CineBox name, logo and artwork are **not** covered by the MIT licence and are reserved. See [BRAND.md](BRAND.md) for what you may and may not do, and [SECURITY.md](SECURITY.md) to report a vulnerability.

This product uses the TMDB API for the optional import but is not endorsed or certified by TMDB.
