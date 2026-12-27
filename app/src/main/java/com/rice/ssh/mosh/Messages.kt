// Derived from Termish (https://github.com/nearmesh/termish), MIT License. See THIRD_PARTY_NOTICES.md.
package com.rice.ssh.mosh

/** Transport protocol version negotiated in every instruction; Mosh 1.x uses version 2. */
internal const val MOSH_PROTOCOL_VERSION = 2

/**
 * Protobuf transport instruction exchanged between client and server.
 *
 * Carries protocol version, state sequence bounds, acknowledgment and throwaway numbers, an
 * encoded [UserStream] diff, and optional random chaff padding.
 */
internal class TransportInstruction(
    var protocolVersion: Int = MOSH_PROTOCOL_VERSION,
    var oldNum: ULong = 0u,
    var newNum: ULong = 0u,
    var ackNum: ULong = 0u,
    var throwawayNum: ULong = 0u,
    var diff: ByteArray = ByteArray(0),
    var chaff: ByteArray = ByteArray(0),
) {
    /** Serializes the instruction as protobuf fields 1-7. */
    fun serialize(): ByteArray {
        val w = ProtoWriter()
        w.varint(1, protocolVersion.toULong())
        w.varint(2, oldNum)
        w.varint(3, newNum)
        w.varint(4, ackNum)
        w.varint(5, throwawayNum)
        w.bytes(6, diff)
        w.bytes(7, chaff)
        return w.toByteArray()
    }


    /** Returns true when header fields that affect fragment-ID reuse are equal; excludes diff. */
    fun sameHeaderAs(other: TransportInstruction): Boolean =
        oldNum == other.oldNum &&
            newNum == other.newNum &&
            ackNum == other.ackNum &&
            throwawayNum == other.throwawayNum &&
            protocolVersion == other.protocolVersion &&
            chaff.contentEquals(other.chaff)

    /** Protobuf parsing for transport instructions. */
    companion object {
        /** Parses a transport instruction, skipping unknown fields. */
        fun parse(data: ByteArray): TransportInstruction {
            val inst = TransportInstruction(protocolVersion = 0)
            val r = ProtoReader(data)
            while (true) {
                val (field, wire) = r.nextTag() ?: break
                when (field) {
                    1 -> inst.protocolVersion = r.readVarint().toInt()
                    2 -> inst.oldNum = r.readVarint()
                    3 -> inst.newNum = r.readVarint()
                    4 -> inst.ackNum = r.readVarint()
                    5 -> inst.throwawayNum = r.readVarint()
                    6 -> inst.diff = r.readBytes()
                    7 -> inst.chaff = r.readBytes()
                    else -> r.skip(wire)
                }
            }
            return inst
        }
    }
}

/** Client-to-server input events encoded into a user stream diff. */
internal sealed class UserEventOut {
    /** Raw terminal input bytes to append to the user stream. */
    class Keystrokes(
        val keys: ByteArray,
    ) : UserEventOut()

    /** Terminal dimensions to append to the user stream. */
    /** Authoritative terminal dimensions chosen by the server. */
    class Resize(
        val width: Int,
        val height: Int,
    ) : UserEventOut()
}

/**
 * Encodes client events into an outer Mosh message wrapping a user-stream instruction.
 *
 * Consecutive keystrokes are coalesced into one keystroke message; a resize flushes pending
 * keys first and is emitted as its own resize message.
 */
internal fun encodeUserMessage(events: List<UserEventOut>): ByteArray {
    val outer = ProtoWriter()
    var pendingKeys: ByteArray? = null

    fun flushKeys() {
        val keys = pendingKeys ?: return
        pendingKeys = null
        val stroke = ProtoWriter()
        stroke.bytes(4, keys)
        val inst = ProtoWriter()
        inst.message(2, stroke)
        outer.message(1, inst)
    }

    for (e in events) {
        when (e) {
            is UserEventOut.Keystrokes -> {
                pendingKeys = (pendingKeys ?: ByteArray(0)) + e.keys
            }
            is UserEventOut.Resize -> {
                flushKeys()
                val resize = ProtoWriter()
                resize.varint(5, e.width.toULong())
                resize.varint(6, e.height.toULong())
                val inst = ProtoWriter()
                inst.message(3, resize)
                outer.message(1, inst)
            }
        }
    }
    flushKeys()
    return outer.toByteArray()
}

/** Server-to-client events decoded from a user-stream diff. */
internal sealed class HostEventIn {
    /** Terminal output bytes to write to the emulator. */
    class HostBytes(
        val bytes: ByteArray,
    ) : HostEventIn()

    class Resize(
        val width: Int,
        val height: Int,
    ) : HostEventIn()

    /** Server echo acknowledgment sequence number. */
    class EchoAck(
        val echoAckNum: ULong,
    ) : HostEventIn()
}

/** Decodes host output, resize, and echo-ack events from a diff payload, skipping unknown fields. */
internal fun decodeHostMessage(data: ByteArray): List<HostEventIn> {
    val out = ArrayList<HostEventIn>()
    val r = ProtoReader(data)
    while (true) {
        val (field, wire) = r.nextTag() ?: break
        if (field != 1 || wire != 2) {
            r.skip(wire)
            continue
        }
        val instBytes = r.readBytes()
        val ir = ProtoReader(instBytes)
        while (true) {
            val (f, w) = ir.nextTag() ?: break
            when (f) {
                2 -> {
                    val hb = ProtoReader(ir.readBytes())
                    while (true) {
                        val (hf, hw) = hb.nextTag() ?: break
                        if (hf == 4) out.add(HostEventIn.HostBytes(hb.readBytes())) else hb.skip(hw)
                    }
                }
                3 -> {
                    var width = 0
                    var height = 0
                    val rs = ProtoReader(ir.readBytes())
                    while (true) {
                        val (rf, rw) = rs.nextTag() ?: break
                        when (rf) {
                            5 -> width = rs.readVarint().toInt()
                            6 -> height = rs.readVarint().toInt()
                            else -> rs.skip(rw)
                        }
                    }
                    out.add(HostEventIn.Resize(width, height))
                }
                7 -> {
                    val ea = ProtoReader(ir.readBytes())
                    while (true) {
                        val (ef, ew) = ea.nextTag() ?: break
                        if (ef == 8) out.add(HostEventIn.EchoAck(ea.readVarint())) else ea.skip(ew)
                    }
                }
                else -> ir.skip(w)
            }
        }
    }
    return out
}
