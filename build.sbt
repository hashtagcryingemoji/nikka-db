ThisBuild / scalaVersion := "3.3.4"
ThisBuild / version      := "0.1.0"
ThisBuild / organization := "nikka"

ThisBuild / scalacOptions ++= Seq(
  "-deprecation",
  "-feature",
  "-unchecked",
  "-Wunused:all"
)

lazy val root = (project in file("."))
  .settings(
    name := "nikka-db",
    Compile / mainClass := Some("nikka.server.Main"),
    libraryDependencies ++= Seq(
      "org.scalatest" %% "scalatest" % "3.2.19" % Test
    ),
    // e2e tests bind real sockets and touch shared backup/wal files — run serially
    Test / parallelExecution := false,
    Test / fork := true
  )
