# Compatibility Matrix and Expansion Plan

**Last researched:** 2027-01-01  
**Repository state reviewed:** `64385bc16581737b87fce7f9990fa1ad37065a15` plus the local security-hardening branch.

This document deliberately separates **verified support**, **candidate targets**, and **unsupported environments**. A successful compile, a loader's advertised compatibility, or a similar mod's version list is not evidence that Temporary Admission works on that server.

## What the product does

Temporary Admission opens a bounded operator-controlled window. During that window, a limited number of newly authenticated accounts can be admitted through the server's normal whitelist gate. The current implementation writes the authenticated UUID/name into the vanilla `whitelist.json`; that whitelist entry remains after the window closes. The window is temporary; the resulting whitelist membership is currently permanent until an operator removes it.

It does not:
- verify the player's installed client mods;
- provide a general whitelist/ban/permissions replacement;
- secure an incorrectly configured proxy/backend;
- provide remote HTTP administration;
- make offline-mode usernames trustworthy.

## Verified matrix

| Minecraft / platform | Status | Evidence |
|---|---|---|
| Java 1.7.10 / Forge 10.13.4.1614 / Crucible (GTNH 2.9.0 profile) | **Runtime tested** | Actual server startup, required Mixin application, authenticated client admission, count exhaustion, restart and vanilla closed-window denial. |
| Other Forge 1.7.10 modpacks with a compatible Mixin 0.8+ provider | Experimental target only | Must pass the exact modpack's API, Mixin, whitelist, crash-recovery and authenticated-client tests. |
| Any other Minecraft version or loader | **Not yet supported** | No corresponding adapter JAR or live-runtime evidence. |

The current release artifact is only for Forge 1.7.10. Do not install it on a modern Forge, NeoForge, Fabric, Quilt, Bukkit, Paper, Spigot, Purpur, Folia or Velocity server.

## Ecosystem survey

These projects demonstrate demand and useful platform coverage, but solve different problems:

