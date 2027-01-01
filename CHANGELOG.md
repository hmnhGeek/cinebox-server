# Changelog

All notable changes to this project are recorded here. Every commit adds an entry under **Unreleased**; entries move under a version heading when a release is cut.

## Unreleased

## 2.7.0 - 2027-01-01

Release of CineBox 2.7.0.

### Fixed
- TMDB search results carry their poster, so their thumbnails show. A wishlist film whose pictures could not be saved gets them when it is next opened.

### Added
- Wishlist search can be narrowed by actor, director, year and language (TMDB); with an actor or director the title is optional.
- A film added to the wishlist from search can be given its free link at the same time.
- Marking a wishlist film as got names the library film it is (`GET /api/v1/wishlist/{id}/library`); without one, none is guessed.
- A wishlist for each account (`/api/v1/wishlist`): films found on TMDB or a provider, or added by hand, with where to watch them, a note, a saved link, and pictures kept encrypted in `wishlist-profiles` (included in backups). An entry keeps its rating and last viewing after its film leaves the library. New table `wishlist_entries`; nothing existing changes.
- Administrators can add a subtitle file to a video (`POST /api/v1/media-items/{id}/subtitles`), and through Knox by a file path on the CineBox computer. It is saved plain beside the video under the video's name; an existing file is never replaced. Knox adds nothing until confirmed, and neither the path nor the file is sent to the AI service.
- Subtitle files kept beside a video (`.srt`, `.vtt`, `.ass`, `.ssa`), also in a `Subs` or `Subtitles` folder, are listed at `GET /api/v1/media-items/{id}/subtitles` and served as WebVTT. They are converted in memory; no file is written or changed.
- Each account keeps its subtitle choices (`/api/v1/playback/subtitle-preferences`), in the existing `user_settings` table. No schema change.

### Changed
- README: mentions the wishlist.

## 2.6.1 - 2026-12-30

Release of CineBox 2.6.1.

## 2.6.0 - 2026-12-29

Release of CineBox 2.6.0.

- Fixed: saving a bookmark could fail while CineBox was still reading film details after a sync.
- New `GET /api/v1/photos/collections/{id}/albums`: every album of a collection, for choosing one by name.
- Bookmarks have a picture, cut from the film when the page asks for it. Nothing is saved to disk.

- New `GET /api/v1/about`: the version and whether LAN mode is on, for the About section in Settings.

- Backups include added metadata providers. After a restore each one must be approved again.

- A guide to writing metadata providers, a template and a Wikidata example, in `examples/providers`.

- Find details for a film already in the library: search a provider, preview every change, apply what is ticked. A replaced picture or NFO file is kept beside the new one under a `.previous-` name; the video is never moved or renamed.
- A film added from a source with no backdrop now uses the poster as its picture.

- An added provider can be removed (`DELETE /api/v1/metadata-providers/{id}`, on the CineBox computer only). Its uploaded packages or copied folder are deleted; its settings and data only when asked. A folder holding a video file is left alone.

### Added
- A provider can be uploaded as a .zip (`POST /api/v1/metadata-providers`, on the CineBox computer only). It is kept encrypted (AES-256-GCM, one `.cbp` file) and unpacked only while it runs.
- Metadata providers can be listed, approved, set up and tested (`/api/v1/metadata-providers`, administrators; approving only on the CineBox computer). "Add film" takes a provider and extra search fields. Providers can return extra details, written to the NFO as `cineboxextra` and kept in the new table `media_extra_details`; editing details never removes them. TMDB can also be searched by ID or page address.

### Added
- Groundwork for user-written metadata providers: a folder per provider under `data/providers` (`CINEBOX_PROVIDERS_PATH`), run as a separate program that reads and writes JSON, on any operating system. Nothing runs until exactly those files are approved, and there is no screen or request that approves one yet, so nothing changes for users. No schema change.

### Changed
- Film details now come through a metadata provider interface, with TMDB as the built-in provider. Nothing works differently. The import confirm requests (`/api/v1/movies/add/confirm` and `/api/v1/assistant/import/confirm`) take the chosen match as `id` instead of `tmdbId`. No schema change.

