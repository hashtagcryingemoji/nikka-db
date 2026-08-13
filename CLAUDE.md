# CLAUDE.md

Guidance for Claude Code working in this repository.

**Read [`AGENTS.md`](AGENTS.md) for the full guide** — architecture, protocol
invariants, conventions, and gotchas. The essentials:

## Project

Nikka-DB — a small key-value database in **Scala 3** (rewrite of a Rust
original). Binary TLV protocol over TCP; strings, `u8` ints, deques, regex key
lookups, transactions, WAL + backups. Packages: `nikka.shared` (protocol),
`nikka.server` (db/trie/server), `nikka.client`, `nikka.samples`.

## Commands

```bash
sbt compile
sbt test          # ProtocolSpec, TrieSpec, E2ESpec (real TCP, run serially/forked)
sbt scalafmtAll   # format; CI runs scalafmtCheckAll — always format before committing
sbt "runMain nikka.samples.Samples"
```

## Must-not-break invariants

- Wire bytes are unsigned: read via `Bytes.u(b)`, write lengths via `Bytes.sizeByte`.
- `Action` (1–13) and `ContentType` (0–5) opcodes are the wire format — never renumber.
- `TrieNode.Sentinel` is the null char (`0.toChar`); it must not collide with key chars.
- Value payloads are `Vector[Byte]` for structural equality — keep it that way.
- Encoder/decoder pairs stay symmetric; update `ProtocolSpec` when the format changes.
- WAL only logs ops that return `Success` (so POP* aren't logged) — faithful to the original.

## Style

Scala 3 significant-indentation, `enum` for sums, given/using for serialization
typeclasses, `maxColumn = 110`. Keep request handlers in `Processing` pure over
an already-locked `NikkaDb`; do locking in `ClientConn.processAction`.
