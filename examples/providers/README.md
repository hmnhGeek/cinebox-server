# Writing a metadata provider

A provider is a small program that answers questions about films. CineBox asks, shows the
answers, and does all the writing itself. Use any language.

- `template/`: the smallest provider that works. Start here.
- `wikidata/`: a real one, using Wikidata and English Wikipedia (Python standard library only).

## Add it to CineBox

1. Zip the files (`provider.json` and your code). A single folder around them is fine.
2. In CineBox, on the computer it runs on: **Settings > Metadata providers > Add provider**.
3. Read the command it will run, then approve it. **Test** calls `check`.

CineBox does not sandbox providers: an approved one runs with your permissions. Approve only
code you wrote or have read. Any new upload needs approving again.

## provider.json

| Key | Required | Meaning |
|---|---|---|
| `id` | yes | 2 to 40 lower-case letters, digits or dashes; `tmdb` is reserved |
| `name`, `version` | yes | Shown on the provider's card |
| `protocolVersion` | yes | `1` |
| `command` | yes | Program and arguments, run without a shell |
| `kinds` | yes | `["movie"]` |
| `searchFields` | yes | Any of `title`, `year`, `id`, `code`, `actors`, `director`, `studio`, `genres`, `tags`, `country`, `language` |
| `standaloneFields` | no | Fields that are enough to search alone; default `title` and `id` |
| `settings` | no | Up to 20 fields: `key`, `label`, `type` (`text`, `secret`, `number`, `boolean`, `select`), and optionally `required`, `default`, `help`, `options` |
| `limits.minIntervalMs` | no | Minimum gap between calls, up to 60000 |

## Protocol

One run per question. CineBox writes a JSON object to standard input; you write one JSON
object to standard output and exit with code 0. UTF-8 both ways. Log to standard error.

```json
{ "protocolVersion": 1, "op": "search", "settings": { "apiKey": "..." }, "query": { "title": "Sholay", "year": 1975, "fileName": "Sholay.mkv" } }
```

| `op` | You get | You answer |
|---|---|---|
| `check` | settings | `{ "ok": true }` |
| `search` | `query` | `{ "results": [ { "id", "title", "originalTitle", "year", "overview", "poster" } ] }` |
| `details` | `id` | `{ "movie": { ... } }` |

`fileName` is always sent; full paths never are.

### The movie object

Only `id` and `title` are required.

- Text: `originalTitle`, `sortTitle`, `tagline`, `plot`, `outline`, `country`, `originalCountry`, `language`, `mpaa`, `website`
- Numbers: `year`, `runtime` (minutes), `rating` (0 to 10), `votes`
- Dates (`YYYY-MM-DD`): `premiered`, `releaseDate`
- Lists of names: `genres`, `studios`, `tags`, `directors`, `writers`
- `actors`: `[{ "name": "...", "role": "..." }]`
- `externalIds`: `{ "imdb": "tt0000000" }`
- `poster`, `backdrop`: public HTTPS addresses of JPEG or PNG pictures
- `extra`: up to 20 `{ "label", "value" }` pairs for anything else

The `id` may use letters, digits, `.`, `_` and `-` (at most 100).

### Errors

```json
{ "error": { "code": "RATE_LIMITED", "retryAfterSeconds": 60, "detail": "HTTP 429" } }
```

Codes: `NOT_FOUND`, `AUTH_FAILED`, `RATE_LIMITED`, `QUOTA_EXHAUSTED`, `BLOCKED`, `UNAVAILABLE`.

## Rules to follow

- **Work on every operating system.** Name programs without `.exe`, use relative paths with
  `/`, and no shell or batch scripts.
- **Keep caches and tokens** in the folder named by `CINEBOX_PROVIDER_DATA_DIR`. Your own
  folder is temporary for an uploaded provider.
- **Be quick:** `check` and `search` have 30 seconds, `details` 60. Output is capped at 2 MB.
- Install your interpreter yourself; CineBox ships none.
- Respect the terms of the source you read from.

## Try it without CineBox

```sh
echo '{"op":"check","protocolVersion":1,"settings":{}}' | python main.py
```
