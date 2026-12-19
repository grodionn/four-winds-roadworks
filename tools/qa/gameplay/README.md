# Dedicated-server gameplay checks

This test builds a small companion mod with JDK 21 and runs a local NeoForge 1.21.1 server twice. Run it from the repository root with Python 3.11 or newer. Point it at one installed server with an accepted EULA and the packaged game JAR under test.

```sh
python tools/qa/gameplay/run.py --server path/to/server-neo-1.21.1 --jar path/to/roadworks.jar --jdk path/to/jdk-21 --work path/to/fresh-directory
```

Use a new directory on each run. The runner copies only the libraries and EULA from the server. It creates a disposable world on seed `38473917`, binds to loopback, disables RCON and uses a 3 GiB maximum heap. Keep the companion JAR in this disposable profile. For the pre-optimization 0.7.1 control only, add `--baseline` to allow the older build to omit the wet-only query.

- A stand-in player ticks through the shipped movement mixin on generated terrain and on dirt. The test checks entry after eight ticks, the twenty-tick grace period, a saddled horse, Wayfarer, settings changes and a rammer-built track. It toggles both speed and travel advancements off and back on after 29 ticks on dirt. Any residual boost is a finding.
- The test uses real signpost and rammer items. It checks sign text and rotation, paving consumption and wear. It pays a trader offer directly and waits for road pixels on the locked map. It compares the saved map, treads, signpost and paving after restart and requests shutdown while a second map is being painted.
- Water and full-height lookups run in both orders and concurrently against a separate full estimate. The test records loaded chunk events and measures the interval from the first pre-tick listener through the tested action in the last post-tick listener. This includes the test work and excludes the server's wait between ticks.

Exit code 0 means both runs completed cleanly. Code 1 reports a failed assertion, server error log or gameplay finding. Code 2 means the run could not complete. Read `report.json` and both logs. The two tick CSV files contain durations in nanoseconds. The report gives p95 and p99 in milliseconds. Treat concurrent machine load and the short scenarios as limitations of the timings. No client rendering, network latency or full trader screen interaction is measured.
