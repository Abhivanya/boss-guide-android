package com.abhivanya.bossguide.work

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.abhivanya.bossguide.data.Store
import com.abhivanya.bossguide.domain.AppConfig
import com.abhivanya.bossguide.domain.Job
import com.abhivanya.bossguide.domain.SavedResume
import com.abhivanya.bossguide.domain.keywords
import com.abhivanya.bossguide.domain.sortByOverlap
import com.abhivanya.bossguide.mail.Attachment
import com.abhivanya.bossguide.net.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.UUID

/** What a job sends: a saved file, or a mode (the default file, or a PDF built for the job). */
sealed interface ResumeChoice {
    data class FileChoice(val id: String) : ResumeChoice
    data class Mode(val mode: String) : ResumeChoice
}

fun resolveResumeMode(rowMode: String, globalMode: String): String {
    val value = rowMode.trim().lowercase()
    if (value in listOf("tailored", "generate", "generated", "custom", "ai", "new")) return "tailored"
    if (value in listOf("default", "file", "standard", "base", "uploaded")) return "default"
    return globalMode
}

fun resolveResumeChoice(resumePick: String, rowMode: String, globalMode: String): ResumeChoice {
    val pick = resumePick.trim()
    if (pick.isEmpty()) return ResumeChoice.Mode(resolveResumeMode(rowMode, globalMode))
    if (pick == "tailored" || pick == "default") return ResumeChoice.Mode(pick)
    return ResumeChoice.FileChoice(pick)
}

fun resumeChoiceLabel(job: Job, config: AppConfig): String =
    when (val choice = resolveResumeChoice(job.resumePick, job.resumeMode, config.templates.resumeMode)) {
        is ResumeChoice.FileChoice -> config.meta.resumes.firstOrNull { it.id == choice.id }?.name ?: "Chosen resume"
        is ResumeChoice.Mode -> if (choice.mode == "tailored") "Resume written for this job"
        else config.meta.resumeOriginalName.takeIf { it.isNotBlank() }?.let { "Default resume ($it)" } ?: "Default resume file"
    }

/**
 * Resume files live in the app's private storage. A tailored resume is a PDF built only from the
 * profile, with skills and bullets ordered by overlap with the job description. It does not
 * invent jobs (services/resume.ts).
 */
class Resumes(private val context: Context, private val store: Store) {
    private val dir: File get() = File(context.filesDir, "resumes").apply { mkdirs() }

    fun file(storedName: String): File = File(dir, File(storedName).name)

    /** Copies a picked file in as the default resume. */
    suspend fun setDefault(uri: Uri): String = withContext(Dispatchers.IO) {
        val (name, bytes) = read(uri)
        val ext = extension(name)
        dir.listFiles()?.filter { it.name.startsWith("default-resume") }?.forEach { it.delete() }
        val stored = "default-resume$ext"
        file(stored).writeBytes(bytes)
        store.saveConfig { it.copy(meta = it.meta.copy(resumeOriginalName = name, resumeStoredName = stored, resumeUploadedAt = Instant.now().toString())) }
        name
    }

    /** Saves bytes downloaded from the web desk as the default resume. */
    suspend fun setDefaultBytes(name: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        val ext = extension(name)
        dir.listFiles()?.filter { it.name.startsWith("default-resume") }?.forEach { it.delete() }
        val stored = "default-resume$ext"
        file(stored).writeBytes(bytes)
        store.saveConfig { it.copy(meta = it.meta.copy(resumeOriginalName = name, resumeStoredName = stored, resumeUploadedAt = Instant.now().toString())) }
    }

    suspend fun removeDefault() = withContext(Dispatchers.IO) {
        val cfg = store.configNow()
        if (cfg.meta.resumeStoredName.isNotBlank()) file(cfg.meta.resumeStoredName).delete()
        store.saveConfig { it.copy(meta = it.meta.copy(resumeOriginalName = "", resumeStoredName = "", resumeUploadedAt = "")) }
    }

    /** Adds a resume to the library that single jobs can pick. */
    suspend fun addToLibrary(uri: Uri, label: String): SavedResume = withContext(Dispatchers.IO) {
        val (name, bytes) = read(uri)
        addBytes(label, name, bytes)
    }

