package cn.coppea.rssreader.feature.rss

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

@Serializable
data class LocalCacheStats(
    val cachedEntries: Int = 0,
    val cachedContents: Int = 0,
    val cachedAi: Int = 0,
    val pendingMutations: Int = 0,
    val dbSizeBytes: Long = 0L,
)

enum class PendingMutationKind(val wire: String) {
    SET_STATE("set_state"),
    BATCH_STATE("batch_state"),
    MARK_ALL_READ("mark_all_read"),
    ;

    companion object {
        fun fromWire(wire: String): PendingMutationKind =
            entries.firstOrNull { it.wire == wire } ?: SET_STATE
    }
}

data class PendingMutationRecord(
    val id: Long,
    val kind: PendingMutationKind,
    val entryId: Long? = null,
    val payloadJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val retryCount: Int = 0,
)

@Serializable
data class SetStateMutationPayload(
    val entryId: Long,
    val read: Boolean? = null,
    val starred: Boolean? = null,
)

@Serializable
data class BatchStateMutationPayload(
    val ids: List<Long>,
    val read: Boolean? = null,
    val starred: Boolean? = null,
)

@Serializable
data class MarkAllReadMutationPayload(
    val feedId: Long? = null,
    val group: String? = null,
)

interface LocalRssStorage : AutoCloseable {
    fun replaceFeeds(feeds: List<FeedDto>)
    fun upsertFeed(feed: FeedDto) {
        replaceFeeds(getFeeds().filterNot { it.id == feed.id } + feed)
    }
    fun getFeeds(): List<FeedDto>
    fun upsertEntries(entries: List<EntrySummaryDto>)
    fun queryTimeline(
        filter: EntryFilter,
        feedId: Long? = null,
        group: String? = null,
        label: String? = null,
        query: String = "",
        limit: Int = 30,
        offset: Int = 0,
    ): TimelineResponseDto

    fun upsertEntryDetail(detail: EntryDetailDto)
    fun upsertEntryDetails(details: List<EntryDetailDto>) {
        for (detail in details) upsertEntryDetail(detail)
    }
    fun getEntryDetail(entryId: Long): EntryDetailDto?
    fun getSyncCursor(scopeKey: String): SyncCursor = SyncCursor()
    fun setSyncCursor(scopeKey: String, cursor: SyncCursor) = Unit
    fun resetSyncCursor(scopeKey: String? = null) = Unit
    fun pruneContents(maxArticles: Int)
    fun pruneEntries(maxEntries: Int = DEFAULT_MAX_CACHED_ENTRIES)
    fun getUncachedUnreadEntryIds(limit: Int): List<Long>
    fun getUnreadEntryIds(
        feedId: Long? = null,
        group: String? = null,
        limit: Int = 2000,
    ): List<Long> = emptyList()

    fun upsertAiCache(entryId: Long, sourceMode: String, payload: AiEntryCacheResponseDto)
    fun getAiCache(entryId: Long, sourceMode: String): AiEntryCacheResponseDto?

    fun applyLocalEntryState(entryId: Long, read: Boolean?, starred: Boolean?)
    fun applyLocalBatchState(ids: List<Long>, read: Boolean?, starred: Boolean?)
    fun applyLocalMarkAllRead(feedId: Long? = null, group: String? = null)

    fun enqueueMutation(kind: PendingMutationKind, entryId: Long?, payloadJson: String): Long
    fun listPendingMutations(): List<PendingMutationRecord>
    fun getPendingMutationCount(): Int = listPendingMutations().size
    fun deleteMutation(id: Long)
    fun incrementRetry(id: Long)

    fun getCacheStats(): LocalCacheStats
    fun clearContentCache()
    fun clearAll()

    override fun close() = Unit

    companion object {
        const val DEFAULT_MAX_CACHED_ENTRIES = 1000
    }
}

data class ReplayOutcome(
    val flushed: Int,
    val hitOfflineError: Boolean,
)

object OfflineMutationReplayer {
    private val json = Json { ignoreUnknownKeys = true }

    fun isOfflineError(err: Throwable?): Boolean {
        if (err == null) return false
        if (err is IOException) return true
        if (err is HttpStatusException && err.statusCode in 500..599) return true
        return err.cause is IOException
    }

