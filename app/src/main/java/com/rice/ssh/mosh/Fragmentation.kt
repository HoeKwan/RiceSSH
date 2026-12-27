// Derived from Termish (https://github.com/nearmesh/termish), MIT License. See THIRD_PARTY_NOTICES.md.
package com.rice.ssh.mosh

/**
 * One Mosh SSP transport fragment carrying a slice of a compressed instruction.
 *
 * @property id Fragment sequence identifier shared by fragments of one instruction.
 * @property num Zero-based fragment index within the instruction.
 * @property final Whether this fragment is the last one.
 * @property contents Compressed payload slice.
 */
internal class Fragment(
    val id: ULong,
    val num: Int,
    val final: Boolean,
    val contents: ByteArray,
) {
    /** Serializes the 8-byte ID, 16-bit final/num header, and contents. */
    fun toBytes(): ByteArray {
        val out = ByteArray(10 + contents.size)
        for (i in 0..7) out[i] = (id shr (56 - 8 * i)).toByte()
        val combined = (if (final) 0x8000 else 0) or num
        out[8] = (combined shr 8).toByte()
        out[9] = combined.toByte()
        contents.copyInto(out, 10)
        return out
    }

    /** Fragment header length and parser. */
    companion object {
        /** Serialized fragment header size in bytes. */
        const val HEADER_LEN = 10

        /** Parses a fragment from wire bytes and validates the minimum header length. */
        fun parse(data: ByteArray): Fragment {
            require(data.size >= HEADER_LEN)
            val id = (0..7).fold(0uL) { acc, i -> (acc shl 8) or (data[i].toInt() and 0xff).toULong() }
            val combined = ((data[8].toInt() and 0xff) shl 8) or (data[9].toInt() and 0xff)
            return Fragment(
                id = id,
                num = combined and 0x7fff,
                final = combined and 0x8000 != 0,
                contents = data.copyOfRange(HEADER_LEN, data.size),
            )
        }
    }
}

/**
 * Reassembles fragments belonging to one instruction and inflates the payload.
 *
 * Fragments may arrive out of order or duplicate. A new fragment ID discards partial state;
 * a fragment marked final establishes the total count. Completed assemblies are zlib-inflated
 * and parsed into a [TransportInstruction], resetting the assembler for the next instruction.
 */
internal class FragmentAssembly {
    private var fragments = arrayOfNulls<Fragment>(0)
    private var currentId: ULong? = null
    private var arrived = 0
    private var total = -1

    /** Adds a fragment and returns true once all fragments through the final index have arrived. */
    fun addFragment(frag: Fragment): Boolean {
        if (currentId != frag.id) {
            fragments = arrayOfNulls(frag.num + 1)
            fragments[frag.num] = frag
            arrived = 1
            total = -1
            currentId = frag.id
        } else {
            if (fragments.size > frag.num && fragments[frag.num] != null) {

            } else {
                if (fragments.size < frag.num + 1) {
                    fragments = fragments.copyOf(frag.num + 1)
                }
                fragments[frag.num] = frag
                arrived++
            }
        }
        if (frag.final) {
            total = frag.num + 1
            if (fragments.size > total) fragments = fragments.copyOf(total)
        }
        return total != -1 && arrived == total
    }

    /** Assembles, decompresses, and parses the complete instruction, then resets state. */
    fun assembly(): TransportInstruction = TransportInstruction.parse(assembleBytes())

    /** Concatenates all fragments and zlib-decompresses the result. */
    private fun assembleBytes(): ByteArray {
        val parts = fragments.map { it!!.contents }
        val encoded = ByteArray(parts.sumOf { it.size })
        var off = 0
        for (p in parts) {
            p.copyInto(encoded, off)
            off += p.size
        }
        fragments = arrayOfNulls(0)
        arrived = 0
        total = -1
        return zlibDecompress(encoded)
    }
}

/**
 * Slices serialized transport instructions into MTU-sized compressed fragments.
 *
 * Reuses the instruction ID while the old/new/ack/throwaway header and MTU stay unchanged,
 * as required by the Mosh state-diff protocol; otherwise allocates a new ID.
 */
internal class Fragmenter {
    private var nextInstructionId = 0uL
    private var lastInstruction: TransportInstruction? = null
    private var lastMtu = -1

    /**
     * Compresses and slices [inst] for [mtu]-byte datagrams.
     *
     * @param inst Instruction to fragment.
     * @param mtu Datagram payload budget in bytes.
     * @return Ordered fragments with a final flag on the last slice.
     * @throws IllegalStateException When the diff changes for repeated old/new numbers or the
     * fragment count exceeds 32767.
     */
    fun makeFragments(
        inst: TransportInstruction,
        mtu: Int,
    ): List<Fragment> {
        val usable = mtu - Fragment.HEADER_LEN
        val last = lastInstruction

        if (last != null && inst.oldNum == last.oldNum && inst.newNum == last.newNum) {
            check(inst.diff.contentEquals(last.diff)) { "diff mismatch for identical old/new numbers" }
        }
        if (last == null || !inst.sameHeaderAs(last) || lastMtu != usable) {
            nextInstructionId++
        }
        lastInstruction = inst
        lastMtu = usable
        return sliceToFragments(inst.serialize(), mtu, nextInstructionId)
    }

    /** Zlib-compresses [payload] and splits it into fragments tagged with [id]. */
    private fun sliceToFragments(
        payload: ByteArray,
        mtu: Int,
        id: ULong,
    ): List<Fragment> {
        val usable = mtu - Fragment.HEADER_LEN
        val compressed = zlibCompress(payload)
        val out = ArrayList<Fragment>()
        var num = 0
        var off = 0
        while (off < compressed.size) {
            check(num < 0x8000) { "fragment limit exceeded (the high bit of fragment_num is the final flag)" }
            val end = minOf(off + usable, compressed.size)
            out.add(Fragment(id, num++, end == compressed.size, compressed.copyOfRange(off, end)))
            off = end
        }
        return out
    }
}
