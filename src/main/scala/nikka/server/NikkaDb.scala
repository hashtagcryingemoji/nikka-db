package nikka.server

import scala.collection.mutable

import nikka.shared.ContentType.*
import nikka.shared.{Bytes, ContentType, Value}

/** In-memory key/value store: a hash map for values plus a trie mirroring the key set for regex lookups.
  * Direct port of the Rust `NikkaDb`.
  *
  * Not thread-safe on its own; the server guards it with a read/write lock.
  */
final class NikkaDb private (
    private[server] val storage: mutable.HashMap[String, Value],
    private[server] var trie: TrieNode
):

  def add(key: String, value: Value): Unit =
    trie.insert(key)
    storage(key) = value

  def delete(key: String): Unit =
    trie.remove(key)
    storage.remove(key)

  def get(key: String): Option[Value] = storage.get(key)

  def findRegex(regex: String): List[String] = trie.findRegex(regex)

  def clear(): Unit =
    storage.clear()
    trie = TrieNode()

  /** Remove and return the head element of a deque, re-storing the remainder. */
  def popFirst(key: String): Option[Value] =
    storage.get(key).flatMap { deque =>
      val content = deque.content
      if content.isEmpty then None
      else
        deque.contentType match
          case NDeque(inner) =>
            val (extracted, remaining) = inner match
              case NString =>
                val len   = Bytes.u(content(0))
                val chunk = content.take(len + 2)
                (chunk.slice(1, chunk.length - 1), content.drop(len + 2))
              case NInt =>
                (content.take(1), content.drop(1))
              case other =>
                throw IllegalStateException(s"unsupported deque element type $other")
            storage(key) = Value(NDeque(inner), remaining)
            Some(Value(inner, extracted))
          case _ => None
    }

  /** Remove and return the tail element of a deque, re-storing the remainder. */
  def popLast(key: String): Option[Value] =
    storage.get(key).flatMap { deque =>
      val content = deque.content
      val len     = content.length
      if len == 0 then None
      else
        deque.contentType match
          case NDeque(inner) =>
            val (extracted, remaining) = inner match
              case NInt =>
                (content.slice(len - 1, len), content.take(len - 1))
              case NString =>
                val strLen = Bytes.u(content(len - 1))
                val chunk  = content.slice(len - strLen - 2, len)
                (chunk.slice(1, chunk.length - 1), content.take(len - strLen - 2))
              case other =>
                throw IllegalStateException(s"unsupported deque element type $other")
            storage(key) = Value(NDeque(inner), remaining)
            Some(Value(inner, extracted))
          case _ => None
    }

  /** Deep, independent copy used to snapshot state during transaction validation. */
  def snapshot: NikkaDb = new NikkaDb(storage.clone(), trie.deepCopy)

object NikkaDb:
  def apply(): NikkaDb = new NikkaDb(mutable.HashMap.empty, TrieNode())

  /** Build a database from a restored storage map, rebuilding the trie. */
  def fromStorage(storage: Map[String, Value]): NikkaDb =
    val map  = mutable.HashMap.from(storage)
    val trie = TrieNode()
    map.keys.foreach(trie.insert)
    new NikkaDb(map, trie)
