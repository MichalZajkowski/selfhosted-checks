# OCI verification — v0.2.4

Date: 2026-12-24.

Raw command output is stored in:

- [`oci-verification-build.log`](oci-verification-build.log) — `podman build -t localhost/selfhosted-checks:verify .`, including `./gradlew --no-daemon test shadowJar` and `BUILD SUCCESSFUL`.
- [`oci-verification-run.log`](oci-verification-run.log) — runtime identity, `selfhosted-checks --help`, and the result of a read-only run against `https://mastodon.social`.

Observed results:

- The image build completed the 185-test suite and `shadowJar` successfully.
- The runtime identity was `uid=10001(selfhosted) gid=10001(selfhosted) groups=10001(selfhosted)`.
- `selfhosted-checks --help` inside the image printed the CLI usage and exited successfully.
- A non-root run with `--read-only` against `https://mastodon.social` returned six PASS results and exit code 0.
- The image is local-only at `localhost/selfhosted-checks:verify`. No public image was pushed. Publishing the OCI image remains planned for task 16 in M3.
