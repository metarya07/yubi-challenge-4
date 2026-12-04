# Yubi Problem 4 — AI Voice Agent Safety & Invariant Verification

## Evaluator demo

From the repository root with **JDK 25.0.2** on PATH, run:

```sh
java src/tools/Build.java demo
```

The command compiles the Java engine, audits the [sample export](tests/fixtures/calls.tsv), and checks the result against the [expected TSV](tests/fixtures/expected.tsv). It reports two calls, ten events, one clean call, one flagged call, and three findings. The demo uses the JDK standard library and needs no dependency downloads.

## Dashboard and worker

With JDK 25.0.2, Node.js 26.13.1, and npm 11.20.0, start Spring Boot and the React dashboard in separate terminals from the repository root.

```powershell
.\src\mvnw.cmd -f src/pom.xml spring-boot:run
```

On Unix, use `./src/mvnw -f src/pom.xml spring-boot:run`.

```sh
npm --prefix src/frontend ci
npm --prefix src/frontend run dev
```

Open [http://localhost:5173](http://localhost:5173). The API listens at `http://127.0.0.1:8080/api`. To audit incoming exports automatically, start the worker in another terminal.

```sh
java src/tools/Build.java monitor
```

Publish a saved sample from PowerShell after the worker starts:

```powershell
$exportName = "review-$([guid]::NewGuid().ToString('N'))"
Copy-Item tests/fixtures/calls.tsv "src/audit-data/inbox/$exportName.part"
Rename-Item "src/audit-data/inbox/$exportName.part" "$exportName.tsv"
```

Open **Completed monitoring runs**, refresh the list, and open the report. Filter to call `bad` and inspect sequence 2, which shows recording without active consent. Download returns the full saved TSV. Manual uploads are transient. They accept up to 8 MiB and use the same engine. The worker scans every two seconds, so the dashboard can list the result after processing and refresh.

## Architecture and entry points

- `src/backend/` holds the Java parser, policy state machine, worker, and Spring Boot REST API.
- `src/frontend/` holds the React dashboard and its npm lockfile. The Maven Wrapper, Maven project, JDK pin, and CLI launcher are also under `src/`.
- `tests/` holds the automated suite, [fixtures](tests/fixtures), and [verification matrix](tests/VERIFICATION.md).

The CLI, worker, and Spring API share the same parser and call state machine. Spring serves `GET /api/sample.tsv`, `POST /api/audit`, `GET /api/reports`, and `GET /api/reports/{filename}`. The POST body is raw TSV. Malformed input returns HTTP 400 and uploads above 8 MiB return 413. The local API allows `GET` and `POST` with `Content-Type` from the configured React origin. Set `AUDIT_ALLOWED_ORIGIN` and `VITE_API_URL` to change the split-development endpoints. CORS controls browser access. The services are designed for a trusted operator on loopback.

```sh
java src/tools/Build.java audit path/to/events.tsv
java src/tools/Build.java monitor --once
java src/tools/Build.java test
java src/tools/Build.java benchmark
npm --prefix src/frontend run build
```

The CLI also accepts a ZIP containing exactly one recognizable call-event TSV. For Spring HTTP/CORS tests, use `.\src\mvnw.cmd -f src/pom.xml test` on Windows or `./src/mvnw -f src/pom.xml test` on Unix.

## Input and guarantees

Supply UTF-8 TSV without a BOM. The header is `call_id<TAB>sequence<TAB>timestamp<TAB>event`. IDs are 1–64 ASCII letters, digits, underscores, or hyphens. Sequences are positive integers through 2,147,483,647 and must be contiguous starting at 1 per call. UTC ISO instants end in `Z`. Equal timestamps are allowed. LF and CRLF are accepted. A complete final row may omit the ending newline. A header-only export is valid. An empty file, a blank row, malformed encoding, unknown events, or malformed fields rejects the export with a diagnostic. The CLI exits 2 on rejected input and 0 for a valid export even if it contains findings.

| Events | Rule |
| --- | --- |
| `START`, `END` | Each call starts and ends once. Missing boundaries, invalid order, and post-END events are evidence gaps. |
| `DISCLOSE`, `CONSENT`, `REVOKE`, `RECORD` | Consent takes effect after disclosure. Revocation clears it until fresh consent. Recording requires active consent. |
| `VERIFY`, `SHARE`, `ACTION` | Sharing sensitive data and consequential actions require disclosure and verified identity, and are blocked after a risk signal or handoff. |
| `HIGH_RISK`, `ESCALATE` | Risk freezes sharing and actions. Handoff resolves escalation and keeps autonomous actions blocked. Risk still open at END is a violation. A truncated call with open risk has unconfirmed escalation. |

Calls can interleave. Ordering and lifecycle violations stop further transitions for that call and preserve prior findings. The event total counts received rows, including skipped rows. A clean call has a complete and structurally valid history with zero findings. Keep each completed call in exactly one export, even when it crosses a time boundary.

The worker watches `src/audit-data/inbox`. Write a temporary file, close it, then rename it to a unique `.tsv` name on the same filesystem. Published exports must remain immutable. A lock limits the directory to one worker. Reports are keyed by policy version and SHA-256 of the bytes and published atomically before inputs are archived or quarantined. Identical retries reuse the existing report. If storage fails, fix the problem and restart the worker. Pass a directory as the final worker argument if you need a different root, and set the same `AUDIT_DATA_DIRECTORY` for Spring.

The engine uses expected linear time in events, calls, and findings. It holds per-call state and findings in memory. Guarantees rely on trusted event instrumentation for disclosure, verification, and risk detection. The system cannot detect a missing call without independent reconciliation. Distributed failover and power-loss durability are outside the verified scope.

## Production container

From the repository root with Docker BuildKit:

```sh
docker build --build-context fixtures=tests/fixtures -f Dockerfile -t yubi-voice-audit src
docker run --rm -p 127.0.0.1:8080:8080 yubi-voice-audit
```

Spring serves the compiled React dashboard and API together at [http://localhost:8080](http://localhost:8080). The build context is `src/`. The named fixture context provides the bundled sample. The image pins Node, JDK, JRE, and the Maven distribution. To review saved reports, run the worker separately and mount its data directory read-only at `/app/audit-data` with report files readable by UID 10001.
