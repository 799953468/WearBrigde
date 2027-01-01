package com.alfred.wearbridge.core.camera

import java.io.File

/**
 * Pure-JVM security validator and shell-quoting policy for Galaxy Watch Voice Recorder imports
 * into Xiaomi Sound Recorder (`/sdcard/MIUI/sound_recorder/`).
 *
 * Defends against:
 * - Path traversal (`..`, mixed separators, escaping allowed recording roots)
 * - Control / NUL bytes and shell metacharacter injection in Root `cp` fallback commands
 * - Non-audio or hidden temp files (e.g. Samsung's in-flight `.recording.m4a` temp file)
 */
object VoiceRecorderPathPolicy {

    /** Allowed source directories where `watchuniteplugin` writes watch recordings. */
    val DEFAULT_ALLOWED_SOURCE_ROOTS: List<String> = listOf(
        "/sdcard/Recordings/",
        "/storage/emulated/0/Recordings/",
    )

    /** Allowed user-configurable archive roots on shared external storage. */
    val ALLOWED_CUSTOM_TARGET_ROOTS: List<String> = listOf(
        "/sdcard/",
        "/storage/emulated/0/",
    )

    /** Audio extensions supported by Galaxy Watch Voice Recorder and Xiaomi Sound Recorder. */
    val ALLOWED_AUDIO_EXTENSIONS: Set<String> = setOf(
        "m4a",
        "3ga",
        "amr",
        "wav",
        "mp3",
        "aac",
        "ogg",
        "opus",
    )

    private const val MAX_FILE_NAME_LENGTH = 255
    private const val MAX_PATH_LENGTH = 1024

    sealed class ValidationResult {
        data class Valid(
            val normalizedSourcePath: String,
            val safeFileName: String,
            val destinationPath: String,
            val mimeType: String,
        ) : ValidationResult()

        data class Invalid(val reason: String) : ValidationResult()
    }

    /**
     * Validates [sourcePath], [fileName], and [targetDir], returning normalized absolute paths
     * when safe or [ValidationResult.Invalid] if any security invariant is violated.
     */
    fun validate(
        sourcePath: String,
        fileName: String,
        targetDir: String = MediaBridgeContract.DEFAULT_MI_SOUND_RECORDER_DIR,
        allowedSourceRoots: List<String> = DEFAULT_ALLOWED_SOURCE_ROOTS,
    ): ValidationResult {
        if (sourcePath.isBlank()) {
            return ValidationResult.Invalid("sourcePath is blank")
        }
        if (sourcePath.length > MAX_PATH_LENGTH) {
            return ValidationResult.Invalid("sourcePath exceeds max length")
        }
        if (containsUnsafeControlChar(sourcePath)) {
            return ValidationResult.Invalid("sourcePath contains unsafe control characters")
        }
        if (sourcePath.contains('\\')) {
            return ValidationResult.Invalid("sourcePath contains backslash")
        }
        if (!sourcePath.startsWith("/")) {
            return ValidationResult.Invalid("sourcePath must be absolute")
        }
        if (hasTraversalSegment(sourcePath)) {
            return ValidationResult.Invalid("sourcePath contains path traversal segment")
        }

        val resolvedFileName = fileName.ifBlank {
            sourcePath.substringAfterLast('/')
        }
        val fileNameError = validateFileName(resolvedFileName)
        if (fileNameError != null) {
            return ValidationResult.Invalid(fileNameError)
        }

        if (targetDir.isBlank() || containsUnsafeControlChar(targetDir) ||
            targetDir.contains('\\') || !targetDir.startsWith("/") || hasTraversalSegment(targetDir)
        ) {
            return ValidationResult.Invalid("targetDir is invalid")
        }

        val normalizedSource = normalizeAbsolutePath(sourcePath)
        val sourceLeaf = normalizedSource.substringAfterLast('/')
        if (sourceLeaf.startsWith(".")) {
            return ValidationResult.Invalid("hidden/temp source file is not allowed")
        }
        if (sourceLeaf != resolvedFileName) {
            // Ensure fileName matches the actual source basename unless caller explicitly passed a safe alias
            // with the same extension.
            val srcExt = extensionOf(sourceLeaf)
            val dstExt = extensionOf(resolvedFileName)
            if (srcExt.isEmpty() || srcExt != dstExt) {
                return ValidationResult.Invalid("sourcePath extension does not match fileName")
            }
        }

        val normalizedRoots = allowedSourceRoots.map { normalizeRootPrefix(it) }
        if (normalizedRoots.none { normalizedSource.startsWith(it) }) {
            return ValidationResult.Invalid("sourcePath is outside allowed watch recordings root")
        }

        val normalizedTargetDir = normalizeAbsolutePath(targetDir).trimEnd('/')
        if (normalizedTargetDir.isEmpty()) {
            return ValidationResult.Invalid("targetDir cannot be filesystem root")
        }
        val destinationPath = "$normalizedTargetDir/$resolvedFileName"
        if (!destinationPath.startsWith("$normalizedTargetDir/")) {
            return ValidationResult.Invalid("destinationPath escapes targetDir")
        }

        val mimeType = mimeTypeForExtension(extensionOf(resolvedFileName))
        return ValidationResult.Valid(
            normalizedSourcePath = normalizedSource,
            safeFileName = resolvedFileName,
            destinationPath = destinationPath,
            mimeType = mimeType,
        )
    }

