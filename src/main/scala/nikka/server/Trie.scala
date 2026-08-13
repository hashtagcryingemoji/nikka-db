package nikka.server

import scala.collection.mutable.ArrayBuffer

/** A prefix trie backing regex-style key lookups.
  *
  * Direct port of the Rust `TrieNode`. The root carries the sentinel char [[TrieNode.Sentinel]] (`''`); every
  * matcher branches on it to avoid prefixing results with the sentinel. The pattern language understood by
  * [[findRegex]]:
  *   - a literal char matches itself,
  *   - `%` matches exactly one arbitrary char,
  *   - `*` matches zero or more arbitrary chars.
  */
final class TrieNode(
    private val children: ArrayBuffer[TrieNode],
    private val char: Char,
    private var isTerminal: Boolean
):
  import TrieNode.Sentinel

  def insert(word: String): Unit =
    var cn = this
    for ch <- word do
      cn.children.indexWhere(_.char == ch) match
        case -1 =>
          val node = new TrieNode(ArrayBuffer.empty, ch, false)
          cn.children += node
          cn = node
        case index =>
          cn = cn.children(index)
    cn.isTerminal = true

  def find(word: String): Boolean =
    var cn     = this
    var i      = 0
    var failed = false
    while !failed && i < word.length do
      cn.children.indexWhere(_.char == word(i)) match
        case -1    => failed = true
        case index => cn = cn.children(index); i += 1
    !failed && cn.isTerminal

  def remove(word: String): Unit =
    var cn     = this
    var i      = 0
    var failed = false
    while !failed && i < word.length do
      cn.children.indexWhere(_.char == word(i)) match
        case -1    => failed = true
        case index => cn = cn.children(index); i += 1
    if !failed then cn.isTerminal = false

  def findRegex(pattern: String): List[String] =
    val v = ArrayBuffer.empty[String]

    // end case
    if pattern.isEmpty then return Nil

    // single char
    if pattern.length == 1 then
      if pattern == "%" then
        for child <- children if child.isTerminal do v += char.toString + child.char.toString
        return v.toList
      if pattern == "*" then
        val acc = ArrayBuffer.empty[String]
        for word <- getAll do acc += char.toString + word
        return acc.toList
      if find(pattern) then return List(char.toString + pattern)

    if pattern.substring(0, 1) == "*" then
      for child <- children do
        for pair <- child.getAllBeforeChar(pattern.substring(1, 2)) do
          for word <- pair._2.findRegex(pattern.substring(2)) do
            if char == Sentinel then v += child.char.toString + pair._1 + word
            else v += char.toString + child.char.toString + pair._1 + word
      return v.toList

    if pattern.substring(0, 1) == "%" then
      for child <- children do
        for word <- child.findRegex(pattern.substring(1)) do
          if char == Sentinel then v += word
          else v += char.toString + word
      return v.toList

    children.indexWhere(_.char.toString == pattern.substring(0, 1)) match
      case -1 => Nil
      case index =>
        val chosenChild = children(index)
        for word <- chosenChild.findRegex(pattern.substring(1)) do
          if char == Sentinel then v += word
          else v += char.toString + word
        v.toList

  private def getAll: List[String] =
    val v = ArrayBuffer.empty[String]
    for child <- children do
      if child.isTerminal then v += child.char.toString
      for word <- child.getAll do v += child.char.toString + word
    v.toList

  private def getAllBeforeChar(chosenChar: String): List[(String, TrieNode)] =
    val v = ArrayBuffer.empty[(String, TrieNode)]
    for child <- children do
      if child.char.toString == chosenChar then v += (("", child))
      for word <- child.getAllBeforeChar(chosenChar) do v += ((child.char.toString + word._1, word._2))
    v.toList

  /** Deep copy, used to snapshot the trie for transaction validation. */
  def deepCopy: TrieNode =
    new TrieNode(children.map(_.deepCopy), char, isTerminal)

object TrieNode:
  /** Root sentinel char (null), never part of a stored key — mirrors Rust `''`. */
  final val Sentinel: Char = 0.toChar

  def apply(): TrieNode = new TrieNode(ArrayBuffer.empty, Sentinel, false)
