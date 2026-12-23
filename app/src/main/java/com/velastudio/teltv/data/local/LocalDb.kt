package com.velastudio.teltv.data.local

import android.content.Context
import androidx.paging.PagingSource
import androidx.room.*

@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey val id: String,
    val type: String,
    val displayName: String,
    val host: String?,
    val port: Int?,
    val shareName: String?,
    val folder: String?,
    val serverUrl: String?,
    val username: String?,
    val password: String?,
    val domain: String?
)

/**
 * Watch state now carries enough display metadata (title/thumbnail/etc.) to render the
 * "Continue Watching" row on Home instantly, without re-hitting Telegram just to redraw a row of
 * cards. That round-trip is exactly the kind of thing that stalls on a 2GB-RAM TV box.
 */
@Entity(tableName = "watch_state")
data class WatchStateEntity(
    @PrimaryKey val mediaId: String,
    val positionMs: Long,
    val durationMs: Long,
    val lastWatchedEpochSec: Long,
    val title: String = "",
    val subtitle: String? = null,
    val sourceType: String = "TELEGRAM",
    val chatId: Long? = null,
    val thumbnailFileId: Int? = null,
    val streamUrl: String = "",
    // Channel/topic name captured at playback time: the user's rule is that the channel/topic
    // name is the only reliable show identity, so poster lookups for history cards use it first.
    val showName: String? = null,
    // true once positionMs is within FINISHED_THRESHOLD of durationMs -- excluded from
    // "Continue Watching" (nothing left to continue) but still counts for "recently watched".
    val finished: Boolean = false
)

/** mediaId -> thumbnail projection for history-shelf backfill. */
data class MediaThumbnail(val mediaId: String, val thumbnailFileId: Int?)

/** Locally persisted favorite/watchlist item. */
@Entity(tableName = "watchlist")
data class WatchlistEntity(
    @PrimaryKey val mediaId: String,
    val addedEpochSec: Long
)

/**
 * Locally cached copy of a channel's video list, keyed by a stable `position` (its rank in
 * Telegram's own newest-first message order) rather than message id, so Room's PagingSource can
 * hand pages straight to the UI -- including on a cold app start, before TDLib has even finished
 * connecting. This is the fix for "channel has thousands of videos + 2GB RAM TV": we never hold
 * more than one page of [com.velastudio.teltv.data.model.MediaItem] in memory at a time, and
 * reopening a channel you've browsed before paints instantly from disk while a background refresh
 * quietly checks for anything new.
 */
@Entity(
    tableName = "video_index",
    indices = [Index(value = ["chatId", "position"])]
)
data class VideoIndexEntity(
    @PrimaryKey val mediaId: String,
    val chatId: Long,
    val position: Int,          // 0 = newest; stable ordering key for paging
    val messageId: Long,        // TDLib message id, used as the pagination cursor
    val title: String,
    val subtitle: String?,
    val category: String?,
    val durationMs: Long?,
    val sizeBytes: Long?,
    val thumbnailFileId: Int?,
    val streamUrl: String,
    val addedAtEpochSec: Long
)

/** One row per channel: where pagination left off, and whether we've reached the end. */
@Entity(tableName = "channel_sync_state")
data class ChannelSyncStateEntity(
    @PrimaryKey val chatId: Long,
    val oldestLoadedMessageId: Long = 0L,
    val itemCount: Int = 0,
    val fullyLoaded: Boolean = false,
    val lastSyncedEpochSec: Long = 0L,
    @androidx.room.ColumnInfo(defaultValue = "0") val refreshCursor: Long = 0L,
    @androidx.room.ColumnInfo(defaultValue = "0") val refreshBoundary: Long = 0L,
    @androidx.room.ColumnInfo(defaultValue = "0") val refreshInserted: Int = 0
)

/** Recent on-device search terms, shown as quick-pick chips so typing on a remote is rare. */
@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val lastUsedEpochSec: Long
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdEpochSec: Long
)

@Entity(
    tableName = "playlist_items",
    primaryKeys = ["playlistId", "mediaId"],
    indices = [Index(value = ["playlistId", "position"])]
)
data class PlaylistItemEntity(
    val playlistId: Long,
    val mediaId: String,
    val position: Int,
    val title: String,
    val addedEpochSec: Long
)

@Dao
interface SourceDao {
    @Query("SELECT * FROM sources")
    suspend fun getAll(): List<SourceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(source: SourceEntity)

    @Query("DELETE FROM sources WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface WatchStateDao {
    @Query("SELECT * FROM watch_state WHERE mediaId = :mediaId")
    suspend fun get(mediaId: String): WatchStateEntity?

    @Query(
        """SELECT * FROM watch_state WHERE finished = 0 AND positionMs > 15000
           ORDER BY lastWatchedEpochSec DESC LIMIT :limit"""
    )
    suspend fun continueWatching(limit: Int = 20): List<WatchStateEntity>

    @Query("SELECT * FROM watch_state ORDER BY lastWatchedEpochSec DESC LIMIT :limit")
    suspend fun recentlyWatched(limit: Int = 20): List<WatchStateEntity>

    @Query("SELECT * FROM watch_state WHERE mediaId LIKE 'tg:' || :chatId || ':%'")
    suspend fun getForChat(chatId: Long): List<WatchStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: WatchStateEntity)

