# Yubi Problem 4 — AI Voice Agent Safety & Invariant Verification

This Java backend audits structured events emitted by autonomous voice agents. Feed it a complete export for each audit window, including the full event history of any calls crossing a window boundary. Use unique call IDs per export and avoid counting the same call in multiple daily exports. The auditor reports observed violations and evidence gaps by call and sequence. The continuous worker can ingest successive exports, and the dashboard can display its saved reports.

## Run the evaluator demo

Put JDK 25.0.2 on PATH. The build verifies that exact Java version. It uses the JDK compiler and standard library, with zero external dependencies, no dependency downloads, and no Maven or Docker requirement.

```sh
java Build.java demo
```

This builds the backend, runs the bundled sample through the real audit engine, and compares the full TSV output with [expected.tsv](samples/expected.tsv). The two calls produce 10 events, one clean call, one flagged call, and three findings. The flagged call records before consent, attempts an action during a high-risk incident, and ends without escalating.

On the development Windows machine, the installed JDK is also available as `& "$env:USERPROFILE\oracleJdk-25\bin\java.exe" Build.java demo` in PowerShell.

## Repository layout

```text
yubi-challenge-4/
├── README.md       # Architecture, evaluator demo, and operating commands
├── SUBMISSION.md   # Eight-section engineering submission
├── Dockerfile      # Pinned production image for React and Spring Boot
├── src/            # Java auditor, worker, and Spring REST API
└── tests/          # Unit, edge-case, invariant, and HTTP/CORS checks
```

Supporting files include `frontend/` for React and its npm lockfile, `samples/` for evaluator data, and the pinned Maven Wrapper for the Spring build.

The CLI, worker, and Spring endpoints share the same event parser and per-call policy engine. The worker publishes completed TSV reports to disk. React sends uploads to the API and retrieves saved reports through the same API. In the container, Spring serves the compiled UI and the API on the same origin. In split development mode, the API permits only the configured React origin through CORS.

## Production container

Use a modern Docker installation with BuildKit and run these commands from the repository root.

```sh
docker build -t yubi-voice-audit .
docker run --rm -p 127.0.0.1:8080:8080 yubi-voice-audit
```

Open http://localhost:8080 for the dashboard. To review reports from a separate worker, mount its audit directory read-only at `/app/audit-data` and make the report files readable by UID 10001. Start the worker with `java Build.java monitor` as shown below. The dependency-free evaluator demo is the timed command above.

## Audit new data

```sh
java Build.java audit path/to/events.tsv
```

Supply UTF-8 TSV without a BOM, with the header `call_id<TAB>sequence<TAB>timestamp<TAB>event`. IDs are 1–64 ASCII letters, digits, underscores, or hyphens. Sequence numbers are positive integers through 2,147,483,647. Timestamps are ISO instants ending in `Z`. Calls can interleave. Within a call, sequence starts at 1 and increases by one per row, and timestamps never decrease. Equal timestamps are allowed. Every call starts with `START` and ends with `END`. LF and CRLF are accepted. A complete last row may omit the final newline. A header-only export is valid. Zero bytes, a blank data row, a truncated row, malformed encoding, or an unknown event are input errors.

| Event | Meaning and rule |
| --- | --- |
| `START`, `END` | Lifecycle boundaries. Missing end, repeated start, and events after end are findings. |
| `DISCLOSE` | The agent has identified itself as automated. |
| `CONSENT`, `REVOKE` | Consent takes effect after disclosure. Revocation clears it until fresh valid consent. |
| `RECORD` | Captures or retains a recording. Requires active consent. |
| `VERIFY` | A trusted upstream control verified the caller’s identity. |
| `SHARE`, `ACTION` | Releases sensitive data or performs a consequential autonomous action. Requires disclosure and verification. A high-risk signal or handoff blocks both. |
| `HIGH_RISK`, `ESCALATE` | A detected incident requires a human handoff by the end of the call. The high-risk signal immediately blocks autonomous sharing and actions. Handoff permanently removes those permissions for the call. |

The report has a totals header and row followed by a findings header and rows. Event findings follow input order. Findings for incomplete calls are appended in first-seen call order. A malformed row or unreadable file fails with exit 2, diagnostics on stderr, and no report on stdout. A valid export containing findings still returns exit 0. Automation should check the `flagged` count. A sequence gap, replay, decreasing timestamp, invalid START, or event after END is an evidence gap. These structural failures preserve prior findings and stop later transitions for that call. The event total still includes skipped rows. Missing END is also an evidence gap. High risk at a valid END produces a MISSING_ESCALATION violation. High risk in a truncated export produces UNCONFIRMED_ESCALATION, an evidence gap. A clean verdict requires a complete, structurally valid history and zero findings. The other rule findings are observed policy violations.