## 2.5.0 - 2026-12-28

### Removed
- A movie folder's `gallery` sub-folder is no longer read. Link a photo album instead. The files stay where they are; playlist cards that used one of those pictures fall back to the pictures CineBox picks.

### Added
- A movie can link to photo albums, listed, added and removed at `/api/v1/media-items/{mediaItemId}/albums` (changes are for administrators). Their photos, with those of sub-albums, make up the movie's gallery and can be chosen for playlist cards. Anyone who can open the movie sees them there, even without access to the photo collection, which they still cannot browse. A whole collection cannot be linked. One new table, `linked_albums`; no existing table changes and no file is touched.

## 2.4.0 - 2026-12-27

### Changed
- Playlists can be starred (`PUT` and `DELETE /api/v1/playlists/{id}/star`), starred ones are listed first, up to four posters or gallery pictures can be chosen, in order, for the card (`PUT /api/v1/playlists/{id}/cover`), and each playlist is given its own cover picture. Two new columns on `playlists`; no file is touched.

### Added
- A playlist can carry a story of up to 5,000 characters and the mood it is read with, plus a title and an optional tagline, saved with `PUT /api/v1/playlists/{id}/story`. Four new columns on `playlists`; nothing else changes and no file is touched.
- A video's chapters, read from the file, at `GET /api/v1/media-items/{id}/chapters`.
- Each account can bookmark up to 40 moments in a video, each with a note of up to 100 characters. One new table, `media_bookmarks`; no existing table changes and no file is touched.

### Added
- Each account can rate films, in half stars, and keeps a watch diary, under `/api/v1/diary`. Playing a film to the end adds an entry, at most one per film per day; marking it watched by hand does not. The list can be narrowed to a year, and `/api/v1/diary/years` counts each year. Two new tables, `media_ratings` and `diary_entries`; no file is ever changed.

### Changed
- A shorter, plainer message when a film cannot be added because the collection folder is unavailable.

### Added
- `POST /api/v1/movies/add/search` and `/confirm` add a film to a movie collection with its TMDB details, without the assistant. Administrators only. They use the same rules as the assistant's import: the file is moved only after a match is picked, and nothing is overwritten.
- `GET /api/v1/folders?videos=true` also lists video files, still only to the computer CineBox runs on.

## 2.3.0 - 2026-12-26

### Added
- `GET /api/v1/playback/watched` returns the ids of the titles the signed-in account has watched.
- Playlists: each account can make named lists of films and videos, under `/api/v1/playlists`. Two new tables, `playlists` and `playlist_items`; no file is ever changed. A playlist may have a description of up to 500 characters. A playlist whose titles are all unavailable to the viewer is not listed or opened until one is available again.
- `GET /api/v1/discovery/media-items/{mediaItemId}/similar` returns films like the given one, ranked by what they share: tags first (rarer ones count for more), then genres, cast, studio and director, from the film collections the viewer may see.
- Each actor featured by `GET /api/v1/discovery/explore` comes with the first sentence of their biography.
- `GET /api/v1/discovery/explore` returns featured studios and actors, and `GET /api/v1/discovery/studios` lists every studio a page at a time, both limited to the collections the viewer may see.

### Changed
- `POST /api/v1/collections/sync` now scans the collection and reads its file details on the server, returns the job, and does not start a second one while it runs.

### Added
- `GET /api/v1/collections/sync-jobs` reports what each collection's latest sync is doing.

### Added
- Favourites can be listed for one kind of collection (`type` parameter), and each favourite collection now says its kind.

### Fixed
- A movie with an NFO whose video is not named after its folder no longer makes the whole library scan fail.

## 2.2.0 - 2026-12-25

