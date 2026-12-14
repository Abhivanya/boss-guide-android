package com.abhivanya.bossguide.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.abhivanya.bossguide.domain.AppConfig
import com.abhivanya.bossguide.domain.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

/** One line in a job's timeline or the activity log. */
data class ActivityEntry(
    val id: Long,
    val jobId: String?,
    val kind: String,
    val summary: String,
    val detail: String,
    val at: Long,
)

/** One run of the queue, a sync, or a batch send. Steps are what the progress sheet shows. */
@Serializable
data class RunStep(val id: String, val label: String, val state: String, val message: String)

@Serializable
data class RunRecord(
    val id: String,
    val kind: String,
    val trigger: String,
    val status: String,
    val summary: String,
    val steps: List<RunStep> = emptyList(),
    val startedAt: Long,
    val finishedAt: Long? = null,
)

/**
 * The phone's database: Android's own SQLite, no Room. Jobs are stored as JSON rows and kept
 * in memory as a [StateFlow], so every screen updates as soon as anything changes.
 */
class Store(context: Context) {
    private val helper = Helper(context.applicationContext)
    private val db: SQLiteDatabase get() = helper.writableDatabase
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false; coerceInputValues = true }

    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    val jobs: StateFlow<List<Job>> = _jobs.asStateFlow()

    private val _config = MutableStateFlow(AppConfig())
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    /** Bumped on every activity write, so the log screens refresh. */
    private val _activityVersion = MutableStateFlow(0L)
    val activityVersion: StateFlow<Long> = _activityVersion.asStateFlow()

    private val _runs = MutableStateFlow<List<RunRecord>>(emptyList())
    val runs: StateFlow<List<RunRecord>> = _runs.asStateFlow()

    @Volatile private var loaded = false

    suspend fun load() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (loaded) return@withLock
            _config.value = readKv(KEY_CONFIG)?.let { runCatching { AppConfig.parse(it) }.getOrNull() } ?: AppConfig().normalized()
            _jobs.value = readJobs()
            _runs.value = readRuns(40)
            loaded = true
        }
    }

    // ---- Config ----

    fun configNow(): AppConfig = _config.value

    suspend fun saveConfig(transform: (AppConfig) -> AppConfig): AppConfig = withContext(Dispatchers.IO) {
        lock.withLock {
            val next = transform(_config.value).normalized()
            writeKv(KEY_CONFIG, next.encode())
            _config.value = next
            next
        }
    }

    // ---- Jobs ----

    fun job(id: String): Job? = _jobs.value.firstOrNull { it.id == id }

    suspend fun upsertJobs(list: Collection<Job>) = withContext(Dispatchers.IO) {
        if (list.isEmpty()) return@withContext
        lock.withLock {
            db.beginTransaction()
            try {
                for (job in list) db.insertWithOnConflict("jobs", null, jobValues(job), SQLiteDatabase.CONFLICT_REPLACE)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            val byId = list.associateBy { it.id }
            val existing = _jobs.value
            val updated = existing.map { byId[it.id] ?: it }
            val added = list.filter { job -> existing.none { it.id == job.id } }
            _jobs.value = updated + added
        }
    }

    suspend fun upsertJob(job: Job) = upsertJobs(listOf(job))

    /** Reads, changes and saves one job under the lock. Returns the saved job, or null if missing. */
    suspend fun updateJob(id: String, transform: (Job) -> Job): Job? = withContext(Dispatchers.IO) {
        lock.withLock {
            val current = _jobs.value.firstOrNull { it.id == id } ?: return@withLock null
            val next = transform(current).copy(updatedAt = System.currentTimeMillis())
            db.insertWithOnConflict("jobs", null, jobValues(next), SQLiteDatabase.CONFLICT_REPLACE)
            _jobs.value = _jobs.value.map { if (it.id == id) next else it }
            next
        }
    }

    suspend fun deleteJob(id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            db.delete("jobs", "id = ?", arrayOf(id))
            db.delete("activity", "job_id = ?", arrayOf(id))
            db.delete("guides", "job_id = ?", arrayOf(id))
            _jobs.value = _jobs.value.filterNot { it.id == id }
        }
        _activityVersion.value++
    }

    private fun jobValues(job: Job) = ContentValues().apply {
        put("id", job.id)
        put("data", json.encodeToString(Job.serializer(), job))
    }

    private fun readJobs(): List<Job> = db.rawQuery("SELECT data FROM jobs", null).use { c ->
        buildList { while (c.moveToNext()) runCatching { add(json.decodeFromString(Job.serializer(), c.getString(0))) } }
    }.sortedBy { it.sheetRow }

    // ---- Activity ----

    suspend fun addActivity(jobId: String?, kind: String, summary: String, detail: String = "") = withContext(Dispatchers.IO) {
        db.insert("activity", null, ContentValues().apply {
            put("job_id", jobId)
            put("kind", kind)
            put("summary", summary.take(2000))
            put("detail", detail.take(60_000))
            put("at", System.currentTimeMillis())
        })
        _activityVersion.value++
    }

    suspend fun activities(jobId: String? = null, kinds: List<String> = emptyList(), query: String = "", limit: Int = 200): List<ActivityEntry> =
        withContext(Dispatchers.IO) {
            val where = mutableListOf<String>()
            val args = mutableListOf<String>()
            if (jobId != null) { where += "job_id = ?"; args += jobId }
            if (kinds.isNotEmpty()) { where += "kind IN (${kinds.joinToString(",") { "?" }})"; args += kinds }
            if (query.isNotBlank()) { where += "(summary LIKE ? OR detail LIKE ?)"; args += "%$query%"; args += "%$query%" }
            val sql = "SELECT id, job_id, kind, summary, detail, at FROM activity" +
                (if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")) + " ORDER BY at DESC, id DESC LIMIT $limit"
            db.rawQuery(sql, args.toTypedArray()).use { c ->
                buildList {
                    while (c.moveToNext()) add(ActivityEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5)))
                }
            }
        }

    suspend fun clearActivity() = withContext(Dispatchers.IO) {
        db.delete("activity", null, null)
        _activityVersion.value++
    }

    /** Keeps the log small: entries older than 120 days go, and never more than 5000 rows. */
    suspend fun pruneActivity() = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - 120L * 24 * 3600 * 1000
        db.delete("activity", "at < ?", arrayOf(cutoff.toString()))
        db.execSQL("DELETE FROM activity WHERE id NOT IN (SELECT id FROM activity ORDER BY at DESC LIMIT 5000)")
        db.execSQL("DELETE FROM runs WHERE id NOT IN (SELECT id FROM runs ORDER BY started_at DESC LIMIT 200)")
    }

    // ---- Runs ----

    suspend fun startRun(kind: String, trigger: String, summary: String, steps: List<RunStep> = emptyList()): RunRecord =
        saveRun(RunRecord(UUID.randomUUID().toString(), kind, trigger, "running", summary, steps, System.currentTimeMillis()))

    suspend fun saveRun(run: RunRecord): RunRecord = withContext(Dispatchers.IO) {
        db.insertWithOnConflict("runs", null, ContentValues().apply {
            put("id", run.id)
            put("started_at", run.startedAt)
            put("data", json.encodeToString(RunRecord.serializer(), run))
        }, SQLiteDatabase.CONFLICT_REPLACE)
        val others = _runs.value.filterNot { it.id == run.id }
        _runs.value = (listOf(run) + others).sortedByDescending { it.startedAt }.take(40)
        run
    }

    private fun readRuns(limit: Int): List<RunRecord> =
        db.rawQuery("SELECT data FROM runs ORDER BY started_at DESC LIMIT $limit", null).use { c ->
            buildList { while (c.moveToNext()) runCatching { add(json.decodeFromString(RunRecord.serializer(), c.getString(0))) } }
        }

    // ---- Interview guides ----

    suspend fun guide(jobId: String): Pair<String, Long>? = withContext(Dispatchers.IO) {
        db.rawQuery("SELECT data, updated_at FROM guides WHERE job_id = ?", arrayOf(jobId)).use { c ->
            if (c.moveToFirst()) c.getString(0) to c.getLong(1) else null
        }
    }

    suspend fun saveGuide(jobId: String, data: String) = withContext(Dispatchers.IO) {
        db.insertWithOnConflict("guides", null, ContentValues().apply {
            put("job_id", jobId)
            put("data", data)
            put("updated_at", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
        _activityVersion.value++
    }

    suspend fun guideIds(): Set<String> = withContext(Dispatchers.IO) {
        db.rawQuery("SELECT job_id FROM guides", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }
    }

    // ---- Small values ----

    suspend fun kv(key: String): String? = withContext(Dispatchers.IO) { readKv(key) }

    suspend fun putKv(key: String, value: String?) = withContext(Dispatchers.IO) { writeKv(key, value) }

    private fun readKv(key: String): String? =
        db.rawQuery("SELECT value FROM kv WHERE key = ?", arrayOf(key)).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    private fun writeKv(key: String, value: String?) {
        if (value == null) db.delete("kv", "key = ?", arrayOf(key))
        else db.insertWithOnConflict("kv", null, ContentValues().apply { put("key", key); put("value", value) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    internal fun rawDb(): SQLiteDatabase = db

    private class Helper(context: Context) : SQLiteOpenHelper(context, "bossguide.db", null, 1) {
        override fun onConfigure(db: SQLiteDatabase) {
            db.enableWriteAheadLogging()
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE jobs (id TEXT PRIMARY KEY, data TEXT NOT NULL)")
            db.execSQL("CREATE TABLE activity (id INTEGER PRIMARY KEY AUTOINCREMENT, job_id TEXT, kind TEXT NOT NULL, summary TEXT NOT NULL, detail TEXT NOT NULL DEFAULT '', at INTEGER NOT NULL)")
            db.execSQL("CREATE INDEX activity_job ON activity(job_id, at)")
            db.execSQL("CREATE INDEX activity_at ON activity(at)")
            db.execSQL("CREATE TABLE runs (id TEXT PRIMARY KEY, started_at INTEGER NOT NULL, data TEXT NOT NULL)")
            db.execSQL("CREATE TABLE guides (job_id TEXT PRIMARY KEY, data TEXT NOT NULL, updated_at INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE kv (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE secrets (key TEXT PRIMARY KEY, iv BLOB NOT NULL, cipher BLOB NOT NULL)")
        }

        // Future schema changes go here as ALTER statements; never drop data, so updates keep jobs.
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    companion object {
        const val KEY_CONFIG = "config"
        const val KEY_GOOGLE_EMAIL = "google_email"
        const val KEY_RECONNECT = "google_reconnect"
        const val KEY_DESK_URL = "desk_url"
    }
}
