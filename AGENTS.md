# AGENTS.md

Guidance for AI coding agents working in this repository. This is the canonical
agent instruction file; `CLAUDE.md`, `GEMINI.md`, `.cursorrules`, and
`.github/copilot-instructions.md` all point here.

## What this is

Nikka-DB is a small key-value database, **Scala 3** rewrite of an original Rust
implementation. It speaks a compact binary TLV protocol over TCP and supports
strings, `u8` integers, deques, regex key lookups, transactions, a write-ahead
log, and periodic backups.

## Architecture

```
nikka.shared   wire protocol — ContentType, Action, Request, Response,
               typeclasses (Serializable/Deserializable/Conversion), Protocol codecs
nikka.server   NikkaDb (HashMap + TrieNode), Trie, Parser, NikkaBuilder,
               NikkaServer (NIO Selector loop), Processing (request handlers)
nikka.client   NikkaClient — blocking, typed request/response client
nikka.samples  runnable examples
```

Request flow: client encodes a `Request` → `Protocol.formPacket` prepends a
1-byte length → server's `Selector` loop reads frames, `ClientConn` decodes and
dispatches through `Processing`, replies with a length-prefixed `Response`.

## Build & test

```bash
sbt compile
sbt test                 # ScalaTest: ProtocolSpec, TrieSpec, E2ESpec (real TCP)
sbt scalafmtAll          # format (CI runs scalafmtCheckAll)
sbt "runMain nikka.samples.Samples"
sbt "runMain nikka.server.Main"
```

Requires JDK 17+ and sbt. Tests run serially and forked (`Test / fork := true`,
`parallelExecution := false`) because the e2e suite binds real sockets.

## Invariants — do not break these

The binary format must stay internally consistent: a backup/WAL written by one
process is read back by the next. Key rules, all mirrored from the Rust original:

- **Unsigned bytes.** Rust `u8` is modelled as Scala `Int` in `0..=255`. Always
  read wire bytes through `Bytes.u(b)` (`b & 0xff`) and write lengths via
  `Bytes.sizeByte(...)`, which rejects overflow. Never compare raw `Byte`s as if
  signed.
- **Opcodes are stable.** `Action` codes 1–13 and `ContentType` codes 0–5 are
  part of the wire format; do not renumber. Container `ContentType`s decode with
  an `NNone` placeholder inner type, then read the real inner type from the next
  byte (only `NDeque` and `KeyValue` write a nested type).
- **Trie sentinel.** `TrieNode.Sentinel` is the null char (`0.toChar`), matching
  Rust `'\0'`. It must never collide with a real key char — that is why it is
  null and not a space (keys legitimately contain spaces, e.g. tests use
  `"should be in wal"`).
- **Value equality matters.** Stored payloads are `Vector[Byte]`, not `Array`,
  so `Value` and the storage map compare structurally (relied on by round-trip
  tests and transaction snapshots).
- **WAL logging quirk.** A request is only appended to the WAL when the handler
  returns `Success` *and* the op is one of CREATE/DELETE/PUSH*/POP*. Because
  POP* return a `ContentResponse` (not `Success`), pops are effectively not
  logged. This is faithful to the original; preserve it unless deliberately
  changing behavior.
- **Deque element framing.** String deque elements are stored as
  `[len, ...bytes, len]` (length byte on both ends) so they can be popped from
  either end; int elements are single bytes. See `NikkaDb.popFirst/popLast` and
  `Processing.pushRequest`.

## Conventions

- Scala 3 significant-indentation syntax, `enum` for sums, given/using for the
  serialization typeclasses. Formatting is enforced by `.scalafmt.conf`
  (`maxColumn = 110`) — run `sbt scalafmtAll` before committing.
- Prefer small pure handlers in `Processing` that take an already-locked
  `NikkaDb`; locking lives in `ClientConn.processAction` (read lock for
  GET/REGEX, write lock for mutations).
- When you change the protocol or storage format, update `ProtocolSpec` and keep
  encoder/decoder pairs symmetric.
- Don't commit runtime artifacts (`*.nikka`, `backup.nikka`, `wal.nikka`) — they
  are git-ignored.

## Gotchas

- The transaction queue is **not** cleared on commit (`TEND`), only on
  `TERASE`/`TDISCARD` — faithful to the original. Start-a-second-transaction
  flows would re-run stale ops; tests never do this.
- `getPort` returns the actually-bound port; servers are usually bound to an
  ephemeral port (`port = 0`) in tests.
- The backup thread blocks on a `BlockingQueue` (`take()`), so it never
  busy-waits; it is a daemon thread and truncates the WAL after each snapshot.