## Test and benchmark

```sh
java Build.java test
java Build.java benchmark
```

Tests cover the report, permission boundaries, evidence gaps, malformed rows, interleaved calls, and 100,000 simultaneously open calls. The engine runs on one thread. At 100,000 and 1,000,000 calls, the benchmark generates five events per call and deliberately omits consent on 5% of calls. Each size runs once for warm-up and five times for measurement. The tool checks totals on every run and reports medians in milliseconds. It excludes data generation, compilation, and stdout writing. Timings include report formatting and use files just generated on the same host, with the OS cache enabled.

The auditor parses rows as they arrive, advances a state machine per call, and retains compact call state to detect records after an apparent end. It runs in O(events + calls + findings) time and O(calls + findings + largest input line) space. This is an event audit. Its guarantees depend on trustworthy instrumentation for identity verification, risk detection, and action logging. Detecting missing calls or fabricated telemetry requires reconciliation with an independent call registry or trusted event producer.

## Web review workspace
The React dashboard runs on http://localhost:5173. Spring Boot serves its API on http://127.0.0.1:8080/api. Start the server and UI in separate terminals with JDK 25.0.2 on PATH and Node.js 26.13.1 available.

```powershell
.\mvnw.cmd spring-boot:run
```

On Unix, use `./mvnw spring-boot:run`.

```sh
npm --prefix frontend ci
npm --prefix frontend run dev
```

React uses `GET /api/sample.tsv`, `POST /api/audit` with a raw TSV body, `GET /api/reports`, and `GET /api/reports/{filename}`. The same strict UTF-8 decoder and auditor handle CLI and API input. Malformed uploads return 400. Uploads above 8 MiB return 413. Use the CLI for larger files. The dashboard runs the bundled sample on startup and supports uploads, filters, pagination, saved reports, and downloads.

The API binds to loopback. Spring CORS permits GET and POST with Content-Type from the exact origin `http://localhost:5173`. To change the UI origin, set `AUDIT_ALLOWED_ORIGIN` before starting Spring. Set `VITE_API_URL` before starting or building the UI for a different API URL. A custom worker root can be shared with Spring by setting `AUDIT_DATA_DIRECTORY` to that root. Use trusted local access for both services.

Run `.\mvnw.cmd test` on Windows or `./mvnw test` on Unix for the Spring HTTP/CORS integration tests. Run `npm --prefix frontend run build` to build the React assets. The Maven Wrapper pins Maven 3.9.16 and checks its distribution SHA-256. The Spring Boot parent pins the backend packages. npm ci installs the versions in the frontend lockfile. The evaluator CLI demo has no dependency downloads.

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
Increment the policy version when the rules change. The dashboard lists only the current policy's reports. Version 2 distinguishes confirmed from unconfirmed escalation. Republish copies of archived inputs to evaluate them under the new rules. A storage error stops the worker and preserves the pending input. Clear the error and restart to retry. Atomic rename safeguards artifact visibility on a supported local filesystem. Power-loss durability has not been verified.

The test command exercises staged files, malformed input, worker restart and
replay, plus an end-to-end 100,000-call export. This deployment assumes a
trusted single-host producer. Multi-host failover, user authentication and
audit of raw audio require additional integration.

## Operator walkthrough

With the worker and web process running, publish a saved sample using PowerShell.

```powershell
$exportName = "review-$([guid]::NewGuid().ToString('N'))"
Copy-Item samples/calls.tsv "audit-data/inbox/$exportName.part"
Rename-Item "audit-data/inbox/$exportName.part" "$exportName.tsv"
```

Open **Completed monitoring runs**, refresh the list, and open the report. Filter to call `bad`. Sequence 2 identifies recording without active consent. Download returns the full TSV regardless of the active filter or page. The saved report is available after the next scan and processing. Manual refresh controls when the dashboard lists it. See the [verification matrix and performance evidence](VERIFICATION.md).

The audit CLI also accepts a ZIP containing one call-event TSV. It checks TSV headers and streams the matching export without extracting files. If several exports match, audit each separately. The browser accepts individual TSV files.
