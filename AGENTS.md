# diaries-reader guardrails

`diaries-reader` is a read-only, server-rendered projection. It complements and
must not replace `diaries-editor`, which remains the interactive editor.

- Consume only the responder's canonical retained Diary, Page, Fragment,
  Marquee and Image lookup topics and the responder-owned retained manifest
  (`diaries/manifest`, approved in 0064).
- Do not add MQTT publishing, MQTT RPC, PostgreSQL/JPA, filesystem mutation,
  authentication editing flows, or content-changing HTTP routes without an
  explicit approved architecture change.
- Keep the responder authoritative for validation, persistence, locking and
  retained publication.
- Rebuild an empty staging projection after every MQTT reconnect and expose
  content only after an atomic ready swap.
- Sanitize stored fragment HTML before rendering and preserve GET/HEAD-only
  content routes.
- Build this Git submodule as the `:diaries-reader` Gradle subproject using the
  wrapper and version catalog in the parent `diaries` repository. Do not add a
  nested wrapper, `settings.gradle`, or version catalog.
