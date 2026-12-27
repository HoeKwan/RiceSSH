// Derived from Termish (https://github.com/nearmesh/termish), MIT License. See THIRD_PARTY_NOTICES.md.
package com.rice.ssh.mosh

/**
 * Ordered client-side event stream sent through the Mosh state synchronization protocol.
 *
 * Stores terminal input bytes and resize events as a prefix-comparable sequence. Diffs are
 * computed against a previously sent snapshot and encoded as protobuf user messages; snapshots
 * can subtract acknowledged prefixes to keep outstanding state small.
 */
internal class UserStream {
    /** One event in the user stream with value-based equality for prefix comparison. */
    sealed class Event {
        /** A single input byte. */
        class Byte(
            val b: kotlin.Byte,
        ) : Event()

        /** A terminal dimension change event. */
        class Resize(
            val width: Int,
            val height: Int,
        ) : Event()

        /** Compares event sequences element by element. */
        override fun equals(other: Any?): Boolean =
            when {
                this is Byte && other is Byte -> b == other.b
                this is Resize && other is Resize -> width == other.width && height == other.height
                else -> false
            }

        /** Computes a hash consistent with sequence equality. */
        override fun hashCode(): Int =
            when (this) {
                is Byte -> b.toInt()
                is Resize -> 31 * width + height
            }
    }

    /** Ordered event queue backing this stream. */
    private val actions = ArrayDeque<Event>()

    /** Number of events currently retained. */
    val size: Int get() = actions.size

    /** Appends one input byte. */
    fun pushByte(b: Byte) = actions.addLast(Event.Byte(b))

    /** Appends a resize event. */
    fun pushResize(
        width: Int,
        height: Int,
    ) = actions.addLast(Event.Resize(width, height))


    /**
     * Encodes events after the prefix shared with [existing] as a protobuf diff.
     *
     * @throws IllegalStateException When [existing] is not a prefix of this stream.
     */
    fun diffFrom(existing: UserStream): ByteArray {
        var idx = 0
        for (e in existing.actions) {
            check(idx < actions.size && actions[idx] == e) { "UserStream diffFrom: prefix mismatch" }
            idx++
        }
        val events = ArrayList<UserEventOut>()

        var buf = ByteArray(64)
        var len = 0

        fun flushKeys() {
            if (len == 0) return
            events.add(UserEventOut.Keystrokes(buf.copyOf(len)))
            len = 0
        }
        for (i in idx until actions.size) {
            when (val e = actions[i]) {
                is Event.Byte -> {
                    if (len == buf.size) buf = buf.copyOf(buf.size * 2)
                    buf[len++] = e.b
                }
                is Event.Resize -> {
                    flushKeys()
                    events.add(UserEventOut.Resize(e.width, e.height))
                }
            }
        }
        flushKeys()
        if (events.isEmpty()) return ByteArray(0)
        return encodeUserMessage(events)
    }


    /**
     * Removes events in [prefix] from the front of this stream.
     *
     * @throws IllegalStateException When [prefix] does not match the current prefix.
     */
    fun subtract(prefix: UserStream) {
        repeat(prefix.actions.size) {
            check(actions.isNotEmpty() && actions.first() == prefix.actions[it]) {
                "UserStream subtract: prefix mismatch"
            }
            actions.removeFirst()
        }
    }

    override fun equals(other: Any?): Boolean {
        if (other !is UserStream || other.actions.size != actions.size) return false
        for (i in actions.indices) if (actions[i] != other.actions[i]) return false
        return true
    }

    override fun hashCode(): Int = actions.fold(1) { acc, e -> 31 * acc + e.hashCode() }

    /** Returns an independent shallow copy of the event queue. */
    fun copy(): UserStream {
        val c = UserStream()
        for (e in actions) c.actions.addLast(e)
        return c
    }
}