    suspend fun replayPending(
        storage: LocalRssStorage,
        api: RssClient,
        base: String,
        token: String,
    ): ReplayOutcome {
        val pending = runCatching { storage.listPendingMutations() }.getOrDefault(emptyList())
        if (pending.isEmpty()) return ReplayOutcome(flushed = 0, hitOfflineError = false)

        var flushed = 0
        var hitOfflineError = false
        for (m in pending) {
            val res = when (m.kind) {
                PendingMutationKind.SET_STATE -> {
                    val p = runCatching { json.decodeFromString<SetStateMutationPayload>(m.payloadJson) }.getOrNull()
                    if (p == null) {
                        storage.deleteMutation(m.id)
                        continue
                    }
                    api.updateEntryState(base, token, p.entryId, p.read, p.starred).map { Unit }
                }
                PendingMutationKind.BATCH_STATE -> {
                    val p = runCatching { json.decodeFromString<BatchStateMutationPayload>(m.payloadJson) }.getOrNull()
                    if (p == null) {
                        storage.deleteMutation(m.id)
                        continue
                    }
                    api.batchEntryState(base, token, p.ids, p.read, p.starred).map { Unit }
                }
                PendingMutationKind.MARK_ALL_READ -> {
                    val p = runCatching { json.decodeFromString<MarkAllReadMutationPayload>(m.payloadJson) }.getOrNull()
                    if (p == null) {
                        storage.deleteMutation(m.id)
                        continue
                    }
                    api.markAllRead(base, token, p.feedId, p.group).map { Unit }
                }
            }

            if (res.isSuccess) {
                storage.deleteMutation(m.id)
                flushed += 1
            } else {
                val err = res.exceptionOrNull()
                if (err is HttpStatusException && err.statusCode in 400..499) {
                    storage.deleteMutation(m.id)
                } else {
                    storage.incrementRetry(m.id)
                    if (isOfflineError(err)) {
                        hitOfflineError = true
                        break
                    }
                }
            }
        }
        return ReplayOutcome(flushed = flushed, hitOfflineError = hitOfflineError)
    }
}

private val storageJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

object LocalSearchTokenizer {
    private fun isCjkCodePoint(cp: Int): Boolean =
        (cp in 0x4E00..0x9FFF) ||
            (cp in 0x3400..0x4DBF) ||
            (cp in 0x3040..0x30FF) ||
            (cp in 0xAC00..0xD7AF)

    private fun isAsciiWordChar(cp: Int): Boolean =
        (cp in 'a'.code..'z'.code) ||
            (cp in '0'.code..'9'.code) ||
            (cp in 'A'.code..'Z'.code)

    fun tokenize(text: String): String {
        if (text.isBlank()) return ""
        val tokens = LinkedHashSet<String>()
        val wordBuf = StringBuilder()
        val cjkBuf = ArrayList<Int>()

        fun flushWord() {
            if (wordBuf.length >= 2) {
                tokens.add(wordBuf.toString())
            }
            wordBuf.setLength(0)
        }

        fun flushCjk() {
            if (cjkBuf.size >= 2) {
                for (i in 0 until cjkBuf.size - 1) {
                    val bigram = buildString(4) {
                        appendCodePoint(cjkBuf[i])
                        appendCodePoint(cjkBuf[i + 1])
                    }
                    tokens.add(bigram)
                }
            }
            cjkBuf.clear()
        }

        var idx = 0
        while (idx < text.length) {
            val cp = text.codePointAt(idx)
            idx += Character.charCount(cp)
            when {
                isCjkCodePoint(cp) -> {
                    flushWord()
                    cjkBuf.add(cp)
                }
                isAsciiWordChar(cp) -> {
                    flushCjk()
                    wordBuf.appendCodePoint(Character.toLowerCase(cp))
                }
                else -> {
                    flushWord()
                    flushCjk()
                }
            }
        }
        flushWord()
        flushCjk()
        return tokens.joinToString(" ")
    }

    /**
     * Returns an FTS4 MATCH expression with implicit AND across extracted tokens,
     * or null when the query is too short (e.g. single CJK char) and should use LIKE.
     */
    fun buildMatchQuery(rawQuery: String): String? {
        val tokenized = tokenize(rawQuery)
        if (tokenized.isEmpty()) return null
        return tokenized
    }
}

