// Derived from Termish (https://github.com/nearmesh/termish), MIT License. See THIRD_PARTY_NOTICES.md.
package com.rice.ssh.mosh

import java.util.Base64

/**
 * Encrypts and decrypts Mosh SSP datagrams using AES-128-OCB3.
 *
 * The Mosh key is 16 random bytes encoded as 22 canonical unpadded Base64 characters.
 * Datagram headers carry an 8-byte big-endian sequence number with the direction bit in the
 * most significant bit, followed by a 4-byte nonce prefix and OCB ciphertext plus tag.
 */
internal class MoshCryptoSession(
    keyBase64: String,
) {
    private val ocb: Ocb


    /** Count of OCB blocks encrypted so far, enforced against the 2^47 block limit. */
    private var blocksEncrypted = 0L

    init {


        require(keyBase64.length == 22) { "mosh key must be 22 Base64 characters" }
        val key = Base64.getDecoder().decode(keyBase64)
        require(key.size == 16) { "mosh key must decode to 16 bytes" }
        require(Base64.getEncoder().withoutPadding().encodeToString(key).startsWith(keyBase64)) { "mosh key is not canonical Base64" }
        ocb = Ocb(key)
    }

    /**
     * Decrypted transport packet.
     *
     * @property seq Sequence number with the direction bit stripped.
     * @property timestamp Sender timestamp in milliseconds modulo 65536.
     * @property timestampReply Echoed receiver timestamp, or 0xFFFF when absent.
     * @property payload Fragment bytes.
     */
    class PlainPacket(
        val seq: ULong,
        val timestamp: Int,
        val timestampReply: Int,
        val payload: ByteArray,
    )


    /**
     * Encrypts one client-to-server packet and prepends the sequence and nonce header.
     *
     * @throws IllegalArgumentException When [seq] carries the server direction bit.
     * @throws IllegalStateException When the OCB encrypted-block limit is exceeded.
     */
    fun encrypt(
        seq: ULong,
        timestamp: Int,
        timestampReply: Int,
        payload: ByteArray,
    ): ByteArray {
        require(seq and DIRECTION_BIT == 0uL) { "client-to-server direction bit must be 0" }
        val plain = ByteArray(4 + payload.size)
        plain[0] = (timestamp shr 8).toByte()
        plain[1] = timestamp.toByte()
        plain[2] = (timestampReply shr 8).toByte()
        plain[3] = timestampReply.toByte()
        payload.copyInto(plain, 4)
        val nonce = nonceBytes(seq and SEQUENCE_MASK)
        val ct = ocb.encrypt(nonce, plain)
        blocksEncrypted += (plain.size + 15) / 16
        if (blocksEncrypted shr 47 != 0L) {
            throw IllegalStateException("OCB encrypted-block limit (2^47) reached; terminating session")
        }
        val out = ByteArray(8 + ct.size)
        nonce.copyInto(out, 0, 4, 12)
        ct.copyInto(out, 8)
        return out
    }


    /** Decrypts and authenticates a server-to-client datagram, returning null for invalid input. */
    fun decrypt(datagram: ByteArray): PlainPacket? {
        if (datagram.size < 24) return null
        val nonce = ByteArray(12)
        datagram.copyInto(nonce, 4, 0, 8)
        val plain = ocb.decrypt(nonce, datagram.copyOfRange(8, datagram.size)) ?: return null
        if (plain.size < 4) return null
        val raw = (0..7).fold(0uL) { acc, i -> (acc shl 8) or (datagram[i].toInt() and 0xff).toULong() }

        if (raw and DIRECTION_BIT == 0uL) return null
        val seq = raw and SEQUENCE_MASK
        return PlainPacket(
            seq = seq,
            timestamp = ((plain[0].toInt() and 0xff) shl 8) or (plain[1].toInt() and 0xff),
            timestampReply = ((plain[2].toInt() and 0xff) shl 8) or (plain[3].toInt() and 0xff),
            payload = plain.copyOfRange(4, plain.size),
        )
    }

    /** Builds the 12-byte OCB nonce: four zero bytes followed by the big-endian sequence. */
    private fun nonceBytes(seq: ULong): ByteArray {
        val n = ByteArray(12)
        for (i in 0..7) {
            n[4 + i] = (seq shr (56 - 8 * i)).toByte()
        }
        return n
    }

    /** Sequence bit masks. */
    companion object {

        /** Direction flag; set on server-to-client packets and clear on client-to-server. */
        private val DIRECTION_BIT: ULong = 1uL shl 63
        /** Mask extracting the 63-bit sequence number. */
        private val SEQUENCE_MASK: ULong = ULong.MAX_VALUE xor DIRECTION_BIT
    }
}
