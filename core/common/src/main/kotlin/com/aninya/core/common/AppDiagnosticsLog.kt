package com.aninya.core.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DiagnosticLevel(val badge: String) {
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERR"),
}

data class DiagnosticLogEntry(
    val timestampMs: Long,
    val level: DiagnosticLevel,
    val tag: String,
    val message: String,
) {
    fun formatLine(): String {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMs))
        return "[$ts][${level.badge}][$tag] $message"
    }
}

/**
 * Кольцевой буфер диагностических событий приложения (плеер, сеть, расширения, трекеры).
 * Автоматически маскирует токены, пароли и заголовки авторизации перед сохранением.
 */
object AppDiagnosticsLog {
    private const val MAX_ENTRIES = 200
    private val lock = Any()
    private val buffer = ArrayDeque<DiagnosticLogEntry>(MAX_ENTRIES)
    private val _entries = MutableStateFlow<List<DiagnosticLogEntry>>(emptyList())
    val entries: StateFlow<List<DiagnosticLogEntry>> = _entries.asStateFlow()

    private val REDACT_PATTERNS = listOf(
        Regex("(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]+") to "$1<REDACTED>",
        Regex("(?i)(Basic\\s+)[A-Za-z0-9._~+/=-]+") to "$1<REDACTED>",
        Regex("(?i)(access_token|refresh_token|client_secret|password|passwd|cookie|authorization)([\"'\\s:=]+)([^&\\s,;\"']+)") to "$1$2<REDACTED>",
        Regex("(https?://[^/\\s:@]+:)([^@/\\s]+)(@)") to "$1<REDACTED>$3",
    )

    fun info(tag: String, message: String) = record(DiagnosticLevel.INFO, tag, message)

    fun warn(tag: String, message: String, error: Throwable? = null) =
        record(DiagnosticLevel.WARN, tag, message, error)

    fun error(tag: String, message: String, error: Throwable? = null) =
        record(DiagnosticLevel.ERROR, tag, message, error)

    fun record(
        level: DiagnosticLevel,
        tag: String,
        message: String,
        error: Throwable? = null,
    ) {
        val raw = buildString {
            append(message.trim())
            if (error != null) {
                val errMsg = error.message?.takeIf { it.isNotBlank() } ?: error::class.java.simpleName
                if (!message.contains(errMsg)) {
                    append(" (")
                    append(error::class.java.simpleName)
                    append(": ")
                    append(errMsg)
                    append(')')
                }
            }
        }
        val clean = redactSecrets(raw).take(600)
        val entry = DiagnosticLogEntry(
            timestampMs = System.currentTimeMillis(),
            level = level,
            tag = tag.take(24),
            message = clean,
        )
        synchronized(lock) {
            if (buffer.size >= MAX_ENTRIES) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            _entries.value = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
        }
    }

    fun exportText(): String {
        val snapshot = synchronized(lock) { buffer.toList() }
        if (snapshot.isEmpty()) return "AniNya Diagnostics: нет записей"
        return snapshot.joinToString("\n") { it.formatLine() }
    }

    fun redactSecrets(input: String): String {
        var result = input
        for ((pattern, replacement) in REDACT_PATTERNS) {
            result = pattern.replace(result, replacement)
        }
        return result
    }
}
