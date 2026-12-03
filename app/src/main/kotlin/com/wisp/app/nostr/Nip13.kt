package com.wisp.app.nostr

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * NIP-13: Proof of Work
 *
 * Mining a nonce that makes the event ID hash start with a target number
 * of leading zero bits, used as a spam-deterrence signal.
 */
object Nip13 {

    data class MineResult(val tags: List<List<String>>, val createdAt: Long)

    /**
     * Count leading zero bits directly from a raw 32-byte SHA-256 digest.
     */
    fun countLeadingZeroBits(hash: ByteArray): Int {
        var bits = 0
        for (b in hash) {
            val v = b.toInt() and 0xFF
            if (v == 0) {
                bits += 8
            } else {
                bits += Integer.numberOfLeadingZeros(v) - 24
                break
            }
        }
        return bits
    }

    /**
     * Count leading zero bits from a hex event ID.
     * Each '0' hex char = 4 zero bits. First non-zero nibble contributes
     * partial bits via leading zeros of that nibble.
     */
    fun countLeadingZeroBits(eventIdHex: String): Int {
        var bits = 0
        for (c in eventIdHex) {
            val nibble = Character.digit(c, 16)
            if (nibble == 0) {
                bits += 4
            } else {
                // Count leading zeros of the 4-bit nibble
                bits += when {
                    nibble < 2 -> 3  // 0001
                    nibble < 4 -> 2  // 001x
                    nibble < 8 -> 1  // 01xx
                    else -> 0        // 1xxx
                }
                break
            }
        }
        return bits
    }

    /**
     * Extract the committed difficulty from a nonce tag: ["nonce", "<value>", "<difficulty>"]
     * Returns null if no valid nonce tag is present.
     */
    fun getCommittedDifficulty(event: NostrEvent): Int? {
        val nonceTag = event.tags.firstOrNull { it.size >= 3 && it[0] == "nonce" }
            ?: return null
        return nonceTag[2].toIntOrNull()
    }

    /**
     * Verify proof of work on an event. Returns actual leading zero bits
     * if the event has a nonce tag and meets its committed difficulty, else 0.
     */
    fun verifyDifficulty(event: NostrEvent): Int {
        val committed = getCommittedDifficulty(event) ?: return 0
        val actual = countLeadingZeroBits(event.id)
        return if (actual >= committed) actual else 0
    }

    private fun buildCanonicalPrefixBytes(
        pubkeyHex: String,
        createdAt: Long,
        kind: Int,
        tags: List<List<String>>
    ): ByteArray {
        val s = buildString(256) {
            append("[0,\"")
            append(pubkeyHex)
            append("\",")
            append(createdAt)
            append(',')
            append(kind)
            append(",[")
            for (i in tags.indices) {
                if (i > 0) append(',')
                val tag = tags[i]
                append('[')
                for (j in tag.indices) {
                    if (j > 0) append(',')
                    append('"')
                    appendJsonEscaped(tag[j])
                    append('"')
                }
                append(']')
            }
            if (tags.isNotEmpty()) append(',')
            append("[\"nonce\",\"")
        }
        return s.toByteArray(Charsets.UTF_8)
    }

    private fun buildCanonicalSuffixBytes(
        targetDifficulty: Int,
        content: String
    ): ByteArray {
        val s = buildString(256) {
            append("\",\"")
            append(targetDifficulty)
            append("\"]],\"")
            appendJsonEscaped(content)
            append("\"]")
        }
        return s.toByteArray(Charsets.UTF_8)
    }

    private fun writeAsciiLong(value: Long, buf: ByteArray): Int {
        if (value == 0L) {
            buf[buf.lastIndex] = '0'.code.toByte()
            return buf.lastIndex
        }
        var v = value
        var idx = buf.size
        while (v > 0L) {
            idx--
            buf[idx] = ('0'.code + (v % 10L).toInt()).toByte()
            v /= 10L
        }
        return idx
    }

    /**
     * Mine a nonce that produces an event ID with at least [targetDifficulty] leading zero bits.
     *
     * Uses pre-serialized immutable JSON prefix/suffix UTF-8 segments, raw SHA-256 byte
     * counting (zero per-hash String/List allocations), and parallel worker coroutines when
     * [targetDifficulty] >= 10.
     *
     * @return [MineResult] with final tags (including winning nonce) and the pinned createdAt.
     */
    suspend fun mine(
        pubkeyHex: String,
        kind: Int,
        content: String,
        tags: List<List<String>>,
        targetDifficulty: Int,
        createdAt: Long = System.currentTimeMillis() / 1000,
        onProgress: ((attempts: Long) -> Unit)? = null
    ): MineResult {
        val prefixBytes = buildCanonicalPrefixBytes(pubkeyHex, createdAt, kind, tags)
        val suffixBytes = buildCanonicalSuffixBytes(targetDifficulty, content)
        val workers = if (targetDifficulty >= 10) {
            (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
        } else {
            1
        }

        val found = AtomicBoolean(false)
        val winningNonce = AtomicLong(-1L)
        val totalAttempts = AtomicLong(0L)

        suspend fun runWorker(workerId: Int, stride: Long) {
            val digest = MessageDigest.getInstance("SHA-256")
            val hashBuf = ByteArray(32)
            val nonceBuf = ByteArray(24)
            var nonce = workerId.toLong()
            var localCount = 0L

            while (!found.get()) {
                if ((localCount and 1023L) == 0L) {
                    coroutineContext.ensureActive()
                    if (localCount > 0L && (localCount and 4095L) == 0L) {
                        yield()
                    }
                    if (localCount > 0L && onProgress != null) {
                        val next = totalAttempts.addAndGet(1024L)
                        val prev = next - 1024L
                        if (prev / 10_000L < next / 10_000L) {
                            onProgress.invoke(next)
                        }
                    }
                }

                val startIdx = writeAsciiLong(nonce, nonceBuf)
                digest.reset()
                digest.update(prefixBytes)
                digest.update(nonceBuf, startIdx, nonceBuf.size - startIdx)
                digest.update(suffixBytes)
                digest.digest(hashBuf, 0, 32)

                if (countLeadingZeroBits(hashBuf) >= targetDifficulty) {
                    if (found.compareAndSet(false, true)) {
                        winningNonce.set(nonce)
                    }
                    return
                }

                nonce += stride
                localCount++
            }
        }

        if (workers == 1) {
            runWorker(0, 1L)
        } else {
            coroutineScope {
                for (w in 0 until workers) {
                    launch {
                        runWorker(w, workers.toLong())
                    }
                }
            }
        }

        val win = winningNonce.get()
        check(win >= 0L) { "PoW mining exited without finding a nonce" }
        val mineTags = tags + listOf(listOf("nonce", win.toString(), targetDifficulty.toString()))
        return MineResult(tags = mineTags, createdAt = createdAt)
    }
}
