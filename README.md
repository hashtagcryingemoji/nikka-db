# Nikka-DB

[![Tests](https://github.com/hashtagcryingemoji/nikka-db/actions/workflows/workflow.yml/badge.svg)](https://github.com/hashtagcryingemoji/nikka-db/actions/workflows/workflow.yml)
![License](https://img.shields.io/badge/license-MIT-blue.svg)
![Scala](https://img.shields.io/badge/Scala-3.3-red)
![Status](https://img.shields.io/badge/status-experimental-red)

Lightweight, simple key-value database — a Scala 3 rewrite of the original Rust implementation.

## Features

- transactions
- `u8` and string key/value storing
- deque storing with push/pop first/last element API
- backup system (periodic snapshot) + write-ahead log for durability
- poll-based server event loop (NIO `Selector`) that avoids busy waiting

## Layout

| Package         | Role                                                        |
| --------------- | ----------------------------------------------------------- |
| `nikka.shared`  | wire protocol: `ContentType`, `Action`, `Request`, `Response`, TLV serde |
| `nikka.server`  | `NikkaDb`, prefix `TrieNode`, config parser, `NikkaBuilder`, `NikkaServer` |
| `nikka.client`  | `NikkaClient` — blocking, typed request/response client     |
| `nikka.samples` | runnable usage examples                                     |

## Build & test

```bash
sbt compile          # build
sbt test             # run unit + end-to-end tests
sbt "runMain nikka.samples.Samples"   # run the demo
sbt "runMain nikka.server.Main"       # start a server with defaults
```

## Quick start

```scala
import nikka.server.NikkaBuilder
import nikka.client.NikkaClient

val server = NikkaBuilder().port(1402).build()
new Thread(() => server.run()).start()

val client = NikkaClient.withPort("1402")
client.set("language:mascot:java", "duke")
client.getRegex("language:*:java").foreach(println)  // Some(List(language:mascot:java))
println(client.get[String]("language:mascot:java"))  // Some(duke)
```

See [`nikka.samples.Samples`](src/main/scala/nikka/samples/Samples.scala) for transactions, deques and
config-driven deployment.

## Configuration

A server can be built from a `.nikka` config file (see [`example.config.nikka`](example.config.nikka)):

```
host = 127.0.0.1
port = 1412
backup_operations_count = 10000   # backup trigger threshold (requests)
backup_name = example.nikka.backup
# all points are optional
```

```scala
val server = NikkaBuilder.fromConfigOrDefault("example.config.nikka")
```
