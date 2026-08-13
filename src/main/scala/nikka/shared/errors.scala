package nikka.shared

/** Failure surfaced to callers of the client API, mirroring Rust `NikkaError`. */
sealed trait NikkaError extends Exception:
  override def getMessage: String

final case class IoError(cause: Throwable) extends NikkaError:
  override def getMessage: String = s"io error: ${cause.getMessage}"

final case class DatabaseError(reason: String) extends NikkaError:
  override def getMessage: String = reason

/** Raised on malformed wire data — the JVM analogue of Rust's `panic!("broken packet")`. */
final case class NikkaProtocolException(message: String) extends RuntimeException(message)
