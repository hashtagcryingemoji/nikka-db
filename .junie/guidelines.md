# Project guidelines (JetBrains Junie)

Nikka-DB is a small **Scala 3** key-value database (rewrite of a Rust original):
binary TLV protocol over TCP with strings, `u8` ints, deques, regex key lookups,
transactions, WAL + backups.

**The canonical, detailed agent guide is [`../AGENTS.md`](../AGENTS.md).** Read it
first. Quick reference:

- Packages: `nikka.shared` (protocol), `nikka.server` (db/trie/server),
  `nikka.client`, `nikka.samples`.
- Build/test: `sbt compile`, `sbt test` (serial + forked), `sbt scalafmtAll`
  (format before committing; CI runs `scalafmtCheckAll`).
- Style: Scala 3 significant indentation, `enum` for sums, given/using for the
  serialization typeclasses, `maxColumn = 110`.
- Never break the binary format: unsigned bytes via `Bytes.u`/`Bytes.sizeByte`;
  stable `Action` (1–13) and `ContentType` (0–5) opcodes; null trie sentinel;
  `Vector[Byte]` value payloads; symmetric encoder/decoder pairs; update
  `ProtocolSpec` on format changes.
