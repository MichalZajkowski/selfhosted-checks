# selfhosted-checks

[![CI](https://github.com/MichalZajkowski/selfhosted-checks/actions/workflows/ci.yml/badge.svg)](https://github.com/MichalZajkowski/selfhosted-checks/actions/workflows/ci.yml)

Deep, service-aware health checks for self-hosted FLOSS services.
One-shot CLI for CI pipelines, JUnit XML output, and clear pass/warn/fail results.

## Why

Generic uptime monitoring answers only whether a URL responds. Manual smoke
tests are slow and do not fit CI. `selfhosted-checks` checks the behaviour of a
specific instance: TLS and certificate hostnames, API responses, WebFinger,
NodeInfo, federation peers, and rate-limit headers.

Typical use cases:

- post-deploy gate before switching traffic to a new server,
- one-shot diagnosis when uptime monitoring is green but federation is broken,
- pre-flight check after a major version upgrade.

The tool is not a continuous monitor and does not replace a protocol-wide
conformance suite. It checks one running instance controlled by the operator.

## Status

**v0.2.4 — hardened Mastodon module (6 checks), with explicit WebFinger and NodeInfo discovery behavior.**

Planned next work:

- a documented process module contract and module kit,
- Nextcloud checks, credential-free by default with an explicit opt-in mode,
- hardened v1.0 for Mastodon and Nextcloud.

Matrix is not part of the current release scope.

## Checks (Mastodon)

| Name | What it verifies |
|---|---|
| `http_reachability_and_tls` | TCP connectivity and a TLS handshake with certificate-chain and hostname verification |
| `instance_api_v2` | `GET /api/v2/instance` returns 200 and non-empty string fields `domain/title/version`; a differing domain is a warning because split-domain configurations exist |
| `webfinger` | `/.well-known/webfinger?resource=acct:<host>@<host>` must return JRD with the instance actor's subject, whether the actor is named `mastodon.internal` (Mastodon 4.1.0+) or after the account domain; a separate `WEB_DOMAIN`/`LOCAL_DOMAIN` pair is accepted, the subject domain is not compared with the target host, and a 404/410 for that actor is a failure |
| `nodeinfo_2_0` | valid NodeInfo discovery with an exact NodeInfo 2.0 link and a valid NodeInfo 2.0 document |
| `federation_peers` | `GET /api/v1/instance/peers` returns an array of non-empty domain strings; a disabled endpoint is a warning |
| `rate_limit_headers` | `X-RateLimit-Limit` and `X-RateLimit-Remaining`; missing headers are a warning, HTTP errors are failures |

The TLS check uses the JDK SSL stack directly. It verifies the hostname before
accepting the handshake and closes sockets on both success and failure.
NodeInfo 2.0 is intentional in this release; NodeInfo 2.1 support requires a
separate compatibility decision. Discovery must return 200, contain a valid
links array, and include the exact NodeInfo 2.0 relation. The href must be an
absolute HTTPS URL on the target host. A direct `/nodeinfo/2.0` response is not
accepted without valid discovery. The document validator checks required fields,
field types, protocol/service enums, and non-negative usage counters.

The peers endpoint downloads the full response. Very large peer lists can make
this check slow or memory-heavy. A server that keeps streaming an endless body is
not size-capped and can exhaust the heap without producing a report; the request
timeout covers silent or slow responses, not an unbounded body that keeps arriving.

## Result semantics

- **PASS** — the check completed and the expected behaviour was present.
- **WARN** — a non-fatal operator choice or limitation was found, such as a
  restricted peers endpoint or stripped rate-limit headers. Warnings remain
  visible in console and JUnit output and do not change the successful exit code.
- **FAIL** — the target was unhealthy or returned an invalid response. Expected
  network and TLS failures, including an unreachable port, plain HTTP on a TLS
  port, an expired/untrusted certificate, or a hostname mismatch, are failures.
- **ERROR** — the tool could not complete the check because of an unexpected
  client-side or programming error.

## Usage

```sh
selfhosted-checks <instance-url> [--out <path>]
```

- `<instance-url>` — HTTPS root URL without a path, query, fragment, or user
  info, for example `https://mastodon.social`. Plain HTTP, non-root URLs, and
  credentials in the URL are rejected before any request is sent.
- `--out <path>` — write JUnit XML to a file instead of stdout. The option may
  appear before or after the URL.

Exit codes:

- `0` — all checks passed or produced only non-fatal warnings,
- `1` — one or more checks failed or errored,
- `2` — invalid arguments or a report output error.

Progress lines go to stderr. JUnit XML goes to stdout unless `--out` is set.

## Run with Docker / Podman

Build:

```sh
docker build -t selfhosted-checks:dev .
# or:
podman build -t selfhosted-checks:dev .
```

Run:

```sh
docker run --rm selfhosted-checks:dev https://mastodon.social
```

Capture the XML report locally:

```sh
docker run --rm selfhosted-checks:dev https://mastodon.social > results.xml
```

Or with `--out` and a bind mount:

```sh
docker run --rm -v "$PWD:/out" selfhosted-checks:dev \
  https://mastodon.social --out /out/results.xml
```

The container runs as UID 10001 / GID 10001. A bind-mounted directory must be
writable by that user. If host permissions do not allow it, use the stdout
redirection example above instead. See [`docs/oci-verification.md`](docs/oci-verification.md)
for the build and non-root runtime verification.

## Build and test locally

Requires JDK 17+.

```sh
./gradlew test shadowJar
java -jar build/libs/selfhosted-checks.jar https://mastodon.social
```

Run the application through Gradle:

```sh
./gradlew run --args="https://mastodon.social --out results.xml"
```

The test suite uses local fixtures and does not require internet access. HTTP
checks use Ktor `MockEngine` and the production JDK `HttpClient` against local
plain-HTTP and TLS servers. TLS tests create short-lived local certificate
authorities and cover TLS 1.2/1.3, certificate validation, malformed responses,
redirect loops and malformed redirect locations. Connection-failure tests require
a concrete reason rather than a null message.

## Example output

See [`example-output.xml`](example-output.xml), generated by a real run against
`https://mastodon.social`. Warnings are written as `WARN: …` in `system-out`;
failures and errors retain their standard JUnit elements.

## Project layout

```text
src/main/kotlin/selfhostedchecks/
├── Main.kt                 # CLI entry point and runner
├── Cli.kt                  # strict argument parsing and deterministic time format
├── Utf8Output.kt           # explicit UTF-8 stdout bytes
├── Check.kt                # Check interface and PASS/WARN/FAIL/ERROR results
├── HttpClientFactory.kt    # shared JDK HttpClient configuration (TLS 1.3)
├── JUnitXml.kt             # safe JUnit XML serializer
└── checks/
    ├── HttpReachabilityCheck.kt
    ├── InstanceApiCheck.kt
    ├── JsonFields.kt       # strict required-string extraction
    ├── NodeInfoCheck.kt
    ├── NodeInfoSchema.kt     # NodeInfo 2.0 fields, types, enums, and counters
    ├── PeersCheck.kt
    ├── RateLimitHeadersCheck.kt
    ├── TransportFailures.kt # shared target-failure classification
    └── WebfingerCheck.kt

src/test/kotlin/selfhostedchecks/
├── CheckResultTest.kt
├── CliArgumentsTest.kt
├── ConsoleTextTest.kt    # control-character sanitization for console output
├── JUnitXmlTest.kt
├── Utf8OutputTest.kt
└── checks/
    ├── CancellationPropagationTest.kt
    ├── ConnectionFailureTest.kt # refused connections report a reason
    ├── HttpReachabilityCheckTest.kt
    ├── InstanceApiCheckTest.kt
    ├── NodeInfoCheckTest.kt
    ├── PeersCheckTest.kt
    ├── RateLimitHeadersCheckTest.kt
    ├── TlsSupportTest.kt     # explicit TLS 1.2-only and TLS 1.3-only servers
    ├── TlsTestSupport.kt
    └── WebfingerCheckTest.kt
```

## Adding a check

Implement `selfhostedchecks.Check`, inject external clients through the
constructor, register the check in `Main.kt`, and add behavioural tests. Use
`Warn` only for non-fatal conditions, `Fail` for target problems, and `Error`
for unexpected tool failures.

## Differentiation

- **Uptime Kuma / blackbox exporter** — continuous HTTP availability monitoring;
  this project is a one-shot semantic health check and is complementary.
- **FediTest** — protocol-wide interoperability and conformance across
  implementations; this project checks the current health of one instance.
- **happyDomain** — domain management and checker plugins with an HTTP SDK;
  this project is a one-shot CI runner rather than a domain management service.
- **Matrix Connectivity Tester** — focused Matrix discovery, TLS, federation,
  and client checks; this release covers Mastodon rather than duplicating Matrix.
- **Nextcloud Security Scan** — an external security snapshot from public data;
  this project produces local CI reports and plans an explicit opt-in mode for
  checks that need credentials.
- **Linuxfabrik monitoring plugins** — a broad monitoring-plugin library for
  recurring monitoring; this project provides one-shot service-aware checks and
  an exit-code gate for deployment pipelines.
- **Goss** — generic YAML assertions for server resources; this project checks
  service semantics such as NodeInfo, WebFinger, instance APIs, and federation
  peers.
- **Service administration CLIs** — those require host access; this project
  treats the instance as an external black box.

## Stack

- Kotlin 2.1, JVM 17
- Ktor 3.0 client on JDK `HttpClient` (TLS 1.3), JDK `SSLSocket` for raw TLS
- kotlinx.serialization for JSON
- Gradle 8.10.2 wrapper, Kotlin DSL, Shadow plugin for the fat JAR
- Multi-stage Docker/OCI build, Alpine + Temurin JRE 17, non-root user
- JUnit 5, Ktor MockEngine, and Bouncy Castle for local TLS test certificates

## Distribution and hosting

GitHub hosts the repository and CI. The source and release artifacts remain
portable: the JAR runs without GitHub, and the repository can be mirrored to
GitLab, Codeberg, or a local forge. Planned CI examples cover GitHub Actions
and GitLab CI. No hosted service or GitHub account is needed to run the tool.

## Generative AI

V0.1 includes code, tests and documentation produced with Claude Opus 4.7 through Claude web and Claude Code. V0.2.0 includes code, tests and documentation produced with Claude Opus 5.5 through Claude Code. V0.2.1 through v0.2.4 include code, tests, documentation and release notes produced with AI assistance. Gemini `gemini-4-neon`, Claude Opus 5.5 and Claude Opus 5.6 also reviewed the repository and application drafts and identified defects and missing evidence.

The maintainer chose the scope, directed the work, reviewed the output, ran the tests and real-instance checks, and published the releases. He is responsible for all published changes. AI assistance and maintainer responsibility are disclosed separately.

The read-only rule applies from the start of any NLnet-funded work: AI may analyze and review only. Humans write code, tests, design and documentation. AI assistance is disclosed transparently in project and grant documentation as required.

Repository history corrections are recorded in [docs/repository-history.md](docs/repository-history.md).

## License

[AGPL-3.0-or-later](LICENSE). The fat JAR includes the project license and
third-party license texts under `META-INF/LICENSES/`.
