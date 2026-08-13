package nikka.server

import java.io.RandomAccessFile
import java.net.{InetAddress, InetSocketAddress}
import java.nio.channels.ServerSocketChannel
import java.util.concurrent.LinkedBlockingQueue

import nikka.shared.Protocol

/** Fluent builder for [[NikkaServer]] (Rust `NikkaBuilder`).
  *
  * All fields are optional; [[build]] applies the same defaults as the Rust version: `127.0.0.1`, an
  * ephemeral port, `backup.nikka`, `wal.nikka` and a backup threshold of 10 000 operations.
  */
final case class NikkaBuilder(
    host: Option[(Int, Int, Int, Int)] = None,
    port: Option[Int] = None,
    backupOperationsCount: Option[Long] = None,
    backup: Option[String] = None,
    wal: Option[String] = None
):
  def host(a: Int, b: Int, c: Int, d: Int): NikkaBuilder = copy(host = Some((a, b, c, d)))
  def port(p: Int): NikkaBuilder                         = copy(port = Some(p))
  def walName(name: String): NikkaBuilder                = copy(wal = Some(name))
  def backupName(name: String): NikkaBuilder             = copy(backup = Some(name))
  def backupOperationsCount(count: Long): NikkaBuilder   = copy(backupOperationsCount = Some(count))

  def build(): NikkaServer =
    val backupFile = RandomAccessFile(backup.getOrElse("backup.nikka"), "rw")
    val storageRaw =
      backupFile.seek(0)
      val buffer = new Array[Byte](backupFile.length().toInt)
      backupFile.readFully(buffer)
      buffer

    val db = NikkaDb.fromStorage(Protocol.storageFromBytes(storageRaw))

    val wal = WalFile(RandomAccessFile(this.wal.getOrElse("wal.nikka"), "rw"))
    NikkaServer.updateFromWal(db, wal)

    val (a, b, c, d) = host.getOrElse((127, 0, 0, 1))
    val address = InetSocketAddress(
      InetAddress.getByAddress(Array(a.toByte, b.toByte, c.toByte, d.toByte)),
      port.getOrElse(0)
    )
    val serverChannel = ServerSocketChannel.open()
    serverChannel.bind(address)

    NikkaServer(
      db,
      serverChannel,
      LinkedBlockingQueue[Boolean](),
      backupFile,
      wal,
      backupOperationsCount.getOrElse(10000L)
    )

object NikkaBuilder:
  /** Build a server from a `.nikka` config file, or defaults if it is absent (Rust
    * `NikkaServer::from_config_or_default`).
    */
  def fromConfigOrDefault(configPath: String): NikkaServer =
    Parser.parse(configPath) match
      case None => NikkaBuilder().build()
      case Some(config) =>
        val host = config.get("host").map { raw =>
          val parts = raw.split("\\.").map(_.toInt)
          require(parts.length == 4, s"invalid host: $raw")
          (parts(0), parts(1), parts(2), parts(3))
        }
        NikkaBuilder(
          host = host,
          port = config.get("port").map(_.toInt),
          backupOperationsCount = config.get("backup_operations_count").map(_.toLong),
          backup = config.get("backup_name"),
          wal = config.get("wal_name")
        ).build()
