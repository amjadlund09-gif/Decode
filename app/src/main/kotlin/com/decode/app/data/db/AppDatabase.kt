package com.decode.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class AppDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    private val projectDaoInstance by lazy { ProjectDao(this) }
    private val settingsDaoInstance by lazy { SettingsDao(this) }

    fun projectDao(): ProjectDao = projectDaoInstance
    fun settingsDao(): SettingsDao = settingsDaoInstance

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS projects (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                name TEXT NOT NULL,
                packageName TEXT NOT NULL,
                versionName TEXT NOT NULL,
                versionCode INTEGER NOT NULL,
                sourceApkPath TEXT NOT NULL,
                workspacePath TEXT NOT NULL,
                fileSize INTEGER NOT NULL,
                lastOpened INTEGER NOT NULL,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS settings (
                key TEXT PRIMARY KEY NOT NULL,
                value TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS projects")
        db.execSQL("DROP TABLE IF EXISTS settings")
        onCreate(db)
    }

    companion object {
        private const val DATABASE_NAME = "decode_database"
        private const val DATABASE_VERSION = 1

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = AppDatabase(context.applicationContext)
                INSTANCE = instance
                instance
            }
        }
    }
}
