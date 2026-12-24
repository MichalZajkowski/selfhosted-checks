# Contributing

Issues and pull requests are welcome. This project is licensed under
[AGPL-3.0-or-later](LICENSE).

## Before submitting a PR

```sh
./gradlew test        # all tests must pass
./gradlew shadowJar   # fat JAR must build
```

Or equivalently via container (no local JDK required):

```sh
podman build -t selfhosted-checks:dev .
podman run --rm selfhosted-checks:dev https://mastodon.social
```

## Adding a check

1. Create `src/main/kotlin/selfhostedchecks/checks/YourCheck.kt` implementing
   `selfhostedchecks.Check`.
2. Inject external clients through the constructor so tests can run locally.
3. Add a matching test in `src/test/kotlin/selfhostedchecks/checks/YourCheckTest.kt`.
4. Register the check in the `checks` list in `Main.kt`.
5. Use `Warn` for a valid operator choice that should be visible but non-fatal.
   Use `Fail` for an unhealthy or invalid target response and `Error` for an
   unexpected tool failure.

## Scope

The current release covers Mastodon. Planned work focuses on a process module
contract and module kit, Nextcloud, and a hardened v1.0 for Mastodon and
Nextcloud. Open an issue before
starting a new service module so we can coordinate design.

## Generative AI

Pre-grant V0.1 through v0.2.4 include code, tests, documentation and release
notes produced with generative AI assistance. The project-level disclosure and
the maintainer's role are detailed in [`README.md`](README.md#generative-ai).

From the start of any NLnet-funded work, AI is read-only: analysis and review
only. Humans write code, tests, design and documentation. Disclose AI assistance
in contributions and do not present generated work as purely human-authored.
The maintainer must understand and be able to explain every submitted change.
