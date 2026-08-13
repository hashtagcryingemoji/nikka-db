# GitHub Copilot instructions

Nikka-DB is a small **Scala 3** key-value database (rewrite of a Rust original):
binary TLV protocol over TCP, with strings, `u8` ints, deques, regex key
lookups, transactions, a write-ahead log, and periodic backups.

**See [`AGENTS.md`](../AGENTS.md) for the full guide.** Essentials:

- Packages: `nikka.shared` (protocol), `nikka.server` (db/trie/server),
  `nikka.client`, `nikka.samples`.
- Build/test: `sbt compile`, `sbt test`, `sbt scalafmtAll` (format before
  committing — CI runs `scalafmtCheckAll`). Tests run serially and forked.
- Style: Scala 3 significant indentation, `enum` for sums, given/using for the
  serialization typeclasses, `maxColumn = 110`.
- Do not break the binary format: unsigned bytes through `Bytes.u` /
  `Bytes.sizeByte`; stable `Action` (1–13) and `ContentType` (0–5) opcodes; the
  trie sentinel is the null char; value payloads are `Vector[Byte]` for
  structural equality. Keep encoder/decoder pairs symmetric and update
  `ProtocolSpec` when the format changes.
