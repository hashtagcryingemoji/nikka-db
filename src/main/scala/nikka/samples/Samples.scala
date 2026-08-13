package nikka.samples

import nikka.client.{NikkaClient, NikkaType, NikkaTypeWrapper}
import nikka.server.NikkaBuilder

/** Runnable usage examples, mirroring the Rust `samples` crate.
  *
  * Run with `sbt "runMain nikka.samples.Samples"`.
  */
object Samples:
  def main(args: Array[String]): Unit = basic()

  def basic(): Unit =
    val server = NikkaBuilder().build()
    val port   = server.getPort.toString
    daemon(() => server.run())
    Thread.sleep(100)

    val client = NikkaClient.withPort(port)

    client.set("language:mascot:go", "gopher")
    client.set("language:mascot:java", "duke")
    client.set[String]("language:framework:java", "spring") // type safety
    client.set[String]("language:framework:rust", "axum")

    println("all about java")
    printMatches(client, "language:*:java")

    println("take a look on some of the frameworks")
    printMatches(client, "language:framework:*")

    println("everything about everyone")
    printMatches(client, "*:*:*")

    client.set("language:framework:typescript", "next.js")
    client.set("language:framework:javascript", "react")

    println("know the difference!")
    printMatches(client, "*:*:%%%%script")

    println("so similar but so different")
    printMatches(client, "*:framework:j*")

  def transaction(): Unit =
    val server = NikkaBuilder().build()
    val port   = server.getPort.toString
    daemon(() => server.run())
    Thread.sleep(100)

    val client = NikkaClient.withPort(port)

    client.beginTransaction()
    client.set("one", 1)
    client.eraseTransaction()
    client.set("two", 2)
    client.sendTransaction()

    println(client.get[String]("one").getOrElse("undefined"))

  def deque(): Unit =
    val server = NikkaBuilder().build()
    val port   = server.getPort.toString
    daemon(() => server.run())
    Thread.sleep(100)

    val client = NikkaClient.withPort(port)

    client.createDeque("tasks", NikkaType.TypeString)
    client.pushFirst("tasks", NikkaTypeWrapper.NikkaString("eat"))
    client.pushLast("tasks", NikkaTypeWrapper.NikkaString("dota2"))
    client.pushLast("tasks", NikkaTypeWrapper.NikkaString("repeat")) // tasks: [eat, dota2, repeat]
    println(client.popFirst[String]("tasks").getOrElse("undefined")) // eat

  def deploy(): Unit =
    val server = NikkaBuilder.fromConfigOrDefault("example.config.nikka")
    val port   = server.getPort.toString
    daemon(() => server.run())
    Thread.sleep(100)

    val client = NikkaClient.withPort(port)
    client.set("foo", "bar")

  private def printMatches(client: NikkaClient, pattern: String): Unit =
    for query <- client.getRegex(pattern).getOrElse(Nil) do
      println(s"$query - ${client.get[String](query).getOrElse("undefined")}")

  private def daemon(body: () => Unit): Unit =
    val thread = Thread(() => body())
    thread.setDaemon(true)
    thread.start()