    suspend fun addBytes(label: String, name: String, bytes: ByteArray, id: String? = null): SavedResume = withContext(Dispatchers.IO) {
        val rid = id ?: UUID.randomUUID().toString().take(8)
        val stored = "resume-$rid${extension(name)}"
        file(stored).writeBytes(bytes)
        val saved = SavedResume(rid, label.ifBlank { name.substringBeforeLast('.') }, name, stored, Instant.now().toString())
        store.saveConfig { it.copy(meta = it.meta.copy(resumes = it.meta.resumes.filterNot { r -> r.id == rid } + saved)) }
        saved
    }

    suspend fun removeFromLibrary(id: String) = withContext(Dispatchers.IO) {
        store.configNow().meta.resumes.firstOrNull { it.id == id }?.let { file(it.storedName).delete() }
        store.saveConfig { it.copy(meta = it.meta.copy(resumes = it.meta.resumes.filterNot { r -> r.id == id })) }
    }

    /** The resume a job would attach. */
    suspend fun resumeFor(config: AppConfig, job: Job): Attachment = withContext(Dispatchers.IO) {
        when (val choice = resolveResumeChoice(job.resumePick, job.resumeMode, config.templates.resumeMode)) {
            is ResumeChoice.FileChoice -> {
                val saved = config.meta.resumes.firstOrNull { it.id == choice.id }
                    ?: throw ApiException("RESUME", "The resume chosen for this job was removed. Pick another resume.")
                stored(saved.storedName, saved.originalName, "The resume chosen for this job is missing. Add it again.")
            }
            is ResumeChoice.Mode -> if (choice.mode == "default") {
                if (config.meta.resumeStoredName.isBlank()) throw ApiException("RESUME", "Add a default resume in Settings → Profile, or set the resume mode to tailored.")
                stored(config.meta.resumeStoredName, config.meta.resumeOriginalName, "The default resume file is missing. Add it again.")
            } else {
                tailored(config, job)
            }
        }
    }

    private fun stored(storedName: String, name: String, missing: String): Attachment {
        val f = file(storedName)
        if (!f.exists()) throw ApiException("RESUME", missing)
        return Attachment(name.ifBlank { storedName }, f.readBytes(), mime(storedName))
    }

    private fun read(uri: Uri): Pair<String, ByteArray> {
        val resolver = context.contentResolver
        var name = "resume.pdf"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.let { name = it }
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
        if (extension(name) !in ALLOWED) throw ApiException("RESUME", "Choose a PDF, Word, or text resume.")
        if (size > MAX_BYTES) throw ApiException("RESUME", "That resume is larger than 8 MB.")
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw ApiException("RESUME", "That file could not be read.")
        if (bytes.size > MAX_BYTES) throw ApiException("RESUME", "That resume is larger than 8 MB.")
        return name to bytes
    }

    private fun extension(name: String): String = name.substringAfterLast('.', "").lowercase().let { if (it.isEmpty()) "" else ".$it" }

    private fun mime(name: String) = MIME[extension(name)] ?: "application/octet-stream"

    // ---- Tailored PDF ----

