# Project instructions

Before changing game code, use the [test guide](docs/testing.md) to identify the affected versions, the behavior to preserve and a case that could break it. Add or extend a regression check for a fix, or record a reproducible in-game check when automation is impractical.

For changes to startup, recurring work, queues or caches, capture a baseline first. Measure the affected phases on the same device and check that the work produced the same result. Report slower phases, failed attempts and untested cases. A quick server check or a single run cannot establish a speedup.

After every patch, follow the [README check](CONTRIBUTING.md#checking-the-readmes).
