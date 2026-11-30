package com.constitutionatlas.editor.client

interface SearchIndexClient {
    /** Requests a rebuild of the public search index. */
    fun reindex()
}