| Project | Published platform/version examples | What it does | Relevance |
|---|---|---|---|
| [WhitelistGate](https://modrinth.com/project/UeULOcQI) | Forge / NeoForge; 1.20.1 and 1.21.1 | Separate nickname-based whitelist; does not use vanilla `whitelist.json` and does not require a client handshake | Closest adjacent server-side whitelist design; not a drop-in temporary-admission implementation. |
| [Whitelist Sync 2](https://modrinth.com/project/whitelistsync2) | Fabric / Forge / NeoForge; includes 1.12.2, 1.16.5, 1.18.2, 1.19.2, 1.20.1, 1.21.x and 26.x | Synchronizes whitelist/operator/ban data across servers | Useful for future shared identity/list backends, but not a time/count admission window. |
| [monban](https://modrinth.com/mod/monban) | Bukkit / Folia / Paper / Purpur / Spigot / Velocity; includes 1.21.x and 26.x | Identity-aware access control for standalone servers and Velocity networks | Strong candidate to evaluate before writing a separate Bukkit/Velocity access-control adapter. |
| [Gatekeeper](https://www.curseforge.com/minecraft/mc-mods/gatekeeper) | Fabric 26.3 listing | Server-side player statuses, profiles, audit log and HTTP API | Similar broader access-management scope; not the current product's narrow temporary-window model. |
| [HailWall](https://modrinth.com/mod/hailwall) | Fabric / NeoForge; listings include 1.16.x through 1.21.1 and 26.1.x | Client-mod allow/deny checks; requires installation on clients too | Different security domain. Do not merge its client-mod verification into account admission. |
| [Mod Access Control](https://www.curseforge.com/minecraft/mc-mods/mod-access-control) | Forge / Fabric / NeoForge; modern versions | Client mod-list enforcement using a client/server handshake | Different security domain; client presence is required. |

## Candidate expansion targets (not yet supported)

Prioritize by ecosystem usefulness and ability to validate a real server runtime:

1. **Forge 1.20.1** — a widely used modern Forge line; separate adapter and build.
2. **NeoForge 1.21.1** — modern NeoForge line; separate loader adapter.
3. **Fabric 1.21.1** — server-side login integration; verify exact authentication and whitelist ordering before implementation.
4. **Paper 1.21.6+** — a plugin adapter can evaluate Paper's newer connection-validation event, but it must preserve the native whitelist, bans and capacity checks. Do not blindly call its `allow()` method.
5. **Forge 1.12.2 and 1.16.5** — legacy modpack lines with meaningful installed-base coverage.
6. **Minecraft 26.x** — later target after the 1.21 adapters and toolchain are stable.
7. **Velocity** — optional proxy-side adapter, only with a separately reviewed trusted-forwarding model and backend isolation.

### Login-gate API findings that affect adapter design

- **Fabric 1.21.1:** Fabric API exposes `ServerLoginConnectionEvents.INIT`, `QUERY_START` and `DISCONNECT`. These are connection-stage callbacks, not a documented post-authentication/pre-whitelist allow/deny API carrying the authenticated profile. A modern Fabric adapter must prove the precise login-stage ordering and will likely need a version-pinned mixin at the native whitelist decision rather than assuming the generic connection events are sufficient. See the [Fabric API login events](https://maven.fabricmc.net/docs/fabric-api-0.115.6+1.21.1/net/fabricmc/fabric/api/networking/v1/ServerLoginConnectionEvents.html).
- **NeoForge 1.21.1:** `PlayerNegotiationEvent` exposes a `GameProfile` and lets listeners enqueue work before login proceeds, but its documented API is a negotiation/work barrier, not a direct allow/deny decision. The adapter must verify the event's position relative to authentication, bans and whitelist checks; it must not treat this event alone as a completed admission gate. See [PlayerNegotiationEvent](https://aldak.netlify.app/javadoc/1.21.1-21.1.x/net/neoforged/neoforge/event/entity/player/playernegotiationevent).
- **Paper 1.21.6+:** Paper documents `PlayerConnectionValidateLoginEvent` as a connection-validation event and deprecates `PlayerLoginEvent` in favor of it. However, `allow()` explicitly skips *any login validation checks*. A safe adapter must not use it as a blanket whitelist bypass; it must selectively identify a whitelist-only rejection or use a different pre-check integration while preserving bans, server-full checks and all other native validation. See [PlayerConnectionValidateLoginEvent](https://jd.papermc.io/paper/1.21.11/io/papermc/paper/event/connection/PlayerConnectionValidateLoginEvent.html) and [PlayerLoginEvent deprecation guidance](https://jd.papermc.io/paper/1.21.11/org/bukkit/event/player/PlayerLoginEvent.html).
- **Modern Forge:** the event bus provides broad mod events, but the generic event documentation does not establish a safe authenticated pre-whitelist hook. A dedicated, mapping-pinned login gate and a real server integration test are required. See [Forge 1.20.1 events](https://docs.minecraftforge.net/en/1.20.1/concepts/events/).

These API observations are architectural leads only. None of these candidate adapters is implemented or runtime-tested in this repository yet.

The exact game, loader, loader build, Java runtime, mappings, Mixin/API versions and server distribution must be pinned per adapter. Forge and NeoForge are distinct targets; a Forge JAR is not automatically a NeoForge JAR. Fabric and Quilt also need explicit validation rather than assumed compatibility.

## Architecture required for safe expansion

Do not fork the existing 1.7.10 implementation into a universal Mixin full of version checks. Extract a small platform-neutral admission engine and keep platform integration separate:

- **Core state machine:** open/stop/status, time/count bounds, reservations, per-instance identity, audit schema, crash recovery and fail-closed semantics.
- **Identity contract:** authenticated immutable UUID + canonical account name + identity provider/type. Java online-mode is the only verified identity type today.
- **Admission adapter:** one implementation per loader/server family. It must hook after authentication but before the native allow/deny decision, preserve bans and capacity checks, and continue the native checks after successful admission.
- **Persistence adapter:** prefer server-supported APIs where safe; otherwise use atomic file transactions with backups, checksums, lock discipline and conflict-aware recovery.
- **Admin interface:** local CLI first; no unauthenticated network API. Future web/Discord integrations must use scoped credentials, replay protection, rate limits and explicit operator authorization.
- **Build/release:** one artifact per supported loader/game line, pinned dependencies, CI compile/test per matrix cell, and a disposable real-server boot/login test before that cell is marked supported.

## Additional modes to design separately

These are useful extensions, not current features:

- One-time invite codes bound to a UUID after online authentication (never username-only bearer access).
- Scheduled windows and operator-defined admission groups.
- Per-window, per-identity and per-IP rate limits (IP limits must not treat proxy peers as player IPs).
- Optional expiring membership grants, distinct from the current temporary *window*. Expiry must preserve operator-added whitelist changes and never delete a manually approved account.
- Dry-run / preview mode and explicit audit export/retention controls.
- Multi-instance shared admission authority, with transactional storage and per-server scope.
- Bedrock/Floodgate identity only as a separate provider after validating its UUID/identity semantics and proxy trust chain.

## Non-negotiable security invariants

- Preserve online authentication and the server's native whitelist by default.
- Never infer player identity from an IP address or proxy peer.
- Never grant operator permissions.
- Preserve player bans, IP bans, capacity checks and other native allow/deny checks.
- No RCON dependency and no network listener in the current product.
- Fail closed on corrupt state, missing hooks, stale workers, or failed recovery.
- No production activation until that exact runtime has passed isolated tests and its network exposure has been independently reviewed.
