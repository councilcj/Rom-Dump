package com.romdev.infodumper.dump

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ZipExporter {
    fun export(staging: File, outFile: File): Int {
        outFile.parentFile?.mkdirs()
        val part = File(outFile.parentFile, outFile.name + ".part")
        val files = staging.walkTopDown().filter { it.isFile }.toList()
        fun rel(f: File) = f.relativeTo(staging).path.replace(File.separatorChar, '/')
        val sorted = files.sortedWith(compareBy({ rel(it) != "00_INDEX.txt" }, { rel(it) }))
        ZipOutputStream(BufferedOutputStream(FileOutputStream(part))).use { zos ->
            zos.setLevel(Deflater.BEST_COMPRESSION)
            for (f in sorted) {
                val e = ZipEntry(rel(f))
                e.time = f.lastModified()
                zos.putNextEntry(e)
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        if (outFile.exists()) outFile.delete()
        part.renameTo(outFile)
        return sorted.size
    }
}
