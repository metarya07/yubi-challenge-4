# Submission Header: Problem 4 — AI Voice Agent Safety & Invariant Verification

Candidate Name: Metarya Jain

Institution & Roll Identifier: VIT Bhopal | 23BCE11622

GitHub Repository Link: https://github.com/metarya07/yubi-challenge-4

Target Commit Hash: Use the exact SHA in the submission handoff. Embedding a commit's own SHA in its tracked contents changes that SHA.

## 1. Problem Definition

Audit 100,000 autonomous calls per day for consent, disclosure, sensitive activity, human handoff, and incomplete evidence. Each finding points to a call ID, event sequence, and violated rule.

## 2. Solution Approach with usecase

A compliance operator exports call events for a daily window, runs the audit, and investigates the flagged calls using their sequence numbers. The operator can rerun an export and compare the full reports. A structured event contract makes checks reproducible and lets the report omit transcripts and customer details.

## 3. User Interface Design wherever applicable

The browser workspace runs the same auditor on sample or uploaded events, filters findings by call and rule, and exports the full report. The Java CLI accepts a UTF-8 TSV export and emits a TSV summary followed by findings. Invalid rows produce a line-numbered error and a nonzero exit code. Successful runs expose flagged counts for automation. The demo compares the real audit output with a checked-in expected report.

## 4. System Architecture & Technical Approach

Buffered parsing feeds a single-threaded, per-call state machine. A linked hash map provides expected constant-time lookup for interleaved call IDs and deterministic ordering for final checks. The execution path uses the JDK 25.0.2 compiler and standard library. Runtime grows with rows, calls, and findings.

## 5. Invariants, Concurrency & Edge Conditions

Recording requires consent granted after disclosure and still active. Sharing and consequential actions require disclosure and verified identity, and both are blocked from the moment high risk is detected. An unresolved high-risk signal at end is a finding. Missing starts or ends, repeated sequence numbers, gaps, backwards timestamps, and post-end events prevent a clean verdict. Tests cover cross-call isolation and 100,000 interleaved calls. A single writer owns all state.

## 6. Empirical Benchmarks & Performance Metrics

Windows 11 build 26340, Ryzen 9 7940HS, 16 logical processors, approximately 15.2 GiB visible RAM, Oracle JDK 25.0.2, and 512 MiB maximum Java heap. Each call supplied five synthetic events. Five percent omitted consent. With one warm-up and five measured trials per size, median audit-plus-format time was 389.5 ms for 100,000 calls and 3,941.9 ms for one million. The runs produced 5,000 and 50,000 findings. Generated inputs were read with OS caching enabled. Timings exclude generation, compilation, and stdout writing.

## 7. Trade-Off Analysis & Scalability Limits

Reading and parsing dominated at 342.7 ms and 3,468.9 ms respectively. Optimize timestamp parsing and allocation first. Retaining ended call state detects late events but bounds scale by heap capacity. Larger windows could partition by call ID and use an ordered merge for repeatable reports. The policy relies on trusted telemetry and upstream risk detection.

## 8. AI Assistance Audit Log (Mandatory)

OpenAI Codex assisted with implementation, tests, and documentation. Its first build launcher declared a variable named `java`, shadowing the `java` package in `java.util.List.of`. The source launcher failed at compilation. Renaming it to `javaExecutable` resolved the name collision. The demo then matched the expected TSV byte for byte after line-ending normalization, and all 28 checks passed.

The continuous worker polls immutable completed exports, publishes policy-versioned reports by atomic rename, and quarantines malformed inputs. Content hashes make byte-identical replays idempotent after restart. Operators review saved reports in the dashboard. Calls must be complete within one export.