    /**
     * Normalizes a user-configured export directory path by trimming whitespace, collapsing
     * redundant slashes, and removing trailing slashes.
     */
    fun normalizeCustomTargetDir(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return normalizeAbsolutePath(trimmed).trimEnd('/').ifEmpty { "/" }
    }

    /**
     * Validates a user-configured archive directory. Blank input means "use ROM default preset"
     * and is always valid; non-blank paths must be absolute subdirectories under shared external
     * storage (`/sdcard/...` or `/storage/emulated/0/...`) with no traversal or control chars.
     */
    fun validateCustomTargetDir(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.length > MAX_PATH_LENGTH) return "目录路径过长"
        if (containsUnsafeControlChar(trimmed)) return "目录包含非法控制字符"
        if (trimmed.contains('\\')) return "目录不能包含反斜杠"
        if (!trimmed.startsWith("/")) return "必须使用绝对路径（如 /sdcard/...）"
        if (hasTraversalSegment(trimmed)) return "目录不能包含 . 或 .."
        val normalized = normalizeCustomTargetDir(trimmed)
        val normalizedRoots = ALLOWED_CUSTOM_TARGET_ROOTS.map { normalizeRootPrefix(it) }
        if (normalizedRoots.none { normalized.startsWith(it) && normalized.length > it.length }) {
            return "必须位于外部存储子目录下（/sdcard/... 或 /storage/emulated/0/...）"
        }
        return null
    }

    /** Validates a pure basename (no path separators, no traversal, non-hidden, audio extension). */
    fun validateFileName(fileName: String): String? {
        if (fileName.isBlank()) return "fileName is blank"
        if (fileName.length > MAX_FILE_NAME_LENGTH) return "fileName exceeds 255 characters"
        if (containsUnsafeControlChar(fileName)) return "fileName contains control characters"
        if (fileName.contains('/') || fileName.contains('\\')) return "fileName contains path separator"
        if (fileName == "." || fileName == ".." || fileName.contains("..")) {
            return "fileName contains traversal sequence"
        }
        if (fileName.startsWith(".")) return "hidden fileName is not allowed"
        val ext = extensionOf(fileName)
        if (ext !in ALLOWED_AUDIO_EXTENSIONS) {
            return "unsupported audio extension: .$ext"
        }
        return null
    }

    /**
     * Quotes [value] safely as a single POSIX shell argument (`'...'` with internal `'` escaped as
     * `'\''`), preventing any command/variable/glob expansion.
     */
    fun shellSingleQuote(value: String): String {
        require(!containsUnsafeControlChar(value)) { "Refusing to quote string with control characters" }
        return "'" + value.replace("'", "'\"'\"'") + "'"
    }

    /** Builds the safely single-quoted Root fallback copy command for [valid]. */
    fun buildRootCopyCommand(valid: ValidationResult.Valid): String =
        buildRootCopyFileCommand(valid.normalizedSourcePath, valid.destinationPath)

    private val OCTAL_MODE_REGEX = Regex("^[0-7]{3,4}$")

    /** Builds a safely single-quoted Root command to copy any validated local file into [destPath]. */
    fun buildRootCopyFileCommand(
        sourcePath: String,
        destPath: String,
        chmodMode: String = "0664",
    ): String {
        require(OCTAL_MODE_REGEX.matches(chmodMode)) { "Invalid octal chmod mode: $chmodMode" }
        val targetDir = destPath.substringBeforeLast('/')
        val qSrc = shellSingleQuote(sourcePath)
        val qDst = shellSingleQuote(destPath)
        val qDir = shellSingleQuote(targetDir)
        return "[ -f $qSrc ] && [ ! -L $qSrc ] && " +
            "mkdir -p $qDir && [ ! -L $qDst ] && " +
            "cp -P -f $qSrc $qDst && " +
            "chmod $chmodMode $qDst"
    }

    /** Builds a safely single-quoted Root command to stage [sourcePath] into app-private cache. */
    fun buildRootStageToCacheCommand(
        sourcePath: String,
        cacheFilePath: String,
        appUid: Int,
    ): String {
        require(appUid >= 0) { "Invalid appUid: $appUid" }
        val qSrc = shellSingleQuote(sourcePath)
        val qCache = shellSingleQuote(cacheFilePath)
        return "[ -f $qSrc ] && [ ! -L $qSrc ] && " +
            "cp -P -f $qSrc $qCache && " +
            "chown $appUid:$appUid $qCache && " +
            "chmod 0600 $qCache"
    }

    /** Returns `true` when [pathOrName] ends with `.m4a` (case-insensitive). */
    fun isM4aExtension(pathOrName: String): Boolean {
        val leaf = pathOrName.substringAfterLast('/')
        return extensionOf(leaf) == "m4a"
    }

    /** Replaces a trailing `.m4a` extension (case-insensitive) with `.aac`. */
    fun replaceExtensionWithAac(pathOrName: String): String {
        if (!isM4aExtension(pathOrName)) return pathOrName
        val slashIdx = pathOrName.lastIndexOf('/')
        val dotIdx = pathOrName.lastIndexOf('.')
        if (dotIdx <= slashIdx + 1) return pathOrName
        return pathOrName.substring(0, dotIdx) + ".aac"
    }

    /** Resolves canonical path safely when checking real files on disk to block symlink escapes. */
    fun isWithinCanonicalRoot(file: File, allowedRoots: List<File>): Boolean {
        val canonical = try {
            file.canonicalPath
        } catch (_: Throwable) {
            return false
        }
        return allowedRoots.any { root ->
            val rootCanonical = try {
                root.canonicalPath.trimEnd('/') + "/"
            } catch (_: Throwable) {
                return@any false
            }
            canonical.startsWith(rootCanonical)
        }
    }

    fun mimeTypeForExtension(extension: String): String = when (extension.lowercase()) {
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "3ga" -> "audio/3gpp"
        "amr" -> "audio/amr"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "ogg", "opus" -> "audio/ogg"
        else -> "audio/*"
    }

    private fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.lastIndex) return ""
        return name.substring(dot + 1).lowercase()
    }

    private fun containsUnsafeControlChar(s: String): Boolean =
        s.any { ch -> ch.code < 0x20 || ch.code == 0x7F }

    private fun hasTraversalSegment(path: String): Boolean =
        path.split('/').any { it == ".." || it == "." }

    private fun normalizeAbsolutePath(path: String): String {
        val parts = path.split('/').filter { it.isNotEmpty() }
        return "/" + parts.joinToString("/")
    }

    private fun normalizeRootPrefix(root: String): String =
        normalizeAbsolutePath(root).trimEnd('/') + "/"
}
