# Changelog

All notable changes to this project are recorded here. Every commit adds an entry under **Unreleased**; entries move under a version heading when a release is cut.

## Unreleased

### Added
- MIT `LICENSE`.
- The CineBox wordmark at the top of the README.
- A project `README.md` covering features, requirements, running, configuration and security notes.

## 1.1.0 - 2026-12-13

### Changed
- FFmpeg and ffprobe are now located through the optional `CINEBOX_FFMPEG_DIR` setting (system property or environment variable), so a bundled copy can be used. When it is not set, behaviour is unchanged and the tools are found on `PATH`.

## Baseline (as of 2026-12-13)
Everything merged to main up to this date. See git history for detail.
