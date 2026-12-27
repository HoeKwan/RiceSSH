// Derived from Termish (https://github.com/nearmesh/termish), MIT License. See THIRD_PARTY_NOTICES.md.
package com.rice.ssh.mosh

/**
 * AES-128-OCB3 authenticated encryption as used by the Mosh SSP protocol.
 *
 * Precomputes the L_*, L_$, and L_i offset masks. Encryption returns ciphertext followed by a
 * 16-byte tag; decryption verifies the tag in constant time over all 16 bytes and returns null
 * on authentication failure.
 */
internal class Ocb(
    key: ByteArray,
) {
    private val aes = Aes128(key)


    /** L_* mask derived from encrypting the zero block. */
    private val lStar = ByteArray(16)
    /** L_$ mask used to derive the final authentication tag. */
    private val lDollar = ByteArray(16)
    /** Precomputed L_i offset masks for block counters up to 2^64. */
    private val l = Array(64) { ByteArray(16) }

    init {
        val zero = ByteArray(16)
        aes.encryptBlock(zero, 0, lStar, 0)
        doubleBlock(lStar, lDollar)
        doubleBlock(lStar, l[0])
        for (i in 1 until l.size) {
            doubleBlock(l[i - 1], l[i])
        }
    }


    /** Multiplies a 128-bit block by x in GF(2^128) using the OCB reduction polynomial. */
    private fun doubleBlock(
        input: ByteArray,
        output: ByteArray,
    ) {
        var carry = 0
        for (i in 15 downTo 0) {
            val v = input[i].toInt() and 0xff
            output[i] = ((v shl 1) or carry).toByte()
            carry = (v ushr 7) and 1
        }
        if (carry != 0) output[15] = (output[15].toInt() xor 0x87).toByte()
    }

    /** Counts trailing zero bits in [n], used to select the L_i offset mask. */
    private fun ntz(n: Int): Int {
        var x = n
        var c = 0
        while (x and 1 == 0) {
            x = x ushr 1
            c++
        }
        return c
    }

    /** XORs a 16-byte block at [aOff] with [b] into [out]. */
    private fun xorBlock(
        a: ByteArray,
        aOff: Int,
        b: ByteArray,
        out: ByteArray,
        outOff: Int,
    ) {
        for (i in 0..15) out[outOff + i] = (a[aOff + i].toInt() xor b[i].toInt()).toByte()
    }

    /** XORs three 16-byte blocks into [out]. */
    private fun xor3(
        a: ByteArray,
        aOff: Int,
        b: ByteArray,
        c: ByteArray,
        out: ByteArray,
        outOff: Int,
    ) {
        for (i in 0..15) out[outOff + i] = (a[aOff + i].toInt() xor b[i].toInt() xor c[i].toInt()).toByte()
    }



    /** Computes the initial OCB offset from a 12-byte nonce. */
    private fun initialOffset(nonce: ByteArray): ByteArray {
        require(nonce.size == 12)
        val nonceBlock = ByteArray(16)
        nonceBlock[3] = 1
        nonce.copyInto(nonceBlock, 4)
        val bottom = nonceBlock[15].toInt() and 0x3f

        val masked = nonceBlock.copyOf()
        masked[15] = (masked[15].toInt() and 0xC0).toByte()
        val ktop = ByteArray(16)
        aes.encryptBlock(masked, 0, ktop, 0)

        val stretch = ByteArray(24)
        ktop.copyInto(stretch, 0, 0, 16)
        for (i in 0..7) {
            stretch[16 + i] = (ktop[i].toInt() xor ktop[i + 1].toInt()).toByte()
        }
        val offset = ByteArray(16)
        val byteShift = bottom / 8
        val bitShift = bottom % 8
        for (i in 0..15) {
            val idx = i + byteShift
            val b1 = stretch[idx].toInt() and 0xff
            val b2 = if (idx + 1 < 24) stretch[idx + 1].toInt() and 0xff else 0
            offset[i] =
                if (bitShift == 0) {
                    b1.toByte()
                } else {
                    (((b1 shl bitShift) and 0xff) or (b2 ushr (8 - bitShift))).toByte()
                }
        }
        return offset
    }


    /** Encrypts [plaintext] with [nonce] and returns ciphertext followed by a 16-byte tag. */
    fun encrypt(
        nonce: ByteArray,
        plaintext: ByteArray,
    ): ByteArray {
        val out = ByteArray(plaintext.size + 16)
        val offset = initialOffset(nonce)
        val checksum = ByteArray(16)
        val tmp = ByteArray(16)
        val blockCount = plaintext.size / 16

        for (i in 0 until blockCount) {
            xorInto(offset, l[ntz(i + 1) + 1])
            xorBlock(plaintext, i * 16, offset, tmp, 0)
            aes.encryptBlock(tmp, 0, tmp, 0)
            xorBlock(tmp, 0, offset, out, i * 16)
            xorInto(checksum, plaintext, i * 16)
        }


        val rem = plaintext.size % 16
        if (rem != 0) {
            xorInto(offset, lStar)
            val pad = ByteArray(16)
            aes.encryptBlock(offset.copyOf(), 0, pad, 0)
            for (i in 0 until rem) {
                out[blockCount * 16 + i] = (plaintext[blockCount * 16 + i].toInt() xor pad[i].toInt()).toByte()
                checksum[i] = (checksum[i].toInt() xor plaintext[blockCount * 16 + i].toInt()).toByte()
            }
            checksum[rem] = (checksum[rem].toInt() xor 0x80).toByte()
        }


        xor3(checksum, 0, offset, lDollar, tmp, 0)
        aes.encryptBlock(tmp, 0, tmp, 0)
        tmp.copyInto(out, plaintext.size, 0, 16)
        return out
    }


    /** Verifies and decrypts ciphertext-plus-tag with [nonce], returning plaintext or null on failure. */
    fun decrypt(
        nonce: ByteArray,
        ciphertextAndTag: ByteArray,
    ): ByteArray? {
        require(ciphertextAndTag.size >= 16)
        val ctLen = ciphertextAndTag.size - 16
        val plain = ByteArray(ctLen)
        val offset = initialOffset(nonce)
        val checksum = ByteArray(16)
        val tmp = ByteArray(16)
        val blockCount = ctLen / 16

        for (i in 0 until blockCount) {
            xorInto(offset, l[ntz(i + 1) + 1])
            xorBlock(ciphertextAndTag, i * 16, offset, tmp, 0)
            aes.decryptBlock(tmp, 0, tmp, 0)
            xorBlock(tmp, 0, offset, plain, i * 16)
            xorInto(checksum, plain, i * 16)
        }

        val rem = ctLen % 16
        if (rem != 0) {
            xorInto(offset, lStar)
            val pad = ByteArray(16)
            aes.encryptBlock(offset.copyOf(), 0, pad, 0)
            for (i in 0 until rem) {
                val p = ciphertextAndTag[blockCount * 16 + i].toInt() xor pad[i].toInt()
                plain[blockCount * 16 + i] = p.toByte()
                checksum[i] = (checksum[i].toInt() xor p).toByte()
            }
            checksum[rem] = (checksum[rem].toInt() xor 0x80).toByte()
        }

        xor3(checksum, 0, offset, lDollar, tmp, 0)
        aes.encryptBlock(tmp, 0, tmp, 0)
        for (i in 0..15) {
            if (tmp[i] != ciphertextAndTag[ctLen + i]) return null
        }
        return plain
    }

    /** XORs one 16-byte block into an accumulator at offset zero. */
    private fun xorInto(
        acc: ByteArray,
        other: ByteArray,
    ) {
        for (i in 0..15) acc[i] = (acc[i].toInt() xor other[i].toInt()).toByte()
    }

    private fun xorInto(
        acc: ByteArray,
        other: ByteArray,
        otherOff: Int,
    ) {
        for (i in 0..15) acc[i] = (acc[i].toInt() xor other[otherOff + i].toInt()).toByte()
    }
}
