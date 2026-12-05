package com.voxa.sip.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalTime
import java.time.format.DateTimeFormatter

object SipLogger {
    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val timeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

    fun log(tag: String, message: String) {
        val timestamp = LocalTime.now().format(timeFormat)
        val logLine = "[$timestamp] [$tag] $message"
        _logs.update { current ->
            if (current.size >= 500) {
                current.drop(current.size - 499) + logLine
            } else {
                current + logLine
            }
        }
    }

    fun clear() {
        _logs.value = emptyList()
    }
}
