package com.voxa.sip.data.repository

import android.content.Context
import com.voxa.sip.data.local.AppDatabase
import com.voxa.sip.data.local.CallLogEntity
import com.voxa.sip.data.model.CallLogEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Room-backed call-log repository with unified 500-entry retention.
 */
class CallLogRepository private constructor(context: Context) {

    private val db = AppDatabase.getDatabase(context)
    private val dao = db.callLogDao()

    val entries: Flow<List<CallLogEntry>> = dao.getAll().map { list ->
        list.map { it.toCallLogEntry() }
    }

    suspend fun insert(entry: CallLogEntry) {
        dao.insert(CallLogEntity.fromCallLogEntry(entry))
        dao.trim(MAX_HISTORY_ENTRIES)
    }

    suspend fun delete(entry: CallLogEntry) {
        dao.delete(CallLogEntity.fromCallLogEntry(entry))
    }

    suspend fun deleteAll() {
        dao.deleteAll()
    }

    companion object {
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
