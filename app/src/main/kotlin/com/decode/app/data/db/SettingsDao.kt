package com.decode.app.data.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.decode.app.data.model.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SettingsDao(private val dbHelper: AppDatabase) {

    suspend fun getSetting(key: String): String? = withContext(Dispatchers.IO) {
        val db = dbHelper.readableDatabase
        db.rawQuery("SELECT value FROM settings WHERE key = ?", arrayOf(key)).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    suspend fun setSetting(setting: AppSettings) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val values = ContentValues().apply {
            put("key", setting.key)
            put("value", setting.value)
        }
        db.insertWithOnConflict("settings", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    suspend fun deleteSetting(key: String) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        db.delete("settings", "key = ?", arrayOf(key))
    }

    suspend fun getAllSettings(): List<AppSettings> = withContext(Dispatchers.IO) {
        val list = mutableListOf<AppSettings>()
        val db = dbHelper.readableDatabase
        db.rawQuery("SELECT key, value FROM settings", null).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(AppSettings(cursor.getString(0), cursor.getString(1)))
            }
        }
        list
    }
}