class SqliteLocalRssStorage(
    context: Context,
    dbName: String = DB_NAME,
) : LocalRssStorage {
    private val appContext = context.applicationContext
    private val dbFile: File = appContext.getDatabasePath(dbName)

    @Volatile
    private var ftsAvailable: Boolean = true

    private fun ensureFtsTable(db: SQLiteDatabase) {
        val ok = runCatching {
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS entries_fts USING fts4(tokenize=simple, tokens)")
        }.isSuccess
        ftsAvailable = ok
    }

    private fun upsertEntryFts(db: SQLiteDatabase, id: Long, title: String, snippet: String) {
        if (!ftsAvailable) return
        val tokens = LocalSearchTokenizer.tokenize("$title $snippet")
        runCatching {
            db.execSQL("DELETE FROM entries_fts WHERE docid = ?", arrayOf<Any>(id))
            if (tokens.isNotEmpty()) {
                db.execSQL("INSERT INTO entries_fts(docid, tokens) VALUES (?, ?)", arrayOf<Any>(id, tokens))
            }
        }.onFailure { ftsAvailable = false }
    }

    private fun rebuildAllFts(db: SQLiteDatabase) {
        ensureFtsTable(db)
        if (!ftsAvailable) return
        runCatching {
            db.execSQL("DELETE FROM entries_fts")
            db.rawQuery("SELECT id, title, snippet FROM entries", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val title = c.getString(1).orEmpty()
                    val snippet = c.getString(2).orEmpty()
                    val tokens = LocalSearchTokenizer.tokenize("$title $snippet")
                    if (tokens.isNotEmpty()) {
                        db.execSQL("INSERT INTO entries_fts(docid, tokens) VALUES (?, ?)", arrayOf<Any>(id, tokens))
                    }
                }
            }
        }.onFailure { ftsAvailable = false }
    }

    private val helper = object : SQLiteOpenHelper(appContext, dbName, null, DB_VERSION) {
        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            runCatching { db.enableWriteAheadLogging() }
            runCatching { db.rawQuery("PRAGMA synchronous = NORMAL", null).use { it.moveToFirst() } }
            runCatching { db.rawQuery("PRAGMA temp_store = MEMORY", null).use { it.moveToFirst() } }
            runCatching { db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() } }
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS feeds (
                    id INTEGER PRIMARY KEY,
                    json TEXT NOT NULL,
                    group_name TEXT NOT NULL,
                    title TEXT NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS entries (
                    id INTEGER PRIMARY KEY,
                    feed_id INTEGER NOT NULL,
                    group_name TEXT NOT NULL,
                    published_at INTEGER NOT NULL,
                    read INTEGER NOT NULL,
                    starred INTEGER NOT NULL,
                    rule_state TEXT NOT NULL,
                    title TEXT NOT NULL,
                    snippet TEXT NOT NULL,
                    labels_json TEXT NOT NULL,
                    summary_json TEXT NOT NULL,
                    cached_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_pub ON entries(published_at DESC, id DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_feed_pub ON entries(feed_id, published_at DESC, id DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_read_rule ON entries(read, rule_state)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_unread_rule_pub ON entries(read, rule_state, published_at DESC, id DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_group_pub ON entries(group_name, published_at DESC, id DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_starred ON entries(starred)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_starred_pub ON entries(starred, published_at DESC, id DESC)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS entry_contents (
                    entry_id INTEGER PRIMARY KEY,
                    detail_json TEXT NOT NULL,
                    cached_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_entry_contents_cached ON entry_contents(cached_at DESC)")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS entry_ai_cache (
                    entry_id INTEGER NOT NULL,
                    source_mode TEXT NOT NULL,
                    payload_json TEXT NOT NULL,
                    cached_at INTEGER NOT NULL,
                    PRIMARY KEY(entry_id, source_mode)
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS pending_mutations (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    kind TEXT NOT NULL,
                    entry_id INTEGER,
                    payload_json TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    retry_count INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sync_state (
                    scope_key TEXT PRIMARY KEY,
                    since_ts INTEGER NOT NULL,
                    since_id INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            ensureFtsTable(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_unread_rule_pub ON entries(read, rule_state, published_at DESC, id DESC)")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_group_pub ON entries(group_name, published_at DESC, id DESC)")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_entries_starred_pub ON entries(starred, published_at DESC, id DESC)")
                db.execSQL("CREATE INDEX IF NOT EXISTS idx_entry_contents_cached ON entry_contents(cached_at DESC)")
            }
            if (oldVersion < 3) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS sync_state (
                        scope_key TEXT PRIMARY KEY,
                        since_ts INTEGER NOT NULL,
                        since_id INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
            }
            if (oldVersion < 4) {
                rebuildAllFts(db)
            }
        }
    }

    private fun readFeedGroupMap(db: SQLiteDatabase): Map<Long, String> {
        val out = HashMap<Long, String>()
        db.rawQuery("SELECT id, group_name FROM feeds", null).use { c ->
            while (c.moveToNext()) {
                out[c.getLong(0)] = c.getString(1).orEmpty()
            }
        }
        return out
    }

    override fun replaceFeeds(feeds: List<FeedDto>) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        val prevGroups = readFeedGroupMap(db)
        db.beginTransactionNonExclusive()
        try {
            db.delete("feeds", null, null)
            for (f in feeds) {
                val nextGroup = f.groupName.trim().ifEmpty { "默认" }
                val cv = ContentValues().apply {
                    put("id", f.id)
                    put("json", storageJson.encodeToString(f))
                    put("group_name", nextGroup)
                    put("title", f.title)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("feeds", null, cv, SQLiteDatabase.CONFLICT_REPLACE)

                // Only update entries.group_name when a feed's group actually changed.
                if (prevGroups[f.id] != nextGroup) {
                    val gcv = ContentValues().apply {
                        put("group_name", nextGroup)
                    }
                    db.update("entries", gcv, "feed_id = ?", arrayOf(f.id.toString()))
                }
            }
            val liveFeedIds = feeds.asSequence().map { it.id }.toSet()
            if (liveFeedIds.isEmpty()) {
                db.delete("entry_contents", null, null)
                db.delete("entries", null, null)
                if (ftsAvailable) {
                    runCatching { db.execSQL("DELETE FROM entries_fts") }
                }
            } else {
                val removedFeedIds = prevGroups.keys.filter { it !in liveFeedIds }
                if (removedFeedIds.isNotEmpty()) {
                    val placeholders = removedFeedIds.joinToString(",") { "?" }
                    val args = removedFeedIds.map { it.toString() }.toTypedArray()
                    if (ftsAvailable) {
                        runCatching {
                            db.execSQL(
                                "DELETE FROM entries_fts WHERE docid IN (SELECT id FROM entries WHERE feed_id IN ($placeholders))",
                                args,
                            )
                        }
                    }
                    db.execSQL(
                        "DELETE FROM entry_contents WHERE entry_id IN (SELECT id FROM entries WHERE feed_id IN ($placeholders))",
                        args,
                    )
                    db.delete("entries", "feed_id IN ($placeholders)", args)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun upsertFeed(feed: FeedDto) {
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        val nextGroup = feed.groupName.trim().ifEmpty { "默认" }
        db.beginTransactionNonExclusive()
        try {
            val prevGroup = db.rawQuery(
                "SELECT group_name FROM feeds WHERE id = ?",
                arrayOf(feed.id.toString()),
            ).use { c -> if (c.moveToFirst()) c.getString(0) else null }

            val cv = ContentValues().apply {
                put("id", feed.id)
                put("json", storageJson.encodeToString(feed))
                put("group_name", nextGroup)
                put("title", feed.title)
                put("updated_at", now)
            }
            db.insertWithOnConflict("feeds", null, cv, SQLiteDatabase.CONFLICT_REPLACE)

            if (prevGroup != null && prevGroup != nextGroup) {
                val gcv = ContentValues().apply {
                    put("group_name", nextGroup)
                }
                db.update("entries", gcv, "feed_id = ?", arrayOf(feed.id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun getFeeds(): List<FeedDto> {
        val db = helper.readableDatabase
        val out = mutableListOf<FeedDto>()
        db.rawQuery("SELECT json FROM feeds ORDER BY group_name ASC, title ASC, id ASC", null).use { c ->
            while (c.moveToNext()) {
                val raw = c.getString(0) ?: continue
                runCatching { storageJson.decodeFromString<FeedDto>(raw) }
                    .onSuccess { out.add(it) }
            }
        }
        return out
    }

    override fun upsertEntries(entries: List<EntrySummaryDto>) {
        if (entries.isEmpty()) return
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        val groupMap = readFeedGroupMap(db)
        db.beginTransactionNonExclusive()
        try {
            for (e in entries) {
                val cv = ContentValues().apply {
                    put("id", e.id)
                    put("feed_id", e.feedId)
                    put("group_name", groupMap[e.feedId] ?: "默认")
                    put("published_at", e.publishedAt)
                    put("read", if (e.read) 1 else 0)
                    put("starred", if (e.starred) 1 else 0)
                    put("rule_state", e.ruleState.ifBlank { "normal" })
                    put("title", e.title)
                    put("snippet", e.snippet)
                    put("labels_json", storageJson.encodeToString(e.labels))
                    put("summary_json", storageJson.encodeToString(e))
                    put("cached_at", now)
                }
                db.insertWithOnConflict("entries", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                upsertEntryFts(db, e.id, e.title, e.snippet)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun queryTimeline(
        filter: EntryFilter,
        feedId: Long?,
        group: String?,
        label: String?,
        query: String,
        limit: Int,
        offset: Int,
    ): TimelineResponseDto {
        val db = helper.readableDatabase
        val where = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (filter == EntryFilter.HIDDEN) {
            where.add("rule_state = 'hidden'")
        } else {
            where.add("rule_state != 'hidden'")
        }
        if (feedId != null) {
            where.add("feed_id = ?")
            args.add(feedId.toString())
        } else if (!group.isNullOrBlank()) {
            where.add("group_name = ?")
            args.add(group.trim())
        }
        if (filter == EntryFilter.UNREAD) {
            where.add("read = 0")
        } else if (filter == EntryFilter.STARRED) {
            where.add("starred = 1")
        }
        if (!label.isNullOrBlank()) {
            val escapedLabel = escapeLike(label.trim().replace("\"", ""))
            where.add("""labels_json LIKE ? ESCAPE '\'""")
            args.add("%\"$escapedLabel\"%")
        }
        val cleanQuery = query.trim()
        val matchQuery = if (cleanQuery.isNotEmpty() && ftsAvailable) {
            LocalSearchTokenizer.buildMatchQuery(cleanQuery)
        } else {
            null
        }
        val ftsWhere = where.toMutableList()
        val ftsArgs = args.toMutableList()
        val likeWhere = where.toMutableList()
        val likeArgs = args.toMutableList()
        if (cleanQuery.isNotEmpty()) {
            val like = "%${escapeLike(cleanQuery)}%"
            likeWhere.add("""(title LIKE ? ESCAPE '\' OR snippet LIKE ? ESCAPE '\')""")
            likeArgs.add(like)
            likeArgs.add(like)
            if (matchQuery != null) {
                ftsWhere.add("entries_fts MATCH ?")
                ftsArgs.add(matchQuery)
            }
        }

        val safeLimit = limit.coerceIn(1, 100)
        val safeOffset = offset.coerceAtLeast(0)
        val labelFilter = label?.trim().orEmpty()

        fun buildSelectSql(useFts: Boolean): Pair<String, Array<String>> {
            val activeWhere = if (useFts) ftsWhere else likeWhere
            val activeArgs = if (useFts) ftsArgs else likeArgs
            val sql = buildString {
                if (useFts) {
                    append("SELECT e.read, e.starred, e.summary_json FROM entries e ")
                    append("INNER JOIN entries_fts ON entries_fts.docid = e.id WHERE ")
                    append(activeWhere.joinToString(" AND ") { cond ->
                        if (cond.startsWith("entries_fts")) cond else "e.$cond"
                    })
                    append(" ORDER BY e.published_at DESC, e.id DESC")
                } else {
                    append("SELECT read, starred, summary_json FROM entries WHERE ")
                    append(activeWhere.joinToString(" AND "))
                    append(" ORDER BY published_at DESC, id DESC")
                }
                if (label.isNullOrBlank()) {
                    append(" LIMIT ? OFFSET ?")
                }
            }
            val queryArgs = if (label.isNullOrBlank()) {
                (activeArgs + (safeLimit + 1).toString() + safeOffset.toString()).toTypedArray()
            } else {
                activeArgs.toTypedArray()
            }
            return sql to queryArgs
        }

        fun runQuery(sql: String, queryArgs: Array<String>): List<EntrySummaryDto> {
            val out = mutableListOf<EntrySummaryDto>()
            var matchedCount = 0
            db.rawQuery(sql, queryArgs).use { c ->
                while (c.moveToNext()) {
                    val raw = c.getString(2) ?: continue
                    val parsed = runCatching { storageJson.decodeFromString<EntrySummaryDto>(raw) }.getOrNull() ?: continue
                    val dto = parsed.copy(read = c.getInt(0) == 1, starred = c.getInt(1) == 1)
                    if (labelFilter.isEmpty()) {
                        out.add(dto)
                    } else if (dto.labels.any { it == labelFilter }) {
                        if (matchedCount >= safeOffset && out.size < safeLimit + 1) {
                            out.add(dto)
                        }
                        matchedCount += 1
                        if (out.size >= safeLimit + 1) break
                    }
                }
            }
            return out
        }

        val rows = if (matchQuery != null) {
            val (ftsSql, ftsQueryArgs) = buildSelectSql(useFts = true)
            runCatching { runQuery(ftsSql, ftsQueryArgs) }
                .getOrElse {
                    val (likeSql, likeQueryArgs) = buildSelectSql(useFts = false)
                    runQuery(likeSql, likeQueryArgs)
                }
        } else {
            val (likeSql, likeQueryArgs) = buildSelectSql(useFts = false)
            runQuery(likeSql, likeQueryArgs)
        }
        val hasMore = rows.size > safeLimit
        val items = if (hasMore) rows.take(safeLimit) else rows
        val unreadTotal = queryInt(db, "SELECT COUNT(*) FROM entries WHERE read = 0 AND rule_state != 'hidden'")
        val nextCursor = if (hasMore && items.isNotEmpty()) "${safeOffset + items.size}" else null
        return TimelineResponseDto(
            items = items,
            nextCursor = nextCursor,
            hasMore = hasMore,
            unreadTotal = unreadTotal,
        )
    }

    override fun upsertEntryDetail(detail: EntryDetailDto) {
        upsertEntryDetails(listOf(detail))
    }

    override fun upsertEntryDetails(details: List<EntryDetailDto>) {
        if (details.isEmpty()) return
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        val groupMap = readFeedGroupMap(db)
        db.beginTransactionNonExclusive()
        try {
            for (detail in details) {
                val cv = ContentValues().apply {
                    put("entry_id", detail.id)
                    put("detail_json", storageJson.encodeToString(detail))
                    put("cached_at", now)
                }
                db.insertWithOnConflict("entry_contents", null, cv, SQLiteDatabase.CONFLICT_REPLACE)

                // Also ensure summary row exists & stays fresh.
                val summary = EntrySummaryDto(
                    id = detail.id,
                    feedId = detail.feedId,
                    feedTitle = detail.feedTitle,
                    feedSiteUrl = detail.feedSiteUrl,
                    url = detail.url,
                    title = detail.title,
                    author = detail.author,
                    snippet = detail.snippet,
                    publishedAt = detail.publishedAt,
                    fetchedAt = detail.fetchedAt,
                    updatedAt = detail.updatedAt,
                    read = detail.read,
                    starred = detail.starred,
                    ruleState = detail.ruleState,
                    labels = detail.labels,
                    ruleHits = detail.ruleHits,
                    skipAi = detail.skipAi,
                    autoSummary = detail.autoSummary,
                    autoTranslate = detail.autoTranslate,
                    hasVideo = detail.hasVideo,
                    thumbnailUrl = detail.thumbnailUrl,
                    thumbnailProxyUrl = detail.thumbnailProxyUrl,
                    thumbnailHost = detail.thumbnailHost,
                    extractionStatus = detail.extractionStatus,
                )
                val groupName = groupMap[summary.feedId]?.ifBlank { "默认" } ?: "默认"
                val ecv = ContentValues().apply {
                    put("id", summary.id)
                    put("feed_id", summary.feedId)
                    put("group_name", groupName)
                    put("published_at", summary.publishedAt)
                    put("read", if (summary.read) 1 else 0)
                    put("starred", if (summary.starred) 1 else 0)
                    put("rule_state", summary.ruleState.ifBlank { "normal" })
                    put("title", summary.title)
                    put("snippet", summary.snippet)
                    put("labels_json", storageJson.encodeToString(summary.labels))
                    put("summary_json", storageJson.encodeToString(summary))
                    put("cached_at", now)
                }
                db.insertWithOnConflict("entries", null, ecv, SQLiteDatabase.CONFLICT_REPLACE)
                upsertEntryFts(db, summary.id, summary.title, summary.snippet)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun getSyncCursor(scopeKey: String): SyncCursor {
        val db = helper.readableDatabase
        db.rawQuery(
            "SELECT since_ts, since_id FROM sync_state WHERE scope_key = ?",
            arrayOf(scopeKey),
        ).use { c ->
            if (!c.moveToFirst()) return SyncCursor()
            return SyncCursor(
                sinceTs = c.getLong(0).coerceAtLeast(0L),
                sinceId = c.getLong(1).coerceAtLeast(0L),
            )
        }
    }

    override fun setSyncCursor(scopeKey: String, cursor: SyncCursor) {
        val db = helper.writableDatabase
        val cv = ContentValues().apply {
            put("scope_key", scopeKey)
            put("since_ts", cursor.sinceTs.coerceAtLeast(0L))
            put("since_id", cursor.sinceId.coerceAtLeast(0L))
            put("updated_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("sync_state", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun resetSyncCursor(scopeKey: String?) {
        val db = helper.writableDatabase
        if (scopeKey == null) {
            db.delete("sync_state", null, null)
        } else {
            db.delete("sync_state", "scope_key = ?", arrayOf(scopeKey))
        }
    }

    override fun getEntryDetail(entryId: Long): EntryDetailDto? {
        val db = helper.readableDatabase
        db.rawQuery(
            """
            SELECT c.detail_json, e.read, e.starred
            FROM entry_contents c
            LEFT JOIN entries e ON e.id = c.entry_id
            WHERE c.entry_id = ?
            """.trimIndent(),
            arrayOf(entryId.toString()),
        ).use { c ->
            if (!c.moveToFirst()) return null
            val raw = c.getString(0) ?: return null
            val parsed = runCatching { storageJson.decodeFromString<EntryDetailDto>(raw) }.getOrNull() ?: return null
            return if (!c.isNull(1) && !c.isNull(2)) {
                parsed.copy(read = c.getInt(1) == 1, starred = c.getInt(2) == 1)
            } else {
                parsed
            }
        }
    }

    override fun pruneContents(maxArticles: Int) {
        val safeMax = maxArticles.coerceAtLeast(20)
        val db = helper.writableDatabase
        db.execSQL(
            """
            DELETE FROM entry_contents
            WHERE entry_id NOT IN (
                SELECT entry_id FROM entry_contents ORDER BY cached_at DESC LIMIT ?
            )
            """.trimIndent(),
            arrayOf(safeMax),
        )
    }

    override fun pruneEntries(maxEntries: Int) {
        val safeMax = maxEntries.coerceAtLeast(100)
        val db = helper.writableDatabase
        if (ftsAvailable) {
            runCatching {
                db.execSQL(
                    """
                    DELETE FROM entries_fts
                    WHERE docid IN (
                        SELECT id FROM entries
                        WHERE starred = 0
                          AND id NOT IN (
                              SELECT id FROM entries ORDER BY published_at DESC, id DESC LIMIT ?
                          )
                    )
                    """.trimIndent(),
                    arrayOf(safeMax),
                )
            }
        }
        db.execSQL(
            """
            DELETE FROM entries
            WHERE starred = 0
              AND id NOT IN (
                  SELECT id FROM entries ORDER BY published_at DESC, id DESC LIMIT ?
              )
            """.trimIndent(),
            arrayOf(safeMax),
        )
    }

    override fun getUncachedUnreadEntryIds(limit: Int): List<Long> {
        val db = helper.readableDatabase
        val out = mutableListOf<Long>()
        db.rawQuery(
            """
            SELECT e.id FROM entries e
            LEFT JOIN entry_contents c ON c.entry_id = e.id
            WHERE e.read = 0 AND e.rule_state != 'hidden' AND c.entry_id IS NULL
            ORDER BY e.published_at DESC, e.id DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.coerceIn(1, 50).toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(c.getLong(0))
            }
        }
        return out
    }

    override fun getUnreadEntryIds(feedId: Long?, group: String?, limit: Int): List<Long> {
        val db = helper.readableDatabase
        val where = mutableListOf("read = 0", "rule_state != 'hidden'")
        val args = mutableListOf<String>()
        if (feedId != null) {
            where.add("feed_id = ?")
            args.add(feedId.toString())
        } else if (!group.isNullOrBlank()) {
            where.add("group_name = ?")
            args.add(group.trim())
        }
        args.add(limit.coerceIn(1, 5000).toString())
        val out = mutableListOf<Long>()
        val sql = "SELECT id FROM entries WHERE ${where.joinToString(" AND ")} ORDER BY published_at DESC, id DESC LIMIT ?"
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                out.add(c.getLong(0))
            }
        }
        return out
    }

    override fun upsertAiCache(entryId: Long, sourceMode: String, payload: AiEntryCacheResponseDto) {
        val db = helper.writableDatabase
        val cv = ContentValues().apply {
            put("entry_id", entryId)
            put("source_mode", sourceMode)
            put("payload_json", storageJson.encodeToString(payload))
            put("cached_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("entry_ai_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun getAiCache(entryId: Long, sourceMode: String): AiEntryCacheResponseDto? {
        val db = helper.readableDatabase
        db.rawQuery(
            "SELECT payload_json FROM entry_ai_cache WHERE entry_id = ? AND source_mode = ?",
            arrayOf(entryId.toString(), sourceMode),
        ).use { c ->
            if (!c.moveToFirst()) return null
            val raw = c.getString(0) ?: return null
            return runCatching { storageJson.decodeFromString<AiEntryCacheResponseDto>(raw) }.getOrNull()
        }
    }

    override fun applyLocalEntryState(entryId: Long, read: Boolean?, starred: Boolean?) {
        if (read == null && starred == null) return
        val cv = ContentValues().apply {
            if (read != null) put("read", if (read) 1 else 0)
            if (starred != null) put("starred", if (starred) 1 else 0)
        }
        helper.writableDatabase.update("entries", cv, "id = ?", arrayOf(entryId.toString()))
    }

    override fun applyLocalBatchState(ids: List<Long>, read: Boolean?, starred: Boolean?) {
        if (ids.isEmpty() || (read == null && starred == null)) return
        val distinctIds = ids.distinct()
        val sets = buildList {
            if (read != null) add("read = ${if (read) 1 else 0}")
            if (starred != null) add("starred = ${if (starred) 1 else 0}")
        }.joinToString(", ")
        val db = helper.writableDatabase
        db.beginTransactionNonExclusive()
        try {
            for (chunk in distinctIds.chunked(400)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val args = Array<Any>(chunk.size) { idx -> chunk[idx] }
                db.execSQL("UPDATE entries SET $sets WHERE id IN ($placeholders)", args)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun applyLocalMarkAllRead(feedId: Long?, group: String?) {
        val db = helper.writableDatabase
        when {
            feedId != null -> db.execSQL(
                "UPDATE entries SET read = 1 WHERE read = 0 AND feed_id = ?",
                arrayOf<Any>(feedId),
            )
            !group.isNullOrBlank() -> db.execSQL(
                "UPDATE entries SET read = 1 WHERE read = 0 AND group_name = ?",
                arrayOf<Any>(group.trim()),
            )
            else -> db.execSQL("UPDATE entries SET read = 1 WHERE read = 0")
        }
    }

    override fun enqueueMutation(kind: PendingMutationKind, entryId: Long?, payloadJson: String): Long {
        val db = helper.writableDatabase
        // Coalesce repeated SET_STATE mutations for the same entryId into one row.
        if (kind == PendingMutationKind.SET_STATE && entryId != null) {
            val incoming = runCatching { storageJson.decodeFromString<SetStateMutationPayload>(payloadJson) }.getOrNull()
            if (incoming != null) {
                db.rawQuery(
                    "SELECT id, payload_json FROM pending_mutations WHERE kind = ? AND entry_id = ? ORDER BY id DESC LIMIT 1",
                    arrayOf(PendingMutationKind.SET_STATE.wire, entryId.toString()),
                ).use { c ->
                    if (c.moveToFirst()) {
                        val rowId = c.getLong(0)
                        val existing = runCatching {
                            storageJson.decodeFromString<SetStateMutationPayload>(c.getString(1).orEmpty())
                        }.getOrNull()
                        if (existing != null) {
                            val merged = SetStateMutationPayload(
                                entryId = entryId,
                                read = incoming.read ?: existing.read,
                                starred = incoming.starred ?: existing.starred,
                            )
                            val cv = ContentValues().apply {
                                put("payload_json", storageJson.encodeToString(merged))
                            }
                            db.update("pending_mutations", cv, "id = ?", arrayOf(rowId.toString()))
                            return rowId
                        }
                    }
                }
            }
        }

        val cv = ContentValues().apply {
            put("kind", kind.wire)
            if (entryId != null) put("entry_id", entryId) else putNull("entry_id")
            put("payload_json", payloadJson)
            put("created_at", System.currentTimeMillis())
            put("retry_count", 0)
        }
        return db.insert("pending_mutations", null, cv)
    }

    override fun listPendingMutations(): List<PendingMutationRecord> {
        val db = helper.readableDatabase
        val out = mutableListOf<PendingMutationRecord>()
        db.rawQuery(
            "SELECT id, kind, entry_id, payload_json, created_at, retry_count FROM pending_mutations ORDER BY id ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val entryId = if (c.isNull(2)) null else c.getLong(2)
                out.add(
                    PendingMutationRecord(
                        id = c.getLong(0),
                        kind = PendingMutationKind.fromWire(c.getString(1).orEmpty()),
                        entryId = entryId,
                        payloadJson = c.getString(3).orEmpty(),
                        createdAt = c.getLong(4),
                        retryCount = c.getInt(5),
                    ),
                )
            }
        }
        return out
    }

    override fun getPendingMutationCount(): Int =
        queryInt(helper.readableDatabase, "SELECT COUNT(*) FROM pending_mutations")

    override fun deleteMutation(id: Long) {
        helper.writableDatabase.delete("pending_mutations", "id = ?", arrayOf(id.toString()))
    }

    override fun incrementRetry(id: Long) {
        helper.writableDatabase.execSQL(
            "UPDATE pending_mutations SET retry_count = retry_count + 1 WHERE id = ?",
            arrayOf(id),
        )
    }

    override fun getCacheStats(): LocalCacheStats {
        val db = helper.readableDatabase
        val sizeBytes = runCatching {
            val wal = File(dbFile.path + "-wal")
            (if (dbFile.exists()) dbFile.length() else 0L) + (if (wal.exists()) wal.length() else 0L)
        }.getOrDefault(0L)
        return LocalCacheStats(
            cachedEntries = queryInt(db, "SELECT COUNT(*) FROM entries"),
            cachedContents = queryInt(db, "SELECT COUNT(*) FROM entry_contents"),
            cachedAi = queryInt(db, "SELECT COUNT(*) FROM entry_ai_cache"),
            pendingMutations = queryInt(db, "SELECT COUNT(*) FROM pending_mutations"),
            dbSizeBytes = sizeBytes,
        )
    }

    override fun clearContentCache() {
        val db = helper.writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("entry_contents", null, null)
            db.delete("entry_ai_cache", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        runCatching { db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() } }
    }

    override fun clearAll() {
        val db = helper.writableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.delete("feeds", null, null)
            db.delete("entries", null, null)
            if (ftsAvailable) {
                runCatching { db.execSQL("DELETE FROM entries_fts") }
            }
            db.delete("entry_contents", null, null)
            db.delete("entry_ai_cache", null, null)
            db.delete("pending_mutations", null, null)
            db.delete("sync_state", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        runCatching { db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() } }
    }

    override fun close() {
        runCatching { helper.close() }
    }

    private fun escapeLike(raw: String): String =
        raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun queryInt(db: SQLiteDatabase, sql: String): Int =
        db.rawQuery(sql, null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    companion object {
        const val DB_NAME = "rss_local_cache_v1.db"
        const val DB_VERSION = 4
    }
}
