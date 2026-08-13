package nikka.shared

/** Type tag carried on the wire for every stored value.
  *
  * Mirrors the Rust `ContentType` enum: the leaf variants map to fixed opcodes, while the container variants
  * (`KeyValue`, `NVector`, `NDeque`) wrap a nested element type. Only the outer opcode is serialized for the
  * container variants except for `NDeque`, whose element type is also written so deques can be reconstructed
  * byte-for-byte.
  */
enum ContentType:
  case NNone
  case NString
  case NInt
  case KeyValue(inner: ContentType)
  case NVector(inner: ContentType)
  case NDeque(inner: ContentType)

  /** Single-byte opcode, matching `impl TryFrom<ContentType> for u8`. */
  def code: Int = this match
    case NNone       => 0
    case NString     => 1
    case NInt        => 2
    case KeyValue(_) => 3
    case NVector(_)  => 4
    case NDeque(_)   => 5

object ContentType:
  /** Decode an opcode. Container variants default their element type to `NNone`, exactly like the Rust
    * `TryFrom<u8>` implementation; callers that need the real element type read it from the following byte.
    */
  def fromCode(value: Int): ContentType = value match
    case 0 => NNone
    case 1 => NString
    case 2 => NInt
    case 3 => KeyValue(NNone)
    case 4 => NVector(NNone)
    case 5 => NDeque(NNone)
    case _ => throw NikkaProtocolException(s"conversion error: unknown content type $value")
