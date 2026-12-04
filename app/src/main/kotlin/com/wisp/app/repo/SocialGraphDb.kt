package com.wisp.app.repo

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import android.util.Log
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SocialGraphDb(private val context: Context, initialPubkeyHex: String? = null) {

    companion object {
        private const val TAG = "SocialGraphDb"
        private const val LEGACY_DB_NAME = "social_graph.db"

        private fun dbName(pubkeyHex: String?): String =
            if (pubkeyHex != null) "social_graph_$pubkeyHex.db" else LEGACY_DB_NAME
    }

    private val json = Json { ignoreUnknownKeys = true }

    private class InternalHelper(ctx: Context, dbName: String) :
        SQLiteOpenHelper(ctx, dbName, null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE followed_by (
                    pubkey TEXT NOT NULL,
                    follower TEXT NOT NULL,
                    PRIMARY KEY (pubkey, follower)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX idx_followed_by_pubkey ON followed_by(pubkey)")
            createWotTables(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                createWotTables(db)
            }
        }

        private fun createWotTables(db: SQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS wot_meta (
                    id INTEGER PRIMARY KEY,
                    computed_at_epoch INTEGER NOT NULL,
                    first_degree_count INTEGER NOT NULL,
                    total_second_degree INTEGER NOT NULL,
                    relays_covered INTEGER NOT NULL,
                    first_degree_json TEXT NOT NULL,
                    relay_urls_json TEXT NOT NULL,
                    relay_hints_json TEXT NOT NULL
                )
            """.trimIndent())
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS wot_qualified (
                    pubkey TEXT PRIMARY KEY,
                    vouches INTEGER NOT NULL
                )
            """.trimIndent())
        }
    }

    @Volatile private var helper: InternalHelper =
        migrateAndOpen(initialPubkeyHex)

    /**
     * One-time migration: if the legacy `social_graph.db` exists AND the target
     * per-account file does not yet exist, rename legacy -> per-account so that
     * existing single-account users retain their computed graph after upgrade.
     * If no pubkey is provided OR the target already exists, the helper is
     * opened against the target filename as-is (no migration).
     */
    private fun migrateAndOpen(pubkeyHex: String?): InternalHelper {
        if (pubkeyHex != null) {
            val legacyFile = context.getDatabasePath(LEGACY_DB_NAME)
            val targetFile = context.getDatabasePath(dbName(pubkeyHex))
            if (legacyFile.exists() && !targetFile.exists()) {
                try {
                    targetFile.parentFile?.mkdirs()
                    val renamed = legacyFile.renameTo(targetFile)
                    // Also move the -journal and -wal/-shm sidecars if present.
                    for (suffix in listOf("-journal", "-wal", "-shm")) {
                        val srcSide = context.getDatabasePath(LEGACY_DB_NAME + suffix)
                        val dstSide = context.getDatabasePath(dbName(pubkeyHex) + suffix)
                        if (srcSide.exists() && !dstSide.exists()) srcSide.renameTo(dstSide)
                    }
                    Log.i(TAG, "Migrated legacy social_graph.db -> ${dbName(pubkeyHex)} (renamed=$renamed)")
                } catch (e: Exception) {
                    Log.e(TAG, "Legacy social graph migration failed; using empty per-account DB", e)
                }
            }
        }
        return InternalHelper(context, dbName(pubkeyHex))
    }

    /** Swap to a different account's DB file. Closes the current helper. */
    @Synchronized
    fun reload(newPubkeyHex: String?) {
        try { helper.close() } catch (_: Exception) {}
        helper = migrateAndOpen(newPubkeyHex)
    }

    fun insertBatch(rows: List<Pair<String, String>>) {
        if (rows.isEmpty()) return
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val stmt: SQLiteStatement =
                db.compileStatement("INSERT OR IGNORE INTO followed_by (pubkey, follower) VALUES (?, ?)")
            for ((pubkey, follower) in rows) {
                stmt.bindString(1, pubkey)
                stmt.bindString(2, follower)
                stmt.executeInsert()
                stmt.clearBindings()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getFollowers(pubkey: String): List<String> {
        val result = mutableListOf<String>()
        helper.readableDatabase.rawQuery(
            "SELECT follower FROM followed_by WHERE pubkey = ?", arrayOf(pubkey)
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.getString(0))
        }
        return result
    }

    fun hasAnyEdges(): Boolean {
        helper.readableDatabase.rawQuery("SELECT 1 FROM followed_by LIMIT 1", null).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    fun getFollowerCount(pubkey: String): Int {
        helper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM followed_by WHERE pubkey = ?", arrayOf(pubkey)
        ).use { cursor -> return if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
    }

    fun getTopByFollowerCount(limit: Int, fromPubkeys: Set<String>): List<Pair<String, Int>> {
        if (fromPubkeys.isEmpty()) return emptyList()
        val result = mutableListOf<Pair<String, Int>>()
        val placeholders = fromPubkeys.joinToString(",") { "?" }
        helper.readableDatabase.rawQuery(
            "SELECT pubkey, COUNT(*) as cnt FROM followed_by WHERE follower IN ($placeholders) GROUP BY pubkey ORDER BY cnt DESC LIMIT ?",
            fromPubkeys.toTypedArray() + limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.getString(0) to cursor.getInt(1))
        }
        return result
    }

    fun saveWotCache(cache: ExtendedNetworkCache, vouchCounts: Map<String, Int>) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            writeWotCacheInTx(db, cache, vouchCounts)
            db.setTransactionSuccessful()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save WoT cache in SQLite", e)
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Atomically replaces the entire social graph (`followed_by`, `wot_meta`, and `wot_qualified`)
     * inside a single SQLite transaction so an aborted or empty discovery never leaves the
     * previous graph wiped on disk.
     */
    fun replaceAllAtomically(
        followedByRows: List<Pair<String, String>>,
        cache: ExtendedNetworkCache,
        vouchCounts: Map<String, Int>
    ) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM followed_by")
            if (followedByRows.isNotEmpty()) {
                val stmt: SQLiteStatement =
                    db.compileStatement("INSERT OR IGNORE INTO followed_by (pubkey, follower) VALUES (?, ?)")
                for ((pubkey, follower) in followedByRows) {
                    stmt.bindString(1, pubkey)
                    stmt.bindString(2, follower)
                    stmt.executeInsert()
                    stmt.clearBindings()
                }
            }
            writeWotCacheInTx(db, cache, vouchCounts)
            db.setTransactionSuccessful()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to replace social graph atomically", e)
        } finally {
            db.endTransaction()
        }
    }

    private fun writeWotCacheInTx(
        db: SQLiteDatabase,
        cache: ExtendedNetworkCache,
        vouchCounts: Map<String, Int>
    ) {
        db.execSQL("DELETE FROM wot_meta")
        db.execSQL("DELETE FROM wot_qualified")
        val metaStmt = db.compileStatement("""
            INSERT INTO wot_meta (
                id, computed_at_epoch, first_degree_count, total_second_degree,
                relays_covered, first_degree_json, relay_urls_json, relay_hints_json
            ) VALUES (1, ?, ?, ?, ?, ?, ?, ?)
        """.trimIndent())
        metaStmt.bindLong(1, cache.computedAtEpoch)
        metaStmt.bindLong(2, cache.stats.firstDegreeCount.toLong())
        metaStmt.bindLong(3, cache.stats.totalSecondDegree.toLong())
        metaStmt.bindLong(4, cache.stats.relaysCovered.toLong())
        metaStmt.bindString(5, json.encodeToString(cache.firstDegreePubkeys.toList()))
        metaStmt.bindString(6, json.encodeToString(cache.relayUrls))
        metaStmt.bindString(7, json.encodeToString(cache.relayHints.mapValues { it.value.toList() }))
        metaStmt.executeInsert()

        val qStmt = db.compileStatement("INSERT OR REPLACE INTO wot_qualified (pubkey, vouches) VALUES (?, ?)")
        for (pk in cache.qualifiedPubkeys) {
            qStmt.bindString(1, pk)
            qStmt.bindLong(2, (vouchCounts[pk] ?: 1).toLong())
            qStmt.executeInsert()
            qStmt.clearBindings()
        }
    }

    fun loadWotCache(): Pair<ExtendedNetworkCache, Map<String, Int>>? {
        val db = helper.readableDatabase
        var computedAt = 0L
        var firstCount = 0
        var totalSecond = 0
        var relaysCovered = 0
        var firstJson = "[]"
        var relaysJson = "[]"
        var hintsJson = "{}"
        var foundMeta = false
        db.rawQuery(
            "SELECT computed_at_epoch, first_degree_count, total_second_degree, relays_covered, first_degree_json, relay_urls_json, relay_hints_json FROM wot_meta WHERE id = 1",
            null
        ).use { c ->
            if (c.moveToFirst()) {
                foundMeta = true
                computedAt = c.getLong(0)
                firstCount = c.getInt(1)
                totalSecond = c.getInt(2)
                relaysCovered = c.getInt(3)
                firstJson = c.getString(4)
                relaysJson = c.getString(5)
                hintsJson = c.getString(6)
            }
        }
        if (!foundMeta) return null

        val qualified = LinkedHashSet<String>()
        val vouches = HashMap<String, Int>()
        db.rawQuery("SELECT pubkey, vouches FROM wot_qualified", null).use { c ->
            while (c.moveToNext()) {
                val pk = c.getString(0)
                val v = c.getInt(1)
                qualified.add(pk)
                vouches[pk] = v
            }
        }
        return try {
            val firstDegree = json.decodeFromString<List<String>>(firstJson).toSet()
            val relayUrls = json.decodeFromString<List<String>>(relaysJson)
            val relayHints = json.decodeFromString<Map<String, List<String>>>(hintsJson)
                .mapValues { it.value.toSet() }
            val cache = ExtendedNetworkCache(
                qualifiedPubkeys = qualified,
                firstDegreePubkeys = firstDegree,
                computedAtEpoch = computedAt,
                stats = NetworkStats(
                    firstDegreeCount = firstCount,
                    totalSecondDegree = totalSecond,
                    qualifiedCount = qualified.size,
                    relaysCovered = relaysCovered
                ),
                relayUrls = relayUrls,
                relayHints = relayHints
            )
            cache to vouches
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode WoT cache from SQLite", e)
            null
        }
    }

    fun recomputeQualifiedByVouches(minVouches: Int, excludePubkeys: Set<String>): Map<String, Int> {
        val result = LinkedHashMap<String, Int>()
        helper.readableDatabase.rawQuery(
            "SELECT pubkey, COUNT(*) as cnt FROM followed_by GROUP BY pubkey HAVING cnt >= CAST(? AS INTEGER)",
            arrayOf(minVouches.coerceAtLeast(1).toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val pk = cursor.getString(0)
                if (pk !in excludePubkeys) {
                    result[pk] = cursor.getInt(1)
                }
            }
        }
        return result
    }

    /** Explicit wipe of the current DB's contents. NOT called during account
     *  switch — only invoked by a future explicit "recompute from scratch" path. */
    fun clearAll() {
        try {
            helper.writableDatabase.execSQL("DELETE FROM followed_by")
            helper.writableDatabase.execSQL("DELETE FROM wot_meta")
            helper.writableDatabase.execSQL("DELETE FROM wot_qualified")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear social graph", e)
        }
    }
}
