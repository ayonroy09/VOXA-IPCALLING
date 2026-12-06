package com.voxa.sip.data.repository

import android.content.Context
import android.util.Log
import com.voxa.sip.data.local.AppDatabase
import com.voxa.sip.data.local.CallLogEntity
import com.voxa.sip.data.model.CallLogEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/**
 * Room-backed call-log repository with unified 500-entry retention.
 */
class CallLogRepository private constructor(context: Context) {

    private val db = AppDatabase.getDatabase(context)
    private val dao = db.callLogDao()

    // A database that fails to open or read (failed migration, corrupt row, full disk)
    // used to throw inside the ViewModel's collector and take the whole app down.
    // Missing history is recoverable; a process kill during a call is not.
    val entries: Flow<List<CallLogEntry>> = dao.getAll().map { list ->
        list.map { it.toCallLogEntry() }
    }.catch { e ->
        Log.e(TAG, "Failed to read call history: ${e.message}", e)
        emit(emptyList())
    }

    suspend fun insert(entry: CallLogEntry) {
        try {
            dao.insert(CallLogEntity.fromCallLogEntry(entry))
            dao.trim(MAX_HISTORY_ENTRIES)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write call history entry: ${e.message}", e)
        }
    }

    suspend fun insertAll(entries: List<CallLogEntry>) {
        if (entries.isEmpty()) return
        try {
            dao.insertAll(entries.map(CallLogEntity::fromCallLogEntry))
            dao.trim(MAX_HISTORY_ENTRIES)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write call history entries: ${e.message}", e)
        }
    }

    suspend fun delete(entry: CallLogEntry) {
        try {
            dao.delete(CallLogEntity.fromCallLogEntry(entry))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete call history entry: ${e.message}", e)
        }
    }

    suspend fun deleteAll() {
        try {
            dao.deleteAll()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear call history: ${e.message}", e)
        }
    }

    companion object {
        private const val TAG = "CallLogRepo"
        const val MAX_HISTORY_ENTRIES = 500

        @Volatile
        private var INSTANCE: CallLogRepository? = null

        fun getInstance(context: Context): CallLogRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: CallLogRepository(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
