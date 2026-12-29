package com.aninya.core.player

private val headerName = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
private val httpStatus = Regex("""\bHTTP(?:/\d(?:\.\d)?| error)?\s+([45]\d{2})\b""", RegexOption.IGNORE_CASE)

internal fun validStreamHeader(name: String, value: String): Boolean =
    headerName.matches(name) && value.none { (it < ' ' && it != '\t') || it == '\u007f' }

/** Forward only the numeric status from native errors, never arbitrary log lines. */
internal fun httpFailureCode(line: String): String? =
    httpStatus.find(line)?.groupValues?.get(1)?.let { "HTTP $it" }
