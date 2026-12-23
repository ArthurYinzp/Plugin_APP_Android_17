package com.zpyin.tools.host

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/** Forces a file's content, or a directory's entries (new names and renames), to storage. */
internal fun File.fsync() {
    try {
        FileChannel.open(toPath(), StandardOpenOption.READ).use { it.force(true) }
    } catch (e: IOException) {
        if (!isDirectory) throw e // some file systems can't sync directories
    }
}

/** Makes a finished staging directory survive a power loss; call before renaming it into place. */
internal fun File.fsyncTree() = walkBottomUp().forEach(File::fsync)
