package com.ninedroid.app.data.repository

import com.ninedroid.app.data.local.dao.NoteDao
import com.ninedroid.app.data.local.entity.NoteEntity

class NotesRepository(private val dao: NoteDao) {

    suspend fun save(title: String, content: String) {
        val t = title.trim()
        val existing = dao.getByTitle(t)
        dao.insert(
            NoteEntity(
                id = existing?.id ?: 0,
                title = t,
                content = content,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun read(title: String): NoteEntity? = dao.getByTitle(title.trim())

    suspend fun list(): List<NoteEntity> = dao.getAll()

    suspend fun search(query: String): List<NoteEntity> = dao.search(query.trim())

    suspend fun delete(title: String): Boolean = dao.deleteByTitle(title.trim()) > 0
}
