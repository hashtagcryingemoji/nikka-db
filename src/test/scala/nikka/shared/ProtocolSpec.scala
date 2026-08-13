package nikka.shared

import java.nio.charset.StandardCharsets.UTF_8
import org.scalatest.funsuite.AnyFunSuite

import ContentType.*
import Response.*

/** Serde round-trip tests, ported from the Rust `shared` crate tests. */
class ProtocolSpec extends AnyFunSuite:

  private def bytes(s: String): Vector[Byte] = s.getBytes(UTF_8).toVector

  test("hash map serialization round-trips") {
    val map = Map(
      "alice"   -> Value(NString, bytes("bob")),
      "charlie" -> Value(NString, bytes("duke"))
    )
    assert(Protocol.storageFromBytes(Protocol.storageToBytes(map)) == map)
  }

  test("empty map serialization round-trips") {
    val map = Map.empty[String, Value]
    assert(Protocol.storageFromBytes(Protocol.storageToBytes(map)) == map)
  }

  test("string list serialization round-trips") {
    val list = List("alice", "bob", "charlie")
    val back = Deserializable[List[String]].fromBytes(Serializable[List[String]].toBytes(list))
    assert(back == list)
  }

  test("response serde round-trips") {
    val error = Error("error is occurred because of claude code in prod")
    assert(Protocol.responseFromBytes(Protocol.responseToBytes(error)) == error)

    val content = ContentResponse(NString, bytes("database value"))
    assert(Protocol.responseFromBytes(Protocol.responseToBytes(content)) == content)
  }

  test("request serde round-trips") {
    val request = Request(Action.CREATE, NString, Vector[Byte](12, 13, 14))
    assert(Protocol.requestFromBytes(Protocol.requestToBytes(request)) == request)
  }

  test("nested-type request serde round-trips") {
    val request = Request(Action.CREATE, KeyValue(NString), Vector[Byte](12, 13, 14))
    assert(Protocol.requestFromBytes(Protocol.requestToBytes(request)) == request)
  }
