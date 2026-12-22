# OCI verification — v0.2.1

Date: 2026-12-22.

Commands run on the project Dockerfile:

```sh
podman build -t selfhosted-checks:dev .
podman run --rm --entrypoint id selfhosted-checks:dev
podman run --rm selfhosted-checks:dev --help
```

Observed results:

- Image build completed `./gradlew --no-daemon test shadowJar` successfully inside the build stage. The host test run and the image build both completed the 115-test suite with no failures.
- The runtime identity was `uid=10001(selfhosted) gid=10001(selfhosted) groups=10001(selfhosted)`.
- `selfhosted-checks --help` inside the image printed the CLI usage and exited successfully.
- The image is local-only at `localhost/selfhosted-checks:dev`. No public image was pushed.
