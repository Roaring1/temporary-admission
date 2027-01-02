# Changelog

## 0.2.0-rc.4 — PID reuse-resistant runtime readiness

- Bind runtime readiness markers to the JVM's actual start timestamp as well as its PID and canonical server root.
- Require management clients to cross-check the timestamp against Linux process start ticks so a reused PID cannot validate a stale marker.

## 0.2.0-rc.3 — Recovery hardening and management integration

- Make interrupted-admission recovery surgical: remove only the pending UUID from the current whitelist so later legitimate edits are preserved.
- Remove obsolete recovery backups only after the recovered whitelist has been reloaded and verified.
- Add a regression case proving recovery preserves unrelated whitelist entries.
- Add a private, atomic, JVM-PID-bound runtime readiness marker after the required Mixin, online-mode/whitelist validation and crash recovery succeed.
- Add a Java harness scenario proving readiness is refused without the Mixin and the marker contains the correct server identity, root, PID and validation attestations.
- Add a JSON CLI contract for status/start/stop and structured errors so management frontends do not parse human-readable output.
- Document verified versus candidate game versions/loaders and the separate adapter architecture required for expansion.
- Clarify that the admission window expires, but successful vanilla whitelist membership remains until an operator removes it.
- Add a focused threat-model and residual-risk review.

## 0.2.0-rc.2 — Durable rollback and final runtime verification

- Force the whitelist rollback copy and its parent directory before committing the backup pointer to session state.
- Force restored whitelist bytes before atomic replacement during rollback/recovery.
- Repeated real authenticated staging admission and closed-window vanilla denial against the fsync-hardened JAR.

## 0.2.0-rc.1 — Generic Forge 1.7.10 release candidate

- Removed fixed GTNH server identity and desktop filesystem defaults.
- Moved runtime code to a neutral Minecraft admission package.
- Added per-instance server identity and root validation.
- Defaulted state to each server instance's `.temporary-admission/` directory.
- Generalized optional proxy CIDR audit classification.
- Added Windows-compatible CLI locking/worker startup paths; Windows runtime testing remains outstanding.
- Kept the live hook as a required priority-2000 server-only Mixin.
- Kept the legacy bytecode transformer harness test-only; it is no longer included in the runtime JAR.
- Removed successful-transaction rollback backups after durable commit.
- Added CLI tests for generic identity, root validation, security settings and per-instance isolation.
- Confirmed the actual Forge 1.7.10 / Crucible staging runtime remains the tested integration profile.
