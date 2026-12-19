package com.decode.app.data.db

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.decode.app.data.model.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

class ProjectDao(private val dbHelper: AppDatabase) {

    private val _projectsFlow = MutableStateFlow<List<Project>>(emptyList())

    init {
        _projectsFlow.value = queryAllProjects()
    }

    fun getAllProjects(): Flow<List<Project>> = _projectsFlow.asStateFlow()

    private fun refreshFlow() {
        _projectsFlow.value = queryAllProjects()
    }

    private fun queryAllProjects(): List<Project> {
        val list = mutableListOf<Project>()
        val db = dbHelper.readableDatabase
        db.rawQuery("SELECT * FROM projects ORDER BY lastOpened DESC", null).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(cursor.toProject())
            }
        }
        return list
    }

    suspend fun getProjectById(id: Long): Project? = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        db.rawQuery("SELECT * FROM projects WHERE id = ?", arrayOf(id.toString())).use { cursor ->
            if (cursor.moveToFirst()) cursor.toProject() else null
        }
    }

    suspend fun insertProject(project: Project): Long = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            if (project.id > 0) {
                put("id", project.id)
            }
            put("name", project.name)
            put("packageName", project.packageName)
            put("versionName", project.versionName)
            put("versionCode", project.versionCode)
            put("sourceApkPath", project.sourceApkPath)
            put("workspacePath", project.workspacePath)
            put("fileSize", project.fileSize)
            put("lastOpened", project.lastOpened)
            put("createdAt", project.createdAt)
        }
        val rowId = db.insertWithOnConflict("projects", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        refreshFlow()
        if (project.id > 0) project.id else rowId
    }

    suspend fun updateProject(project: Project) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            put("name", project.name)
            put("packageName", project.packageName)
            put("versionName", project.versionName)
            put("versionCode", project.versionCode)
            put("sourceApkPath", project.sourceApkPath)
            put("workspacePath", project.workspacePath)
            put("fileSize", project.fileSize)
            put("lastOpened", project.lastOpened)
            put("createdAt", project.createdAt)
        }
        db.update("projects", values, "id = ?", arrayOf(project.id.toString()))
        refreshFlow()
    }

    suspend fun deleteProject(project: Project) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        db.delete("projects", "id = ?", arrayOf(project.id.toString()))
        refreshFlow()
    }

    suspend fun deleteProjectById(id: Long) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        db.delete("projects", "id = ?", arrayOf(id.toString()))
        refreshFlow()
    }

    suspend fun deleteAllProjects() = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        db.delete("projects", null, null)
        refreshFlow()
    }

    suspend fun getProjectCount(): Int = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        db.rawQuery("SELECT COUNT(*) FROM projects", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    private fun Cursor.toProject(): Project {
        return Project(
            id = getLong(getColumnIndexOrThrow("id")),
            name = getString(getColumnIndexOrThrow("name")),
            packageName = getString(getColumnIndexOrThrow("packageName")),
            versionName = getString(getColumnIndexOrThrow("versionName")),
            versionCode = getInt(getColumnIndexOrThrow("versionCode")),
            sourceApkPath = getString(getColumnIndexOrThrow("sourceApkPath")),
            workspacePath = getString(getColumnIndexOrThrow("workspacePath")),
            fileSize = getLong(getColumnIndexOrThrow("fileSize")),
            lastOpened = getLong(getColumnIndexOrThrow("lastOpened")),
            createdAt = getLong(getColumnIndexOrThrow("createdAt"))
        )
    }
}
