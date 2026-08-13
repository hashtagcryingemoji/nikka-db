package nikka.shared

/** Operation opcode sent at the head of every request.
  *
  * Codes are stable and mirror the Rust `Action` enum (`TryFrom<u8>`).
  */
enum Action(val code: Int):
  case CREATE   extends Action(1)
  case DELETE   extends Action(2)
  case GET      extends Action(3)
  case REGEX    extends Action(4)
  case TSTART   extends Action(5)
  case TEND     extends Action(6)
  case TERASE   extends Action(7)
  case TDISCARD extends Action(8)
  case CLEAR    extends Action(9)
  case POPL     extends Action(10)
  case POPF     extends Action(11)
  case PUSHL    extends Action(12)
  case PUSHF    extends Action(13)

object Action:
  private val byCode: Map[Int, Action] = values.map(a => a.code -> a).toMap

  def fromCode(value: Int): Action =
    byCode.getOrElse(value, throw NikkaProtocolException(s"conversion error: unknown action $value"))