    @Query("DELETE FROM watch_state WHERE mediaId = :mediaId")
    suspend fun remove(mediaId: String)
}

@Dao
interface WatchlistDao {
    /** Atomic read/change so repeated callers cannot lose a toggle. No schema change. */
    @Transaction
    suspend fun toggle(mediaId: String): Boolean {
        require(mediaId.isNotBlank())
        return if (get(mediaId) != null) {
            remove(mediaId)
            false
        } else {
            add(WatchlistEntity(mediaId, System.currentTimeMillis() / 1000))
            true
        }
    }

    @Query("SELECT * FROM watchlist ORDER BY addedEpochSec DESC")
    suspend fun getAll(): List<WatchlistEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun add(item: WatchlistEntity)

    @Query("DELETE FROM watchlist WHERE mediaId = :mediaId")
    suspend fun remove(mediaId: String)

    @Query("SELECT * FROM watchlist WHERE mediaId = :mediaId")
    suspend fun get(mediaId: String): WatchlistEntity?
}

@Dao
interface VideoIndexDao {
    /**
     * Room generates a `PagingSource` implementation for this query. Compose's `collectAsLazyPagingItems()`
     * then only ever inflates the ~2-3 pages actually on/near screen -- scrolling through a
     * 5,000-video channel costs the same memory as scrolling through a 50-video one.
     */
    @Query("SELECT * FROM video_index WHERE chatId = :chatId ORDER BY position ASC")
    fun pagingSource(chatId: Long): PagingSource<Int, VideoIndexEntity>

    @Query("SELECT * FROM video_index WHERE chatId = :chatId ORDER BY position DESC")
    fun pagingSourceDesc(chatId: Long): PagingSource<Int, VideoIndexEntity>

    @Query("SELECT COUNT(*) FROM video_index WHERE chatId = :chatId")
    suspend fun count(chatId: Long): Int

    @Query("SELECT * FROM video_index WHERE mediaId = :mediaId")
    suspend fun getByMediaId(mediaId: String): VideoIndexEntity?

    /**
     * Thumbnails for a batch of videos, used to backfill history shelves: watch_state rows
     * predate thumbnail persistence and the playback save path does not rewrite it, so the
     * Telegram-thumbnail fallback for rejected poster matches reads from the video index.
     */
    @Query("SELECT mediaId, thumbnailFileId FROM video_index WHERE mediaId IN (:mediaIds)")
    suspend fun thumbnailsFor(mediaIds: List<String>): List<MediaThumbnail>

    /** Reverse lookup used by the playback storage guard to map a playing tdlib:// URI back to its mediaId. */
    @Query("SELECT * FROM video_index WHERE streamUrl = :streamUrl")
    suspend fun getByStreamUrl(streamUrl: String): VideoIndexEntity?

    @Query("SELECT * FROM video_index WHERE chatId = :chatId ORDER BY position ASC")
    suspend fun getAllForChat(chatId: Long): List<VideoIndexEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<VideoIndexEntity>)

    /** Patches the title on an existing row without disturbing its position or cursor fields. */
    @Query("UPDATE video_index SET title = :title WHERE mediaId = :mediaId")
    suspend fun updateTitle(mediaId: String, title: String)

    /** messageId of position=0 (the newest cached item), used as the refresh cursor. */
    @Query("SELECT messageId FROM video_index WHERE chatId = :chatId ORDER BY position ASC LIMIT 1")
    suspend fun newestMessageId(chatId: Long): Long?

    @Query("SELECT * FROM video_index WHERE chatId = :chatId AND messageId > :currentMessageId ORDER BY messageId ASC LIMIT 1")
    suspend fun getNextInChannel(chatId: Long, currentMessageId: Long): VideoIndexEntity?

    @Query("SELECT * FROM video_index WHERE chatId = :chatId AND messageId < :currentMessageId ORDER BY messageId DESC LIMIT 1")
    suspend fun getPreviousInChannel(chatId: Long, currentMessageId: Long): VideoIndexEntity?

    // Let SQLite choose the ID, then fetch just that one row instead of materializing the folder.
    @Query("""
        SELECT * FROM video_index WHERE mediaId = (
            SELECT mediaId FROM video_index
            WHERE chatId = :chatId AND messageId != :currentMessageId
            ORDER BY RANDOM() LIMIT 1
        )
    """)
    suspend fun getRandomInChannel(chatId: Long, currentMessageId: Long): VideoIndexEntity?

    /** Shifts all existing positions down to make room for new items prepended at the top. */
    @Query("UPDATE video_index SET position = position + :shift WHERE chatId = :chatId")
    suspend fun shiftPositions(chatId: Long, shift: Int)

    @Query("UPDATE video_index SET position = position + :shift WHERE chatId = :chatId AND position >= :offset")
    suspend fun shiftFrom(chatId: Long, offset: Int, shift: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveRefreshState(state: ChannelSyncStateEntity)

    @androidx.room.Transaction
    suspend fun commitRefreshPage(chatId: Long, offset: Int, items: List<VideoIndexEntity>, state: ChannelSyncStateEntity) {
        if (items.isNotEmpty()) {
            shiftFrom(chatId, offset, items.size)
            insertAll(items)
        }
        saveRefreshState(state)
    }

    @Query("DELETE FROM video_index WHERE chatId = :chatId")
    suspend fun clearChannel(chatId: Long)

    /** Cheap local title search (instant, no network) while a fuller server search runs alongside. */
    @Query(
        """SELECT * FROM video_index WHERE title LIKE '%' || :query || '%'
           ORDER BY addedAtEpochSec DESC LIMIT :limit"""
    )
    suspend fun searchLocal(query: String, limit: Int = 50): List<VideoIndexEntity>
}

