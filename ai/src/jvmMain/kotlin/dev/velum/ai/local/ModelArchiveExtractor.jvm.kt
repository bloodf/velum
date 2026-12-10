package dev.velum.ai.local

import org.apache.commons.compress.archivers.ArchiveEntry
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

actual object ModelArchiveExtractor {
    actual fun isArchive(fileName: String): Boolean {
        val lower = fileName.lowercase()
        return lower.endsWith(".zip") ||
            lower.endsWith(".tar") ||
            lower.endsWith(".tar.gz") ||
            lower.endsWith(".tgz") ||
            lower.endsWith(".tar.bz2") ||
            lower.endsWith(".tbz2")
    }

    actual fun extract(archiveFile: ModelStoreDir, destDir: ModelStoreDir) {
        val src = File(archiveFile.absolutePath)
        require(src.isFile && src.length() > 0L) {
            "Archive missing or empty: ${archiveFile.absolutePath}"
        }
        val dest = File(destDir.absolutePath)
        dest.mkdirs()
        val destCanon = dest.canonicalFile
        openArchiveStream(src).use { archive ->
            var totalExtracted = 0L
            val buf = ByteArray(64 * 1024)
            var entry: ArchiveEntry? = archive.nextEntry
            while (entry != null) {
                if (entry is TarArchiveEntry && !entry.isFile && !entry.isDirectory) {
                    throw IllegalStateException("Refusing non-regular tar entry (link/special): ${entry.name}")
                }
                if (entry is ZipArchiveEntry && entry.isUnixSymlink) {
                    throw IllegalStateException("Refusing symlink zip entry: ${entry.name}")
                }
                val outFile = File(dest, entry.name)
                val outCanon = outFile.canonicalFile
                if (!outCanon.path.startsWith(destCanon.path + File.separator) &&
                    outCanon != destCanon
                ) {
                    throw IllegalStateException(
                        "Refusing archive entry outside dest (zip-slip): ${entry.name}",
                    )
                }
                if (entry.isDirectory) {
                    outCanon.mkdirs()
                } else {
                    if (outCanon == destCanon) {
                        throw IllegalStateException("Refusing file entry colliding with dest root: ${entry.name}")
                    }
                    outCanon.parentFile?.mkdirs()
                    outCanon.outputStream().use { output ->
                        while (true) {
                            val n = archive.read(buf)
                            if (n <= 0) break
                            totalExtracted += n.toLong()
                            if (totalExtracted > MAX_EXTRACTED_BYTES) {
                                throw IllegalStateException("Archive exceeds max extracted size ($MAX_EXTRACTED_BYTES bytes)")
                            }
                            output.write(buf, 0, n)
                        }
                    }
                }
                entry = archive.nextEntry
            }
        }
    }

    private const val MAX_EXTRACTED_BYTES = 4L * 1024L * 1024L * 1024L

    private fun openArchiveStream(src: File): ArchiveInputStream<out ArchiveEntry> {
        val name = src.name.lowercase()
        val raw: InputStream = BufferedInputStream(FileInputStream(src))
        return when {
            name.endsWith(".zip") -> ZipArchiveInputStream(raw)
            name.endsWith(".tar.bz2") || name.endsWith(".tbz2") ->
                TarArchiveInputStream(BZip2CompressorInputStream(raw))
            name.endsWith(".tar.gz") || name.endsWith(".tgz") ->
                TarArchiveInputStream(GzipCompressorInputStream(raw))
            name.endsWith(".tar") -> TarArchiveInputStream(raw)
            else -> {
                raw.close()
                throw IllegalArgumentException("Unsupported archive type: ${src.name}")
            }
        }
    }
}
