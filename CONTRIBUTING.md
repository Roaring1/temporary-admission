# Contributing

1. Keep the supported target explicit. Do not claim support for Minecraft/Forge versions that have not been tested in their actual runtime.
2. Preserve online-mode authentication and the vanilla whitelist.
3. Preserve the pre-whitelist ordering: the hook must run after session authentication and before vanilla whitelist evaluation.
4. Any change to the Mixin target, priority, required injection or coremod loading must be validated in an actual Forge server.
5. Add regression coverage for state transitions, transaction rollback, interrupted recovery, and multi-instance isolation.
6. Never add live server paths, private whitelist data, player identifiers, IP addresses, access tokens or private logs to the repository.
7. Do not use real player accounts in CI. Use disposable server copies and test accounts.
8. Run `shellcheck build.sh`, `python3 -m compileall -q bin tests`, `python3 -m unittest discover -s tests -v`, and the full Forge build before proposing a release.
