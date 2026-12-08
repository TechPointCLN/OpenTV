package com.techpoint.opentv.core.jsplugins

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * Persistent cache of JS plugin sources (`kino-plugin.json` + entry script) across app
 * launches, under `cacheDir/jsplugins` (the system may clear it; that only costs a
 * download). Lets a plugin's sandbox start right away with the last known code while the
 * host revalidates it in the background (stale-while-revalidate).
 *
 * Integrity: one file per repo base (named by its SHA-256); each record remembers the
 * exact code URL and a SHA-256 of the code, and a record that does not match the
 * requested base, has a code URL outside it, or whose hash differs is deleted on read.
 * The code is only ever handed to the existing isolated sandbox path.
 * Pure JVM (JUnit tested). Mirrors `apps/desktop/frontend/src/services/jsPluginCodeCache.ts`.
 */
class JsPluginCodeCache(
    private val dir: File,
    private val maxTotalBytes: Long = DEFAULT_MAX_BYTES,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Entry(val base: String, val codeUrl: String, val code: String, val manifest: JsonObject)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun fileFor(base: String) = File(dir, JsPluginSecurity.sha256Hex(base).take(40) + ".json")

    /** The verified cached source of [base], or null (missing, unreadable or tampered). */
    @Synchronized
    fun read(base: String): Entry? {
        val file = fileFor(base)
        if (!file.isFile) return null
        val entry = runCatching {
            val o = json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
            val code = JsPluginMatch.str(o["code"])
            val manifest = o["manifest"] as? JsonObject ?: return@runCatching null
            val codeUrl = JsPluginMatch.str(o["codeUrl"])
            val hash = JsPluginMatch.str(o["sha256"])
            if (!isValid(base, JsPluginMatch.str(o["base"]), codeUrl, code, manifest, hash)) null
            else Entry(base, codeUrl, code, manifest)
        }.getOrNull()
        if (entry == null) runCatching { file.delete() }
        return entry
    }

    /** Stores [base]'s source atomically, then evicts the oldest files beyond the size cap. */
    @Synchronized
    fun write(base: String, codeUrl: String, code: String, manifest: JsonObject) {
        if (code.isEmpty() || code.length > MAX_CODE_CHARS || !codeUrl.startsWith("$base/")) return
        runCatching {
            dir.mkdirs()
            val body = buildJsonObject {
                put("base", JsonPrimitive(base))
                put("codeUrl", JsonPrimitive(codeUrl))
                put("sha256", JsonPrimitive(JsPluginSecurity.sha256Hex(code)))
                put("savedAt", JsonPrimitive(now()))
                put("manifest", manifest)
                put("code", JsonPrimitive(code))
            }.toString()
            val target = fileFor(base)
            val tmp = File(dir, target.name + ".tmp")
            tmp.writeText(body, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) tmp.delete()
            }
            target.setLastModified(now())
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
            val victims = planEviction(
                files.map { CachedFile(it.name, it.length(), it.lastModified()) },
                target.name,
                maxTotalBytes,
            )
            victims.forEach { name -> File(dir, name).delete() }
        }
    }

    @Synchronized
    fun remove(base: String) {
        runCatching { fileFor(base).delete() }
    }

    @Synchronized
    fun clear() {
        runCatching { dir.listFiles()?.forEach { it.delete() } }
    }

    data class CachedFile(val name: String, val size: Long, val modified: Long)

    companion object {
        const val DEFAULT_MAX_BYTES = 4L * 1024 * 1024
        /** Same per-plugin ceiling as the host. */
        const val MAX_CODE_CHARS = 512 * 1024
        private val ENTRY_RE = Regex("^[A-Za-z0-9_./-]{1,80}\\.js$")

        /** The manifest's entry script, or `plugin.js` when missing or unsafe. */
        fun entryOf(manifest: JsonObject): String =
            JsPluginMatch.str(manifest["entry"]).takeIf { ENTRY_RE.matches(it) && ".." !in it } ?: "plugin.js"

        fun codeUrlOf(base: String, manifest: JsonObject): String = "$base/${entryOf(manifest)}"

        /** True when a stored record is a well-formed, untampered copy of [base]'s code. */
        fun isValid(base: String, storedBase: String, codeUrl: String, code: String, manifest: JsonObject, sha256: String): Boolean =
            storedBase == base &&
                codeUrl.startsWith("$base/") &&
                codeUrl == codeUrlOf(base, manifest) &&
                code.isNotEmpty() && code.length <= MAX_CODE_CHARS &&
                sha256.length == 64 && JsPluginSecurity.sha256Hex(code) == sha256

        /**
         * File names to delete so the total stays within [cap]: oldest first, never [keep]
         * (the file just written).
         */
        fun planEviction(files: List<CachedFile>, keep: String, cap: Long): List<String> {
            var total = files.sumOf { it.size }
            val out = mutableListOf<String>()
            for (f in files.filter { it.name != keep }.sortedBy { it.modified }) {
                if (total <= cap) break
                out += f.name
                total -= f.size
            }
            return out
        }
    }
}
