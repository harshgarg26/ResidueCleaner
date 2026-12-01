package com.dataextract.cleaner

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/** A file or folder, regardless of whether we reach it via java.io.File or the Storage Access Framework. */
interface Node {
    val name: String
    val isDir: Boolean

    /** null = cannot be read (no access). */
    fun children(): List<Node>?
    fun size(): Long
    fun delete(): Boolean
}

class FileNode(private val f: File) : Node {
    override val name: String get() = f.name
    override val isDir: Boolean get() = f.isDirectory

    override fun children(): List<Node>? =
        f.listFiles()?.sortedBy { it.name.lowercase() }?.map { FileNode(it) }

    override fun size(): Long =
        if (f.isFile) f.length() else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    override fun delete(): Boolean = if (f.isDirectory) f.deleteRecursively() else f.delete()
}

class SafNode(
    private val ctx: Context,
    private val tree: Uri,
    private val docId: String,
    override val name: String,
    override val isDir: Boolean,
    private val knownSize: Long
) : Node {

    override fun children(): List<Node>? {
        if (!isDir) return emptyList()
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val out = ArrayList<Node>()
        try {
            val cursor = ctx.contentResolver.query(
                uri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE
                ),
                null, null, null
            ) ?: return null
            cursor.use { c ->
                while (c.moveToNext()) {
                    val mime = c.getString(2)
                    out.add(
                        SafNode(
                            ctx, tree, c.getString(0), c.getString(1) ?: "?",
                            mime == DocumentsContract.Document.MIME_TYPE_DIR,
                            if (c.isNull(3)) 0L else c.getLong(3)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            return null
        }
        return out.sortedBy { it.name.lowercase() }
    }

    override fun size(): Long =
        if (!isDir) knownSize else (children() ?: emptyList()).sumOf { it.size() }

    override fun delete(): Boolean = try {
        DocumentsContract.deleteDocument(
            ctx.contentResolver,
            DocumentsContract.buildDocumentUriUsingTree(tree, docId)
        )
    } catch (e: Exception) {
        false
    }
}
