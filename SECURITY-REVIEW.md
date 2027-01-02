# Security Review — Temporary Admission

**Review date:** 2027-01-01  
**Reviewed baseline:** `64385bc16581737b87fce7f9990fa1ad37065a15`  
**Scope:** repository source, operator CLI, transaction/recovery flow, current Forge 1.7.10 adapter, tests and release/CI claims. This is a focused engineering review, not a formal penetration test or proof of security.

## Executive result

The existing design has useful security properties: it admits only the authenticated `GameProfile`, keeps online-mode and the vanilla whitelist enabled, uses a bounded window, reserves a slot under a cross-process lock, writes the whitelist atomically, reloads the native manager, preserves ban/capacity checks, requires the Mixin, and fails closed when its timer or recovery state is unhealthy.

One data-integrity issue was found in startup recovery and fixed on the review branch: recovery used to restore the entire pre-admission whitelist backup. If an operator legitimately edited the whitelist after a crash but before the next server start, recovery could erase those unrelated edits. Recovery now removes only the interrupted UUID from the current whitelist and preserves all other current entries. The regression harness was extended to prove this.

## Findings and disposition

### Fixed — startup recovery could overwrite later whitelist changes

**Impact:** availability/data integrity; not an authentication bypass.  
**Old behavior:** if a pending transaction had a backup, recovery replaced the complete current `whitelist.json` with that older snapshot.  
**New behavior:** recovery validates the backup path, removes only the interrupted UUID from the current whitelist, reloads the in-memory whitelist, verifies the UUID is absent, then removes the obsolete backup. Other whitelist entries are preserved. If recovery cannot be verified, startup remains fail-closed and recovery material is retained.

Regression coverage now creates an interrupted admission plus an unrelated whitelist entry and verifies that recovery removes only the interrupted account and retains the unrelated entry.

### Residual — same-account/local administrator compromise

The CLI and server process intentionally share a local state directory. An OS principal that can write the server root or the private state directory can modify configuration, session state, backups or the whitelist; an operator can also use native server commands to alter the whitelist. The mod is not a sandbox against the server owner, OS administrator, compromised server account, malicious mod/plugin with code execution, or a malicious server binary.

Mitigation: run the server under a dedicated unprivileged OS account; keep the server root and state directory writable only by that account and trusted administrators; keep backups outside the public web root; do not grant shell access to guests; audit operator permissions.

### Residual — Windows ACLs are inherited, not configured by the CLI

The Windows locking/worker code has Linux unit-test coverage only. The CLI does not set Windows ACLs. Do not treat Windows as verified until a real Windows server/CLI test and ACL audit are complete.

### Residual — no defense against a compromised proxy/backend trust model

The current product does not parse PROXY protocol or trust proxy-observed addresses as player IPs. CIDR classification is audit-only. Do not enable offline-mode merely to make a proxy work. Any future proxy adapter must validate authenticated forwarding, isolate the backend from direct untrusted access, and test identity spoofing.

### Residual — Java state/config paths rely on operator-owned filesystem boundaries

The Java adapter resolves the server root and checks the whitelist file path, but the current design assumes the server account owns the configured state path and server root. A local attacker with write access to these paths is already inside the trust boundary. Future adapters should add explicit no-follow/symlink checks and file-size/schema bounds before accepting externally managed state.

### Residual — release authenticity and CI coverage

The published SHA-256 checksum detects accidental or malicious artifact changes only when the checksum itself is trusted. It is not a digital signature. The current GitHub Actions workflow exercises the Python CLI/static checks; the full Java integration harness is built locally against a real Forge/Crucible dependency set. Future releases should add signed artifacts or build provenance and automated Java build/test coverage for every supported adapter.

## Security invariants verified in source

- Admission hook receives the authenticated `GameProfile` at the pre-whitelist decision point.
- Username is syntax-validated and UUID is taken from the authenticated profile.
- Existing whitelist members and operators do not consume slots.
- IP-banned addresses are not admitted by the hook; native ban handling continues.
- Server-full checks occur before reservation.
- Count and duration are bounded (1–50 accounts, 1–3600 seconds).
- A stale/missing heartbeat closes the window.
- Reservation is persisted before whitelist mutation.
- Rollback backup is forced before its pointer is committed to session state.
- Whitelist and state writes use temporary files and atomic replacement; non-atomic replacement is refused.
- A required Mixin is configured with `require=1`; startup validation checks that it applied.
- A private, atomic `.temporary-admission/runtime.json` marker is written only after Mixin application, online-mode/whitelist validation and startup recovery succeed. It binds the marker to the configured server ID, canonical root, actual JVM PID and JVM start timestamp; Crucible cross-checks the timestamp against Linux /proc start ticks to reject PID reuse.
- Crucible verifies that the marker PID is a live Java process whose working directory is the exact server root; stale, symlinked, mismatched or incomplete markers are rejected.
- The CLI offers an opt-in JSON contract for status/start/stop; human-readable output remains the default.
- Vanilla clients are accepted; no client-side mod handshake is required.
- No RCON, remote HTTP administration, telemetry, firewall or routing changes are implemented.
- Proxy CIDRs classify the observed peer only; the record explicitly says this is not player IP or firewall approval.

## Test evidence on the security-hardening branch

- Python CLI suite: 17/17 passed.
- Source-security regression suite: 6/6 passed.
- Java admission/recovery/runtime-marker harness: 21 scenarios passed.
- A disposable live Forge/Crucible startup wrote a private runtime marker with the expected server root, configured ID, JVM PID and validation attestations; Crucible's PID/start-time/cwd validator accepted it.
- Raw obfuscated and SRG bytecode harnesses passed.
- Forge 1.7.10 API/SRG mapping reflection checks passed.
- Mixin registration, target, priority and vanilla-client metadata checks passed.
- ShellCheck passed.
- Python compileall passed.
- These are code/harness results, not a fresh real-client runtime test of the changed recovery branch.

## Threat model limits

No software can honestly be described as “unhackable.” This project can make remote unauthenticated admission difficult and preserve fail-closed behavior, but it cannot protect against a compromised OS account, server operator, server binary, mod/plugin with equivalent process privileges, stolen account credentials, or a misconfigured public backend. Keep the network exposure review separate from this mod's account-admission policy.
