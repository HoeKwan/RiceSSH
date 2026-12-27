// Derived from Termish (https://github.com/nearmesh/termish), MIT License. See THIRD_PARTY_NOTICES.md.
package com.rice.ssh.mosh

/** Minimal protobuf wire-format writer for Mosh messages. */
internal class ProtoWriter {
    private val out = ArrayList<Byte>()

    /** Writes a varint field with [field] number and [value]. */
    fun varint(
        field: Int,
        value: ULong,
    ) {
        tag(field, 0)
        var v = value
        while (v >= 0x80uL) {
            out.add(((v and 0x7FuL) or 0x80uL).toByte())
            v = v shr 7
        }
        out.add(v.toByte())
    }

    /** Writes a length-delimited bytes field. */
    fun bytes(
        field: Int,
        data: ByteArray,
    ) {
        tag(field, 2)
        varint0(data.size.toULong())
        data.forEach { out.add(it) }
    }

    /** Writes an embedded message field from another writer. */
    fun message(
        field: Int,
        body: ProtoWriter,
    ) {
        bytes(field, body.toByteArray())
    }

    /** Writes a field key combining field number and wire type. */
    private fun tag(
        field: Int,
        wire: Int,
    ) = varint0(((field shl 3) or wire).toULong())

    /** Writes a bare base-128 varint without a field tag. */
    private fun varint0(v0: ULong) {
        var v = v0
        while (v >= 0x80uL) {
            out.add(((v and 0x7FuL) or 0x80uL).toByte())
            v = v shr 7
        }
        out.add(v.toByte())
    }

    /** Returns all buffered bytes. */
    fun toByteArray(): ByteArray = out.toByteArray()
}

/** Bounds-checked protobuf wire-format reader for Mosh messages. */
internal class ProtoReader(
    data: ByteArray,
) {
    private val buf = data
    private var pos = 0

    /** True when unread bytes remain. */
    val hasMore: Boolean get() = pos < buf.size


    /** Reads the next field number and wire type, or null at end of input. */
    fun nextTag(): Pair<Int, Int>? {
        if (pos >= buf.size) return null
        val v = readVarint()
        return (v shr 3).toInt() to (v and 0x7uL).toInt()
    }

    /** Reads an unsigned base-128 varint. */
    fun readVarint(): ULong {
        var result = 0uL
        var shift = 0
        while (pos < buf.size) {
            val b = buf[pos++].toInt() and 0xff
            result = result or ((b and 0x7f).toULong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
        throw IllegalArgumentException("truncated varint")
    }

    /** Reads a length-delimited byte field. */
    fun readBytes(): ByteArray {
        val len = readVarint().toInt()
        require(pos + len <= buf.size) { "truncated bytes field" }
        val r = buf.copyOfRange(pos, pos + len)
        pos += len
        return r
    }

    /** Skips one field of the given wire type. */
    fun skip(wireType: Int) {
        when (wireType) {
            0 -> readVarint()
            1 -> pos += 8
            2 -> readBytes()
            5 -> pos += 4
            else -> throw IllegalArgumentException("unsupported wire type $wireType")
        }
    }
}