### Added
- Importing a banner folder runs in the background, with progress and a way to stop it.
- Uploads are held in memory and limited to pictures, so no unencrypted temporary file is written.
- Search suggestions include studios by name, for studios with a film the viewer may see, with their thumbnail.
- `GET /api/v1/search/studios` lists the matching studios for the full results page.
- A studio can have its own search thumbnail, uploaded and stored encrypted.
- An imported picture can be left out of a studio banner.
- A studio banner can take turns through a folder's pictures, each with its own saved position. CineBox keeps an encrypted copy of each and only reads the folder, which only someone on the computer running it can choose.
- A studio banner can be repositioned: `PUT /api/v1/studios/{id}/banner/position`, and optional `positionX` and `positionY` when uploading. The stored picture is not changed. Two optional columns are added to studios.

## 2.1.0 - 2026-12-24

Release of CineBox 2.1.0: Videos collections, backup and restore, and bulk tagging.

### Added
- Tags can be added to or removed from several movies at once. Only movies that need the change are touched, and only the tag lines in their NFO files.
- CineBox can restart itself to apply a restore.
- Backup and restore of the database, keys and pictures in one file, password-protected unless you choose otherwise, on the computer CineBox runs on. A restore is applied at the next start and the replaced data is kept.
- Remove tags, people and studios from many videos at once.
- The dashboard data includes numbers for videos collections.
- Deleting a videos collection also removes the thumbnails and previews CineBox saved beside the videos, including while pictures are still being made.
- Videos collections: edit a title, tags, people and studios, or add names to many videos at once.
- Hover previews for every video, made only on request, in a hidden `.cinebox-previews` folder.
- Choosing the frame used as a video's thumbnail. A renamed video keeps its pictures and preview.
- Videos collections: a folder of video files and its sub-folders, listed together with no NFO needed. Titles come from the file names, and a renamed or moved file keeps its record.
- Thumbnails for those videos, saved in a hidden `.cinebox-thumbs` folder beside them, or an image of the same name if there is one.
- `GET /api/v1/collections/{id}/folders`, and a `folder` filter on a collection's videos.

### Changed
- An account bio can be up to 6,000 characters; the 60-word limit is gone.
- Collections have a type (a new optional column; existing collections are movie collections). Videos collections are left out of the media bar, film statistics, Knox, TMDB import, movie previews and NFO.

### Fixed
- Videos collections: a collection folder that is a link is scanned.

## 2.0.0 - 2026-12-23

Release of CineBox 2.0.0: user accounts, roles and per-person data. This is a breaking change: everyone signs in, and scripts or tools that call the API must sign in first.

### Added
- Profile pictures. People set their own, and an administrator can set anyone's. They are stored encrypted, like actor pictures, in a `user-profiles` folder beside `person-profiles`.
- User accounts, now required. The first start (or the first after upgrading) asks for an administrator account, which can only be created on the computer CineBox runs on. Favourites and watch history saved before stay with that account.
- A summary of what each person has watched, for the new profile page, limited to the collections they can open.
- Administrators can change a user name, their own included, to any free one.
- An optional bio of up to 60 words, written by each person for their own profile.
- Two roles. Administrators manage everything. Members watch the movie and photo collections they are given; new collections are hidden from them until then, and everything outside their collections is absent from lists, search, artwork and the assistant.
- Watch progress, watched state, favourites and display settings are kept for each person. Previews, sync and thumbnails stay shared, and only an administrator starts them.
- New accounts and reset passwords are temporary and must be changed at the next sign-in. Wrong passwords are limited, when signing in and when changing a password, even if many are sent at once. Changing a password keeps the "Keep me signed in" choice.
- Uploads from someone who is not signed in are refused before the file is read.
- Administrators get a recovery code, shown once and stored only as a hash, to set a new password on the computer CineBox runs on.
- As a last resort, an empty `reset-admin-password.txt` beside the database gives the first administrator a temporary password at the next start.

### Fixed
- A video file that cannot be read no longer stalls a sync: after 60 seconds it is listed without its length and tried again next time. Such a sync removes nothing.
- Photo statistics are counted in the background, once, instead of while a page waits.
- The featured banner no longer checks every movie's files on each visit.
- Photo search no longer hangs while a large collection is being read for the first time. The collection is read once however many searches ask, and results show as they are found.
- CineBox no longer shows as unreachable while photo albums are being read. The database now uses a write-ahead log, so reading never waits for writing.
- A long collection scan no longer makes other saving fail with "database is locked". It saves one movie at a time, so new movies appear as they are found, and watch progress, favourites and new collections can be saved meanwhile.
- Resetting an administrator's password also ends their old recovery code.

