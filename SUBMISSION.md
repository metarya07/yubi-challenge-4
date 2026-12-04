# Submission Header: Problem 4 — AI Voice Agent Safety & Invariant Verification

Candidate Name: Metarya Jain

Institution & Roll Identifier: VIT Bhopal | 23BCE11622

GitHub Repository Link: https://github.com/metarya07/yubi-challenge-4

Target Commit Hash: Use the exact SHA in the submission handoff. Embedding a commit's own SHA in its tracked contents changes that SHA.

## 1. Problem Definition

Audit 100,000 autonomous calls per day for consent, disclosure, sensitive activity, human handoff, and incomplete evidence. Each finding points to a call ID, event sequence, and violated rule.

## 2. Solution Approach with usecase

A compliance operator atomically publishes an immutable export containing complete calls. The worker detects it and saves a policy-versioned report keyed by SHA-256. The operator refreshes the dashboard, opens the report, locates findings by call and sequence, and downloads the TSV. Identical content reuses the saved report after restart.

## 3. User Interface Design wherever applicable

The React workspace calls a loopback Spring Boot API to run samples, audit TSV uploads, filter findings, and download complete reports. CORS allows the configured React origin. The Java CLI accepts a UTF-8 TSV export and emits a TSV summary followed by findings. Invalid rows produce a line-numbered error and a nonzero exit code. Successful runs expose flagged counts for automation. The demo compares the real audit output with a checked-in expected report.

## 4. System Architecture & Technical Approach

Buffered parsing feeds a single-threaded, per-call state machine. A linked hash map provides expected constant-time lookup for interleaved call IDs and deterministic ordering for final checks. The shared auditor and worker use the JDK 25.0.2 standard library. Spring exposes the same engine without changing the dependency-free evaluator command. Runtime grows with rows, calls, and findings.

## 5. Invariants, Concurrency & Edge Conditions

Recording requires consent granted after disclosure and still active. Sharing and consequential actions require disclosure and verified identity, and both are blocked from the moment high risk is detected. An unresolved high-risk signal at end is a finding. Missing starts or ends, repeated sequence numbers, gaps, backwards timestamps, and post-end events prevent a clean verdict. Invalid order stops later interpretation of that call. Incomplete calls retain evidence gaps, including unconfirmed escalation when applicable. Clean verdicts require complete histories. Tests cover competing workers, simulated storage failures, 512 independently modeled traces, and 100,000 interleaved calls.

## 6. Empirical Benchmarks & Performance Metrics

Windows 11 build 26340, Ryzen 9 7940HS, 16 logical processors, approximately 15.2 GiB visible RAM, Oracle JDK 25.0.2, and 512 MiB maximum Java heap. Each call supplied five synthetic events. Five percent omitted consent. With one warm-up and five measured trials per size, median audit-plus-format time was 467.5 ms for 100,000 calls and 4,525.6 ms for one million, about 214,000 and 221,000 calls/s. The runs produced 5,000 and 50,000 findings. Generated inputs were read with OS caching enabled. Timings exclude generation, compilation, and stdout writing. A separate 55-call live export took 1.979 s from inbox publish to HTTP availability, including polling.

## 7. Trade-Off Analysis & Scalability Limits

Reading and parsing dominated at 426.0 ms and 4,112.1 ms respectively. Optimize timestamp parsing and allocation first. Retaining ended call state detects late events but bounds scale by heap capacity. Larger windows could partition by call ID and use an ordered merge for repeatable reports. The policy relies on trusted telemetry and upstream risk detection.

## 8. AI Assistance Audit Log (Mandatory)

OpenAI Codex assisted with implementation, tests, and documentation. Its first build launcher declared a variable named `java`, shadowing the `java` package in `java.util.List.of`. The source launcher failed at compilation. Renaming it to `javaExecutable` resolved the name collision. The demo then matched the expected TSV byte for byte after line-ending normalization, and core checks passed. The earlier worker also treated an occupied archive path as a completed artifact. A simulated directory collision exposed the risk of retiring the only input. The fix requires a regular artifact file. A regression verifies that the input survives the collision and a restarted worker retires it after repair.

The continuous worker polls immutable completed exports, publishes policy-versioned reports by atomic rename, and quarantines malformed inputs. Content hashes make byte-identical replays idempotent after restart. Operators review saved reports in the dashboard. Calls must be complete within one export. During final reorganization, an incomplete Maven workingDirectory element caused a POM parse error. Restoring the complete element let Maven discover fixtures and pass the HTTP and CORS suite. A hosted Docker test then rejected the Maven ZIP from the remote ADD instruction because its checksum differed. The container now copies Maven from a digest-pinned official image.
