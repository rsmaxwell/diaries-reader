# Diaries reader

Historical change-control records are maintained outside the application Git repositories, in the independent change-control directory (on the primary Windows workstation: `C:\Users\Richard\change-control`). Paths beginning with `complete/` in historical evidence references are relative to that directory, not this repository.

`diaries-reader` is the server-side, read-only web projection for Diaries. It does
not replace or deprecate `diaries-editor`: editors continue to use the Angular
client to authenticate, lock, create and maintain fragments. The
`diaries-responder` remains authoritative for validation, persistence, MQTT
RPC, locking and publication of the canonical retained model.

The service subscribes to five retained MQTT lookup families, builds an
in-memory model, and renders ordinary HTML for browser GET requests:

```text
diaries-responder -> retained MQTT objects -> diaries-reader projection -> HTML
       |                                                  |
       +-> PostgreSQL durable source                      +-> no writes
```

There is no database/JPA dependency, MQTT publisher, RPC client, NAS mount or
editing endpoint in this project. Page scans remain served by the responder's
existing read-only HTTP/static route.

## Parent project ownership

This directory is both a Git submodule of `diaries` and the Gradle subproject
`:diaries-reader`. The Gradle root, wrapper, plugin catalog and version catalog are
owned by the parent `diaries` checkout. Run all Gradle commands from there; do
not add a wrapper, `settings.gradle`, or `gradle/` directory here.

```powershell
cd diaries
.\gradlew.bat :diaries-reader:test
.\gradlew.bat :diaries-reader:build
.\gradlew.bat :diaries-reader:shadowJar
```

The fat JAR is written under `diaries-reader/build/libs/`.

For a browser-only smoke check with synthetic (non-MQTT) data, run
`:diaries-reader:runSyntheticSite` and open `http://127.0.0.1:18082`. The harness
lives in the test source set and is never packaged in the application JAR.

Windows development helpers are under `scripts/windows`:

```text
build.bat                  test and build the web subproject
clean.bat                  remove Gradle-generated web output
prepare.bat                regenerate build-info.properties
getDeps.bat                create the Application-plugin runtime distribution
run-reader.bat [config]       build and run that distribution
deploy.bat [image]         build a local image; never push it
```

`run-reader.bat` defaults to
`%USERPROFILE%\.diaries\diaries-reader.json`. Credentials are resolved
by the Reader as described below. `deploy.bat` defaults to the local image
name `diaries-reader:local`; registry publication remains the responsibility of
the `diaries-reader-pipeline` Jenkins job.

## Retained projection

The subscriber uses QoS 1 and subscribes first to the responder-owned retained
`diaries/manifest`. After a valid manifest arrives it subscribes to these
canonical lookup filters:

```text
diaries/diaries/+
diaries/pages/+
diaries/fragments/+
diaries/marquees/+
diaries/images/+
```

Every SUBACK result must succeed before replay can become ready. Mosquitto's
file ACL can acknowledge a filter while withholding unauthorized messages, so
deployment must also verify retained Image delivery using the actual
`diaries-reader` identity; readiness alone cannot prove the broker ACL is correct.

Empty retained payloads are tombstones. Topic and payload IDs must agree;
invalid payloads are rejected without replacing the last valid snapshot.
Relationships resolve as Fragment -> Marquee -> Page -> Diary, irrespective of
arrival order. Unresolved objects remain diagnostic data but are not rendered.
Fragments are ordered by numeric sequence and then ID.

Startup and reconnect each create a new empty staging generation. Once every
subscription is acknowledged and the distinct received topic counts match all
five counts in the latest valid manifest, one immutable snapshot is swapped
atomically. A malformed canonical publication counts as received but is not
accepted as an object. The replay timeout reports failure, never readiness; since
0094-DEF it is not final — the replay keeps waiting, and a manifest and data that
arrive later (for example after a long Responder outage) still complete it.
Manifest invalidation while ready stages subsequent changes until a valid
replacement manifest matches; it does not require an MQTT reconnect.
Counts are not proof of exact topic identity or payload consistency. Until the first
generation completes, public content returns HTTP 503. After that (0094-DEF), while a
new generation is replaying, disconnected or overdue, pages keep being served from the
last complete snapshot; nothing from the incomplete generation is shown, and changes
made meanwhile (including deletions) appear when the new generation swaps in.
`/health/ready` stays 503 until then.

## HTTP routes

With an empty base path the routes are:

```text
GET/HEAD /                                      diary index
GET/HEAD /diaries                              diary index alias
GET/HEAD /diaries/{diaryId}                    diary month/page contents
GET/HEAD /diaries/{diaryId}/{year}/{month}     month reader
GET/HEAD /diaries/{diaryId}/{year}/{month}/{day}
GET/HEAD /diaries/{diaryId}/pages/{pageId}     scan, overlays and transcript
GET/HEAD /fragments/{fragmentId}                canonical month redirect
GET/HEAD /about
GET/HEAD /health/live
GET/HEAD /health/ready
```

The diary landing page lists published months and all source pages. The month
reader groups transcription fragments by date and displays the selected
fragment's source page with one read-only marquee. Previous/next navigation
skips empty months. Legacy day and fragment routes redirect to the containing
month, while source-page routes remain available for old bookmarks and pages
without transcription.

All links honor `http.basePath`. Content POST, PUT, PATCH and DELETE requests
return 405 with `Allow: GET, HEAD`. Pages are semantic and usable without
JavaScript. Browser JavaScript progressively enhances the month reader with
fragment selection, history, mouse/touch pan and zoom, Fit page, Fit selection
and a narrow-screen expanded viewer. It never publishes MQTT data or edits a
marquee. Fragment HTML is sanitized with an explicit OWASP allowlist before
template rendering. Security headers include a restrictive CSP, and
generation-based ETags support conditional GETs.

As a temporary migration compatibility measure, sanitized fragment HTML
resolves the old importer form `images/<filename>` to
`{content.publicResponderBaseUrl}/{content.filesPath}/{diary}/images/{filename}`.
`content.filesPath` defaults to `files`, so configurations which omit the new
property preserve the previous `/files/...` output. The resolver accepts only a
single filename with a supported image extension and removes invalid
legacy-looking links rather than allowing route-relative resolution. Absolute
URLs and other non-legacy values retain the sanitizer's normal policy. New data
should use explicit IMAGE-fragment metadata instead.

Catalogue Image URLs are derived only from runtime browser routing plus retained
`Image.relativePath`:

```text
{content.publicResponderBaseUrl}/{content.filesPath}/{encoded-relative-path-segments}
```

The stored relative path is validated before encoding. Real `/` separators are
preserved, while every segment is encoded exactly once; persisted percent
sequences are treated literally rather than decoded into path syntax.

`/health/live` reports process/HTTP health. `/health/ready` is 200 only while the
current projection generation is complete; otherwise it returns 503 (pages may still be
served from the last complete snapshot). Health
and HTML output contain counts and build metadata, never MQTT credentials or
fragment content diagnostics.

## Configuration and secrets

Copy `config/diaries-reader.example.json` for a directly run service. The strict
JSON schema has `http`, `mqtt`, `projection`, `content` and `site` sections.
MQTT credentials are absent from tracked configuration templates. Supply a complete
pair in the environment:

```text
DIARIES_READER_MQTT_USERNAME
DIARIES_READER_MQTT_PASSWORD
```

Alternatively, add these two optional properties to the existing `mqtt` object
in your private external configuration (keep the other MQTT settings):

```json
"username": "diaries-reader",
"password": "<local password>"
```

Both values must be nonblank strings. The Reader preserves exact characters.
A complete environment pair overrides the file pair; if either environment
variable exists but the pair is incomplete or blank, startup fails instead of
falling back or mixing sources. If neither variable exists, the file pair is
required. Supplied JSON credential properties must be strings even when overridden.
Never place actual credentials in tracked templates, source bundles or evidence.
Restrict access to the external file to your own account (and the service account
if needed). Upgrade the Reader before adding these properties to a private file;
older versions reject them. Remove the properties before rolling back to an older
Reader and restore environment credentials.

The committed Docker example uses the local Compose service names. Adjust
`http.publicBaseUrl` and `content.publicResponderBaseUrl` for the externally
visible HTTPS/proxy routes. `content.publicResponderBaseUrl` is browser-visible
routing only: it must be either an HTTP(S) URL or a same-origin rooted path and
must not be replaced with an internal Docker DNS name merely because
`content.responderBaseUrl` uses one.

`content.filesPath` names the responder Files route as literal path segments and
defaults to `files` when the property is absent. Nested routes are supported
(for example `archive/files`); do not pre-percent-encode the setting. Catalogue
Image paths and this route are encoded by `diaries-reader` at URL construction.

Because configuration decoding is strict, deploy a binary which understands
`content.filesPath` before adding that property to an existing generated or
production JSON file. Omitting it remains compatible and produces the old
`/files/...` route. Browsers do not need access to the internal
`content.responderBaseUrl`.

For development infrastructure, run Mosquitto/responder as usual. With the private
file configured, clear both environment variables in the current CMD session and run:

```bat
set "DIARIES_READER_MQTT_USERNAME="
set "DIARIES_READER_MQTT_PASSWORD="
diaries-reader\scripts\windows\run-reader.bat
```

