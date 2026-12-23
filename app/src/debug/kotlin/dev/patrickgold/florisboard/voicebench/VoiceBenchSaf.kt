/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.patrickgold.florisboard.voicebench

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException

/**
 * Writes files below a folder the tester picked in the system file picker. This is the only way
 * anything leaves the utility: there is no share sheet, no network and no direct file path.
 */
internal class VoiceBenchSafWriter(private val resolver: ContentResolver, tree: Uri) {
    private val root: Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    private val folders = HashMap<String, Uri>()

    /** Creates a folder directly below the picked one and returns it. */
    fun createFolder(name: String): Uri = create(root, DocumentsContract.Document.MIME_TYPE_DIR, name)

    /**
     * Writes [bytes] to [path] below [base], creating the folders on the way. The path uses
     * forward slashes and is made by the utility, never typed by the tester.
     */
    fun write(base: Uri, path: String, bytes: ByteArray) {
        val parts = path.split('/').filter { it.isNotEmpty() }
        require(parts.isNotEmpty() && parts.none { it == "." || it == ".." }) { "bad export path" }
        var parent = base
        var prefix = base.toString()
        for (folder in parts.dropLast(1)) {
            prefix = "$prefix/$folder"
            val current = parent
            parent = folders.getOrPut(prefix) { create(current, DocumentsContract.Document.MIME_TYPE_DIR, folder) }
        }
        // A generic type, so that the provider keeps the file name exactly as given.
        val document = create(parent, GENERIC_TYPE, parts.last())
        val stream = resolver.openOutputStream(document, "w") ?: throw IOException("cannot write ${parts.last()}")
        stream.use { it.write(bytes) }
    }

    private fun create(parent: Uri, mimeType: String, name: String): Uri =
        DocumentsContract.createDocument(resolver, parent, mimeType, name) ?: throw IOException("cannot create $name")

    private companion object {
        const val GENERIC_TYPE = "application/octet-stream"
    }
}