### Changed
- Every request except signing in needs a session, and a change is accepted only from CineBox's own pages.

### Removed
- The cross-origin (CORS) configuration. The interface is served by, or proxied to, the same address as the server.

### Upgrade notes
- Scripts or tools that call the API must sign in first.
- A development setup needs the interface from the same release, whose dev server proxies the API.

## 1.8.0 - 2026-12-22

Adds favourites and custom studio banners.

### Added
- Custom studio banners: upload, replace or remove a picture for a studio. It is stored like an actor backdrop, encrypted and under unreadable IDs, in a `studio-profiles` folder beside `person-profiles` (no database change) and is only reachable while the studio has films in an available collection. Movie files are never touched.
- Tests for the favourites collection filter.
- Favourite films can be listed for one collection, and the collections that hold favourites can be fetched with their counts.
- Favourite photos and albums, kept per owner in their own new table (existing data is untouched). Entries on an unavailable drive are hidden, not forgotten, and are removed with their photo collection. Only database rows are written; photos are never changed.
- Favourites: movies can be added to a personal favourites list and removed again. The list is kept per owner (one owner today, ready for user accounts), shows newest first, leaves out movies in unavailable collections without forgetting them, and is cleaned up when a movie or collection is removed from CineBox. Only database rows are stored; movie files and NFO files are never touched.

## 1.7.0 - 2026-12-21

Adds merging of duplicate actors.

### Added
- Actors that are the same person under different names can be merged. Films, album names and any missing portrait, banner or biography move to the actor that is kept, and the old names are remembered as aliases, so scanning a library or an album does not bring the duplicate back. Searching for an old name finds the merged actor. Media files, NFO files and photo folders are not changed.

## 1.6.0 - 2026-12-21

Adds LAN mode: other devices need a one-time code.

### Added
- LAN mode: CineBox can be opened to other devices on the network while it runs. Each device must enter a random one-time code shown on the computer before it can reach anything, and wrong codes are limited. Turning LAN mode off disconnects and forgets every device.
- Verified devices are listed with a readable name, address and last activity, and can be disconnected one at a time or all at once. Anything a disconnected device is streaming stops.

### Changed
- The server listens on this computer only. Other devices can no longer connect unless LAN mode is on.

## 1.5.0 - 2026-12-20

Adds photos: collections, albums, people and tags.

### Documentation

- Describe photos and `cinebox.json` in the README, and correct the photo settings description.

