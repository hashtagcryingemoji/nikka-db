package nikka.server

import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.{SelectionKey, Selector, ServerSocketChannel, SocketChannel}
import java.util.concurrent.BlockingQueue
import java.util.concurrent.locks.ReentrantReadWriteLock
import scala.collection.mutable

import nikka.shared.*
import nikka.shared.Action.*
import nikka.shared.Response.*

/** Append-only write-ahead log, guarded for concurrent append (request thread) and truncate (backup thread).
  * Backed by a `RandomAccessFile` so it can be rewound and truncated in place.
  */
final class WalFile(private val file: RandomAccessFile):
  def append(bytes: Array[Byte]): Unit = synchronized:
    file.seek(file.length())
    file.write(bytes)

  def truncate(): Unit = synchronized:
    file.setLength(0)
    file.seek(0)

  def readAll(): Array[Byte] = synchronized:
    file.seek(0)
    val buffer = new Array[Byte](file.length().toInt)
    file.readFully(buffer)
    buffer

/** Shared, lock-guarded server state handed to every request handler. */
final class Shared(private val db: NikkaDb, val wal: WalFile):
  private val lock = ReentrantReadWriteLock()

  def read[A](f: NikkaDb => A): A =
    lock.readLock().lock()
    try f(db)
    finally lock.readLock().unlock()

  def write[A](f: NikkaDb => A): A =
    lock.writeLock().lock()
    try f(db)
    finally lock.writeLock().unlock()

  /** Serialize the whole storage map for a backup snapshot. */
  def storageSnapshotBytes(): Array[Byte] =
    read(db => Protocol.storageToBytes(db.storage.toMap))

enum ClientState:
  case Default, Transaction

/** Per-connection state and the request state machine (Rust `Client`). */
final class ClientConn(val channel: SocketChannel):
  import ClientState.*

  private val inbound = mutable.ArrayBuffer.empty[Byte]
  private var state   = Default
  private val queue   = mutable.Queue.empty[Request]

  /** Append freshly read bytes to the inbound buffer. */
  def feed(bytes: Array[Byte], length: Int): Unit =
    inbound ++= bytes.iterator.take(length)

  /** Pop the next complete length-prefixed frame, if fully buffered. */
  def nextFrame(): Option[Array[Byte]] =
    if inbound.isEmpty then None
    else
      val len = Bytes.u(inbound(0))
      if inbound.length >= len + 1 then
        val frame = inbound.slice(1, len + 1).toArray
        inbound.remove(0, len + 1)
        Some(frame)
      else None

  private def shouldBeTransaction(request: Request): Boolean =
    state == Transaction && (request.action match
      case CREATE | DELETE | PUSHF | PUSHL | POPL | POPF => true
      case _                                             => false
    )

  private def shouldBeInWal(request: Request): Boolean =
    state != Transaction && (request.action match
      case CREATE | DELETE | PUSHL | PUSHF | POPL | POPF => true
      case _                                             => false
    )

  /** Handle one decoded request, returning the response to send back. */
  def handle(request: Request, shared: Shared): Response =
    if shouldBeTransaction(request) then
      queue.enqueue(request)
      Success
    else processAction(request, shared)

  private def processAction(request: Request, shared: Shared): Response =
    val args = request.args.toArray
    val response = request.action match
      case GET =>
        shared.read(db => Processing.getRequest(db, args, request.contentType))
      case CREATE =>
        shared.write(db => Processing.createRequest(db, args, request.contentType)); Success
      case DELETE =>
        shared.write(db => Processing.deleteRequest(db, args)); Success
      case REGEX =>
        val size    = Bytes.u(args(0))
        val pattern = String(args.slice(1, size + 1), java.nio.charset.StandardCharsets.UTF_8)
        val content = shared.read(db => Serializable[List[String]].toBytes(db.findRegex(pattern)))
        ContentResponse(ContentType.NVector(ContentType.NString), content.toVector)
      case TSTART =>
        state = Transaction; Success
      case TEND =>
        state = Default; processTransaction(shared)
      case TERASE =>
        queue.clear(); Success
      case TDISCARD =>
        state = Default; queue.clear(); Success
      case CLEAR =>
        shared.write(_.clear()); Success
      case POPF =>
        shared.write(db => Processing.popFirstRequest(db, args))
      case POPL =>
        shared.write(db => Processing.popLastRequest(db, args))
      case PUSHF =>
        shared.write(db => Processing.pushFirstRequest(db, args, request.contentType))
      case PUSHL =>
        shared.write(db => Processing.pushLastRequest(db, args, request.contentType))

    if response == Success && shouldBeInWal(request) then shared.wal.append(Protocol.requestToBytes(request))

    response

  private def processTransaction(shared: Shared): Response =
    // 1. validate the whole batch against an isolated snapshot
    val snapshot = shared.read(_.snapshot)
    val invalid = queue.iterator.map(Processing.processInTransaction(_, snapshot)).collectFirst {
      case err: Error => err
    }
    invalid match
      case Some(err) => err
      case None      =>
        // 2. commit: WAL first, then apply to the live db, under the write lock
        shared.write { db =>
          for request <- queue do
            shared.wal.append(Protocol.requestToBytes(request))
            Processing.processInTransaction(request, db)
        }
        Success

