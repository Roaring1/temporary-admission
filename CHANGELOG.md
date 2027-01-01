# Changelog

## 0.2.0 — Generic Forge 1.7.10 release candidate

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
