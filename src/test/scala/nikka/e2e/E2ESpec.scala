package nikka.e2e

import java.nio.file.Files
import org.scalatest.funsuite.AnyFunSuite

import nikka.client.{NikkaClient, NikkaType, NikkaTypeWrapper}
import nikka.server.NikkaBuilder

/** End-to-end client/server tests over real TCP, ported from the Rust `e2e-tests` crate. Each test uses an
  * isolated WAL/backup file pair so tests (and repeated runs) never contaminate one another;
  * restart-persistence tests reuse the same pair across their several server instances.
  */
class E2ESpec extends AnyFunSuite:

  /** Start a fresh server on an ephemeral port and return a connected client. */
  private def connect(wal: String, backup: String): NikkaClient =
    val server = NikkaBuilder().walName(wal).backupName(backup).build()
    val port   = server.getPort
    val thread = Thread(() => server.run())
    thread.setDaemon(true)
    thread.start()
    Thread.sleep(100)
    NikkaClient.withPort(port.toString)

  /** Allocate a unique (wal, backup) path pair in a temp directory. */
  private def files(): (String, String) =
    val dir = Files.createTempDirectory("nikka-e2e")
    (dir.resolve("store.wal").toString, dir.resolve("store.backup").toString)

  test("element insertion") {
    val (wal, backup) = files()
    val db            = connect(wal, backup)

    db.set("value", "key")
    assert(db.get[String]("value") == Some("key"))
    db.set("key", "value")
    db.set("one", 1)
    assert(db.get[Int]("one").get == 1)
  }

  test("backup / WAL persistence across restarts") {
    val (wal, backup) = files()
    val db            = connect(wal, backup)

    for _ <- 0 until 200 do db.set("key", "value")

    db.createDeque("numbers", NikkaType.TypeU8)
    db.pushFirst("numbers", NikkaTypeWrapper.NikkaInt(1))
    db.pushLast("numbers", NikkaTypeWrapper.NikkaInt(2))

    Thread.sleep(1000)

    val db2 = connect(wal, backup)
    assert(db2.get[String]("key") == Some("value"))
    assert(db2.popFirst[Int]("numbers") == Some(1))
    db2.set("should be in wal", 12)

    val db3 = connect(wal, backup)
    assert(db3.get[Int]("should be in wal") == Some(12))
  }

  test("element delete") {
    val (wal, backup) = files()
    val db            = connect(wal, backup)

    db.set("value", "key")
    db.remove("value")
    assert(db.get[String]("value") == None)
  }

  test("transaction erase then commit") {
    val (wal, backup) = files()
    val client        = connect(wal, backup)

    client.beginTransaction()
    client.set("key1", "value")
    client.eraseTransaction()
    client.set("key2", "value")
    client.sendTransaction()

    assert(client.get[String]("key1") == None)
    assert(client.get[String]("key2").get == "value")
  }

  test("regex over inserted keys") {
    val (wal, backup) = files()
    val client        = connect(wal, backup)

    client.set("alice:bob", "bob")
    client.set("bob:alice", "alice")

    val query = client.getRegex("*:*").get.sorted
    assert(query == List("alice:bob", "bob:alice").sorted)
  }

  test("clear database") {
    val (wal, backup) = files()
    val client        = connect(wal, backup)

    client.set("one", "two")
    client.set("three", 3)
    client.clearDatabase()

    assert(client.get[String]("one") == None)
    assert(client.get[Int]("three") == None)
  }

  test("deque push/pop for ints and strings") {
    val (wal, backup) = files()
    val client        = connect(wal, backup)

    client.createDeque("numbers", NikkaType.TypeU8)
    client.pushFirst("numbers", NikkaTypeWrapper.NikkaInt(1))
    client.pushLast("numbers", NikkaTypeWrapper.NikkaInt(2))
    assert(client.popFirst[Int]("numbers").getOrElse(0) == 1)
    assert(client.popLast[Int]("numbers").getOrElse(0) == 2)
    assert(client.popLast[Int]("numbers").getOrElse(0) == 0)

    client.createDeque("strings", NikkaType.TypeString)
    client.pushFirst("strings", NikkaTypeWrapper.NikkaString("one"))
    client.pushLast("strings", NikkaTypeWrapper.NikkaString("two"))
    assert(client.popFirst[String]("strings").getOrElse("0") == "one")
    assert(client.popLast[String]("strings").getOrElse("0") == "two")
    assert(client.popLast[String]("strings").getOrElse("0") == "0")
  }

  test("transaction survives a WAL replay") {
    val (wal, backup) = files()
    val client        = connect(wal, backup)

    client.beginTransaction()
    client.set("key1", "value")
    client.eraseTransaction()
    client.set("key2", "value")
    client.sendTransaction()

    assert(client.get[String]("key1") == None)
    assert(client.get[String]("key2").get == "value")

    Thread.sleep(1000)

    val restarted = connect(wal, backup)
    assert(restarted.get[String]("key1") == None)
    assert(restarted.get[String]("key2").get == "value")
  }
