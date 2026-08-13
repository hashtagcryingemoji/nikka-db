package nikka.shared

import java.io.InputStream
import scala.collection.mutable.ArrayBuffer

import ContentType.*

/** A stored value: its wire type tag plus raw bytes.
  *
  * `content` is a `Vector[Byte]` (not `Array`) so values compare structurally — relied upon by the
  * storage-map round-trip tests and by transaction snapshots.
  */
final case class Value(contentType: ContentType, content: Vector[Byte])

/** A decoded client request. */
final case class Request(action: Action, contentType: ContentType, args: Vector[Byte])

/** A decoded server response. */
enum Response:
  case Success
  case Error(message: String)
  case ContentResponse(contentType: ContentType, content: Vector[Byte])

/** TLV (tag-length-value) codecs for the wire protocol.
  *
  * A direct port of the Rust `shared::protocol` module; byte layouts are preserved so a backup/WAL written by
  * one process reads back identically.
  */
object Protocol:
  private val ErrorMessageTag: Byte = 1

  // ---- Response --------------------------------------------------------------

  def responseToBytes(response: Response): Array[Byte] =
    val packet = ArrayBuffer.empty[Byte]
    response match
      case Response.Success =>
        packet += 9
      case Response.ContentResponse(contentType, content) =>
        packet += 0
        packet += contentType.code.toByte
        packet += Bytes.sizeByte(content.length, "content")
        packet ++= content
      case Response.Error(message) =>
        val messageBytes = Serializable[String].toBytes(message)
        packet += ErrorMessageTag
        packet += Bytes.sizeByte(messageBytes.length, "message")
        packet ++= messageBytes
    packet.toArray

  def responseFromBytes(packet: Array[Byte]): Response =
    Bytes.u(packet(0)) match
      case 0 =>
        val contentType = ContentType.fromCode(Bytes.u(packet(1)))
        val contentLen  = Bytes.u(packet(2))
        Response.ContentResponse(contentType, packet.slice(3, contentLen + 3).toVector)
      case 1 =>
        val messageLen = Bytes.u(packet(1))
        Response.Error(String(packet.slice(2, messageLen + 2), java.nio.charset.StandardCharsets.UTF_8))
      case 9 =>
        Response.Success
      case other =>
        throw NikkaProtocolException(s"broken packet: unknown response tag $other")

  // ---- Request ---------------------------------------------------------------

  def requestToBytes(request: Request): Array[Byte] =
    val packet = ArrayBuffer.empty[Byte]
    packet += request.action.code.toByte
    packet += request.contentType.code.toByte

    request.contentType match
      case KeyValue(valueType) =>
        packet += valueType.code.toByte
        valueType match
          case NDeque(inner) => packet += inner.code.toByte
          case _             => ()
      case _ => ()

    packet += Bytes.sizeByte(request.args.length, "arg")
    packet ++= request.args
    packet.toArray

  def requestFromBytes(packet: Array[Byte]): Request =
    var index = 0

    val action = Action.fromCode(Bytes.u(packet(index)))
    index += 1

    val contentType = ContentType.fromCode(Bytes.u(packet(index))) match
      case KeyValue(_) =>
        index += 1
        val trueValueType = ContentType.fromCode(Bytes.u(packet(index))) match
          case NDeque(_) =>
            index += 1
            NDeque(ContentType.fromCode(Bytes.u(packet(index))))
          case other => other
        KeyValue(trueValueType)
      case other => other

    index += 1
    val argsLen = Bytes.u(packet(index))
    index += 1

    if index + argsLen > packet.length then throw NikkaProtocolException("broken packet")
    Request(action, contentType, packet.slice(index, index + argsLen).toVector)

  // ---- Storage map (backup format) ------------------------------------------

  def storageToBytes(storage: Map[String, Value]): Array[Byte] =
    val out = ArrayBuffer.empty[Byte]
    for (k, v) <- storage do
      val kBytes = Serializable[String].toBytes(k)
      out += Bytes.sizeByte(kBytes.length, "key")
      out ++= kBytes

      out += v.contentType.code.toByte
      v.contentType match
        case NDeque(inner) => out += inner.code.toByte
        case _             => ()

      out += Bytes.sizeByte(v.content.length, "value")
      out ++= v.content
    out.toArray

  def storageFromBytes(content: Array[Byte]): Map[String, Value] =
    val map   = scala.collection.mutable.LinkedHashMap.empty[String, Value]
    var index = 0
    while index < content.length do
      val kSize = Bytes.u(content(index))
      index += 1
      val key = String(content.slice(index, index + kSize), java.nio.charset.StandardCharsets.UTF_8)
      index += kSize

      var contentType = ContentType.fromCode(Bytes.u(content(index)))
      index += 1
      contentType match
        case NDeque(_) =>
          contentType = NDeque(ContentType.fromCode(Bytes.u(content(index))))
          index += 1
        case _ => ()

      val vSize = Bytes.u(content(index))
      index += 1
      val value = content.slice(index, index + vSize).toVector
      index += vSize

      map(key) = Value(contentType, value)
    map.toMap

  // ---- Packet framing --------------------------------------------------------

  /** Prefix a serialized payload with its length, forming a complete packet. */
  def formPacket(bytes: Array[Byte]): Array[Byte] =
    val packet = new Array[Byte](bytes.length + 1)
    packet(0) = Bytes.sizeByte(bytes.length, "packet")
    System.arraycopy(bytes, 0, packet, 1, bytes.length)
    packet

  /** Read one length-prefixed response packet from a blocking stream. */
  def formResponse(in: InputStream): Response =
    val len     = readExact(in, 1)
    val payload = readExact(in, Bytes.u(len(0)))
    responseFromBytes(payload)

  private def readExact(in: InputStream, n: Int): Array[Byte] =
    val buffer = new Array[Byte](n)
    var read   = 0
    while read < n do
      val r = in.read(buffer, read, n - read)
      if r < 0 then throw NikkaProtocolException("error occurred while reading a packet")
      read += r
    buffer

  /** Parse a `[keyLen][key][valLen][val]` blob into a typed key/value pair. */
  def extractKeyValue[T](content: Array[Byte])(using d: Deserializable[T]): (String, T) =
    val kSize = Bytes.u(content(0))
    val key   = String(content.slice(1, kSize + 1), java.nio.charset.StandardCharsets.UTF_8)
    var index = kSize + 1
    val vSize = Bytes.u(content(index))
    index += 1
    (key, d.fromBytes(content.slice(index, index + vSize)))
