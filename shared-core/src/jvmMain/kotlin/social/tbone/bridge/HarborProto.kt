package social.tbone.bridge

import java.io.ByteArrayOutputStream

/**
 * Hand-written minimal Protocol Buffers (proto3) wire-format codec — just
 * enough of the Polycentric Protocol v2 serialization (FUTO Harbor) to *read*
 * feeds, profiles and server info from a Harbor server, and to encode the
 * small request messages those reads need.
 *
 * Why hand-written: T-Post ships zero build-time codegen and no protobuf
 * runtime. The subset this app needs is tiny — varints, length-delimited
 * fields and nested messages — so a ~150-line codec keeps the dependency
 * footprint at zero and the whole path JVM-unit-testable.
 *
 * Wire format reference: https://protobuf.dev/programming-guides/encoding/
 *
 * Proto3 rules honoured here: fields equal to their default are never written
 * (the receiver applies defaults), unknown fields are skipped, and every read
 * tolerates missing fields.
 */
object HarborProto {

    const val WIRE_VARINT = 0
    const val WIRE_64BIT = 1
    const val WIRE_LEN = 2
    const val WIRE_32BIT = 5

    /** Sequential writer — call [toByteArray] once every field is written. */
    class Writer {
        private val buf = ByteArrayOutputStream()

        fun writeVarint(value: Long) {
            var v = value
            while (true) {
                val b = (v and 0x7F).toInt()
                v = v ushr 7
                if (v == 0L) {
                    buf.write(b)
                    return
                } else {
                    buf.write(b or 0x80)
                }
            }
        }

        fun writeTag(fieldNumber: Int, wireType: Int) {
            writeVarint((fieldNumber.toLong() shl 3) or wireType.toLong())
        }

        /** int32/enum/uint32 — proto3 omits zeros (default) automatically. */
        fun writeInt32(field: Int, value: Int) {
            if (value != 0) {
                writeTag(field, WIRE_VARINT)
                writeVarint(value.toLong())
            }
        }

        /** uint64/int64 — proto3 omits zeros (default) automatically. */
        fun writeUInt64(field: Int, value: Long) {
            if (value != 0L) {
                writeTag(field, WIRE_VARINT)
                writeVarint(value)
            }
        }

        fun writeBool(field: Int, value: Boolean) {
            if (value) {
                writeTag(field, WIRE_VARINT)
                writeVarint(1L)
            }
        }

        fun writeString(field: Int, value: String) {
            if (value.isNotEmpty()) {
                writeTag(field, WIRE_LEN)
                writeBytesPayload(value.toByteArray(Charsets.UTF_8))
            }
        }

        fun writeBytes(field: Int, value: ByteArray) {
            if (value.isNotEmpty()) {
                writeTag(field, WIRE_LEN)
                writeBytesPayload(value)
            }
        }

        /** Nested message: writes tag+length+sub-bytes in one go. */
        fun writeMessage(field: Int, block: Writer.() -> Unit) {
            val sub = Writer()
            sub.block()
            writeTag(field, WIRE_LEN)
            writeBytesPayload(sub.toByteArray())
        }

        /** Writes an already-serialized message (e.g. a re-encoded bundle). */
        fun writeMessage(field: Int, serialized: ByteArray) {
            writeTag(field, WIRE_LEN)
            writeBytesPayload(serialized)
        }

        private fun writeBytesPayload(payload: ByteArray) {
            writeVarint(payload.size.toLong())
            buf.write(payload, 0, payload.size)
        }

        fun toByteArray(): ByteArray = buf.toByteArray()
    }

    /** Cursor reader over one serialized message (or sub-message). */
    class Reader(private val bytes: ByteArray) {
        private var pos = 0

        val exhausted: Boolean get() = pos >= bytes.size

        /** Next field as (fieldNumber, wireType), or null at end of message. */
        fun nextField(): Pair<Int, Int>? {
            if (pos >= bytes.size) return null
            val tag = readVarint()
            return ((tag ushr 3).toInt()) to (tag and 0x7).toInt()
        }

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (pos >= bytes.size) throw HarborProtoException("truncated varint")
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b.toLong() and 0x7F) shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift >= 64) {
                    // Malformed over-long varint: drain the continuation bytes
                    // so the rest of the message still parses.
                    while (pos < bytes.size && bytes[pos].toInt() and 0x80 != 0) pos++
                    return result
                }
            }
        }

        fun readInt32(): Int = readVarint().toInt()

        fun readUInt64(): Long = readVarint()

        fun readBool(): Boolean = readVarint() != 0L

        fun readBytes(): ByteArray {
            val len = readVarint().toInt()
            require(len in 0..(bytes.size - pos)) { "truncated length-delimited field ($len bytes at $pos)" }
            val out = ByteArray(len)
            System.arraycopy(bytes, pos, out, 0, len)
            pos += len
            return out
        }

        fun readString(): String = String(readBytes(), Charsets.UTF_8)

        /** Skips one field value of the given wire type. */
        fun skip(wireType: Int) {
            when (wireType) {
                WIRE_VARINT -> readVarint()
                WIRE_64BIT -> pos += 8
                WIRE_LEN -> {
                    val len = readVarint().toInt()
                    require(len in 0..(bytes.size - pos)) { "truncated length-delimited field" }
                    pos += len
                }
                WIRE_32BIT -> pos += 4
                else -> throw HarborProtoException("unsupported wire type $wireType (groups are not proto3)")
            }
        }
    }

    /** Helpers that make parser code read like the .proto it mirrors. */

    fun writer(block: Writer.() -> Unit): ByteArray = Writer().apply(block).toByteArray()

    class HarborProtoException(message: String) : java.io.IOException(message)
}