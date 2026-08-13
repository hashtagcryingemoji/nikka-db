package nikka.shared

import java.nio.charset.StandardCharsets.UTF_8
import scala.collection.mutable.ArrayBuffer

/** Byte helpers bridging Rust's unsigned `u8` and the JVM's signed `Byte`. */
object Bytes:
  /** Read a byte as an unsigned value in `0..=255`. */
  inline def u(b: Byte): Int = b & 0xff

  /** Narrow an `Int` length into a single unsigned byte, refusing overflow the same way the Rust
    * `u8::try_from(...)` conversions do.
    */
  inline def sizeByte(n: Int, what: String = "value"): Byte =
    if n < 0 || n > 255 then throw DatabaseError(s"$what is too big to store")
    else n.toByte

/** Serialize `T` to its wire byte form (Rust `Serializable`). */
trait Serializable[T]:
  def toBytes(value: T): Array[Byte]

/** Reconstruct `T` from wire bytes (Rust `Deserializable`). */
trait Deserializable[T]:
  def fromBytes(content: Array[Byte]): T

/** Map a static Scala type to the on-wire `ContentType` (Rust `Conversion`). */
trait Conversion[T]:
  def convert: ContentType

object Serializable:
  def apply[T](using s: Serializable[T]): Serializable[T] = s

  given Serializable[String] with
    def toBytes(value: String): Array[Byte] = value.getBytes(UTF_8)

  /** Unsigned `u8` modelled as `Int` in `0..=255`. */
  given Serializable[Int] with
    def toBytes(value: Int): Array[Byte] = Array(Bytes.sizeByte(value, "int"))

  /** Length-prefixed list of strings: `[len][bytes]` repeated. */
  given Serializable[List[String]] with
    def toBytes(value: List[String]): Array[Byte] =
      val out = ArrayBuffer.empty[Byte]
      for s <- value do
        val bytes = s.getBytes(UTF_8)
        out += Bytes.sizeByte(bytes.length, "content")
        out ++= bytes
      out.toArray

object Deserializable:
  def apply[T](using d: Deserializable[T]): Deserializable[T] = d

  given Deserializable[String] with
    def fromBytes(content: Array[Byte]): String = String(content, UTF_8)

  given Deserializable[Int] with
    def fromBytes(content: Array[Byte]): Int = Bytes.u(content(0))

  given Deserializable[List[String]] with
    def fromBytes(content: Array[Byte]): List[String] =
      val out   = ArrayBuffer.empty[String]
      var index = 0
      while index < content.length do
        val size = Bytes.u(content(index))
        index += 1
        out += String(content.slice(index, index + size), UTF_8)
        index += size
      out.toList

object Conversion:
  def apply[T](using c: Conversion[T]): Conversion[T] = c

  given Conversion[String] with
    def convert: ContentType = ContentType.NString

  /** Unsigned `u8` modelled as `Int`. */
  given Conversion[Int] with
    def convert: ContentType = ContentType.NInt
