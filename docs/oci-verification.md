# OCI verification — v0.2.2

Date: 2026-12-23.

Raw command output is stored in:

- [`oci-verification-build.log`](oci-verification-build.log) — full `podman build -t selfhosted-checks:dev .` output, including `./gradlew --no-daemon test shadowJar` and `BUILD SUCCESSFUL`.
- [`oci-verification-run.log`](oci-verification-run.log) — runtime identity and `selfhosted-checks --help` output.

Observed results:

- The image build completed the 115-test suite and `shadowJar` successfully.
- The runtime identity was `uid=10001(selfhosted) gid=10001(selfhosted) groups=10001(selfhosted)`.
- `selfhosted-checks --help` inside the image printed the CLI usage and exited successfully.
- The image is local-only at `localhost/selfhosted-checks:dev`. No public image was pushed. Publishing the OCI image remains planned for task 16 in M3.
