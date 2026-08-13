package nikka.client

import java.io.{BufferedInputStream, InputStream, OutputStream}
import java.net.{InetSocketAddress, Socket}
import java.nio.charset.StandardCharsets.UTF_8
import scala.collection.mutable.ArrayBuffer

import nikka.shared.*
import nikka.shared.Action.*
import nikka.shared.ContentType.*
import nikka.shared.Response.*

/** Element type of a deque (Rust `NikkaType`). */
enum NikkaType:
  case TypeU8, TypeString

/** A value pushed into a deque (Rust `NikkaTypeWrapper`). */
enum NikkaTypeWrapper:
  case NikkaInt(value: Int)
  case NikkaString(value: String)

/** Blocking TCP client for a `nikka-db` server (Rust `NikkaClient`).
  *
  * Every call is request/response and synchronous. Failures surface as [[nikka.shared.NikkaError]]. Not safe
  * for concurrent use from multiple threads on the same instance.
  */
final class NikkaClient private (socket: Socket):
  private val out: OutputStream = socket.getOutputStream
  private val in: InputStream   = BufferedInputStream(socket.getInputStream)

  private def send(request: Request): Response =
    out.write(Protocol.formPacket(Protocol.requestToBytes(request)))
    out.flush()
    Protocol.formResponse(in)

  private def keyArgs(key: String): ArrayBuffer[Byte] =
    val bytes = key.getBytes(UTF_8)
    val args  = ArrayBuffer.empty[Byte]
    args += Bytes.sizeByte(bytes.length, "key name")
    args ++= bytes
    args

  def set[T](key: String, value: T)(using conv: Conversion[T], ser: Serializable[T]): Unit =
    val dbType = conv.convert
    val bytes  = ser.toBytes(value)
    val args   = ArrayBuffer.from(Serializable[List[String]].toBytes(List(key)))
    dbType match
      case NString =>
        args += Bytes.sizeByte(bytes.length, "value")
        args ++= bytes
      case NInt =>
        args += 1 // U8_SIZE
        args ++= bytes
      case other =>
        throw DatabaseError(s"unsupported set type $other")

    send(Request(CREATE, KeyValue(dbType), args.toVector)) match
      case Success  => ()
      case Error(_) => throw DatabaseError("undefined error occurred")
      case _        => throw DatabaseError("broken request packet")

  def get[T](key: String)(using deser: Deserializable[T], conv: Conversion[T]): Option[T] =
    send(Request(GET, conv.convert, keyArgs(key).toVector)) match
      case ContentResponse(contentType, content) =>
        contentType match
          case NNone => None
          case NInt  => Some(deser.fromBytes(content.toArray))
          case _     => Some(deser.fromBytes(content.drop(1).toArray))
      case _ => throw DatabaseError("Invalid key")

  def remove(key: String): Unit =
    send(Request(DELETE, NString, keyArgs(key).toVector)) match
      case Success  => ()
      case Error(_) => throw DatabaseError("undefined error occurred")
      case _        => throw DatabaseError("broken request packet")

  def getRegex(regex: String): Option[List[String]] =
    val args = ArrayBuffer.empty[Byte]
    args += Bytes.sizeByte(regex.getBytes(UTF_8).length, "regex statement")
    args ++= regex.getBytes(UTF_8)
    send(Request(REGEX, NString, args.toVector)) match
      case ContentResponse(NVector(_), content) =>
        Some(Deserializable[List[String]].fromBytes(content.toArray))
      case ContentResponse(_, _) => Some(Nil)
      case _                     => throw DatabaseError("Invalid key")

  def beginTransaction(): Unit = fireAndForget(TSTART)
  def sendTransaction(): Unit  = fireAndForget(TEND)
  def eraseTransaction(): Unit = fireAndForget(TERASE)
  def abortTransaction(): Unit = fireAndForget(TDISCARD)
  def clearDatabase(): Unit    = fireAndForget(CLEAR)

  private def fireAndForget(action: Action): Unit =
    send(Request(action, NNone, Vector.empty))
    ()

  def createDeque(key: String, dequeType: NikkaType): Unit =
    val inner = dequeType match
      case NikkaType.TypeU8     => NInt
      case NikkaType.TypeString => NString
    send(Request(CREATE, KeyValue(NDeque(inner)), keyArgs(key).toVector)) match
      case Success => ()
      case _       => throw DatabaseError("cannot create deque")

  def pushFirst(key: String, value: NikkaTypeWrapper): Unit = push(key, value, PUSHF)
  def pushLast(key: String, value: NikkaTypeWrapper): Unit  = push(key, value, PUSHL)

  private def push(key: String, value: NikkaTypeWrapper, action: Action): Unit =
    send(formPushRequest(key, value, action)) match
      case Success => ()
      case Error(_) => throw DatabaseError("undefined error occurred")
      case other => throw DatabaseError(s"unexpected push response $other")

  def popFirst[T](key: String)(using deser: Deserializable[T]): Option[T] = pop(key, POPF)

  def popLast[T](key: String)(using deser: Deserializable[T]): Option[T] = pop(key, POPL)

  private def pop[T](key: String, action: Action)(using deser: Deserializable[T]): Option[T] =
    send(Request(action, NString, key.getBytes(UTF_8).toVector)) match
      case ContentResponse(NString | NInt, content) => Some(deser.fromBytes(content.toArray))
      case _ => None

  private def formPushRequest(key: String, value: NikkaTypeWrapper, action: Action): Request =
    val keyBytes = key.getBytes(UTF_8)
    val args     = ArrayBuffer.empty[Byte]
    args += Bytes.sizeByte(keyBytes.length, "key")
    args ++= keyBytes

    value match
      case NikkaTypeWrapper.NikkaInt(int) =>
        val valueBytes = Serializable[Int].toBytes(int)
        args += Bytes.sizeByte(valueBytes.length, "value")
        args ++= valueBytes
        Request(action, KeyValue(NInt), args.toVector)
      case NikkaTypeWrapper.NikkaString(str) =>
        val valueBytes = str.getBytes(UTF_8)
        args += Bytes.sizeByte(valueBytes.length, "value")
        args ++= valueBytes
        Request(action, KeyValue(NString), args.toVector)

object NikkaClient:
  def withPort(port: String): NikkaClient =
    val socket = Socket()
    socket.connect(InetSocketAddress("127.0.0.1", port.toInt))
    socket.setTcpNoDelay(true)
    NikkaClient(socket)

  /** Connect to the conventional default port `1402`. */
  def default(): NikkaClient = withPort("1402")
