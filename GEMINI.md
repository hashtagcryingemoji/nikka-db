# GEMINI.md

Guidance for the Gemini CLI in this repository.

Nikka-DB is a small **Scala 3** key-value database (rewrite of a Rust original)
with a binary TLV-over-TCP protocol: strings, `u8` ints, deques, regex key
lookups, transactions, WAL + backups.

**The canonical, detailed guide is [`AGENTS.md`](AGENTS.md) — read it first.**

Quick reference:

```bash
sbt compile
sbt test          # ProtocolSpec, TrieSpec, E2ESpec (real TCP; serial + forked)
sbt scalafmtAll   # format before committing (CI runs scalafmtCheckAll)
```

Packages: `nikka.shared` (protocol), `nikka.server` (db/trie/server),
`nikka.client`, `nikka.samples`.

Do not break the binary format: unsigned bytes via `Bytes.u`/`Bytes.sizeByte`,
stable `Action`/`ContentType` opcodes, null trie sentinel, `Vector[Byte]` value
payloads. See AGENTS.md for the complete invariant list.