    fun tailored(config: AppConfig, job: Job): Attachment {
        val profile = config.profile
        val hasFacts = profile.summary.isNotBlank() || profile.skills.isNotEmpty() || profile.experience.isNotEmpty() || profile.education.isNotEmpty()
        if (profile.fullName.isBlank() || !hasFacts) {
            throw ApiException("RESUME", "Add your name and a few real details in Profile before a resume can be written for a job.")
        }
        val words = keywords("${job.role}\n${job.jd}")
        val skills = sortByOverlap(profile.skills, { it }, words)
        val experience = profile.experience.map { it.copy(bullets = sortByOverlap(it.bullets, { b -> b }, words)) }
        val target = listOf(job.role, job.company).filter { it.isNotBlank() }.joinToString(" at ")

        val pdf = PdfWriter()
        pdf.text(profile.fullName, 22f, bold = true)
        if (profile.headline.isNotBlank()) pdf.text(profile.headline.trim(), 12f, italic = true, before = 2f)
        val contact = listOf(profile.email, profile.phone, profile.location, profile.links).map { it.trim() }.filter { it.isNotEmpty() }.joinToString("  ·  ")
        if (contact.isNotEmpty()) pdf.text(contact, 10f, color = MUTED, before = 4f)
        if (target.isNotEmpty()) pdf.text("Prepared for $target", 11f, bold = true, color = ACCENT, before = 10f)
        fun section(title: String, body: String) {
            if (body.isBlank()) return
            pdf.text(title, 13f, bold = true, before = 12f)
            pdf.text(body.trim(), 11f, before = 3f)
        }
        section("Summary", profile.summary)
        if (skills.isNotEmpty()) section("Skills", skills.joinToString("  ·  "))
        if (experience.isNotEmpty()) {
            pdf.text("Experience", 13f, bold = true, before = 12f)
            for (entry in experience) {
                pdf.text(listOf(entry.title, entry.company).filter { it.isNotBlank() }.joinToString(", ").ifBlank { "Role" }, 11f, bold = true, before = 6f)
                if (entry.dates.isNotBlank()) pdf.text(entry.dates, 10f, italic = true, color = MUTED)
                for (bullet in entry.bullets) pdf.text("•  $bullet", 11f, indent = 8f)
            }
        }
        if (profile.education.isNotEmpty()) {
            pdf.text("Education", 13f, bold = true, before = 12f)
            for (entry in profile.education) {
                pdf.text(listOf(entry.credential, entry.school).filter { it.isNotBlank() }.joinToString(", "), 11f, before = 4f)
                if (entry.dates.isNotBlank()) pdf.text(entry.dates, 10f, italic = true, color = MUTED)
            }
        }
        val name = safeFileName(listOf(profile.fullName, job.role, job.company).filter { it.isNotBlank() }.joinToString(" ")) + ".pdf"
        return Attachment(name, pdf.finish(), "application/pdf")
    }

    /** Flowing text on A4 pages, with Android's own PdfDocument. */
    private class PdfWriter {
        private val doc = PdfDocument()
        private var pageNo = 0
        private var page: PdfDocument.Page? = null
        private var y = 0f

        private fun newPage() {
            page?.let { doc.finishPage(it) }
            pageNo += 1
            page = doc.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, pageNo).create())
            y = MARGIN
        }

        fun text(value: String, size: Float, bold: Boolean = false, italic: Boolean = false, color: Int = INK, before: Float = 0f, indent: Float = 0f) {
            if (page == null) newPage()
            val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                typeface = Typeface.create(Typeface.SERIF, when {
                    bold && italic -> Typeface.BOLD_ITALIC
                    bold -> Typeface.BOLD
                    italic -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                })
            }
            val width = (WIDTH - 2 * MARGIN - indent).toInt()
            val layout = StaticLayout.Builder.obtain(value, 0, value.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(1.5f, 1f)
                .build()
            y += before
            for (line in 0 until layout.lineCount) {
                val top = layout.getLineTop(line).toFloat()
                val bottom = layout.getLineBottom(line).toFloat()
                if (y + (bottom - top) > HEIGHT - MARGIN) newPage()
                val canvas = page!!.canvas
                canvas.save()
                canvas.translate(MARGIN + indent, y - top)
                canvas.clipRect(0f, top, width.toFloat(), bottom)
                layout.draw(canvas)
                canvas.restore()
                y += bottom - top
            }
        }

        fun finish(): ByteArray {
            page?.let { doc.finishPage(it) }
            val out = ByteArrayOutputStream()
            doc.writeTo(out)
            doc.close()
            return out.toByteArray()
        }
    }

    companion object {
        private const val WIDTH = 595
        private const val HEIGHT = 842
        private const val MARGIN = 54f
        private val INK = Color.rgb(0x1c, 0x19, 0x15)
        private val MUTED = Color.rgb(0x5e, 0x58, 0x4f)
        private val ACCENT = Color.rgb(0x1e, 0x4f, 0x46)
        const val MAX_BYTES = 8L * 1024 * 1024
        val ALLOWED = setOf(".pdf", ".doc", ".docx", ".txt", ".md")
        val MIME = mapOf(
            ".pdf" to "application/pdf",
            ".doc" to "application/msword",
            ".docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            ".txt" to "text/plain",
            ".md" to "text/markdown",
        )

        fun safeFileName(input: String): String =
            input.replace(Regex("[^a-zA-Z0-9]+"), "-").trim('-').take(80).ifEmpty { "resume" }
    }
}
