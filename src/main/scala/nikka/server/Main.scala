package nikka.server

/** Entry point: start a server with default settings and run its event loop. */
object Main:
  def main(args: Array[String]): Unit =
    NikkaBuilder().build().run()