Alternatively, from the parent repository in PowerShell use the environment-based
method with the credential-free example:

```powershell
$env:DIARIES_READER_MQTT_USERNAME='diaries-reader'
$env:DIARIES_READER_MQTT_PASSWORD='<local password>'
.\gradlew.bat :diaries-reader:run --args='--config diaries-reader/config/diaries-reader.example.json'
```

Never commit credentials. Add `diaries-reader` to the external Mosquitto password
source and regenerate the ignored password database.

## Container

The image must be built from the parent `diaries` directory because it uses the
parent Gradle wrapper and version catalog:

```powershell
docker build -f diaries-reader/Dockerfile -t diaries-reader:local .
```

The multi-stage image runs as a non-root user, exposes only port 8082, has no DB
or NAS volume, and checks `/health/ready`. Mount configuration read-only at
`/config/diaries-reader.json` and inject the two credential environment variables.

## Dependency choices

The implementation pins Javalin 7.2.3, Pebble 4.1.2, OWASP Java HTML Sanitizer
20260313.1, AssertJ 3.27.7, Awaitility 4.3.0 and Testcontainers 2.0.5 in the
parent version catalog. Existing parent versions supply Java 25, Jackson,
Paho MQTT v5, Log4j and JUnit.


## 0051 IMAGE links and optional source Marquees (21 Nov 2026)

The public reader's retained projection supports IMAGE Fragments with an optional reusable catalogue Image, an optional per-Fragment validated HTTP(S) `imageLinkUrl` and **zero or one same-Page Marquee**. The link is on the Fragment, not the shared Image; two Fragments can share Image bytes while linking to different destinations. The month and source-page views render plain media when no safe link is available, and a safe clickable image when the URL is present. External navigation and source-page highlighting are separate actions; an IMAGE without a Marquee is still valid and does not require an invented rectangle.

The public reader remains a **read-only** MQTT retained-state consumer: it does not mutate Fragments, Marquees, Image rows or Files. Missing catalogue metadata or media should degrade to unavailable/non-clickable content rather than produce a misleading link. Existing MARQUEE transcription and legacy embedded HTML rendering remain supported pending separate 0028 migration. Retained Fragment and Marquee updates/tombstones must reconcile on reconnect and restart.

The 0051-compatible production public reader image is `rsmaxwell/diaries-web:0.0.9-build-9`, coordinated with responder build-85 and Angular client build-79. After production link/IMAGE-Marquee writes, old pre-0051 readers are **not approved rollback targets**. See the parent architecture documentation and independent completed 0051 change-control acceptance review for the precise rollback boundary.

## Troubleshooting

- `installDist` says the installation directory is neither empty nor an
  installation: inspect `build/install/diaries-reader`. A directory containing
  only dependency JARs under `lib`, with no `bin`, is incomplete. `build.bat`
  builds the distribution archives but does not repair this installed copy.
  For this specific generated-files-only case, stop the web application and
  restore the missing launchers, then let `installDist` refresh the distribution.
  From the parent `diaries` directory in PowerShell:

  ```powershell
  .\gradlew.bat :diaries-reader:startScripts
  if ($LASTEXITCODE -ne 0) { throw 'Launcher generation failed' }
  $readerInstall = 'diaries-reader/build/install/diaries-reader'
  New-Item -ItemType Directory -Path "$readerInstall/bin" -ErrorAction Stop
  Copy-Item -LiteralPath 'diaries-reader/build/scripts/diaries-reader', 'diaries-reader/build/scripts/diaries-reader.bat' -Destination "$readerInstall/bin" -ErrorAction Stop
  .\gradlew.bat :diaries-reader:installDist
  if ($LASTEXITCODE -ne 0) { throw 'Distribution installation failed' }
  ```

  Use this repair only when `bin` is absent and the remaining contents are
  generated dependency JARs. Investigate other contents before replacing them.
- Persistent 503 / readiness DOWN: inspect `/health/ready` (a reason starting
  "retained replay timed out; still waiting" means the manifest has not returned),
  broker reachability, credentials and ACL filters.
- Missing fragment: inspect relationship counts and confirm its marquee, page
  and diary retained objects all exist with matching IDs.
- Stale object after reconnect: readiness must remain false until a fresh empty
  staging generation swaps; never reuse the prior active map as staging.
- Missing scan: inspect the rendered URL, public responder base URL, reverse
  proxy/static route and the responder/NAS path. `diaries-reader` does not mount or
  read NAS content.

Rollback consists of stopping/removing only `diaries-reader` and its public route.
The editor, responder, database and retained state are unchanged.
