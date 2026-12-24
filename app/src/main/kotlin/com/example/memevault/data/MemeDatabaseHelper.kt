package com.example.memevault.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.example.memevault.engine.SemanticVectorCodec

class MemeDatabaseHelper(context: Context) :
  SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

  init {
    setWriteAheadLoggingEnabled(true)
  }

  override fun onConfigure(db: SQLiteDatabase) {
    super.onConfigure(db)
    db.setForeignKeyConstraintsEnabled(true)
  }

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE memes (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        file_name TEXT NOT NULL UNIQUE,
        display_name TEXT NOT NULL DEFAULT '',
        mime_type TEXT NOT NULL,
        is_animated INTEGER NOT NULL DEFAULT 0,
        width INTEGER NOT NULL DEFAULT 0,
        height INTEGER NOT NULL DEFAULT 0,
        file_size INTEGER NOT NULL DEFAULT 0,
        sha256 TEXT NOT NULL UNIQUE,
        phash INTEGER NOT NULL DEFAULT 0,
        ocr_text TEXT NOT NULL DEFAULT '',
        pinyin_full TEXT NOT NULL DEFAULT '',
        pinyin_initials TEXT NOT NULL DEFAULT '',
        tags TEXT NOT NULL DEFAULT '',
        is_favorite INTEGER NOT NULL DEFAULT 0,
        use_count INTEGER NOT NULL DEFAULT 0,
        last_used_at INTEGER NOT NULL DEFAULT 0,
        created_at INTEGER NOT NULL,
        ocr_status INTEGER NOT NULL DEFAULT 0
      )
      """.trimIndent()
    )
    db.execSQL("CREATE INDEX idx_memes_sha256 ON memes(sha256)")
    db.execSQL("CREATE INDEX idx_memes_phash ON memes(phash)")
    db.execSQL("CREATE INDEX idx_memes_fav ON memes(is_favorite)")
    db.execSQL("CREATE INDEX idx_memes_last_used ON memes(last_used_at)")

    db.execSQL(
      """
      CREATE TABLE collections (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        name TEXT NOT NULL UNIQUE,
        emoji TEXT NOT NULL DEFAULT '📁',
        created_at INTEGER NOT NULL
      )
      """.trimIndent()
    )

    db.execSQL(
      """
      CREATE TABLE meme_collections (
        meme_id INTEGER NOT NULL,
        collection_id INTEGER NOT NULL,
        PRIMARY KEY (meme_id, collection_id),
        FOREIGN KEY (meme_id) REFERENCES memes(id) ON DELETE CASCADE,
        FOREIGN KEY (collection_id) REFERENCES collections(id) ON DELETE CASCADE
      )
      """.trimIndent()
    )

    val now = System.currentTimeMillis()
    listOf(
      "常用斗图" to "🔥",
      "日常回复" to "💬",
      "萌宠搞笑" to "🐱"
    ).forEachIndexed { idx, (name, emoji) ->
      val cv = ContentValues().apply {
        put("name", name)
        put("emoji", emoji)
        put("created_at", now + idx)
      }
      db.insertWithOnConflict("collections", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    createEmbeddingsTable(db)
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    if (oldVersion < 2) {
      createEmbeddingsTable(db)
    }
  }

  private fun createEmbeddingsTable(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS meme_embeddings (
        meme_id INTEGER PRIMARY KEY,
        model_id TEXT NOT NULL,
        dim INTEGER NOT NULL,
        vector BLOB NOT NULL,
        updated_at INTEGER NOT NULL,
        FOREIGN KEY (meme_id) REFERENCES memes(id) ON DELETE CASCADE
      )
      """.trimIndent()
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS idx_meme_embeddings_model ON meme_embeddings(model_id)")
  }

  fun existsBySha256(sha256: String): Boolean {
    readableDatabase.rawQuery(
      "SELECT 1 FROM memes WHERE sha256 = ? LIMIT 1",
      arrayOf(sha256)
    ).use { cursor ->
      return cursor.moveToFirst()
    }
  }

  fun findMemeBySha256(sha256: String): MemeItem? {
    readableDatabase.rawQuery(
      """
      SELECT id, file_name, display_name, mime_type, is_animated, width, height, file_size,
             sha256, phash, ocr_text, pinyin_full, pinyin_initials, tags, is_favorite,
             use_count, last_used_at, created_at, ocr_status
      FROM memes WHERE sha256 = ? LIMIT 1
      """.trimIndent(),
      arrayOf(sha256)
    ).use { c ->
      if (!c.moveToFirst()) return null
      return MemeItem(
        id = c.getLong(0),
        fileName = c.getString(1),
        displayName = c.getString(2),
        mimeType = c.getString(3),
        isAnimated = c.getInt(4) == 1,
        width = c.getInt(5),
        height = c.getInt(6),
        fileSize = c.getLong(7),
        sha256 = c.getString(8),
        pHash = c.getLong(9),
        ocrText = c.getString(10),
        pinyinFull = c.getString(11),
        pinyinInitials = c.getString(12),
        tags = c.getString(13),
        isFavorite = c.getInt(14) == 1,
        useCount = c.getInt(15),
        lastUsedAt = c.getLong(16),
        createdAt = c.getLong(17),
        ocrStatus = OcrStatus.fromInt(c.getInt(18))
      )
    }
  }

  fun insertRestoredMeme(
    fileName: String,
    displayName: String,
    mimeType: String,
    isAnimated: Boolean,
    width: Int,
    height: Int,
    fileSize: Long,
    sha256: String,
    pHash: Long,
    ocrText: String,
    pinyinFull: String,
    pinyinInitials: String,
    tags: String,
    isFavorite: Boolean,
    useCount: Int,
    lastUsedAt: Long,
    createdAt: Long,
    ocrStatus: OcrStatus
  ): Long {
    val cv = ContentValues().apply {
      put("file_name", fileName)
      put("display_name", displayName)
      put("mime_type", mimeType)
      put("is_animated", if (isAnimated) 1 else 0)
      put("width", width)
      put("height", height)
      put("file_size", fileSize)
      put("sha256", sha256)
      put("phash", pHash)
      put("ocr_text", ocrText)
      put("pinyin_full", pinyinFull)
      put("pinyin_initials", pinyinInitials)
      put("tags", tags)
      put("is_favorite", if (isFavorite) 1 else 0)
      put("use_count", useCount.coerceAtLeast(0))
      put("last_used_at", lastUsedAt.coerceAtLeast(0L))
      put("created_at", if (createdAt > 0L) createdAt else System.currentTimeMillis())
      put("ocr_status", ocrStatus.value)
    }
    return writableDatabase.insertWithOnConflict("memes", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
  }

  fun mergeRestoredMemeMetadata(
    existing: MemeItem,
    displayName: String,
    ocrText: String,
    pinyinFull: String,
    pinyinInitials: String,
    tags: String,
    isFavorite: Boolean,
    useCount: Int,
    lastUsedAt: Long,
    ocrStatus: OcrStatus
  ) {
    val mergedDisplayName = existing.displayName.ifBlank { displayName }
    val mergedOcr = existing.ocrText.ifBlank { ocrText }
    val mergedTags = (existing.tags.split(' ', ',', '，') + tags.split(' ', ',', '，'))
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .distinct()
      .joinToString(" ")
    val mergedPyFull = existing.pinyinFull.ifBlank { pinyinFull }
    val mergedPyInit = existing.pinyinInitials.ifBlank { pinyinInitials }
    val mergedFav = existing.isFavorite || isFavorite
    val mergedUse = maxOf(existing.useCount, useCount)
    val mergedLastUsed = maxOf(existing.lastUsedAt, lastUsedAt)
    val mergedOcrStatus = if (existing.ocrStatus == OcrStatus.DONE || mergedOcr.isNotBlank()) {
      OcrStatus.DONE
    } else if (existing.ocrStatus == OcrStatus.PENDING && ocrStatus != OcrStatus.PENDING) {
      ocrStatus
    } else {
      existing.ocrStatus
    }
    val cv = ContentValues().apply {
      put("display_name", mergedDisplayName)
      put("ocr_text", mergedOcr)
      put("pinyin_full", mergedPyFull)
      put("pinyin_initials", mergedPyInit)
      put("tags", mergedTags)
      put("is_favorite", if (mergedFav) 1 else 0)
      put("use_count", mergedUse)
      put("last_used_at", mergedLastUsed)
      put("ocr_status", mergedOcrStatus.value)
    }
    writableDatabase.update("memes", cv, "id = ?", arrayOf(existing.id.toString()))
  }

  fun insertMeme(
    fileName: String,
    displayName: String,
    mimeType: String,
    isAnimated: Boolean,
    width: Int,
    height: Int,
    fileSize: Long,
    sha256: String,
    pHash: Long,
    ocrText: String = "",
    pinyinFull: String = "",
    pinyinInitials: String = "",
    tags: String = "",
    ocrStatus: OcrStatus = OcrStatus.PENDING
  ): Long {
    val cv = ContentValues().apply {
      put("file_name", fileName)
      put("display_name", displayName)
      put("mime_type", mimeType)
      put("is_animated", if (isAnimated) 1 else 0)
      put("width", width)
      put("height", height)
      put("file_size", fileSize)
      put("sha256", sha256)
      put("phash", pHash)
      put("ocr_text", ocrText)
      put("pinyin_full", pinyinFull)
      put("pinyin_initials", pinyinInitials)
      put("tags", tags)
      put("created_at", System.currentTimeMillis())
      put("ocr_status", ocrStatus.value)
    }
    return writableDatabase.insertWithOnConflict("memes", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
  }

  fun getAllMemes(): List<MemeItem> {
    val db = readableDatabase
    val membership = mutableMapOf<Long, MutableSet<Long>>()
    db.rawQuery("SELECT meme_id, collection_id FROM meme_collections", null).use { c ->
      while (c.moveToNext()) {
        val mId = c.getLong(0)
        val cId = c.getLong(1)
        membership.getOrPut(mId) { mutableSetOf() }.add(cId)
      }
    }

    val result = mutableListOf<MemeItem>()
    db.rawQuery(
      """
      SELECT id, file_name, display_name, mime_type, is_animated, width, height, file_size,
             sha256, phash, ocr_text, pinyin_full, pinyin_initials, tags, is_favorite,
             use_count, last_used_at, created_at, ocr_status
      FROM memes
      ORDER BY created_at DESC
      """.trimIndent(),
      null
    ).use { c ->
      while (c.moveToNext()) {
        val id = c.getLong(0)
        result += MemeItem(
          id = id,
          fileName = c.getString(1),
          displayName = c.getString(2),
          mimeType = c.getString(3),
          isAnimated = c.getInt(4) == 1,
          width = c.getInt(5),
          height = c.getInt(6),
          fileSize = c.getLong(7),
          sha256 = c.getString(8),
          pHash = c.getLong(9),
          ocrText = c.getString(10),
          pinyinFull = c.getString(11),
          pinyinInitials = c.getString(12),
          tags = c.getString(13),
          isFavorite = c.getInt(14) == 1,
          useCount = c.getInt(15),
          lastUsedAt = c.getLong(16),
          createdAt = c.getLong(17),
          ocrStatus = OcrStatus.fromInt(c.getInt(18)),
          collectionIds = membership[id] ?: emptySet()
        )
      }
    }
    return result
  }

  fun updateOcrAndPinyin(
    memeId: Long,
    ocrText: String,
    pinyinFull: String,
    pinyinInitials: String,
    status: OcrStatus
  ) {
    val cv = ContentValues().apply {
      put("ocr_text", ocrText)
      put("pinyin_full", pinyinFull)
      put("pinyin_initials", pinyinInitials)
      put("ocr_status", status.value)
    }
    writableDatabase.update("memes", cv, "id = ?", arrayOf(memeId.toString()))
  }

  fun updateMetadata(
    memeId: Long,
    displayName: String,
    ocrText: String,
    tags: String,
    pinyinFull: String,
    pinyinInitials: String
  ) {
    val cv = ContentValues().apply {
      put("display_name", displayName)
      put("ocr_text", ocrText)
      put("tags", tags)
      put("pinyin_full", pinyinFull)
      put("pinyin_initials", pinyinInitials)
      if (ocrText.isNotBlank()) put("ocr_status", OcrStatus.DONE.value)
    }
    writableDatabase.update("memes", cv, "id = ?", arrayOf(memeId.toString()))
  }

  fun setFavorite(memeId: Long, favorite: Boolean) {
    val cv = ContentValues().apply { put("is_favorite", if (favorite) 1 else 0) }
    writableDatabase.update("memes", cv, "id = ?", arrayOf(memeId.toString()))
  }

  fun recordUsage(memeId: Long) {
    writableDatabase.execSQL(
      "UPDATE memes SET use_count = use_count + 1, last_used_at = ? WHERE id = ?",
      arrayOf(System.currentTimeMillis(), memeId)
    )
  }

  fun deleteMemes(memeIds: Collection<Long>): List<String> {
    if (memeIds.isEmpty()) return emptyList()
    val db = writableDatabase
    val placeholders = memeIds.joinToString(",") { "?" }
    val args = memeIds.map { it.toString() }.toTypedArray()
    val files = mutableListOf<String>()
    db.rawQuery("SELECT file_name FROM memes WHERE id IN ($placeholders)", args).use { c ->
      while (c.moveToNext()) files += c.getString(0)
    }
    db.delete("memes", "id IN ($placeholders)", args)
    return files
  }

  fun getAllCollections(): List<MemeCollection> {
    val list = mutableListOf<MemeCollection>()
    readableDatabase.rawQuery(
      """
      SELECT c.id, c.name, c.emoji, c.created_at, COUNT(mc.meme_id) AS cnt
      FROM collections c
      LEFT JOIN meme_collections mc ON c.id = mc.collection_id
      GROUP BY c.id
      ORDER BY c.created_at ASC
      """.trimIndent(),
      null
    ).use { c ->
      while (c.moveToNext()) {
        list += MemeCollection(
          id = c.getLong(0),
          name = c.getString(1),
          emoji = c.getString(2),
          createdAt = c.getLong(3),
          memeCount = c.getInt(4)
        )
      }
    }
    return list
  }

  fun createCollection(name: String, emoji: String): Long {
    val cleanName = name.trim()
    if (cleanName.isEmpty()) return -1L
    val cv = ContentValues().apply {
      put("name", cleanName)
      put("emoji", emoji.ifBlank { "📁" })
      put("created_at", System.currentTimeMillis())
    }
    return writableDatabase.insertWithOnConflict(
      "collections",
      null,
      cv,
      SQLiteDatabase.CONFLICT_IGNORE
    )
  }

  fun deleteCollection(collectionId: Long) {
    writableDatabase.delete("collections", "id = ?", arrayOf(collectionId.toString()))
  }

  fun setMemeCollections(memeId: Long, collectionIds: Set<Long>) {
    val db = writableDatabase
    db.beginTransaction()
    try {
      db.delete("meme_collections", "meme_id = ?", arrayOf(memeId.toString()))
      for (cId in collectionIds) {
        val cv = ContentValues().apply {
          put("meme_id", memeId)
          put("collection_id", cId)
        }
        db.insertWithOnConflict("meme_collections", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
  }

  fun addMemesToCollection(memeIds: Collection<Long>, collectionId: Long) {
    val db = writableDatabase
    db.beginTransaction()
    try {
      for (mId in memeIds) {
        val cv = ContentValues().apply {
          put("meme_id", mId)
          put("collection_id", collectionId)
        }
        db.insertWithOnConflict("meme_collections", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
  }

  fun upsertMemeEmbedding(memeId: Long, modelId: String, vector: FloatArray) {
    val cv = ContentValues().apply {
      put("meme_id", memeId)
      put("model_id", modelId)
      put("dim", vector.size)
      put("vector", SemanticVectorCodec.encode(vector))
      put("updated_at", System.currentTimeMillis())
    }
    writableDatabase.insertWithOnConflict("meme_embeddings", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
  }

  fun getAllEmbeddings(modelId: String): Map<Long, FloatArray> {
    val map = HashMap<Long, FloatArray>()
    readableDatabase.rawQuery(
      "SELECT meme_id, vector FROM meme_embeddings WHERE model_id = ?",
      arrayOf(modelId)
    ).use { c ->
      while (c.moveToNext()) {
        val id = c.getLong(0)
        val blob = c.getBlob(1) ?: continue
        val vec = SemanticVectorCodec.decode(blob)
        if (vec.isNotEmpty()) map[id] = vec
      }
    }
    return map
  }

  fun getEmbeddedMemeIds(modelId: String): Set<Long> {
    val set = HashSet<Long>()
    readableDatabase.rawQuery(
      "SELECT meme_id FROM meme_embeddings WHERE model_id = ?",
      arrayOf(modelId)
    ).use { c ->
      while (c.moveToNext()) set += c.getLong(0)
    }
    return set
  }

  fun deleteEmbeddingsForModel(modelId: String) {
    writableDatabase.delete("meme_embeddings", "model_id = ?", arrayOf(modelId))
  }

  companion object {
    private const val DB_NAME = "memevault.db"
    private const val DB_VERSION = 2
  }
}
