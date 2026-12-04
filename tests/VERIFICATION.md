# Verification matrix

Run `java src/tools/Build.java test` for the engine and worker and `./src/mvnw -f src/pom.xml test` (Windows: `.\src\mvnw.cmd -f src/pom.xml test`) for the Spring HTTP/CORS checks. Browser checks used Edge with Playwright CLI 0.1.25. Expectations come from the contract, golden TSV, or independent prefix oracle.

| Condition | Expected result | Executed check | Observed |
| --- | --- | --- | --- |
| Empty file, BOM, wrong header | Reject | ContractTest, AuditTest | Passed |
| Header only, LF, CRLF, complete last row without newline | Accept. Header alone returns zero calls. | ContractTest, WebTest | Passed |
| Missing or extra columns, blank rows, truncated event token | Reject with line number | ContractTest, AuditTest | Passed |
| Invalid UTF-8 | Reject, quarantine worker input, return HTTP 400 | ContractTest, MonitorTest, WebTest | Passed |
| Bad or non-Z timestamp, zero/negative/overflow sequence | Reject. Maximum positive integer is valid as a token. | AuditTest | Passed |
| 64/65-character ID, space in ID, unknown event | Accept only the 64-character valid ID | ContractTest, AuditTest | Passed |
| Consent before disclosure, recording before consent, revoke then record, revoke then renew | Flag premature consent and unauthorized recording. Renewed consent restores eligibility. | Golden fixture, AuditTest, ContractTest | Passed |
| Sharing without verification or disclosure, action during high risk | Flag missing permission or active freeze | AuditTest, ContractTest | Passed |
| Handoff just before END, repeated high risk, risk at END, risk at cutoff | Accept completed handoff. Flag missed escalation at END and unconfirmed escalation for incomplete calls. | AuditTest, ContractTest | Passed |
| Missing or repeated START, missing END, events after END | Flag evidence gaps. Stop interpreting invalid sequences. | AuditTest, ContractTest | Passed |
| Duplicate/equal, skipped or reversed sequences; equal/decreasing timestamps | Reject invalid ordering per call. Accept equal timestamps. | AuditTest, ContractTest | Passed |
| Interleaving, broken call beside healthy call, split exports | Isolate permissions. Broken and split histories never count as clean. | AuditTest, ContractTest | Passed |
| 512 generated valid-lifecycle traces | Exact findings and counts match an independent prefix-based oracle | ContractTest, seeds 2026120400–2026120911 | Passed |
| Staged .part beside valid and malformed .tsv files | Ignore stage, quarantine malformed, publish valid | MonitorTest | Passed |
| Same bytes under new name, changed bytes under old name, restart | Reuse original report with identical bytes and modification time. Audit changed bytes. | MonitorTest and two separate worker process runs | Passed |
| Competing worker | Second process exits with a lock diagnostic | MonitorTest | Passed |
| Storage failure before and after report publication | Source survives both collisions. Restart preserves published bytes and retires input after repair. | MonitorTest, simulated with directories at report/archive destinations | Passed |
| HTTP sample, empty results, error recovery | Exact golden or empty TSV, HTTP 400 on invalid encoding, then success for valid input | WebTest | Passed |
| Saved list, missing reports, downloads, unsupported methods | Exact ID/bytes, 404 for missing, 405 with Allow | WebTest | Passed |
| Valid uploads of 8 MiB − 1, 8 MiB, 8 MiB + 1 | 200 with exact totals through the limit and 413 above | WebTest | Passed |
| Browser sample, file upload, malformed upload, filters, pagination | Three sample findings. Line 2 diagnostic. Valid upload recovers, pages 50/5, filters by rule/call. | Edge via Playwright | Passed |
| Live worker, saved report and download | 55 calls and 55 findings. Browser locates review-54 at sequence 2 and downloads identical bytes. | Atomic inbox rename, HTTP polling, Edge, SHA-256 comparison | Passed |
| 100,000 simultaneously active calls | 200,100 events, 99,900 clean, 100 findings | AuditTest | Passed |
| Clean and violation-heavy single calls of 100,000 events | Clean call or 99,998 findings at sequences 2–99,999 | ContractTest | Passed |
| Normal and 10× mostly clean traffic | 500,000/5,000,000 events, 95,000/950,000 clean calls, 5,000/50,000 findings | Benchmark | Passed within 512 MiB heap |

## Performance

Windows 11 build 26340, Ryzen 9 7940HS, 16 logical CPUs, approximately 15.2 GiB visible RAM, Oracle JDK 25.0.2, 128 MiB initial heap, and 512 MiB maximum heap. Each synthetic call had five events. Five percent lacked consent. One warm-up and five measured runs per size used generated files with OS caching enabled. Time includes input read, parse, audit, and report formatting. Input generation, compilation, polling, and stdout are outside this timing.

| Calls | Median total | Approx. calls/s | Median read/parse | Median audit | Median format |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 100,000 | 467.5 ms | 213,904 | 426.0 ms | 50.8 ms | 1.1 ms |
| 1,000,000 | 4,525.6 ms | 220,965 | 4,112.1 ms | 408.9 ms | 2.3 ms |

Stages have independent medians. Read and parse dominated at 10×. The separate 55-call live check took 1.979 s from atomic inbox rename to HTTP availability, including worker and observer polling. The operator refreshes the saved-report list. The automated worker test prints the duration of an immediate 100,000-call scan and durable publication. Tests exercised the web upload limit. They did not exhaust heap at measured sizes or simulate power loss.

## React and Spring Boot migration

The Spring integration test ran 14 HTTP contract checks and three CORS checks. It verified preflight and an approved cross-origin request for http://localhost:5173 and HTTP 403 without an allow-origin header for an unlisted origin. An Edge run at the React origin verified the sample, malformed-input recovery, upload, filtering, pagination, saved worker report, and a byte-identical download through the Spring API. The engine benchmarks above measure the shared auditor rather than React or Spring request latency.
