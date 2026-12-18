package com.harsh.peakbud.platform

import okio.BufferedSink
import okio.BufferedSource
import okio.HashingSink
import okio.Path
import okio.blackholeSink
import okio.buffer
import okio.use
import okio.use

/*
 * java.io.File-style helpers over okio, so storage code reads the same on Android and iOS. Each one uses [fileSystem].
 */

val Path.exists: Boolean get() = fileSystem.exists(this)
val Path.isDirectory: Boolean get() = fileSystem.metadataOrNull(this)?.isDirectory == true
val Path.isFile: Boolean get() = fileSystem.metadataOrNull(this)?.isRegularFile == true
/** Size in bytes; 0 when missing, as File.length() does. */
fun Path.length(): Long = fileSystem.metadataOrNull(this)?.size ?: 0L
val Path.extension: String get() = name.substringAfterLast('.', "")

fun Path.listFiles(): List<Path>? = fileSystem.listOrNull(this)
/** Creates the directory and its parents; true when it exists afterwards. */
fun Path.mkdirs(): Boolean = runCatching { fileSystem.createDirectories(this) }.isSuccess && isDirectory
/** Creates only this directory; false when it already exists or its parent is missing. */
fun Path.mkdir(): Boolean = !exists && runCatching { fileSystem.createDirectory(this, mustCreate = true) }.isSuccess
/** True when nothing remains at this path afterwards. */
fun Path.deleteRecursively(): Boolean = runCatching { fileSystem.deleteRecursively(this, mustExist = false) }.isSuccess && !exists
fun Path.delete(): Boolean = runCatching { fileSystem.delete(this, mustExist = false) }.isSuccess && !exists
/** Atomic same-volume rename; false when it failed. */
fun Path.renameTo(target: Path): Boolean = runCatching { fileSystem.atomicMove(this, target) }.isSuccess
fun Path.canonical(): Path = fileSystem.canonicalize(this)

fun Path.readText(): String = fileSystem.read(this) { readUtf8() }
fun Path.readBytes(): ByteArray = fileSystem.read(this) { readByteArray() }
fun Path.writeText(text: String) { fileSystem.write(this) { writeUtf8(text) } }
fun Path.writeBytes(bytes: ByteArray) { fileSystem.write(this) { write(bytes) } }
fun Path.source(): BufferedSource = fileSystem.source(this).buffer()
fun Path.sink(append: Boolean = false): BufferedSink = (if (append) fileSystem.appendingSink(this) else fileSystem.sink(this)).buffer()

/**
 * Copies [input] to [output] 64 KiB at a time, calling [checkpoint] before each chunk (for cancellation) and failing once
 * more than [limit] bytes arrive. Returns the bytes copied.
 */
fun copyBounded(input: BufferedSource, output: BufferedSink, limit: Long, checkpoint: () -> Unit = {},
                message: String = "File exceeds its permitted size", onChunk: (Long) -> Unit = {}): Long {
    val buffer = okio.Buffer()
    var total = 0L
    while (true) {
        checkpoint()
        val count = input.read(buffer, 65536)
        if (count == -1L) break
        total += count
        require(total <= limit) { message }
        output.write(buffer, count)
        onChunk(total)
    }
    output.flush()
    return total
}

/** Lower-case hex SHA-256 of a file, read in chunks with a [checkpoint] between them. */
fun sha256(file: Path, checkpoint: () -> Unit = {}): String {
    val hashing = HashingSink.sha256(blackholeSink())
    file.source().use { input -> hashing.buffer().use { copyBounded(input, it, Long.MAX_VALUE, checkpoint) } }
    return hashing.hash.hex()
}

fun sha256(bytes: ByteArray): String = okio.ByteString.Companion.run { bytes.toByteString() }.sha256().hex()