### Added
- The people and tags of a single album, for its page.
- An actor's profile (portrait, banner and biography) can be removed.
- A folder listing, answered only on this computer, so collection paths can be picked.
- Actors known only from photo albums are listed and searchable, and an actor's portrait or banner can be copied from a photo in their albums.
- People and tags on photo albums, stored in CineBox and imported from an optional cinebox.json in each album. Search and Knox find albums by them.
- Unless a message names photos or movies, Knox searches both and returns whatever matches, with albums matched on this computer.
- Knox reads photo and slideshow requests with the same AI step as movie requests. The model receives only the message; matching happens on this computer, so photo, album and photo collection names are never sent.
- Photo search also matches collection descriptions.
- Photo collections can have an optional description (up to 200 characters, so the whole text fits on the collection banner), set when creating a collection or later from the pencil on its card. It is stored in a new optional column of the photo collections table (added automatically; movie data is untouched), included in the collection list and in browse, and "PUT /api/v1/photos/collections/{id}" now accepts it (left out keeps the current one, empty removes it).
- Photos integration: `GET /api/v1/photos/statistics` (photos, albums, collections and size on disk, reused for a minute), `GET /api/v1/photos/search?q=` (collections, albums and photos by name only, capped in time and size), a thumbnail task (`GET /thumbnails`, `POST` and `DELETE /collections/{id}/thumbnails`, one collection at a time, writes only into the hidden cache folder), and photo preferences (`GET` and `PUT /settings`, stored as extra `photos.*` rows in the existing settings table, so no schema change). Knox now answers photo questions by saying it cannot see photos and pointing to search; no photo names or paths reach the AI provider. The photo endpoints have OpenAPI descriptions.
- Photo browsing, phase 1: `/api/v1/photos`. A photo collection is one folder anywhere on disk, and every folder inside it is found automatically as an album (new folders appear without any sync). Endpoints create, rename and delete collections; browse the albums and sub-folders inside a collection; and list photos (natural filename order, paged). A photo is served as the original or a 320, 640 or 1600 pixel JPEG thumbnail. Photos are read only and never changed; removing a collection only removes its entry. Thumbnails are cached in a hidden `.cinebox-thumbs` folder next to the photos, and are made on the fly if that folder cannot be written. Phone photos stored sideways (EXIF orientation) are turned upright. Paths that leave the folder, symbolic links, hidden folders and unsupported or unreadable files are refused or skipped. Supported formats: JPG, PNG, WebP, GIF and BMP. Photo collections use their own table; movie collections are not affected. Photos are re-checked by the browser on every request, so a replaced photo shows straight away and an unchanged one costs only a "not modified" reply. When an album is opened, cached thumbnails whose photo was deleted are removed from the hidden cache folder; only files CineBox itself wrote are ever removed. Like movie collections, a photo collection whose folder is not reachable (for example an unplugged drive) is left out of the list until the folder is back. The photo collection list also returns each collection's folder so the homepage card can show it. Folders with no photos anywhere inside them (empty folders, or ones holding only other kinds of files) are not listed as albums and are not counted; a folder whose photos are in sub-folders is still listed. Nothing is deleted. Browsing a collection or album also returns a few of its photos (one from each album in turn) for the page banner.
- Optional interactive API documentation (OpenAPI, Swagger UI). It is off by default; set `CINEBOX_API_DOCS=true` to serve it at `/swagger-ui.html`, with the raw document at `/v3/api-docs`. Only `/api` endpoints are listed, and the collection videos endpoint documents its pagination and sort options.

### Fixed
- Photos: asking for a collection whose folder is not available answers exactly like a collection that does not exist.
- Photos: opening a large collection or album was slow (about 4 seconds for 70 albums), because every visit counted all the sub-albums and read cover images. The result is now kept, returned at once, counted at start-up and recounted in the background when it is more than 5 seconds old.
- Photos: search is instant. Names are read into memory when the app starts and refreshed in the background (at most every 30 seconds), and a search matches over that list instead of walking the drive (the first search took about 2 seconds on a large library). The dropdown and the results page also share one search in the browser.
- Photos: the photo collection list was slow on large libraries (about 15 seconds for 89 albums). Folders are now listed once per album with one file-system call per entry (was three listings and three calls), and the list is answered from the last count, which is taken when the app starts and refreshed in the background when it is more than 5 seconds old, so it appears at once even on a slow drive. A rename, add or remove shows immediately, and a folder going away or coming back is noticed on every request.
- Photos: a link in the middle of a path (a symbolic link or a Windows junction inside a collection) can no longer lead out of the collection; thumbnails are never written through a linked cache folder; a leftover temporary file is removed if writing a thumbnail fails; photos above 300 million pixels are not decoded for previews; an album that shows no photos no longer has its thumbnail cache cleaned (it may only be unreadable).

### Changed
- README: how to install the finished app, how the server and web interface fit together, the API documentation, the project layout and how to run tests.

## 1.4.0 - 2026-12-17

Adds more ways to sort the movies of a collection.

### Added
- `GET /api/v1/collections/{id}/videos` can now also be sorted by `year`, `releaseDate`, `quality`, `frameRate`, `lastWatched` and `watched`. Quality orders by video height, then video bitrate, then title. Release date uses the premiere or release date, falling back to the year. `lastWatched` orders by when a movie was last played, and `watched` puts unwatched movies before in-progress ones before finished ones (or the reverse). Movies with no value for the chosen field are always listed last, whichever direction is chosen. The sortable fields stay a fixed list, so no client-supplied text reaches a query.

