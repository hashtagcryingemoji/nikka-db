package nikka.server

import org.scalatest.funsuite.AnyFunSuite

/** Trie tests, ported from the Rust `trie_test`. */
class TrieSpec extends AnyFunSuite:

  test("insert then find") {
    val t = TrieNode()
    t.insert("six")
    assert(t.find("six"))
    assert(!t.find("si"))
    assert(!t.find("seven"))
  }

  test("remove clears membership") {
    val t = TrieNode()
    t.insert("six")
    t.remove("six")
    assert(!t.find("six"))
  }

  test("regex with a '*' wildcard") {
    val t = TrieNode()
    t.insert("gadsfpherism")
    t.insert("gosdfpherism")
    t.insert("gopherism")
    t.remove("gopherism")

    assert(t.findRegex("g*pherism") == List("gadsfpherism", "gosdfpherism"))
  }
