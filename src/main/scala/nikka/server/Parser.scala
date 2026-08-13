package nikka.server

import java.nio.file.{Files, Paths}

/** Parser for `.nikka` config files: `key = value` lines, `#` comments, blank lines ignored. Port of the Rust
  * `parse`; returns `None` when the file is absent so callers can fall back to defaults.
  */
object Parser:
  def parse(configPath: String): Option[Map[String, String]] =
    val path = Paths.get(configPath)
    if !Files.exists(path) then None
    else
      val content = Files.readString(path)
      val entries =
        content
          .split("\r?\n")
          .iterator
          .filter(_.nonEmpty)
          .filter(!_.startsWith("#"))
          .map { line =>
            val rawLine = line.split("#", 2)(0)
            val parts   = rawLine.split("=").map(_.trim)
            require(parts.length == 2, s"invalid string: $line")
            parts(0) -> parts(1)
          }
          .toMap
      Some(entries)