/** Poll-based (NIO `Selector`) TCP server. Direct port of the Rust `NikkaServer`. */
final class NikkaServer(
    private val db: NikkaDb,
    private val serverChannel: ServerSocketChannel,
    private val backupQueue: BlockingQueue[Boolean],
    private val backupFile: RandomAccessFile,
    private val wal: WalFile,
    private val backupCounter: Long
):

  /** The bound port (useful when the server was bound to an ephemeral port). */
  def getPort: Int =
    serverChannel.getLocalAddress.asInstanceOf[InetSocketAddress].getPort

  def run(): Unit =
    serverChannel.configureBlocking(false)
    val selector = Selector.open()
    serverChannel.register(selector, SelectionKey.OP_ACCEPT)

    val shared = Shared(db, wal)

    val backupThread = Thread(() => NikkaServer.backupControl(shared, backupQueue, backupFile))
    backupThread.setDaemon(true)
    backupThread.setName("nikka-backup")
    backupThread.start()

    var operCount  = 0L
    val readBuffer = ByteBuffer.allocate(64 * 1024)
    val scratch    = new Array[Byte](readBuffer.capacity())

    while true do
      selector.select()
      val it = selector.selectedKeys().iterator()
      while it.hasNext do
        val key = it.next()
        it.remove()

        if key.isAcceptable then
          var incoming = serverChannel.accept()
          while incoming != null do
            incoming.configureBlocking(false)
            val clientKey = incoming.register(selector, SelectionKey.OP_READ)
            clientKey.attach(ClientConn(incoming))
            incoming = serverChannel.accept()
        else if key.isReadable then
          val conn = key.attachment().asInstanceOf[ClientConn]
          readBuffer.clear()
          val n =
            try conn.channel.read(readBuffer)
            catch case _: java.io.IOException => -1

          if n < 0 then
            key.cancel()
            conn.channel.close()
          else if n > 0 then
            readBuffer.flip()
            readBuffer.get(scratch, 0, n)
            conn.feed(scratch, n)

            var frame = conn.nextFrame()
            while frame.isDefined do
              val request  = Protocol.requestFromBytes(frame.get)
              val response = conn.handle(request, shared)
              writeAll(conn.channel, Protocol.formPacket(Protocol.responseToBytes(response)))
              operCount += 1
              if operCount >= backupCounter then
                backupQueue.put(true)
                operCount = 0
              frame = conn.nextFrame()

  private def writeAll(channel: SocketChannel, bytes: Array[Byte]): Unit =
    val buffer = ByteBuffer.wrap(bytes)
    while buffer.hasRemaining do channel.write(buffer)

object NikkaServer:
  /** Background worker: on each signal, dump the storage snapshot to the backup file and reset the WAL.
    * Blocks on the queue, so it never busy-waits.
    */
  private def backupControl(
      shared: Shared,
      queue: BlockingQueue[Boolean],
      backupFile: RandomAccessFile
  ): Unit =
    while true do
      queue.take()
      val bytes = shared.storageSnapshotBytes()

      shared.wal.truncate()

      backupFile.seek(0)
      backupFile.setLength(0)
      backupFile.write(bytes)

  /** Replay a WAL over a freshly restored database (Rust `update_from_wal`). */
  def updateFromWal(db: NikkaDb, wal: WalFile): Unit =
    val raw      = wal.readAll()
    val requests = mutable.ArrayBuffer.empty[Request]
    var index    = 0
    while index < raw.length do
      val request = Protocol.requestFromBytes(raw.drop(index))
      index += Protocol.requestToBytes(request).length
      requests += request

    for request <- requests do
      val args = request.args.toArray
      request.action match
        case CREATE =>
          val (k, v) = Processing.extractSerializedKeyValue(args, request.contentType)
          db.add(k, v)
        case DELETE =>
          val key = Deserializable[List[String]].fromBytes(args).head
          db.delete(key)
        case POPF  => Processing.popFirstRequest(db, args)
        case POPL  => Processing.popLastRequest(db, args)
        case PUSHF => Processing.pushFirstRequest(db, args, request.contentType)
        case PUSHL => Processing.pushLastRequest(db, args, request.contentType)
        case other => throw IllegalStateException(s"unexpected WAL action $other")
