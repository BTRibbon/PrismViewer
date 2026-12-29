package com.arjun.gander

import android.content.ContentResolver
import android.net.Uri
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Universal fallback inspector metadata for any binary or unrecognized file format.
 * Reads only the leading magic bytes and a capped streaming SHA-256 hash so even
 * multi-gigabyte attachments open instantly with zero OOM risk.
 */
internal object BinaryInspector {
    private const val HASH_CAP_BYTES = 32L * 1024 * 1024
    private const val MAGIC_HEAD_BYTES = 512

    fun detectFormat(head: ByteArray, ext: String): String {
        fun startsWith(vararg bytes: Int): Boolean =
            head.size >= bytes.size && bytes.indices.all { head[it].toInt() and 0xFF == bytes[it] }

        fun asciiAt(offset: Int, text: String): Boolean =
            head.size >= offset + text.length &&
                text.indices.all { head[offset + it] == text[it].code.toByte() }

        return when {
            startsWith(0x25, 0x50, 0x44, 0x46) -> "PDF Document (%PDF)"
            startsWith(0x50, 0x4B, 0x03, 0x04) -> when (ext) {
                "apk", "apks", "xapk" -> "Android Package (APK / ZIP)"
                "jar" -> "Java Archive (JAR / ZIP)"
                "docx", "docm", "dotx" -> "Word OOXML Container (ZIP)"
                "xlsx", "xlsm", "xlsb", "xltx" -> "Excel OOXML Container (ZIP)"
                "pptx", "pptm", "potx", "ppsx" -> "PowerPoint OOXML Container (ZIP)"
                "epub" -> "EPUB eBook (ZIP)"
                else -> "ZIP Archive (PK\\x03\\x04)"
            }
            startsWith(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07) -> "RAR Archive"
            startsWith(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> "7-Zip Archive (7z)"
            startsWith(0x1F, 0x8B) -> "GZIP Compressed Stream"
            startsWith(0x42, 0x5A, 0x68) -> "BZIP2 Compressed Stream"
            startsWith(0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00) -> "XZ Compressed Stream"
            startsWith(0x28, 0xB5, 0x2F, 0xFD) -> "Zstandard Archive (zstd)"
            asciiAt(257, "ustar") -> "TAR Archive (ustar)"
            startsWith(0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1) -> "Microsoft OLE2 Compound File (.doc/.xls/.ppt/.msg)"
            startsWith(0x7F, 0x45, 0x4C, 0x46) -> "Linux / Android ELF Binary"
            startsWith(0x4D, 0x5A) -> "Windows Executable / DLL (PE/MZ)"
            startsWith(0xCA, 0xFE, 0xBA, 0xBE) -> "Java Class / Mach-O Universal Binary"
            startsWith(0x64, 0x65, 0x78, 0x0A) -> "Android Dalvik Executable (DEX)"
            startsWith(0x00, 0x61, 0x73, 0x6D) -> "WebAssembly Module (WASM)"
            asciiAt(0, "SQLite format 3\u0000") -> "SQLite 3 Database"
            startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "PNG Image"
            startsWith(0xFF, 0xD8, 0xFF) -> "JPEG Image"
            asciiAt(0, "GIF87a") || asciiAt(0, "GIF89a") -> "GIF Image"
            asciiAt(0, "RIFF") && asciiAt(8, "WEBP") -> "WebP Image"
            asciiAt(0, "RIFF") && asciiAt(8, "WAVE") -> "WAV Audio"
            asciiAt(0, "RIFF") && asciiAt(8, "AVI ") -> "AVI Video"
            asciiAt(4, "ftyp") -> "ISO Media Container (MP4/MOV/HEIC/M4A)"
            startsWith(0x1A, 0x45, 0xDF, 0xA3) -> "Matroska / WebM Media"
            asciiAt(0, "ID3") || startsWith(0xFF, 0xFB) || startsWith(0xFF, 0xF3) -> "MP3 Audio"
            asciiAt(0, "fLaC") -> "FLAC Audio"
            asciiAt(0, "OggS") -> "Ogg Container (Audio/Video)"
            startsWith(0x42, 0x4D) -> "BMP Bitmap Image"
            startsWith(0x03, 0x00) && ext == "axml" -> "Android Binary XML"
            startsWith(0x7B, 0x5C, 0x72, 0x74, 0x66) -> "Rich Text Format (RTF)"
            else -> if (ext.isNotBlank()) "Unknown binary (.${ext.uppercase()})" else "Unknown binary data"
        }
    }

    fun inspectJson(
        resolver: ContentResolver,
        uri: Uri,
        name: String,
        ext: String,
        mime: String,
        totalBytes: Long
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var head = ByteArray(0)
        var hashedBytes = 0L
        var truncated = false
        var magicHex = ""
        runCatching {
            resolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(64 * 1024)
                val first = input.head(MAGIC_HEAD_BYTES)
                head = first
                magicHex = first.take(16).joinToString(" ") { "%02X".format(it) }
                if (first.isNotEmpty()) {
                    digest.update(first)
                    hashedBytes += first.size
                }
                while (hashedBytes < HASH_CAP_BYTES) {
                    val toRead = minOf(buf.size.toLong(), HASH_CAP_BYTES - hashedBytes).toInt()
                    val n = input.read(buf, 0, toRead)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    hashedBytes += n
                }
                if (hashedBytes >= HASH_CAP_BYTES && input.read() >= 0) truncated = true
            }
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        return JSONObject().apply {
            put("name", name)
            put("ext", ext)
            put("mime", mime)
            put("size", totalBytes)
            put("detected", detectFormat(head, ext))
            put("magicHex", magicHex)
            put("sha256", sha256)
            put("sha256Truncated", truncated)
            put("hashedBytes", hashedBytes)
        }.toString()
    }
}
