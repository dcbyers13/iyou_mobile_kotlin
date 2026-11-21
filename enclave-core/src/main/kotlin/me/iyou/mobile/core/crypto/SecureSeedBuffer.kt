package me.iyou.mobile.core.crypto

import me.iyou.mobile.core.domain.models.EnclaveError
import java.util.Arrays

/**
 * Volatile memory container for the 32-byte Ed25519 root seed.
 *
 * Security Invariants:
 * - Always exactly 32 bytes of root entropy.
 * - Explicit volatile zeroization via `Arrays.fill(seedBytes, 0.toByte())` on wipe/close.
 */
class SecureSeedBuffer(bytes: ByteArray) : AutoCloseable {
    private var seedBytes: ByteArray?
    private var isWiped: Boolean = false

    init {
        require(bytes.size == 32) { "SecureSeedBuffer must be initialized with exactly 32 bytes" }
        seedBytes = bytes.copyOf()
    }

    val isValid: Boolean
        @Synchronized get() = !isWiped && seedBytes != null && seedBytes?.size == 32

    @Synchronized
    fun copyBytes(): ByteArray {
        val bytes = seedBytes
        if (isWiped || bytes == null) {
            throw EnclaveError.SessionLocked
        }
        return bytes.copyOf()
    }

    @Synchronized
    fun wipe() {
        if (!isWiped) {
            seedBytes?.let {
                Arrays.fill(it, 0.toByte())
            }
            seedBytes = null
            isWiped = true
        }
    }

    override fun close() {
        wipe()
    }

    protected fun finalize() {
        wipe()
    }
}
