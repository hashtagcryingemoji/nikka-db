package nikka.server

import java.nio.charset.StandardCharsets.UTF_8

import nikka.shared.*
import nikka.shared.ContentType.*
import nikka.shared.Response.*

/** Request handlers operating on an already-locked [[NikkaDb]].
  *
  * Direct port of the free functions in the Rust `nikkadb_server` crate root. Every handler assumes the
  * caller holds the appropriate lock (read for [[getRequest]]/regex, write for the mutating handlers).
  */
object Processing:

  /** Decode a `KeyValue`-typed create payload into a stored key/value pair. */
  def extractSerializedKeyValue(args: Array[Byte], contentType: ContentType): (String, Value) =
    contentType match
      case KeyValue(valueType) =>
        valueType match
          case NString =>
            val (k, v) = Protocol.extractKeyValue[String](args)
            (k, Value(NString, v.getBytes(UTF_8).toVector))
          case NInt =>
            val (k, v) = Protocol.extractKeyValue[Int](args)
            (k, Value(NInt, Vector(v.toByte)))
          case NDeque(dequeType) =>
            val size = Bytes.u(args(0))
            val key  = String(args.slice(1, size + 1), UTF_8)
            (key, Value(NDeque(dequeType), Vector.empty))
          case other =>
            throw IllegalStateException(s"unsupported create value type $other")
      case other =>
        throw IllegalStateException(s"create requires a KeyValue type, got $other")

  /** Split a push payload into `(valueBytes, key, existingDeque)`. */
  private def getDequeAndPushValue(args: Array[Byte], db: NikkaDb): (Array[Byte], String, Option[Value]) =
    val keySize    = Bytes.u(args(0))
    val keyBytes   = args.slice(1, keySize + 1)
    val valueSize  = Bytes.u(args(keySize + 1))
    val valueBytes = args.slice(keySize + 2, keySize + 2 + valueSize)
    val key        = String(keyBytes, UTF_8)
    (valueBytes, key, db.get(key))

  def getRequest(db: NikkaDb, args: Array[Byte], contentType: ContentType): Response =
    val size = Bytes.u(args(0))
    val key  = String(args.slice(1, size + 1), UTF_8)
    contentType match
      case NString =>
        db.get(key) match
          case Some(value) =>
            val s = String(value.content.toArray, UTF_8)
            ContentResponse(NString, Serializable[List[String]].toBytes(List(s)).toVector)
          case None => ContentResponse(NNone, Vector.empty)
      case NInt =>
        db.get(key) match
          case Some(value) =>
            if value.contentType != NInt then Error("invalid key for string")
            else ContentResponse(NInt, Vector(value.content(0)))
          case None => ContentResponse(NNone, Vector.empty)
      case NNone =>
        db.get(key) match
          case Some(value) =>
            value.contentType match
              case NString =>
                val s = String(value.content.toArray, UTF_8)
                ContentResponse(NString, Serializable[List[String]].toBytes(List(s)).toVector)
              case NInt =>
                ContentResponse(NInt, Vector(value.content(0)))
              case other =>
                Error(s"invalid type to take from bd: $other")
          case None => ContentResponse(NNone, Vector.empty)
      case other =>
        throw IllegalStateException(s"unsupported get content type $other")

  def createRequest(db: NikkaDb, args: Array[Byte], contentType: ContentType): Unit =
    val (k, v) = extractSerializedKeyValue(args, contentType)
    db.add(k, v)

  def deleteRequest(db: NikkaDb, args: Array[Byte]): Unit =
    val size = Bytes.u(args(0))
    val key  = String(args.slice(1, size + 1), UTF_8)
    db.delete(key)

  def popFirstRequest(db: NikkaDb, args: Array[Byte]): Response =
    val key = String(args, UTF_8)
    db.popFirst(key) match
      case Some(value) => ContentResponse(value.contentType, value.content)
      case None        => ContentResponse(NNone, Vector.empty)

  def popLastRequest(db: NikkaDb, args: Array[Byte]): Response =
    val key = String(args, UTF_8)
    db.popLast(key) match
      case Some(value) => ContentResponse(value.contentType, value.content)
      case None        => ContentResponse(NNone, Vector.empty)

  def pushLastRequest(db: NikkaDb, args: Array[Byte], contentType: ContentType): Response =
    pushRequest(db, args, contentType, prepend = false)

  def pushFirstRequest(db: NikkaDb, args: Array[Byte], contentType: ContentType): Response =
    pushRequest(db, args, contentType, prepend = true)

  private def pushRequest(
      db: NikkaDb,
      args: Array[Byte],
      contentType: ContentType,
      prepend: Boolean
  ): Response =
    val (valueBytes, key, deque) = getDequeAndPushValue(args, db)
    deque match
      case None => Error("invalid key for deque")
      case Some(value) =>
        val KeyValue(dequeType) = contentType: @unchecked
        if value.contentType != NDeque(dequeType) then Error("invalid key for deque")
        else
          dequeType match
            case NInt =>
              val fragment   = valueBytes.toVector
              val newContent = if prepend then fragment ++ value.content else value.content ++ fragment
              db.add(key, Value(value.contentType, newContent))
              Success
            case NString =>
              if valueBytes.length > 255 then Error("key is too long")
              else
                val sep      = valueBytes.length.toByte
                val fragment = (sep +: valueBytes.toVector) :+ sep
                val newContent =
                  if prepend then fragment ++ value.content else value.content ++ fragment
                db.add(key, Value(value.contentType, newContent))
                Success
            case other =>
              throw IllegalStateException(s"unsupported deque element type $other")

  /** Apply a queued request against a transaction snapshot (or the live db on commit). */
  def processInTransaction(request: Request, db: NikkaDb): Response =
    val args = request.args.toArray
    request.action match
      case Action.CREATE =>
        Deserializable[List[String]].fromBytes(args) match
          case key :: value :: _ =>
            db.add(key, Value(NString, value.getBytes(UTF_8).toVector))
            Success
          case _ => Error("incorrect request")
      case Action.DELETE =>
        val size = Bytes.u(args(0))
        val key  = String(args.slice(1, size + 1), UTF_8)
        db.delete(key)
        Success
      case Action.POPF  => popFirstRequest(db, args)
      case Action.POPL  => popLastRequest(db, args)
      case Action.PUSHF => pushFirstRequest(db, args, request.contentType)
      case Action.PUSHL => pushLastRequest(db, args, request.contentType)
      case other        => throw IllegalStateException(s"unsupported transaction action $other")