@Dao
interface ChannelSyncStateDao {
    @Query("SELECT * FROM channel_sync_state WHERE chatId = :chatId")
    suspend fun get(chatId: Long): ChannelSyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: ChannelSyncStateEntity)
}

@Dao
interface SearchHistoryDao {
    @Query("SELECT * FROM search_history ORDER BY lastUsedEpochSec DESC LIMIT :limit")
    suspend fun recent(limit: Int = 10): List<SearchHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: SearchHistoryEntity)

    @Query("DELETE FROM search_history")
    suspend fun clear()
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY createdEpochSec DESC")
    suspend fun getAll(): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun getById(id: Long): PlaylistEntity?

    @Insert
    suspend fun insert(playlist: PlaylistEntity): Long

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM playlists WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): PlaylistEntity?

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId")
    suspend fun clearItems(playlistId: Long)

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getItems(playlistId: Long): List<PlaylistItemEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addItem(item: PlaylistItemEntity)

    @Query("SELECT position FROM playlist_items WHERE playlistId = :playlistId AND mediaId = :mediaId")
    suspend fun getItemPosition(playlistId: Long, mediaId: String): Int?

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_items WHERE playlistId = :playlistId")
    suspend fun nextPosition(playlistId: Long): Int

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId AND position > :position ORDER BY position ASC LIMIT 1")
    suspend fun nextItem(playlistId: Long, position: Int): PlaylistItemEntity?

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId AND position < :position ORDER BY position DESC LIMIT 1")
    suspend fun previousItem(playlistId: Long, position: Int): PlaylistItemEntity?

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId AND mediaId = :mediaId")
    suspend fun removeItem(playlistId: Long, mediaId: String)
}

@Database(
    entities = [
        SourceEntity::class,
        WatchStateEntity::class,
        WatchlistEntity::class,
        VideoIndexEntity::class,
        ChannelSyncStateEntity::class,
        SearchHistoryEntity::class,
        PlaylistEntity::class,
        PlaylistItemEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class TelTvDatabase : RoomDatabase() {
    abstract fun sourceDao(): SourceDao
    abstract fun watchStateDao(): WatchStateDao
    abstract fun watchlistDao(): WatchlistDao
    abstract fun videoIndexDao(): VideoIndexDao
    abstract fun channelSyncStateDao(): ChannelSyncStateDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun playlistDao(): PlaylistDao

    companion object {
        @Volatile private var INSTANCE: TelTvDatabase? = null

        fun get(context: Context): TelTvDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    TelTvDatabase::class.java,
                    "teltv.db"
                )
                    // Pre-1.0 scaffold, no real users/data yet -- destructive migration is the
                    // right tradeoff over hand-writing Migration objects for a schema that's
                    // still moving. Switch to real Migrations before shipping.
                    .addMigrations(object : androidx.room.migration.Migration(4, 5) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE channel_sync_state ADD COLUMN refreshCursor INTEGER NOT NULL DEFAULT 0")
                            db.execSQL("ALTER TABLE channel_sync_state ADD COLUMN refreshBoundary INTEGER NOT NULL DEFAULT 0")
                            db.execSQL("ALTER TABLE channel_sync_state ADD COLUMN refreshInserted INTEGER NOT NULL DEFAULT 0")
                        }
                    })
                    .addMigrations(object : androidx.room.migration.Migration(5, 6) {
                        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                            db.execSQL("ALTER TABLE watch_state ADD COLUMN showName TEXT")
                        }
                    })
                    .fallbackToDestructiveMigration()
                    .build().also { INSTANCE = it }
            }
    }
}