## 1.3.1 - 2026-12-16

Fixes collection sync on new installations.

### Fixed
- On a new installation, syncing a collection failed with "no such table" until the app was restarted. The encrypted database file is now initialised before the connection pool opens.

## 1.3.0 - 2026-12-16

Backend support for the new Dashboard: library summary, Sync all and library statistics.

### Added
- `GET /api/v1/dashboard`: a read-only summary of the library for the dashboard (movie count, total runtime, size on disk, watched count, last sync time, sync status per collection, recently added movies and movies without metadata). Only collections whose folders are currently available are included.
- `GET` and `POST /api/v1/dashboard/sync-all`: sync every available collection (catalog, then technical information) as a server-side job and report its progress. A collection whose folder contains no movie folders is skipped.
- `GET /api/v1/dashboard/statistics`: read-only library statistics (watch progress, genres, decades, resolutions, video codecs, top actors, directors, studios and tags, per-collection totals, longest and largest movie). Only collections whose folders are currently available are included, and `collectionId` can be repeated to limit the statistics to selected collections. The response also lists the movie ids the PDF report can take poster artwork from, and totals for names ranked below the top ten.

## 1.2.1 - 2026-12-15

No functional changes; documentation and legal files only.

### Added
- `BRAND.md` reserving the CineBox name, logo and artwork (they are not covered by the MIT licence), `SECURITY.md` with how to report a vulnerability, and `.github/CODEOWNERS`.
- A TMDB attribution line in the README.

### Changed
- The copyright holder is now named as Himanshu Sharma, linked to the GitHub profile, in the brand policy.
- The MIT `LICENSE` copyright line now names Himanshu Sharma instead of "CineBox contributors".

## 1.2.0 - 2026-12-13

### Added
- Preview generation API: `GET /api/v1/collections/{id}/previews` (coverage and job status), `POST /api/v1/collections/{id}/previews` (start, or join the running job) and `POST /api/v1/collections/{id}/previews/cancel`. The older `POST /previews/generate` still works and returns the same status.
- `GET /api/v1/collections/previews` returns the status of every collection, and each status lists the movies still waiting (`queuedIds`) next to the ones being encoded, so the app can show progress on individual movies.
- Previews can be cancelled at any time; the running ffmpeg process is stopped and nothing partial is left behind.
- Two application settings: `previews.autoCreateAfterSync` (create missing previews after a collection sync finishes, off by default) and `previews.fasterCreation` (two movies at a time instead of one, off by default). `POST /api/v1/collections/previews/start-all` starts previews for every collection that needs them.
- Properties `cinebox.previews.max-concurrent` (upper limit, 1 to 4, default 4), `cinebox.previews.ffmpeg-threads` and `cinebox.previews.timeout-seconds`.
- Tests for preview file rules, clip planning, ffmpeg output (run on a generated clip) and the job logic.
- MIT `LICENSE`.
- The CineBox wordmark at the top of the README.
- A project `README.md` covering features, requirements, running, configuration and security notes.

### Changed
- Previews are much faster: each clip is sought directly instead of decoding the whole film (a 30-minute 1080p film went from 58 s to 4 s in a local test).
- A preview is written to `preview.mp4.part` next to the movie and renamed only after it has been checked, so an interrupted run can no longer leave a broken `preview.mp4` that is skipped forever. Empty leftover `preview.mp4` files are treated as missing. Previews still live in each movie's own folder.
- Progress and failures are reported per collection with plain-language reasons that never include file paths. Movies sitting directly in the collection folder are reported as unavailable instead of sharing one preview.

### Removed
- The unused in-memory preview progress map and the `previewExecutor` thread pool.

## 1.1.0 - 2026-12-13

### Changed
- FFmpeg and ffprobe are now located through the optional `CINEBOX_FFMPEG_DIR` setting (system property or environment variable), so a bundled copy can be used. When it is not set, behaviour is unchanged and the tools are found on `PATH`.

## Baseline (as of 2026-12-13)
Everything merged to main up to this date. See git history for detail.
