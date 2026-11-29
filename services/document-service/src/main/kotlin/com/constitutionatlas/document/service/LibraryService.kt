package com.constitutionatlas.document.service

import com.constitutionatlas.document.api.DocumentDto
import com.constitutionatlas.document.api.DocumentFolderDto
import com.constitutionatlas.document.api.DocumentPageDto
import com.constitutionatlas.document.api.DocumentTagDto
import com.constitutionatlas.document.repo.DocumentRepository
import com.constitutionatlas.document.repo.LibraryRepository
import com.constitutionatlas.platform.Actor
import com.constitutionatlas.platform.NotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class LibraryService(private val repository: LibraryRepository, private val documents: DocumentService, private val documentRepository: DocumentRepository) {
    /** Validates search scope, ordering and page bounds before loading matching documents. */
    fun search(q: String? = null, folderId: UUID? = null, tagId: UUID? = null, status: String = "active", offset: Int = 0, limit: Int = 30, sort: String = "created", kind: String? = null): DocumentPageDto {
        require(kind == null || kind == "image") { "Invalid media kind" }
        require(status in setOf("active", "archived", "all")) { "Invalid document status" }
        require(offset >= 0 && limit in 1..200 && (q?.length ?: 0) <= 500) { "Invalid search range" }
        require(sort in setOf("title", "key", "year", "created")) { "Invalid sort order" }
        if (folderId != null) folder(folderId)
        if (tagId != null) tag(tagId)
        return repository.search(q, folderId, tagId, status, offset, limit, sort, kind)
    }

    /** Returns active documents for the whole library or one existing folder. */
    fun all(folderId: UUID? = null): List<DocumentDto> {
        if (folderId != null) folder(folderId)
        return repository.all(folderId)
    }

    /** Lists library folders with their membership tag IDs. */
    fun folders(): List<DocumentFolderDto> = repository.folders()

    /** Resolves a folder by ID or raises a missing-folder error. */
    fun folder(id: UUID): DocumentFolderDto = repository.folder(id) ?: throw NotFoundException("Folder not found")

    /** Lists tags available for classifying library documents. */
    fun tags(): List<DocumentTagDto> = repository.tags()

    /** Resolves a library tag by ID or raises a missing-tag error. */
    fun tag(id: UUID): DocumentTagDto = repository.tag(id) ?: throw NotFoundException("Tag not found")

    /** Creates a folder and obtains its backing membership tag in the same transaction. */
    @Transactional
    fun createFolder(name: String, actor: Actor): DocumentFolderDto {
        val clean = name(name)
        val tag = repository.createTag(clean, actor.id)
        return repository.createFolder(clean, tag.id, actor.id)
    }

    /** Validates the new name and returns the updated folder, failing if its ID is unknown. */
    @Transactional
    fun renameFolder(id: UUID, name: String): DocumentFolderDto {
        if (!repository.renameFolder(id, name(name))) throw NotFoundException("Folder not found")
        return folder(id)
    }

    /** Removes the named folder by ID and reports an unknown folder. */
    @Transactional
    fun deleteFolder(id: UUID) {
        if (!repository.deleteFolder(id)) throw NotFoundException("Folder not found")
    }

    /** Creates or retrieves the library tag for a validated name. */
    @Transactional
    fun createTag(name: String, actor: Actor): DocumentTagDto = repository.createTag(name(name), actor.id)

    /** Validates the new tag name and returns the updated tag. */
    @Transactional
    fun renameTag(id: UUID, name: String): DocumentTagDto {
        if (!repository.renameTag(id, name(name))) throw NotFoundException("Tag not found")
        return tag(id)
    }

    /** Assigns a tag and records an event only when the membership is new. */
    @Transactional
    fun addTag(documentId: UUID, tagId: UUID, actor: Actor): DocumentDto {
        documents.get(documentId)
        tag(tagId)
        if (repository.addTag(documentId, tagId, actor.id)) documentRepository.event(documentId, "tag_added:$tagId", actor.id, null)
        return documents.get(documentId)
    }

    /** Removes a tag membership and records an event only when it existed. */
    @Transactional
    fun removeTag(documentId: UUID, tagId: UUID, actor: Actor): DocumentDto {
        documents.get(documentId)
        tag(tagId)
        if (repository.removeTag(documentId, tagId)) documentRepository.event(documentId, "tag_removed:$tagId", actor.id, null)
        return documents.get(documentId)
    }

    /** Resolves the current document that owns a citation key or retained alias. */
    fun keyDocument(key: String): DocumentDto? = documents.keyDocument(key)

    /** Trims library names and rejects empty, overlong or control-character input. */
    private fun name(value: String): String = value.trim().also { require(it.length in 1..120 && it.none { c -> c.isISOControl() }) { "Name must be 1 to 120 characters" } }
}
