package com.decode.app.engine.elf

object ElfDisassembler {

    const val ARCH_ARM = 0
    const val ARCH_ARM64 = 1

    const val MODE_ARM = 0
    const val MODE_THUMB = 1
    const val MODE_ARM_V8 = 2

    private val loadError: String? = try {
        System.loadLibrary("elf_capstone")
        null
    } catch (t: Throwable) {
        t.message ?: t.javaClass.simpleName
    }

    fun isAvailable(): Boolean = loadError == null

    fun unavailableReason(): String? = loadError

    data class Instruction(
        val address: Long,
        val bytes: String,
        val mnemonic: String,
        val operands: String
    )

    fun disassemble(
        code: ByteArray,
        offset: Int,
        length: Int,
        address: Long,
        arch: Int,
        mode: Int,
        maxInstructions: Int = 20000
    ): Result<List<Instruction>> {
        if (loadError != null) {
            return Result.failure(IllegalStateException("Capstone JNI उपलब्ध नहीं: $loadError"))
        }
        if (offset < 0 || offset >= code.size) {
            return Result.success(emptyList())
        }
        return try {
            val safeLength = minOf(length, code.size - offset)
            val raw = nativeDisassemble(code, offset, safeLength, address, arch, mode, maxInstructions)
                ?: return Result.success(emptyList())
            val parsed = raw.mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size < 4) return@mapNotNull null
                Instruction(
                    address = parts[0].removePrefix("0x").toLongOrNull(16) ?: 0L,
                    bytes = parts[1],
                    mnemonic = parts[2],
                    operands = parts[3]
                )
            }
            Result.success(parsed)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private external fun nativeDisassemble(
        data: ByteArray,
        offset: Int,
        length: Int,
        address: Long,
        arch: Int,
        mode: Int,
        maxInstructions: Int
    ): Array<String>?
}
