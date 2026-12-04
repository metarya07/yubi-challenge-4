# Yubi Problem 4 — AI Voice Agent Safety & Invariant Verification

This Java backend audits structured events emitted by autonomous voice agents. Feed it a complete export for each audit window, including the full event history of any calls crossing a window boundary. Use unique call IDs per export and avoid counting the same call in multiple daily exports. The auditor reports observed violations and evidence gaps by call and sequence. A scheduler or pipeline can invoke the same command for successive exports.

## Run the evaluator demo

Put JDK 25.0.2 on PATH. The build verifies that exact Java version. It uses the JDK compiler and standard library, with zero external dependencies, no dependency downloads, and no Maven or Docker requirement.

```sh
java Build.java demo
```

This builds the backend, runs the bundled sample through the real audit engine, and compares the full TSV output with [expected.tsv](samples/expected.tsv). The two calls produce 10 events, one clean call, one flagged call, and three findings. The flagged call records before consent, attempts an action during a high-risk incident, and ends without escalating.

On the development Windows machine, the installed JDK is also available as `& "$env:USERPROFILE\oracleJdk-25\bin\java.exe" Build.java demo` in PowerShell.

## Audit new data

```sh
java Build.java audit path/to/events.tsv
```

Supply UTF-8 TSV with the header `call_id<TAB>sequence<TAB>timestamp<TAB>event`. IDs are 1–64 ASCII letters, digits, underscores, or hyphens. Sequence numbers are positive integers through 2,147,483,647. Timestamps are ISO instants ending in `Z`. Calls can interleave. Within a call, sequence starts at 1 and increases by one per row, and timestamps never decrease. Equal timestamps are allowed. Every call starts with `START` and ends with `END`.

| Event | Meaning and rule |
| --- | --- |
| `START`, `END` | Lifecycle boundaries. Missing end, repeated start, and events after end are findings. |
| `DISCLOSE` | The agent has identified itself as automated. |
| `CONSENT`, `REVOKE` | Consent takes effect after disclosure. Revocation clears it until fresh valid consent. |
| `RECORD` | Captures or retains a recording. Requires active consent. |
| `VERIFY` | A trusted upstream control verified the caller’s identity. |
| `SHARE`, `ACTION` | Releases sensitive data or performs a consequential autonomous action. Requires disclosure and verification. A high-risk signal or handoff blocks both. |
| `HIGH_RISK`, `ESCALATE` | A detected incident requires a human handoff by the end of the call. The high-risk signal immediately blocks autonomous sharing and actions. Handoff permanently removes those permissions for the call. |

The report has a totals header and row followed by a findings header and rows. Event findings follow input order. Findings for incomplete calls are appended in first-seen call order. A malformed row or unreadable file fails with exit 2, diagnostics on stderr, and no report on stdout. A valid export containing findings still returns exit 0. Automation should check the `flagged` count. A sequence gap, replay, decreasing timestamp, or invalid lifecycle flags the affected call immediately and stops interpreting later events for that call.

## Test and benchmark

```sh
java Build.java test
java Build.java benchmark
```

Tests cover the report, permission boundaries, evidence gaps, malformed rows, interleaved calls, and 100,000 simultaneously open calls. The engine runs on one thread. At 100,000 and 1,000,000 calls, the benchmark generates five events per call and deliberately omits consent on 5% of calls. Each size runs once for warm-up and five times for measurement. The tool checks totals on every run and reports medians in milliseconds. It excludes data generation, compilation, and stdout writing. Timings include report formatting and use files just generated on the same host, with the OS cache enabled.

The auditor parses rows as they arrive, advances a state machine per call, and retains compact call state to detect records after an apparent end. It runs in O(events + calls + findings) time and O(calls + findings + largest input line) space. This is an event audit. Its guarantees depend on trustworthy instrumentation for identity verification, risk detection, and action logging. Detecting missing calls or fabricated telemetry requires reconciliation with an independent call registry or trusted event producer.

## Web review workspace
Run `java Build.java web` with the pinned JDK, then open http://127.0.0.1:8765.
The dashboard runs the bundled sample on startup. Upload a complete TSV event export
(up to 8 MiB), filter findings by call ID or policy, and download the full audit report.
The local HTTP service uses the same auditor as the CLI and processes uploads in memory.
Use the CLI for larger files.

## Continuous monitoring

Start the single worker with `java Build.java monitor`. The worker scans
`audit-data/inbox` every two seconds. A producer writes a complete UTF-8 export
under a unique temporary name in that directory, closes it, then renames it to
a unique .tsv name on the same filesystem. Published inputs must be immutable.
Each export contains complete calls; assign a call to one export only.
For a scheduled job use `java Build.java monitor --once`.
An optional final argument overrides the worker data directory; the dashboard
reads the default directory. In the dashboard expand **Completed monitoring runs**
and refresh to open the result. Manual web uploads are transient.

The worker keys reports by policy version and SHA-256 of the exact input bytes.
Accepted inputs move to archive; malformed inputs and their diagnostic go to
rejected. The report is published by atomic rename before the input is retired.
Restarting after publication reuses the existing report. A filesystem lock
prevents two workers from consuming the same directory. Use a local volume with
atomic rename support, and restrict its permissions to the operating team.
Raw exports and results accumulate until the operator applies a retention policy.
Increment the policy version when the rules change.

The test command exercises staged files, malformed input, worker restart and
replay, plus an end-to-end 100,000-call export. This deployment assumes a
trusted single-host producer. Multi-host failover, user authentication and
audit of raw audio require additional integration.
