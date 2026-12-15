package io.github.typekmt.spinlog.core.parser

enum class ImportErrorCode {
    CANNOT_OPEN_FILE,
    CORRUPTED_ZIP,
    UNSUPPORTED_ZIP64,
    NO_HISTORY_FILES,
    MALFORMED_JSON,
    IO_ERROR
}

/**
 * Sanitized import exception that never exposes raw file paths, JSON fragments, or personal data.
 */
class ImportException(
    val code: ImportErrorCode,
    cause: Throwable? = null
) : Exception(code.name, cause)
