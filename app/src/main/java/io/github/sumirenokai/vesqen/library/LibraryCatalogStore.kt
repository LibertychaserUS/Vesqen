package io.github.sumirenokai.vesqen.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.core.database.sqlite.transaction
import java.io.Closeable
import java.io.File
import kotlinx.coroutines.flow.StateFlow

/**
 * Private SQLite catalog of track metadata and source identifiers. Whole-storage scans persist
 * absolute file paths and file URIs for tracks and optional cover art. Audio and artwork bytes
 * stay in their source files.
 */
internal class LibraryCatalogStore internal constructor(
    context: Context,
    databaseName: String,
    /** Tests call it to report corruption at a chosen moment, as SQLite would. */
    private val corruptionHandler: LibraryCatalogCorruptionHandler,
    private val mergeFollower: TrackMergeFollower = TrackMergeFollower.None,
) : SQLiteOpenHelper(
    context.applicationContext,
    databaseName,
    null,
    DATABASE_VERSION,
    corruptionHandler,
), Closeable {
    /**
     * [beforeRebuild] runs when SQLite reports the database corrupt, before its files are set aside
     * and an empty catalog replaces them (#165). [mergeFollower] moves data kept outside the
     * database when two rows merge (#169).
     */
    constructor(
        context: Context,
        databaseName: String = DATABASE_NAME,
        beforeRebuild: () -> Unit = {},
        mergeFollower: TrackMergeFollower = TrackMergeFollower.None,
    ) : this(context, databaseName, LibraryCatalogCorruptionHandler(beforeRebuild), mergeFollower)

    /** See [LibraryCatalogCorruptionHandler.rebuilds]. */
    val rebuilds: StateFlow<Int> get() = corruptionHandler.rebuilds

    /** Folders a new catalog takes back from Android's grants (#191 D20). */
    val folderRestore = LibraryFolderRestore(context, databaseName)

    // While the corruption handler closes the damaged database and moves its files, nothing may open
    // it again: a connection to the moved file would later replace the copy with the new catalog.
    override fun getWritableDatabase(): SQLiteDatabase = synchronized(corruptionHandler) { super.getWritableDatabase() }

    override fun getReadableDatabase(): SQLiteDatabase = synchronized(corruptionHandler) { super.getReadableDatabase() }

    private val reconcileLock = Any()

    @Volatile
    private var interruptedScansReconciled = false

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        mergeFollower.recoverMerges { trackId ->
            db.rawQuery("SELECT 1 FROM $TRACKS_TABLE WHERE $TRACK_ID = ?", arrayOf(trackId.toString())).use(Cursor::moveToFirst)
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $SOURCES_TABLE (
                $SOURCE_ID TEXT PRIMARY KEY NOT NULL,
                $SOURCE_KIND TEXT NOT NULL,
                $SOURCE_DISPLAY_NAME TEXT NOT NULL,
                $SOURCE_TREE_URI TEXT,
                $SOURCE_SCAN_STATE TEXT NOT NULL,
                $SOURCE_GENERATION TEXT,
                $SOURCE_SCAN_EPOCH INTEGER NOT NULL DEFAULT 0,
                $SOURCE_LAST_SCANNED_AT INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE $TRACKS_TABLE (
                $TRACK_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $TRACK_SOURCE_ID TEXT NOT NULL,
                $TRACK_REMOTE_ID TEXT NOT NULL,
                $TRACK_CONTENT_URI TEXT NOT NULL,
                $TRACK_TITLE TEXT NOT NULL,
                $TRACK_ARTIST TEXT NOT NULL,
                $TRACK_ALBUM TEXT NOT NULL,
                $TRACK_DURATION_MS INTEGER NOT NULL,
                $TRACK_ALBUM_ID INTEGER,
                $TRACK_ALBUM_ARTWORK_URI TEXT,
                $TRACK_DATE_MODIFIED_SECONDS INTEGER NOT NULL DEFAULT 0,
                $TRACK_SIZE_BYTES INTEGER NOT NULL DEFAULT 0,
                $TRACK_MIME_TYPE TEXT NOT NULL DEFAULT '',
                $TRACK_ALBUM_ARTIST TEXT NOT NULL DEFAULT '',
                $TRACK_NUMBER INTEGER,
                $TRACK_DISC_NUMBER INTEGER,
                $TRACK_YEAR INTEGER,
                $TRACK_GENRE TEXT NOT NULL DEFAULT '',
                $TRACK_FILE_NAME TEXT NOT NULL DEFAULT '',
                $TRACK_FOLDER_NAME TEXT NOT NULL DEFAULT '',
                $TRACK_CODEC TEXT NOT NULL DEFAULT '',
                $TRACK_CHANNEL_COUNT INTEGER,
                $TRACK_BIT_DEPTH INTEGER,
                $TRACK_SAMPLE_RATE_HZ INTEGER,
                $TRACK_BITRATE INTEGER,
                $TRACK_IS_FAVORITE INTEGER NOT NULL DEFAULT 0,
                $TRACK_FAVORITE_POSITION INTEGER,
                $TRACK_LAST_PLAYED_AT_MS INTEGER NOT NULL DEFAULT 0,
                $TRACK_PLAY_COUNT INTEGER NOT NULL DEFAULT 0,
                $TRACK_FINGERPRINT TEXT NOT NULL,
                $TRACK_ARTWORK_REVISION INTEGER NOT NULL DEFAULT 0,
                $TRACK_SEEN_EPOCH INTEGER NOT NULL DEFAULT 0,
                $TRACK_LOCATION_KEY TEXT,
                UNIQUE ($TRACK_SOURCE_ID, $TRACK_REMOTE_ID),
                FOREIGN KEY ($TRACK_SOURCE_ID) REFERENCES $SOURCES_TABLE($SOURCE_ID)
                    ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX index_library_tracks_source_seen ON $TRACKS_TABLE($TRACK_SOURCE_ID, $TRACK_SEEN_EPOCH)",
        )
        db.execSQL(
            "CREATE INDEX index_library_tracks_title ON $TRACKS_TABLE($TRACK_TITLE)",
        )
        db.execSQL("CREATE INDEX index_library_tracks_album ON $TRACKS_TABLE($TRACK_ALBUM)")
        db.execSQL("CREATE INDEX index_library_tracks_artist ON $TRACKS_TABLE($TRACK_ARTIST)")
        db.execSQL("CREATE INDEX index_library_tracks_folder ON $TRACKS_TABLE($TRACK_FOLDER_NAME)")
        db.execSQL("CREATE INDEX index_library_tracks_recent ON $TRACKS_TABLE($TRACK_LAST_PLAYED_AT_MS)")
        db.execSQL("CREATE INDEX $LOCATION_INDEX ON $TRACKS_TABLE($TRACK_LOCATION_KEY)")
        createPlaylistTables(db)
        // A catalog that replaced a corrupt one has lost its folders, not their grants (#191 D20).
        folderRestore.markDue()
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) migrateToVersion2(db)
        if (oldVersion < 3) invalidateCatalogForMetadataReconciliation(db)
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE $TRACKS_TABLE ADD COLUMN $TRACK_FAVORITE_POSITION INTEGER")
            // The location column comes with version 5, after this step.
            val columns = TRACK_COLUMNS.filter { it != TRACK_LOCATION_KEY }.toTypedArray()
            val oldFavorites = db.query(TRACKS_TABLE, columns, "$TRACK_IS_FAVORITE = 1", null, null, null, null).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.toAudioTrack()) }
            }
            val favorites = LibraryTitleIndex.build(oldFavorites).tracks
            favorites.forEachIndexed { index, track ->
                db.execSQL("UPDATE $TRACKS_TABLE SET $TRACK_FAVORITE_POSITION = ? WHERE $TRACK_ID = ?", arrayOf<Any>(index, track.id))
            }
        }
        if (oldVersion < 5) addLocationKeys(db)
    }

    /**
     * #359: version 5 stores where each file lies on its volume. Rows take their key from what they
     * already hold, without a scan. An Android 9 device row stores only its folder's own name and
     * gets its key from the next scan, which marks it seen.
     */
    private fun addLocationKeys(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE $TRACKS_TABLE ADD COLUMN $TRACK_LOCATION_KEY TEXT")
        db.execSQL("CREATE INDEX $LOCATION_INDEX ON $TRACKS_TABLE($TRACK_LOCATION_KEY)")
        val keys = db.query(
            TRACKS_TABLE,
            arrayOf(TRACK_ID, TRACK_SOURCE_ID, TRACK_REMOTE_ID, TRACK_CONTENT_URI, TRACK_FOLDER_NAME, TRACK_FILE_NAME),
            null, null, null, null, null,
        ).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {
                    val key = storedLocationKey(
                        sourceId = cursor.getString(1),
                        remoteId = cursor.getString(2),
                        contentUri = cursor.getString(3),
                        folderName = cursor.getString(4),
                        fileName = cursor.getString(5),
                        sdkInt = Build.VERSION.SDK_INT,
                    ) ?: continue
                    put(cursor.getLong(0), key)
                }
            }
        }
        keys.forEach { (trackId, key) ->
            db.execSQL("UPDATE $TRACKS_TABLE SET $TRACK_LOCATION_KEY = ? WHERE $TRACK_ID = ?", arrayOf<Any>(key, trackId))
        }
    }

    fun ensureDeviceSource(): StoredLibrarySource {
        findSource(LibrarySourceId.DEVICE)?.let { return it }
        writableDatabase.insertOrThrow(
            SOURCES_TABLE,
            null,
            ContentValues().apply {
                put(SOURCE_ID, LibrarySourceId.DEVICE)
                put(SOURCE_KIND, LibrarySourceKind.DEVICE.name)
                put(SOURCE_DISPLAY_NAME, DEVICE_SOURCE_NAME)
                put(SOURCE_SCAN_STATE, LibraryScanState.IDLE.name)
            },
        )
        return requireNotNull(findSource(LibrarySourceId.DEVICE))
    }

    /** #249: the whole-storage scan's one source, created when the scan is first turned on. */
    fun ensureStorageSource(): StoredLibrarySource {
        findSource(LibrarySourceId.STORAGE)?.let { return it }
        writableDatabase.insertOrThrow(
            SOURCES_TABLE,
            null,
            ContentValues().apply {
                put(SOURCE_ID, LibrarySourceId.STORAGE)
                put(SOURCE_KIND, LibrarySourceKind.STORAGE.name)
                put(SOURCE_DISPLAY_NAME, STORAGE_SOURCE_NAME)
                put(SOURCE_SCAN_STATE, LibraryScanState.IDLE.name)
            },
        )
        return requireNotNull(findSource(LibrarySourceId.STORAGE))
    }

    fun upsertFolderSource(treeUri: String, displayName: String) {
        val sourceId = LibrarySourceId.forTree(treeUri)
        val values = ContentValues().apply {
            put(SOURCE_DISPLAY_NAME, displayName)
            put(SOURCE_TREE_URI, treeUri)
            put(SOURCE_SCAN_STATE, LibraryScanState.IDLE.name)
        }
        if (findSource(sourceId) == null) {
            values.put(SOURCE_ID, sourceId)
            values.put(SOURCE_KIND, LibrarySourceKind.FOLDER.name)
            writableDatabase.insertOrThrow(SOURCES_TABLE, null, values)
        } else {
            writableDatabase.update(SOURCES_TABLE, values, "$SOURCE_ID = ?", arrayOf(sourceId))
        }
    }

    fun renameFolderSource(sourceId: String, displayName: String) {
        val values = ContentValues().apply { put(SOURCE_DISPLAY_NAME, displayName) }
        writableDatabase.update(
            SOURCES_TABLE,
            values,
            "$SOURCE_ID = ? AND $SOURCE_KIND = ?",
            arrayOf(sourceId, LibrarySourceKind.FOLDER.name),
        )
    }

    /**
     * Removes a folder and its rows. Since one file is one row (#359), no other source holds a row of
     * its own for this folder's files: a row whose file lies inside another folder of
     * [readableTreeUris] moves to that folder, one whose file MediaStore lists ([listedDeviceFiles])
     * to the device library, and, while the whole-storage scan runs ([storageRoots], #249), any other
     * file eligible for that scan to it, each with its ID and data.
     */
    fun removeFolderSource(
        sourceId: String,
        readableTreeUris: Set<String> = emptySet(),
        listedDeviceFiles: Collection<ListedMediaStoreFile> = emptyList(),
        storageRoots: Map<String, File> = emptyMap(),
    ): String? {
        val source = findSource(sourceId) ?: return null
        if (source.kind != LibrarySourceKind.FOLDER) return null
        val receivers = readSources().mapNotNull { receiver ->
            val treeUri = receiver.treeUri?.takeIf { receiver.id != sourceId && it in readableTreeUris } ?: return@mapNotNull null
            val tree = Uri.parse(treeUri)
            documentTreeLocationPrefix(tree)?.let { prefix -> Triple(receiver.id, tree, prefix) }
        }
        val listedByKey = listedDeviceFiles.filter { it.locationKey != null }.associateBy { it.locationKey }
        withTrackMerges { merges ->
            if (receivers.isNotEmpty()) handOverFolderTracks(this, sourceId, receivers, merges)
            if (listedByKey.isNotEmpty()) {
                handOverToDeviceLibrary(this, sourceId, listedByKey, merges)
            }
            if (storageRoots.isNotEmpty()) {
                handOverToStorageScan(this, sourceId, storageRoots, merges)
            }
            delete(TRACKS_TABLE, "$TRACK_SOURCE_ID = ?", arrayOf(sourceId))
            delete(SOURCES_TABLE, "$SOURCE_ID = ?", arrayOf(sourceId))
        }
        return source.treeUri
    }

    /**
     * Removes the whole-storage scan's rows when the user disables scanning and chooses Remove,
     * or when this build cannot scan all storage, as in the Play build. Files still listed by
     * MediaStore ([listedDeviceFiles]) keep their device-library rows, IDs, and data.
     * Returns whether the storage source existed.
     */
    fun removeStorageSource(listedDeviceFiles: Collection<ListedMediaStoreFile> = emptyList()): Boolean {
        findSource(LibrarySourceId.STORAGE) ?: return false
        val listedByKey = listedDeviceFiles.filter { it.locationKey != null }.associateBy { it.locationKey }
        withTrackMerges { merges ->
            if (listedByKey.isNotEmpty()) {
                handOverToDeviceLibrary(this, LibrarySourceId.STORAGE, listedByKey, merges)
            }
            delete(TRACKS_TABLE, "$TRACK_SOURCE_ID = ?", arrayOf(LibrarySourceId.STORAGE))
            delete(SOURCES_TABLE, "$SOURCE_ID = ?", arrayOf(LibrarySourceId.STORAGE))
        }
        return true
    }

    /**
     * A removed folder's row moves to the whole-storage scan if it can discover the file itself.
     * The document ID of Android's storage provider names the volume and the path, in their case.
     */
    private fun handOverToStorageScan(
        database: SQLiteDatabase,
        sourceId: String,
        storageRoots: Map<String, File>,
        merges: TrackMerges,
    ) {
        val rows = database.query(
            TRACKS_TABLE,
            arrayOf(TRACK_ID, TRACK_REMOTE_ID, TRACK_ALBUM_ARTWORK_URI),
            "$TRACK_SOURCE_ID = ? AND $TRACK_LOCATION_KEY IS NOT NULL AND $NOT_HIDDEN",
            arrayOf(sourceId),
            null,
            null,
            null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(Triple(cursor.getLong(0), cursor.getString(1), cursor.getStringOrNull(TRACK_ALBUM_ARTWORK_URI)))
            }
        }
        // The receiver may not have scanned yet. Create it in this transaction only if a file can move.
        val receiver by lazy(LazyThreadSafetyMode.NONE, ::ensureStorageSource)
        val scannableDirectories = mutableMapOf<File, Boolean>()
        rows.forEach { (trackId, documentId, artworkUri) ->
            val (root, file) = resolveStorageDocument(documentId, storageRoots) ?: return@forEach
            val directory = file.parentFile ?: return@forEach
            if (!file.isStorageScanEntry(root) || !isSupportedAudioDocument(null, file.name)) return@forEach
            if (!scannableDirectories.getOrPut(directory) { directory.isStorageScanDirectory(root) }) return@forEach
            if (!file.isFile) return@forEach
            val storageTrackId = database.query(
                TRACKS_TABLE,
                arrayOf(TRACK_ID),
                "$TRACK_SOURCE_ID = ? AND $TRACK_REMOTE_ID = ?",
                arrayOf(receiver.id, file.path),
                null,
                null,
                null,
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
            if (storageTrackId != null) {
                merges.merge(from = trackId, into = storageTrackId)
                foldUserState(database, into = readTrackState(database, storageTrackId), from = readTrackState(database, trackId))
                check(database.delete(TRACKS_TABLE, "$TRACK_ID = ?", arrayOf(trackId.toString())) == 1)
            } else {
                // The next scan finds the file under this path and reads it again.
                val cover = artworkUri?.let { uri ->
                    runCatching { DocumentsContract.getDocumentId(Uri.parse(uri)) }.getOrNull()
                        ?.let { resolveStorageDocument(it, storageRoots)?.second }
                }
                database.update(
                    TRACKS_TABLE,
                    ContentValues().apply {
                        put(TRACK_SOURCE_ID, receiver.id)
                        put(TRACK_REMOTE_ID, file.path)
                        put(TRACK_CONTENT_URI, Uri.fromFile(file).toString())
                        putNullableString(TRACK_ALBUM_ARTWORK_URI, cover?.let { Uri.fromFile(it).toString() })
                    },
                    "$TRACK_ID = ?",
                    arrayOf(trackId.toString()),
                )
            }
        }
    }

    /** The volume root and file a document of Android's storage provider names. */
    private fun resolveStorageDocument(documentId: String, storageRoots: Map<String, File>): Pair<File, File>? {
        val volume = documentId.substringBefore(':', missingDelimiterValue = "").lowercase()
        val root = storageRoots[volume] ?: return null
        val path = documentId.substringAfter(':').trim('/').takeIf(String::isNotEmpty) ?: return null
        val file = File(root, path)
        val filePath = file.toPath()
        if (filePath != filePath.normalize() || !filePath.startsWith(root.toPath())) return null
        return root to file
    }

    private fun handOverToDeviceLibrary(
        database: SQLiteDatabase,
        sourceId: String,
        listedByKey: Map<String?, ListedMediaStoreFile>,
        merges: TrackMerges,
    ) {
        val rows = database.query(
            TRACKS_TABLE,
            arrayOf(TRACK_ID, TRACK_LOCATION_KEY),
            "$TRACK_SOURCE_ID = ? AND $TRACK_LOCATION_KEY IS NOT NULL AND $NOT_HIDDEN",
            arrayOf(sourceId),
            null,
            null,
            null,
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getLong(0) to cursor.getString(1)) } }
        val receiver by lazy(LazyThreadSafetyMode.NONE, ::ensureDeviceSource)
        rows.forEach { (trackId, key) ->
            val listed = listedByKey[key] ?: return@forEach
            // MediaStore renumbers its `_ID`s when its database is rebuilt, so the row stored under this
            // one may describe another file; only the same file's row takes this folder's data.
            val stored = database.query(
                TRACKS_TABLE,
                arrayOf(TRACK_ID, TRACK_LOCATION_KEY, TRACK_FOLDER_NAME, TRACK_FILE_NAME, TRACK_SIZE_BYTES),
                "$TRACK_SOURCE_ID = ? AND $TRACK_REMOTE_ID = ?",
                arrayOf(receiver.id, listed.remoteId),
                null,
                null,
                null,
            ).use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val storedKey = if (cursor.isNull(1)) null else cursor.getString(1)
                val sameFile = storedKey?.let { it == key } ?: (
                    cursor.getString(2) == listed.folderName && cursor.getString(3) == listed.fileName &&
                        cursor.getLong(4) == listed.sizeBytes
                    )
                cursor.getLong(0) to sameFile
            }
            val deviceTrackId = stored?.first?.takeIf { stored.second }
            if (stored != null && !stored.second) {
                // As a scan does: the other file's row gives up the `_ID` and waits for its own file.
                check(
                    database.update(
                        TRACKS_TABLE,
                        ContentValues().apply { put(TRACK_REMOTE_ID, "$DISPLACED_MEDIASTORE_PREFIX${stored.first}") },
                        "$TRACK_ID = ?",
                        arrayOf(stored.first.toString()),
                    ) == 1,
                )
            }
            if (deviceTrackId != null) {
                merges.merge(from = trackId, into = deviceTrackId)
                foldUserState(database, into = readTrackState(database, deviceTrackId), from = readTrackState(database, trackId))
                check(database.delete(TRACKS_TABLE, "$TRACK_ID = ?", arrayOf(trackId.toString())) == 1)
            } else {
                // The tags were read from the same file; the next device scan that finds it changed reads it
                // again. The folder's cover lies in a tree whose grant goes now, so the file's own is used.
                database.update(
                    TRACKS_TABLE,
                    ContentValues().apply {
                        put(TRACK_SOURCE_ID, receiver.id)
                        put(TRACK_REMOTE_ID, listed.remoteId)
                        put(TRACK_CONTENT_URI, listed.contentUri)
                        put(TRACK_FOLDER_NAME, listed.folderName)
                        putNull(TRACK_ALBUM_ARTWORK_URI)
                    },
                    "$TRACK_ID = ?",
                    arrayOf(trackId.toString()),
                )
            }
        }
    }

    private data class FolderRow(val trackId: Long, val documentId: String, val locationKey: String, val artworkUri: String?)

    /** A folder cover's URI under [tree], or null when the cover is not a document inside it. */
    private fun coverInTree(artworkUri: String, tree: Uri, prefix: String): String? {
        val cover = Uri.parse(artworkUri)
        val coverId = try {
            DocumentsContract.getDocumentId(cover)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (documentLocationKey(cover.authority, coverId)?.startsWith(prefix) != true) return null
        return DocumentsContract.buildDocumentUriUsingTree(tree, coverId).toString()
    }

    private fun handOverFolderTracks(
        database: SQLiteDatabase,
        sourceId: String,
        receivers: List<Triple<String, Uri, String>>,
        merges: TrackMerges,
    ) {
        val rows = database.query(
            TRACKS_TABLE,
            arrayOf(TRACK_ID, TRACK_REMOTE_ID, TRACK_LOCATION_KEY, TRACK_ALBUM_ARTWORK_URI),
            "$TRACK_SOURCE_ID = ? AND $TRACK_LOCATION_KEY IS NOT NULL AND $NOT_HIDDEN",
            arrayOf(sourceId),
            null,
            null,
            null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(FolderRow(cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getStringOrNull(TRACK_ALBUM_ARTWORK_URI)))
                }
            }
        }
        rows.forEach { (trackId, documentId, key, artworkUri) ->
            val (receiverId, tree, prefix) = receivers.firstOrNull { key.startsWith(it.third) } ?: return@forEach
            val receiverTrackId = database.query(
                TRACKS_TABLE,
                arrayOf(TRACK_ID),
                "$TRACK_SOURCE_ID = ? AND $TRACK_REMOTE_ID = ?",
                arrayOf(receiverId, documentId),
                null,
                null,
                null,
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
            if (receiverTrackId != null) {
                merges.merge(from = trackId, into = receiverTrackId)
                foldUserState(database, into = readTrackState(database, receiverTrackId), from = readTrackState(database, trackId))
                check(database.delete(TRACKS_TABLE, "$TRACK_ID = ?", arrayOf(trackId.toString())) == 1)
            } else {
                // The receiving folder's next scan finds the file under the same document ID and reads it again.
                // Its cover, which lies beside it, is opened through the receiving folder's grant too.
                database.update(
                    TRACKS_TABLE,
                    ContentValues().apply {
                        put(TRACK_SOURCE_ID, receiverId)
                        put(TRACK_CONTENT_URI, DocumentsContract.buildDocumentUriUsingTree(tree, documentId).toString())
                        putNullableString(TRACK_ALBUM_ARTWORK_URI, artworkUri?.let { coverInTree(it, tree, prefix) })
                    },
                    "$TRACK_ID = ?",
                    arrayOf(trackId.toString()),
                )
            }
        }
    }

    fun readSources(): List<StoredLibrarySource> = readableDatabase.rawQuery(
        """
        SELECT s.$SOURCE_ID, s.$SOURCE_KIND, s.$SOURCE_DISPLAY_NAME, s.$SOURCE_TREE_URI,
               s.$SOURCE_SCAN_STATE, s.$SOURCE_GENERATION, s.$SOURCE_SCAN_EPOCH,
               COUNT(t.$TRACK_ID) AS track_count
          FROM $SOURCES_TABLE s
          LEFT JOIN $TRACKS_TABLE t ON t.$TRACK_SOURCE_ID = s.$SOURCE_ID
               AND t.$TRACK_REMOTE_ID NOT GLOB '$HIDDEN_FOLDER_PREFIX*'
         GROUP BY s.$SOURCE_ID
         ORDER BY s.$SOURCE_KIND ASC, s.$SOURCE_DISPLAY_NAME COLLATE NOCASE ASC
        """.trimIndent(),
        null,
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(cursor.toStoredSource())
        }
    }

    fun readTracks(sourceIds: Collection<String>): List<AudioTrack> {
        if (sourceIds.isEmpty()) return emptyList()
        val placeholders = sourceIds.joinToString(separator = ",") { "?" }
        return readableDatabase.query(
            TRACKS_TABLE,
            TRACK_COLUMNS,
            "$TRACK_SOURCE_ID IN ($placeholders)",
            sourceIds.toTypedArray(),
            null,
            null,
            "$TRACK_TITLE COLLATE NOCASE ASC, $TRACK_ID ASC",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.toAudioTrack())
            }
        }
    }

    /** Lightweight source-owned locations used to build the currently playable projection. */
    fun readTrackContentUris(sourceId: String): Map<Long, String> = readableDatabase.query(
        TRACKS_TABLE,
        arrayOf(TRACK_ID, TRACK_CONTENT_URI),
        "$TRACK_SOURCE_ID = ?",
        arrayOf(sourceId),
        null,
        null,
        null,
    ).use { cursor ->
        buildMap {
            while (cursor.moveToNext()) put(cursor.getLong(0), cursor.getString(1))
        }
    }

    fun hasLegacyMediaStoreIdentities(): Boolean = readableDatabase.query(
        TRACKS_TABLE,
        arrayOf(TRACK_ID),
        "$TRACK_SOURCE_ID = ? AND $TRACK_CONTENT_URI GLOB ? AND $TRACK_REMOTE_ID NOT GLOB ?",
        arrayOf(
            LibrarySourceId.DEVICE,
            "content://media/external/*",
            "$UNRESOLVED_LEGACY_MEDIASTORE_PREFIX*",
        ),
        null,
        null,
        null,
        "1",
    ).use(Cursor::moveToFirst)

    /**
     * Re-keys rows written through MediaStore's synthetic `external` view without changing their
     * stable catalog ID. If an interrupted newer scan already inserted the concrete identity, its
     * user state and playlist memberships are folded back into the legacy row before deletion.
     * Rows that cannot be attributed to exactly one concrete volume are assigned an isolated
     * remote identity and retained. This prevents a later primary-volume scan from attaching their
     * favorites, history, or playlist membership to a different song with the same provider ID.
     */
    fun migrateLegacyMediaStoreIdentities(
        identities: Collection<MediaStoreLegacyIdentity>,
    ): Boolean {
        var changed = false
        withTrackMerges { merges ->
            identities.forEach { identity ->
                val legacy = readTrackMigrationState(
                    database = this,
                    remoteId = identity.legacyRemoteId,
                    requireSyntheticExternalUri = true,
                ) ?: return@forEach
                val target = readTrackMigrationState(
                    database = this,
                    remoteId = identity.targetRemoteId,
                    requireSyntheticExternalUri = false,
                )
                if (target != null && target.trackId != legacy.trackId) {
                    merges.merge(from = target.trackId, into = legacy.trackId)
                    foldUserState(this, into = legacy, from = target)
                    delete(TRACKS_TABLE, "$TRACK_ID = ?", arrayOf(target.trackId.toString()))
                }
                val updated = update(
                    TRACKS_TABLE,
                    ContentValues().apply {
                        put(TRACK_REMOTE_ID, identity.targetRemoteId)
                        put(TRACK_CONTENT_URI, identity.targetContentUri)
                    },
                    "$TRACK_ID = ?",
                    arrayOf(legacy.trackId.toString()),
                )
                if (updated == 1) changed = true
            }
            val unresolved = query(
                TRACKS_TABLE,
                arrayOf(TRACK_ID, TRACK_REMOTE_ID),
                "$TRACK_SOURCE_ID = ? AND $TRACK_CONTENT_URI GLOB ? AND " +
                    "$TRACK_REMOTE_ID NOT GLOB ?",
                arrayOf(
                    LibrarySourceId.DEVICE,
                    "content://media/external/*",
                    "$UNRESOLVED_LEGACY_MEDIASTORE_PREFIX*",
                ),
                null,
                null,
                null,
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.getLong(0) to cursor.getString(1))
                }
            }
            unresolved.forEach { (trackId, remoteId) ->
                val updated = update(
                    TRACKS_TABLE,
                    ContentValues().apply {
                        put(
                            TRACK_REMOTE_ID,
                            "$UNRESOLVED_LEGACY_MEDIASTORE_PREFIX$trackId:$remoteId",
                        )
                    },
                    "$TRACK_ID = ?",
                    arrayOf(trackId.toString()),
                )
                if (updated == 1) changed = true
            }
            if (changed) {
                update(
                    SOURCES_TABLE,
                    ContentValues().apply { putNull(SOURCE_GENERATION) },
                    "$SOURCE_ID = ?",
                    arrayOf(LibrarySourceId.DEVICE),
                )
            }
        }
        return changed
    }

    fun setFavorite(trackId: Long, favorite: Boolean) {
        val db = writableDatabase
        db.transaction {
            if (favorite) {
                db.execSQL(
                    "UPDATE $TRACKS_TABLE SET $TRACK_IS_FAVORITE = 1, $TRACK_FAVORITE_POSITION = " +
                        "(SELECT COALESCE(MAX($TRACK_FAVORITE_POSITION), -1) + 1 FROM $TRACKS_TABLE WHERE $TRACK_IS_FAVORITE = 1) " +
                        "WHERE $TRACK_ID = ? AND $TRACK_IS_FAVORITE = 0", arrayOf(trackId),
                )
            } else {
                db.execSQL("UPDATE $TRACKS_TABLE SET $TRACK_IS_FAVORITE = 0, $TRACK_FAVORITE_POSITION = NULL WHERE $TRACK_ID = ?", arrayOf(trackId))
            }
        }
    }

    fun saveTrackOrder(playlistId: Long?, requested: List<Long>) {
        val db = writableDatabase
        db.transaction {
            val current = if (playlistId != null) readPlaylistTrackIds(db, playlistId) else {
                db.rawQuery("SELECT $TRACK_ID FROM $TRACKS_TABLE WHERE $TRACK_IS_FAVORITE = 1 ORDER BY $TRACK_FAVORITE_POSITION, $TRACK_ID", null).use { cursor ->
                    buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
                }
            }
            mergeLibraryOrder(current, requested).forEachIndexed { index, id ->
                if (playlistId == null) {
                    db.execSQL("UPDATE $TRACKS_TABLE SET $TRACK_FAVORITE_POSITION = ? WHERE $TRACK_ID = ?", arrayOf<Any>(index, id))
                } else {
                    db.execSQL("UPDATE $PLAYLIST_ITEMS_TABLE SET $PLAYLIST_ITEM_POSITION = ? WHERE $PLAYLIST_ITEM_PLAYLIST_ID = ? AND $PLAYLIST_ITEM_TRACK_ID = ?", arrayOf<Any>(index, playlistId, id))
                }
            }
            if (playlistId != null) touchPlaylist(db, playlistId)
        }
    }

    fun recordPlayback(trackId: Long, playedAtMs: Long): TrackPlaybackHistory? =
        writableDatabase.transaction {
            execSQL(
                """
                UPDATE $TRACKS_TABLE
                   SET $TRACK_PLAY_COUNT = $TRACK_PLAY_COUNT + 1,
                       $TRACK_LAST_PLAYED_AT_MS = ?
                 WHERE $TRACK_ID = ?
                """.trimIndent(),
                arrayOf(playedAtMs, trackId),
            )
            query(
                TRACKS_TABLE,
                arrayOf(TRACK_PLAY_COUNT, TRACK_LAST_PLAYED_AT_MS),
                "$TRACK_ID = ?",
                arrayOf(trackId.toString()),
                null,
                null,
                null,
            ).use { cursor ->
                if (!cursor.moveToFirst()) {
                    null
                } else {
                    TrackPlaybackHistory(
                        playCount = cursor.getInt(0),
                        lastPlayedAtMs = cursor.getLong(1),
                    )
                }
            }
        }

    /** #151: plays counted across the library. Rows with plays survive scans, so the total only grows. */
    fun totalPlayCount(): Long =
        readableDatabase.rawQuery("SELECT COALESCE(SUM($TRACK_PLAY_COUNT), 0) FROM $TRACKS_TABLE", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else 0
        }

    fun readPlaylists(): List<LibraryPlaylist> {
        val database = readableDatabase
        val playlists = database.query(
            PLAYLISTS_TABLE,
            arrayOf(PLAYLIST_ID, PLAYLIST_NAME, PLAYLIST_CREATED_AT_MS, PLAYLIST_UPDATED_AT_MS),
            null,
            null,
            null,
            null,
            "$PLAYLIST_NAME COLLATE NOCASE ASC, $PLAYLIST_ID ASC",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        LibraryPlaylist(
                            id = cursor.getLong(cursor.getColumnIndexOrThrow(PLAYLIST_ID)),
                            name = cursor.getString(cursor.getColumnIndexOrThrow(PLAYLIST_NAME)),
                            trackIds = emptyList(),
                            createdAtMs = cursor.getLong(
                                cursor.getColumnIndexOrThrow(PLAYLIST_CREATED_AT_MS),
                            ),
                            updatedAtMs = cursor.getLong(
                                cursor.getColumnIndexOrThrow(PLAYLIST_UPDATED_AT_MS),
                            ),
                        ),
                    )
                }
            }
        }
        if (playlists.isEmpty()) return playlists

        val trackIdsByPlaylist = database.query(
            PLAYLIST_ITEMS_TABLE,
            arrayOf(PLAYLIST_ITEM_PLAYLIST_ID, PLAYLIST_ITEM_TRACK_ID),
            null,
            null,
            null,
            null,
            "$PLAYLIST_ITEM_PLAYLIST_ID ASC, $PLAYLIST_ITEM_POSITION ASC, " +
                "$PLAYLIST_ITEM_ADDED_AT_MS ASC, $PLAYLIST_ITEM_TRACK_ID ASC",
        ).use { cursor ->
            buildMap<Long, MutableList<Long>> {
                while (cursor.moveToNext()) {
                    getOrPut(cursor.getLong(0), ::mutableListOf).add(cursor.getLong(1))
                }
            }
        }
        return playlists.map { playlist ->
            playlist.copy(trackIds = trackIdsByPlaylist[playlist.id].orEmpty())
        }
    }

    fun createPlaylist(name: String): Long? {
        val normalized = name.trim().takeIf(String::isNotEmpty) ?: return null
        val now = System.currentTimeMillis()
        return writableDatabase.insertWithOnConflict(
            PLAYLISTS_TABLE,
            null,
            ContentValues().apply {
                put(PLAYLIST_NAME, normalized)
                put(PLAYLIST_CREATED_AT_MS, now)
                put(PLAYLIST_UPDATED_AT_MS, now)
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        ).takeIf { it >= 0 }
    }

    fun renamePlaylist(playlistId: Long, name: String) {
        val normalized = name.trim().takeIf(String::isNotEmpty) ?: return
        writableDatabase.updateWithOnConflict(
            PLAYLISTS_TABLE,
            ContentValues().apply {
                put(PLAYLIST_NAME, normalized)
                put(PLAYLIST_UPDATED_AT_MS, System.currentTimeMillis())
            },
            "$PLAYLIST_ID = ?",
            arrayOf(playlistId.toString()),
            SQLiteDatabase.CONFLICT_IGNORE,
        )
    }

    fun deletePlaylist(playlistId: Long) {
        writableDatabase.delete(PLAYLISTS_TABLE, "$PLAYLIST_ID = ?", arrayOf(playlistId.toString()))
    }

    fun addTrackToPlaylist(playlistId: Long, trackId: Long) {
        val database = writableDatabase
        database.transaction {
            val nextPosition = database.rawQuery(
                "SELECT COALESCE(MAX($PLAYLIST_ITEM_POSITION), -1) + 1 FROM $PLAYLIST_ITEMS_TABLE WHERE $PLAYLIST_ITEM_PLAYLIST_ID = ?",
                arrayOf(playlistId.toString()),
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
            val inserted = database.insertWithOnConflict(
                PLAYLIST_ITEMS_TABLE,
                null,
                ContentValues().apply {
                    put(PLAYLIST_ITEM_PLAYLIST_ID, playlistId)
                    put(PLAYLIST_ITEM_TRACK_ID, trackId)
                    put(PLAYLIST_ITEM_POSITION, nextPosition)
                    put(PLAYLIST_ITEM_ADDED_AT_MS, System.currentTimeMillis())
                },
                SQLiteDatabase.CONFLICT_IGNORE,
            )
            if (inserted >= 0) touchPlaylist(database, playlistId)
        }
    }

    fun removeTrackFromPlaylist(playlistId: Long, trackId: Long) {
        val database = writableDatabase
        database.transaction {
            database.delete(
                PLAYLIST_ITEMS_TABLE,
                "$PLAYLIST_ITEM_PLAYLIST_ID = ? AND $PLAYLIST_ITEM_TRACK_ID = ?",
                arrayOf(playlistId.toString(), trackId.toString()),
            )
            normalizePlaylistPositions(database, playlistId)
            touchPlaylist(database, playlistId)
        }
    }

    fun movePlaylistTrack(playlistId: Long, fromIndex: Int, toIndex: Int) {
        val database = writableDatabase
        database.transaction {
            val trackIds = readPlaylistTrackIds(database, playlistId).toMutableList()
            if (fromIndex !in trackIds.indices || toIndex !in trackIds.indices || fromIndex == toIndex) {
                return@transaction
            }
            val moved = trackIds.removeAt(fromIndex)
            trackIds.add(toIndex, moved)
            trackIds.forEachIndexed { index, trackId ->
                database.update(
                    PLAYLIST_ITEMS_TABLE,
                    ContentValues().apply { put(PLAYLIST_ITEM_POSITION, index) },
                    "$PLAYLIST_ITEM_PLAYLIST_ID = ? AND $PLAYLIST_ITEM_TRACK_ID = ?",
                    arrayOf(playlistId.toString(), trackId.toString()),
                )
            }
            touchPlaylist(database, playlistId)
        }
    }

    /**
     * Marks the scans an earlier process left SCANNING as interrupted, once for this store. The
     * application keeps one store for the process (#165), so a scan that a catalog started in this
     * process is never marked. A call made while the first one runs waits for it to finish.
     */
    fun reconcileInterruptedScans() {
        if (interruptedScansReconciled) return
        synchronized(reconcileLock) {
            if (interruptedScansReconciled) return
            writableDatabase.update(
                SOURCES_TABLE,
                ContentValues().apply { put(SOURCE_SCAN_STATE, LibraryScanState.INTERRUPTED.name) },
                "$SOURCE_SCAN_STATE = ?",
                arrayOf(LibraryScanState.SCANNING.name),
            )
            interruptedScansReconciled = true
        }
    }

    fun preparePausedSourcesForResume() {
        writableDatabase.update(
            SOURCES_TABLE,
            ContentValues().apply { put(SOURCE_SCAN_STATE, LibraryScanState.IDLE.name) },
            "$SOURCE_SCAN_STATE = ?",
            arrayOf(LibraryScanState.PAUSED.name),
        )
    }

    fun beginSourceScan(sourceId: String): SourceScanSession {
        val database = writableDatabase
        database.beginTransaction()
        return try {
            val previousEpoch = database.query(
                SOURCES_TABLE,
                arrayOf(SOURCE_SCAN_EPOCH),
                "$SOURCE_ID = ?",
                arrayOf(sourceId),
                null,
                null,
                null,
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
            val nextEpoch = previousEpoch + 1
            database.update(
                SOURCES_TABLE,
                ContentValues().apply {
                    put(SOURCE_SCAN_STATE, LibraryScanState.SCANNING.name)
                    put(SOURCE_SCAN_EPOCH, nextEpoch)
                },
                "$SOURCE_ID = ?",
                arrayOf(sourceId),
            )
            database.setTransactionSuccessful()
            SourceScanSession(sourceId = sourceId, epoch = nextEpoch)
        } finally {
            database.endTransaction()
        }
    }

    /** Marks an unchanged record as present without rewriting its metadata or artwork revision. */
    fun markSeenIfFingerprintMatches(session: SourceScanSession, remoteId: String, fingerprint: String): Boolean {
        val matches = readableDatabase.query(
            TRACKS_TABLE,
            arrayOf(TRACK_FINGERPRINT),
            "$TRACK_SOURCE_ID = ? AND $TRACK_REMOTE_ID = ?",
            arrayOf(session.sourceId, remoteId),
            null,
            null,
            null,
        ).use { cursor -> cursor.moveToFirst() && cursor.getString(0) == fingerprint }
        if (matches) {
            writableDatabase.update(
                TRACKS_TABLE,
                ContentValues().apply { put(TRACK_SEEN_EPOCH, session.epoch) },
                "$TRACK_SOURCE_ID = ? AND $TRACK_REMOTE_ID = ?",
                arrayOf(session.sourceId, remoteId),
            )
        }
        return matches
    }

    /**
     * Starts a device scan that keeps catalog IDs on files rather than on MediaStore `_ID`s.
     * [listedFiles] is what MediaStore lists at the start, and [volumesWithStableIds] come from
     * [mediaStoreVolumesWithStableIds]; see [MediaStoreIdentityIndex].
     */
    fun beginMediaStoreScan(
        listedFiles: Collection<ListedMediaStoreFile> = emptyList(),
        pathIdentifiesFile: Boolean = true,
        volumesWithStableIds: Set<String> = emptySet(),
    ): MediaStoreScanSession {
        val session = beginSourceScan(LibrarySourceId.DEVICE)
        val deviceLocationKeys = HashSet<String>()
        val identities = readableDatabase.query(
            TRACKS_TABLE,
            arrayOf(
                TRACK_ID,
                TRACK_REMOTE_ID,
                TRACK_CONTENT_URI,
                TRACK_FOLDER_NAME,
                TRACK_FILE_NAME,
                TRACK_SIZE_BYTES,
                TRACK_DURATION_MS,
                TRACK_FINGERPRINT,
                TRACK_LOCATION_KEY,
            ),
            "$TRACK_SOURCE_ID = ?",
            arrayOf(LibrarySourceId.DEVICE),
            null,
            null,
            null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    if (!cursor.isNull(8)) deviceLocationKeys += cursor.getString(8)
                    add(
                        StoredTrackIdentity(
                            trackId = cursor.getLong(0),
                            remoteId = cursor.getString(1),
                            contentUri = cursor.getString(2),
                            folderName = cursor.getString(3),
                            fileName = cursor.getString(4),
                            sizeBytes = cursor.getLong(5),
                            durationMs = cursor.getLong(6),
                            fingerprint = cursor.getString(7),
                        ),
                    )
                }
            }
        }
        return MediaStoreScanSession(
            session,
            MediaStoreIdentityIndex(identities, listedFiles, pathIdentifiesFile, volumesWithStableIds),
            deviceLocationKeys,
        )
    }

    fun markSeenIfUnchanged(scan: MediaStoreScanSession, candidate: LibraryTrackCandidate): Boolean {
        val trackId = scan.identities.unchangedTrackId(candidate) ?: return false
        writableDatabase.update(
            TRACKS_TABLE,
            ContentValues().apply {
                put(TRACK_SEEN_EPOCH, scan.session.epoch)
                // An Android 9 row stored before #359 gets its location here; the key is no cache validator.
                candidate.locationKey?.let { put(TRACK_LOCATION_KEY, it) }
            },
            "$TRACK_ID = ?",
            arrayOf(trackId.toString()),
        )
        return true
    }

    /**
     * Writes a changed or new MediaStore row where [MediaStoreIdentityIndex] places it. Moving a
     * displaced row aside and reusing its `_ID` happen in one transaction, so an interrupted scan
     * leaves either both or neither.
     */
    /**
     * A device scan's file that has no unchanged row (#359). An added folder holds its own files: one
     * that plays a file MediaStore lists keeps it, and the file is not read; [enriched], which reads
     * it, runs only for a write. A device row that may be the file is written as before, even beside
     * the folder's, until [mergeDuplicateLocations] makes them one: skipping it would leave it unseen,
     * and its data on a hidden row. Its key may be missing (an Android 9 row from before #359) or
     * name the file's old place, so the row is looked for as MediaStore's scan does.
     */
    fun writeMediaStoreTrack(
        scan: MediaStoreScanSession,
        candidate: LibraryTrackCandidate,
        owners: Map<String, LocationOwner>,
        enriched: () -> LibraryTrackCandidate,
    ) {
        val key = candidate.locationKey
        val owner = key?.let(owners::get)
        if (
            owner != null && owner.playable && sourceRank(owner.sourceId) <= sourceRank(LibrarySourceId.DEVICE) &&
            key !in scan.deviceLocationKeys && !scan.identities.hasRowFor(candidate)
        ) {
            return
        }
        upsertMediaStoreTrack(scan, enriched(), owners)
    }

    fun upsertMediaStoreTrack(
        scan: MediaStoreScanSession,
        candidate: LibraryTrackCandidate,
        owners: Map<String, LocationOwner> = emptyMap(),
    ) {
        val plan = scan.identities.plan(candidate)
        // #359, #249: a file whose row another source cannot play now, or the whole-storage scan holds,
        // keeps that row, its ID and the user's data, and MediaStore becomes its source.
        val takenOverTrackId = if (plan.targetTrackId == null) {
            candidate.locationKey?.let(owners::get)
                ?.takeIf { !it.playable || sourceRank(it.sourceId) > sourceRank(LibrarySourceId.DEVICE) }
                ?.trackId
        } else {
            null
        }
        val values = candidate.toContentValues(scan.session)
        writableDatabase.transaction {
            plan.displacedTrackId?.let { trackId ->
                val displaced = update(
                    TRACKS_TABLE,
                    ContentValues().apply {
                        put(TRACK_REMOTE_ID, "$DISPLACED_MEDIASTORE_PREFIX$trackId")
                    },
                    "$TRACK_ID = ?",
                    arrayOf(trackId.toString()),
                )
                check(displaced == 1) { "Cannot displace a missing catalog row" }
            }
            val targetTrackId = plan.targetTrackId
            if (targetTrackId == null) {
                values.put(TRACK_SOURCE_ID, scan.session.sourceId)
                if (takenOverTrackId == null) {
                    insertOrThrow(TRACKS_TABLE, null, values)
                } else {
                    val updated = update(TRACKS_TABLE, values, "$TRACK_ID = ?", arrayOf(takenOverTrackId.toString()))
                    check(updated == 1) { "Cannot take over a missing catalog row" }
                }
            } else {
                val updated = update(TRACKS_TABLE, values, "$TRACK_ID = ?", arrayOf(targetTrackId.toString()))
                check(updated == 1) { "Cannot update a missing catalog row" }
            }
        }
    }

    /**
     * Marks this scan's unseen rows seen when MediaStore still lists their `_ID` for them
     * ([listedFiles], see [MediaStoreIdentityIndex.idsStillNamingTheirRows]). MediaStore refills a
     * long cursor by running its query again, so a row added or removed earlier in the order while a
     * scan runs shifts the rest, and the scan skips a row (#136 R14). Only rows MediaStore no longer
     * lists may then be pruned. Displaced rows gave up their `_ID` and stay to the completion; a row
     * kept here with changed metadata is read again by the next scan.
     */
    fun keepTracksStillListed(scan: MediaStoreScanSession, listedFiles: Collection<ListedMediaStoreFile>) {
        val listedRemoteIds = scan.identities.idsStillNamingTheirRows(listedFiles)
        if (listedRemoteIds.isEmpty()) return
        val session = scan.session
        val database = writableDatabase
        database.transaction {
            val skippedTrackIds = query(
                TRACKS_TABLE,
                arrayOf(TRACK_ID, TRACK_REMOTE_ID),
                "$TRACK_SOURCE_ID = ? AND $TRACK_SEEN_EPOCH != ? AND $TRACK_REMOTE_ID NOT GLOB ?",
                arrayOf(session.sourceId, session.epoch.toString(), "$DISPLACED_MEDIASTORE_PREFIX*"),
                null,
                null,
                null,
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        if (cursor.getString(1) in listedRemoteIds) add(cursor.getLong(0))
                    }
                }
            }
            skippedTrackIds.forEach { trackId ->
                update(
                    TRACKS_TABLE,
                    ContentValues().apply { put(TRACK_SEEN_EPOCH, session.epoch) },
                    "$TRACK_ID = ?",
                    arrayOf(trackId.toString()),
                )
            }
        }
    }

    /**
     * Rows moved aside for another file whose own file has not reappeared, and rows with user data
     * whose file a completed scan did not find. Their content URI no longer plays their file, so
     * they stay hidden until a scan reattaches them; only rows without user data are pruned.
     */
    fun readDisplacedTrackIds(): Set<Long> = readableDatabase.query(
        TRACKS_TABLE,
        arrayOf(TRACK_ID),
        "$TRACK_SOURCE_ID = ? AND $TRACK_REMOTE_ID GLOB ?",
        arrayOf(LibrarySourceId.DEVICE, "$DISPLACED_MEDIASTORE_PREFIX*"),
        null,
        null,
        null,
    ).use { cursor ->
        buildSet {
            while (cursor.moveToNext()) add(cursor.getLong(0))
        }
    }

    /**
     * A folder's or the whole-storage scan's file that has no unchanged row (#359, #249). A source
     * takes over the row of one that ranks below it ([sourceRank]), with its ID and the user's data: an
     * added folder takes MediaStore's, so its covers and same-name lyrics are read the folder's way on
     * every Android version. A file that a source of the same or a higher rank plays stays its row and
     * is not read: [candidate], which reads it, runs only for a write. A row whose source cannot play
     * it now is given up to any source. A file the source already has a row for keeps it, even beside
     * another source's, until [mergeDuplicateLocations] makes them one. A null [candidate] result
     * means the storage scan was disabled and leaves the row untouched.
     */
    fun writeSourceTrack(
        session: SourceScanSession,
        remoteId: String,
        locationKey: String?,
        owners: Map<String, LocationOwner>,
        candidate: () -> LibraryTrackCandidate?,
    ) {
        val owner = locationKey?.let(owners::get)
        if (owner != null && !hasTrack(session.sourceId, remoteId)) {
            if (sourceRank(session.sourceId) < sourceRank(owner.sourceId) || !owner.playable) {
                candidate()?.let { upsertTrack(session, it, takeOverTrackId = owner.trackId) }
            }
            return
        }
        candidate()?.let { upsertTrack(session, it) }
    }

    private fun hasTrack(sourceId: String, remoteId: String): Boolean = readableDatabase.query(
        TRACKS_TABLE,
        arrayOf(TRACK_ID),
        "$TRACK_SOURCE_ID = ? AND $TRACK_REMOTE_ID = ?",
        arrayOf(sourceId, remoteId),
        null,
        null,
        null,
    ).use { cursor -> cursor.moveToFirst() }

    /**
     * #359: the rows of other sources that hold a file's location. Hidden missing files are left
     * out. A storage exclusion was verified to exist when it was hidden and can transfer its ID
     * to the explicitly added source at that location (#409). [isPlayable] says whether a
     * row's source can play it now; where two rows still hold one location, a playable one is named.
     */
    fun readLocationOwners(
        scanningSourceId: String,
        isPlayable: (sourceId: String, contentUri: String) -> Boolean,
    ): Map<String, LocationOwner> = readableDatabase.query(
        TRACKS_TABLE,
        arrayOf(
            TRACK_ID, TRACK_SOURCE_ID, TRACK_CONTENT_URI, TRACK_LOCATION_KEY, TRACK_REMOTE_ID,
            TRACK_SIZE_BYTES, TRACK_DATE_MODIFIED_SECONDS,
        ),
        "$TRACK_LOCATION_KEY IS NOT NULL AND $TRACK_SOURCE_ID != ? AND " +
            "($NOT_HIDDEN OR $TRACK_REMOTE_ID GLOB '$STORAGE_EXCLUDED_PREFIX*')",
        arrayOf(scanningSourceId),
        null,
        null,
        null,
    ).use { cursor ->
        buildMap {
            while (cursor.moveToNext()) {
                val sourceId = cursor.getString(1)
                val excluded = cursor.getString(4).startsWith(STORAGE_EXCLUDED_PREFIX)
                val contentUri = cursor.getString(2)
                if (excluded) {
                    val file = Uri.parse(contentUri).path?.let(::File) ?: continue
                    if (!file.isFile || file.length() != cursor.getLong(5) ||
                        file.lastModified() / 1_000 != cursor.getLong(6)) continue
                }
                val owner = LocationOwner(cursor.getLong(0), sourceId, !excluded && isPlayable(sourceId, contentUri))
                val key = cursor.getString(3)
                if (get(key)?.playable != true) put(key, owner)
            }
        }
    }

    /**
     * Writes a source's file. A file the source has no row for may take over [takeOverTrackId], a row
     * of another source with the same location (#359): it keeps its ID and the user's data, and this
     * source becomes its source.
     */
    fun upsertTrack(session: SourceScanSession, candidate: LibraryTrackCandidate, takeOverTrackId: Long? = null) {
        val existing = readableDatabase.query(
            TRACKS_TABLE,
            arrayOf(TRACK_ID),
            "$TRACK_SOURCE_ID = ? AND $TRACK_REMOTE_ID = ?",
            arrayOf(session.sourceId, candidate.remoteId),
            null,
            null,
            null,
        ).use { cursor -> cursor.moveToFirst() }
        val values = candidate.toContentValues(session)
        if (existing) {
            writableDatabase.update(
                TRACKS_TABLE,
                values,
                "$TRACK_SOURCE_ID = ? AND $TRACK_REMOTE_ID = ?",
                arrayOf(session.sourceId, candidate.remoteId),
            )
        } else if (takeOverTrackId != null) {
            values.put(TRACK_SOURCE_ID, session.sourceId)
            val updated = writableDatabase.update(TRACKS_TABLE, values, "$TRACK_ID = ?", arrayOf(takeOverTrackId.toString()))
            check(updated == 1) { "Cannot take over a missing catalog row" }
        } else {
            values.put(TRACK_SOURCE_ID, session.sourceId)
            session.insertedTrackIds += writableDatabase.insertOrThrow(TRACKS_TABLE, null, values)
        }
    }

    /**
     * #359: rows of different sources that play the same file now become one, as catalogs before
     * #359 stored the songs of an added folder that MediaStore lists as well. The row of the first
     * source keeps its ID, in the order of [sourceRank] (folders, the device library, the
     * whole-storage scan; [writeSourceTrack]) and older folders before newer ones;
     * the others' favorites, plays and playlist places fold into it ([foldUserState]) and they go,
     * which [mergeFollower] passes on to the saved queue, listening history and imported lyrics.
     * Rows their source cannot play now stay as they are. Returns how many rows went.
     */
    fun mergeDuplicateLocations(isPlayable: (sourceId: String, contentUri: String) -> Boolean): Int = withTrackMerges { merges ->
        val precedence = rawQuery(
            "SELECT $SOURCE_ID FROM $SOURCES_TABLE ORDER BY CASE $SOURCE_ID WHEN ? THEN 1 WHEN ? THEN 2 ELSE 0 END, rowid",
            arrayOf(LibrarySourceId.DEVICE, LibrarySourceId.STORAGE),
        ).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), size) }
        }
        val rows = query(
            TRACKS_TABLE,
            arrayOf(TRACK_ID, TRACK_SOURCE_ID, TRACK_CONTENT_URI, TRACK_LOCATION_KEY),
            "$TRACK_LOCATION_KEY IN (SELECT $TRACK_LOCATION_KEY FROM $TRACKS_TABLE " +
                "WHERE $TRACK_LOCATION_KEY IS NOT NULL AND $NOT_HIDDEN GROUP BY $TRACK_LOCATION_KEY " +
                "HAVING COUNT(DISTINCT $TRACK_SOURCE_ID) > 1) AND $NOT_HIDDEN",
            null,
            null,
            null,
            null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val sourceId = cursor.getString(1)
                    if (isPlayable(sourceId, cursor.getString(2))) add(Triple(cursor.getLong(0), sourceId, cursor.getString(3)))
                }
            }
        }
        var merged = 0
        rows.groupBy { it.third }.values.forEach { group ->
            val (survivorId, survivorSource) = group.minWith(
                compareBy<Triple<Long, String, String>> { precedence[it.second] ?: Int.MAX_VALUE }.thenBy { it.first },
            )
            group.filter { it.second != survivorSource }.forEach { (duplicateId) ->
                merges.merge(from = duplicateId, into = survivorId)
                foldUserState(this, into = readTrackState(this, survivorId), from = readTrackState(this, duplicateId))
                check(delete(TRACKS_TABLE, "$TRACK_ID = ?", arrayOf(duplicateId.toString())) == 1)
                merged++
            }
        }
        merged
    }

    /**
     * Publishes unseen-row removal and the completed generation/state as one transaction. A
     * paused or failed scan never prunes rows that were not reached by that iteration.
     */
    fun completeSourceScan(session: SourceScanSession, generation: String? = null) {
        completeSourceScan(
            session = session,
            generation = generation,
            prunableMediaStoreVolumes = null,
        )
    }

    /**
     * Completes a device scan without treating an unmounted volume as an empty one. Tracks on
     * volumes absent from this scan retain their catalog rows and user-owned metadata.
     */
    fun completeMediaStoreScan(
        session: SourceScanSession,
        generation: String?,
        scannedVolumeNames: Collection<String>,
    ) {
        require(session.sourceId == LibrarySourceId.DEVICE)
        require(scannedVolumeNames.isNotEmpty())
        completeSourceScan(
            session = session,
            generation = generation,
            prunableMediaStoreVolumes = mediaStorePrunableVolumeNames(scannedVolumeNames),
        )
    }

    /**
     * #249: completes the whole-storage scan like a folder's, but only on the volumes it walked
     * ([scannedVolumeIds]): the rows of a card or USB drive that is not mounted stay, hidden, until
     * it is back.
     */
    fun completeStorageScan(
        session: SourceScanSession,
        scannedVolumeIds: Collection<String>,
        excludedTrackIds: List<Long> = emptyList(),
    ) {
        require(session.sourceId == LibrarySourceId.STORAGE)
        require(scannedVolumeIds.isNotEmpty())
        completeSourceScan(
            session = session,
            generation = null,
            prunableMediaStoreVolumes = null,
            prunableStorageVolumes = scannedVolumeIds.toSet(),
            excludedTrackIds = excludedTrackIds,
        )
    }

    /** Only already indexed files can keep a row in a whole-storage exclusion. */
    fun readStorageExclusionIds(session: SourceScanSession, volumes: List<StorageVolumeRoot>): List<Long> {
        val rootsById = volumes.associate { it.id to it.root }
        return readableDatabase.query(
            TRACKS_TABLE,
            arrayOf(TRACK_ID, TRACK_LOCATION_KEY, TRACK_CONTENT_URI),
            "$TRACK_SOURCE_ID = ? AND $TRACK_SEEN_EPOCH != ? AND $TRACK_LOCATION_KEY IS NOT NULL",
            arrayOf(session.sourceId, session.epoch.toString()),
            null, null, null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val root = rootsById[cursor.getString(1).substringBefore(':')] ?: continue
                    val path = Uri.parse(cursor.getString(2)).path ?: continue
                    if (File(path).isRetainedStorageExclusion(root)) add(cursor.getLong(0))
                }
            }
        }
    }

    private fun completeSourceScan(
        session: SourceScanSession,
        generation: String?,
        prunableMediaStoreVolumes: Set<String>?,
        prunableStorageVolumes: Set<String>? = null,
        excludedTrackIds: List<Long> = emptyList(),
    ) {
        withTrackMerges { merges ->
            val database = this
            for (ids in excludedTrackIds.chunked(SQL_ARGUMENT_CHUNK)) {
                val placeholders = ids.joinToString(",") { "?" }
                database.execSQL(
                    "UPDATE $TRACKS_TABLE SET $TRACK_REMOTE_ID = '$STORAGE_EXCLUDED_PREFIX' || $TRACK_ID, " +
                        "$TRACK_SEEN_EPOCH = ? WHERE $TRACK_SOURCE_ID = ? AND $TRACK_ID IN ($placeholders)",
                    (listOf(session.epoch.toString(), session.sourceId) + ids.map(Long::toString)).toTypedArray(),
                )
            }
            val prunePatterns = prunableMediaStoreVolumes?.map { volumeName -> "content://media/$volumeName/*" }
                ?: prunableStorageVolumes?.map { volumeId -> "$volumeId:*" }
            val prunedColumn = if (prunableMediaStoreVolumes != null) TRACK_CONTENT_URI else TRACK_LOCATION_KEY
            val pruneSelection = buildString {
                append("$TRACK_SOURCE_ID = ? AND $TRACK_SEEN_EPOCH != ?")
                if (prunePatterns != null) {
                    append(" AND (")
                    append(
                        prunePatterns.joinToString(separator = " OR ") {
                            "$prunedColumn GLOB ?"
                        },
                    )
                    append(")")
                }
            }
            val pruneArguments = buildList {
                add(session.sourceId)
                add(session.epoch.toString())
                if (prunePatterns != null) addAll(prunePatterns)
            }.toTypedArray()
            if (prunableMediaStoreVolumes != null) {
                // A cleared or half-rebuilt MediaStore lists nothing yet for files it still holds,
                // and a completed scan cannot tell. Rows with favorites, plays or playlist places are
                // therefore hidden like displaced rows instead of deleted, and their file reattaches
                // them by folder, name and size when it is listed again (#143 Q2).
                database.execSQL(
                    "UPDATE $TRACKS_TABLE SET $TRACK_REMOTE_ID = '$DISPLACED_MEDIASTORE_PREFIX' || $TRACK_ID " +
                        "WHERE $pruneSelection AND $TRACK_REMOTE_ID NOT GLOB '$DISPLACED_MEDIASTORE_PREFIX*' " +
                        "AND $HOLDS_USER_STATE",
                    pruneArguments,
                )
            }
            val keepsUserState = prunableMediaStoreVolumes != null || session.sourceId != LibrarySourceId.DEVICE
            if (prunableMediaStoreVolumes == null && session.sourceId != LibrarySourceId.DEVICE) {
                // A file renamed or moved inside an added folder comes back under a new document
                // ID, so a scan wrote it as a new row. Its old row, with the user's data, takes that
                // file over; rows still unmatched are hidden until their file is listed again, like
                // MediaStore's (#164).
                reattachFolderTracks(database, session, pruneSelection, pruneArguments, merges)
                database.execSQL(
                    "UPDATE $TRACKS_TABLE SET $TRACK_REMOTE_ID = '$HIDDEN_FOLDER_PREFIX' || $TRACK_ID " +
                        "WHERE $pruneSelection AND $TRACK_REMOTE_ID NOT GLOB '$HIDDEN_FOLDER_PREFIX*' " +
                        "AND $HOLDS_USER_STATE",
                    pruneArguments,
                )
            }
            database.delete(
                TRACKS_TABLE,
                if (keepsUserState) "$pruneSelection AND NOT $HOLDS_USER_STATE" else pruneSelection,
                pruneArguments,
            )
            check(updateCompletedSource(database, session.sourceId, generation) == 1) {
                "Cannot complete a scan for a missing source"
            }
        }
    }

    /**
     * Pairs this folder's rows that hold user data but were not listed by this scan with listed rows
     * new since (see [planFolderReattachments]). The old row keeps its catalog ID, so favorites,
     * plays and playlist places stay; it takes the listed file's columns and any data the listed row
     * gathered, and the listed row goes. Runs inside the completing transaction.
     */
    private fun reattachFolderTracks(
        database: SQLiteDatabase,
        session: SourceScanSession,
        missingSelection: String,
        missingArguments: Array<String>,
        merges: TrackMerges,
    ) {
        fun identities(selection: String, arguments: Array<String>): List<FolderTrackIdentity> = database.query(
            TRACKS_TABLE,
            arrayOf(
                TRACK_ID, TRACK_FILE_NAME, TRACK_SIZE_BYTES, TRACK_DATE_MODIFIED_SECONDS,
                "CASE WHEN $HOLDS_USER_STATE THEN 1 ELSE 0 END", TRACK_SEEN_EPOCH, TRACK_ARTWORK_REVISION,
                "CASE WHEN $TRACK_REMOTE_ID GLOB '$HIDDEN_FOLDER_PREFIX*' THEN 1 ELSE 0 END",
            ),
            "($selection) AND $TRACK_REMOTE_ID NOT GLOB ?",
            arguments + "$STORAGE_EXCLUDED_PREFIX*",
            null,
            null,
            null,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        FolderTrackIdentity(
                            trackId = cursor.getLong(0),
                            fileName = cursor.getString(1),
                            sizeBytes = cursor.getLong(2),
                            modifiedSeconds = cursor.getLong(3),
                            holdsUserState = cursor.getInt(4) != 0,
                            seenEpoch = cursor.getLong(5),
                            // A scan writes the artwork revision with every row it inserts or updates.
                            writtenEpoch = cursor.getLong(6),
                            hidden = cursor.getInt(7) != 0,
                            insertedThisScan = cursor.getLong(0) in session.insertedTrackIds,
                        ),
                    )
                }
            }
        }
        // For a whole-storage scan, an unmounted volume supplies no evidence of a missing file.
        val missing = identities(missingSelection, missingArguments)
        if (missing.none(FolderTrackIdentity::holdsUserState)) return
        val listed = identities("$TRACK_SOURCE_ID = ? AND $TRACK_SEEN_EPOCH = ?", arrayOf(session.sourceId, session.epoch.toString()))
        for ((oldTrackId, listedTrackId) in planFolderReattachments(missing, listed, session.epoch)) {
            takeOverListedRow(database, oldTrackId, listedTrackId, merges)
        }
    }

    /**
     * [oldTrackId] keeps its catalog ID, so its favorite, plays and playlist places stay, and takes
     * over [listedTrackId]'s file: the listed row's scanned columns and any data it gathered, since a
     * listed row can play before it is paired. The listed row goes.
     */
    private fun takeOverListedRow(
        database: SQLiteDatabase,
        oldTrackId: Long,
        listedTrackId: Long,
        merges: TrackMerges,
    ) {
        merges.merge(from = listedTrackId, into = oldTrackId)
        val remoteId = database.query(
            TRACKS_TABLE, arrayOf(TRACK_REMOTE_ID), "$TRACK_ID = ?", arrayOf(listedTrackId.toString()),
            null, null, null,
        ).use { cursor -> check(cursor.moveToFirst()) { "A listed row disappeared" }; cursor.getString(0) }
        val copied = scannedTrackColumns.filter { it != TRACK_REMOTE_ID }.joinToString(", ")
        // Copy, delete, then take the remote ID: UNIQUE(source, remote ID) forbids two rows with it.
        database.execSQL(
            "UPDATE $TRACKS_TABLE SET ($copied) = (SELECT $copied FROM $TRACKS_TABLE WHERE $TRACK_ID = ?) " +
                "WHERE $TRACK_ID = ?",
            arrayOf(listedTrackId, oldTrackId),
        )
        foldUserState(database, into = readTrackState(database, oldTrackId), from = readTrackState(database, listedTrackId))
        check(database.delete(TRACKS_TABLE, "$TRACK_ID = ?", arrayOf(listedTrackId.toString())) == 1)
        database.update(
            TRACKS_TABLE,
            ContentValues().apply { put(TRACK_REMOTE_ID, remoteId) },
            "$TRACK_ID = ?",
            arrayOf(oldTrackId.toString()),
        )
    }

    /**
     * The merges of one transaction, reported to [mergeFollower]: it prepares as the rows merge,
     * cleans up after the commit, and undoes its preparation on a rollback.
     */
    private inner class TrackMerges {
        private val merged = ArrayList<Pair<Long, Long>>()

        fun merge(from: Long, into: Long) {
            // A follower may fail after preparing some files. Include this pair in rollback.
            merged += from to into
            mergeFollower.prepareMerge(from, into)
        }

        fun prepareCommit() {
            if (merged.isNotEmpty()) mergeFollower.prepareCommit(merged)
        }

        fun committed() {
            if (merged.isNotEmpty()) mergeFollower.mergesCommitted(merged)
        }

        fun rolledBack() = merged.asReversed().forEach { (from, into) -> mergeFollower.mergeRolledBack(from, into) }
    }

    private inline fun <T> withTrackMerges(transaction: SQLiteDatabase.(TrackMerges) -> T): T {
        val merges = TrackMerges()
        val result = try {
            writableDatabase.transaction {
                transaction(merges).also { merges.prepareCommit() }
            }
        } catch (failure: Throwable) {
            try {
                merges.rolledBack()
            } catch (cleanupFailure: Exception) {
                failure.addSuppressed(cleanupFailure)
            }
            throw failure
        }
        merges.committed()
        return result
    }

    /**
     * Every row's ID, hidden and displaced rows included (#169). The largest assigned ID is read
     * first: a row inserted after it has a larger ID, so the lyrics clean-up never takes its import.
     */
    fun readTrackIdsForSweep(): CatalogTrackIds {
        val database = readableDatabase
        val largestAssignedId = database.rawQuery(
            "SELECT seq FROM sqlite_sequence WHERE name = ?",
            arrayOf(TRACKS_TABLE),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
        val trackIds = database.query(TRACKS_TABLE, arrayOf(TRACK_ID), null, null, null, null, null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getLong(0)) }
        }
        return CatalogTrackIds(trackIds, largestAssignedId)
    }

    fun readTrackContentUri(trackId: Long): String? = readableDatabase.query(
        TRACKS_TABLE,
        arrayOf(TRACK_CONTENT_URI),
        "$TRACK_ID = ?",
        arrayOf(trackId.toString()),
        null,
        null,
        null,
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    /** Folder rows whose file a completed scan did not find; they keep user data but cannot play. */
    fun readHiddenFolderTrackIds(): Set<Long> = readableDatabase.query(
        TRACKS_TABLE,
        arrayOf(TRACK_ID),
        "$TRACK_REMOTE_ID GLOB ?",
        arrayOf("$HIDDEN_FOLDER_PREFIX*"),
        null,
        null,
        null,
    ).use { cursor ->
        buildSet {
            while (cursor.moveToNext()) add(cursor.getLong(0))
        }
    }

    /**
     * Hidden rows that wait for the user to say which listed song they belong to, each with the
     * listed rows it could be (#139); see [planUnmatchedRecords].
     */
    fun readUnmatchedRecords(): Map<Long, List<Long>> = readUnmatchedRecords(readableDatabase)

    /**
     * Gives the record [recordTrackId] the listed row [chosenTrackId] the user picked for it: the
     * record keeps its catalog ID and takes over the chosen row ([takeOverListedRow]). False, with
     * nothing changed, when the record no longer waits for a choice or [chosenTrackId] is not one of
     * its songs, as after a scan reattached it.
     */
    fun assignUnmatchedRecord(recordTrackId: Long, chosenTrackId: Long): Boolean = withTrackMerges { merges ->
        val waits = chosenTrackId in readUnmatchedRecords(this)[recordTrackId].orEmpty()
        if (waits) takeOverListedRow(this, recordTrackId, chosenTrackId, merges)
        waits
    }

    /** Deletes the record [recordTrackId] with its favorite, plays and playlist places while it waits for a choice. */
    fun discardUnmatchedRecord(recordTrackId: Long): Boolean = writableDatabase.transaction {
        recordTrackId in readUnmatchedRecords(this) &&
            delete(TRACKS_TABLE, "$TRACK_ID = ?", arrayOf(recordTrackId.toString())) == 1
    }

    private fun readUnmatchedRecords(database: SQLiteDatabase): Map<Long, List<Long>> {
        val hiddenRows = "($TRACK_REMOTE_ID GLOB '$DISPLACED_MEDIASTORE_PREFIX*' OR $TRACK_REMOTE_ID GLOB '$HIDDEN_FOLDER_PREFIX*')"
        val hidden = readRecordIdentities(database, hiddenRows, emptyList())
        if (hidden.isEmpty()) return emptyMap()
        val completedScanEpochs = database.query(
            SOURCES_TABLE,
            arrayOf(SOURCE_ID, SOURCE_SCAN_EPOCH),
            "$SOURCE_SCAN_STATE = ?",
            arrayOf(LibraryScanState.IDLE.name),
            null,
            null,
            null,
        ).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) put(cursor.getString(0), cursor.getLong(1))
            }
        }
        // Only rows that can wait for a choice need their songs, and only rows that share such a
        // row's file name can share its key; without one there is nothing to read (#191 D19).
        val names = hidden.filter { it.canWaitForChoice(completedScanEpochs) }.map(RecordTrackIdentity::fileName).distinct()
        if (names.isEmpty()) return emptyMap()
        val listed = names.chunked(SQL_ARGUMENT_CHUNK).flatMap { chunk ->
            readRecordIdentities(
                database,
                "NOT $hiddenRows AND $TRACK_FILE_NAME IN (${chunk.joinToString(",") { "?" }})",
                chunk,
            )
        }
        return planUnmatchedRecords(hidden, listed, completedScanEpochs)
    }

    private fun readRecordIdentities(
        database: SQLiteDatabase,
        selection: String,
        arguments: List<String>,
    ): List<RecordTrackIdentity> = database.query(
        TRACKS_TABLE,
        arrayOf(
            TRACK_ID, TRACK_SOURCE_ID, TRACK_CONTENT_URI, TRACK_FOLDER_NAME, TRACK_FILE_NAME, TRACK_SIZE_BYTES,
            TRACK_DATE_MODIFIED_SECONDS, TRACK_SEEN_EPOCH, "CASE WHEN $HOLDS_USER_STATE THEN 1 ELSE 0 END",
        ),
        selection,
        arguments.toTypedArray(),
        null,
        null,
        null,
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                add(
                    RecordTrackIdentity(
                        trackId = cursor.getLong(0),
                        sourceId = cursor.getString(1),
                        contentUri = cursor.getString(2),
                        folderName = cursor.getString(3),
                        fileName = cursor.getString(4),
                        sizeBytes = cursor.getLong(5),
                        modifiedSeconds = cursor.getLong(6),
                        seenEpoch = cursor.getLong(7),
                        holdsUserState = cursor.getInt(8) != 0,
                    ),
                )
            }
        }
    }

    fun finishSourceScan(sourceId: String, generation: String? = null) {
        updateCompletedSource(writableDatabase, sourceId, generation)
    }

    private fun updateCompletedSource(
        database: SQLiteDatabase,
        sourceId: String,
        generation: String?,
    ): Int = database.update(
        SOURCES_TABLE,
        ContentValues().apply {
            put(SOURCE_SCAN_STATE, LibraryScanState.IDLE.name)
            put(SOURCE_LAST_SCANNED_AT, System.currentTimeMillis())
            if (generation != null) put(SOURCE_GENERATION, generation)
        },
        "$SOURCE_ID = ?",
        arrayOf(sourceId),
    )

    fun markSourcePaused(sourceId: String) = setSourceState(sourceId, LibraryScanState.PAUSED)

    fun markSourceScanning(sourceId: String) = setSourceState(sourceId, LibraryScanState.SCANNING)

    fun markSourceInterrupted(sourceId: String) = setSourceState(sourceId, LibraryScanState.INTERRUPTED)

    /**
     * A scan stopped at its next row for an edit that waits for the catalog (#191 D17). The source is
     * left IDLE at that scan's epoch, as a paused scan is once resumed, so a #139 choice made by that
     * edit finds the records the completed scans left (#191 A1); the Library then scans it again.
     */
    fun markSourceYieldedToEdit(sourceId: String) = setSourceState(sourceId, LibraryScanState.IDLE)

    fun markSourceFailed(sourceId: String) = setSourceState(sourceId, LibraryScanState.FAILED)

    private fun setSourceState(sourceId: String, state: LibraryScanState) {
        writableDatabase.update(
            SOURCES_TABLE,
            ContentValues().apply { put(SOURCE_SCAN_STATE, state.name) },
            "$SOURCE_ID = ?",
            arrayOf(sourceId),
        )
    }

    private fun findSource(sourceId: String): StoredLibrarySource? = readableDatabase.query(
        SOURCES_TABLE,
        SOURCE_COLUMNS,
        "$SOURCE_ID = ?",
        arrayOf(sourceId),
        null,
        null,
        null,
    ).use { cursor -> if (cursor.moveToFirst()) cursor.toStoredSource(trackCount = 0) else null }

    private fun Cursor.toStoredSource(trackCount: Int? = null): StoredLibrarySource = StoredLibrarySource(
        id = getString(getColumnIndexOrThrow(SOURCE_ID)),
        kind = LibrarySourceKind.valueOf(getString(getColumnIndexOrThrow(SOURCE_KIND))),
        displayName = getString(getColumnIndexOrThrow(SOURCE_DISPLAY_NAME)),
        treeUri = getStringOrNull(SOURCE_TREE_URI),
        scanState = LibraryScanState.valueOf(getString(getColumnIndexOrThrow(SOURCE_SCAN_STATE))),
        generation = getStringOrNull(SOURCE_GENERATION),
        scanEpoch = getLong(getColumnIndexOrThrow(SOURCE_SCAN_EPOCH)),
        trackCount = trackCount ?: getInt(getColumnIndexOrThrow("track_count")),
    )

    /**
     * Adds [from]'s favorite, play count, last play and playlist places to [into], for two rows that
     * turned out to be one file. The caller deletes [from], which removes its own playlist items.
     */
    private fun foldUserState(database: SQLiteDatabase, into: TrackMigrationState, from: TrackMigrationState) {
        val mergedFavorite = into.isFavorite || from.isFavorite
        val mergedFavoritePosition = when {
            !mergedFavorite -> null
            into.isFavorite && from.isFavorite ->
                listOfNotNull(into.favoritePosition, from.favoritePosition).minOrNull()
            into.isFavorite -> into.favoritePosition
            else -> from.favoritePosition
        }
        database.update(
            TRACKS_TABLE,
            ContentValues().apply {
                put(TRACK_IS_FAVORITE, if (mergedFavorite) 1 else 0)
                putNullableLong(TRACK_FAVORITE_POSITION, mergedFavoritePosition)
                put(
                    TRACK_PLAY_COUNT,
                    (into.playCount.toLong() + from.playCount.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()),
                )
                put(TRACK_LAST_PLAYED_AT_MS, maxOf(into.lastPlayedAtMs, from.lastPlayedAtMs))
            },
            "$TRACK_ID = ?",
            arrayOf(into.trackId.toString()),
        )
        database.execSQL(
            """
            INSERT OR IGNORE INTO $PLAYLIST_ITEMS_TABLE (
                $PLAYLIST_ITEM_PLAYLIST_ID,
                $PLAYLIST_ITEM_TRACK_ID,
                $PLAYLIST_ITEM_POSITION,
                $PLAYLIST_ITEM_ADDED_AT_MS
            )
            SELECT $PLAYLIST_ITEM_PLAYLIST_ID, ?, $PLAYLIST_ITEM_POSITION,
                   $PLAYLIST_ITEM_ADDED_AT_MS
              FROM $PLAYLIST_ITEMS_TABLE
             WHERE $PLAYLIST_ITEM_TRACK_ID = ?
            """.trimIndent(),
            arrayOf(into.trackId, from.trackId),
        )
    }

    private fun readTrackState(database: SQLiteDatabase, trackId: Long): TrackMigrationState = database.query(
        TRACKS_TABLE,
        arrayOf(TRACK_ID, TRACK_IS_FAVORITE, TRACK_FAVORITE_POSITION, TRACK_LAST_PLAYED_AT_MS, TRACK_PLAY_COUNT),
        "$TRACK_ID = ?",
        arrayOf(trackId.toString()),
        null,
        null,
        null,
    ).use { cursor ->
        check(cursor.moveToFirst()) { "A paired row disappeared during its scan" }
        TrackMigrationState(
            trackId = cursor.getLong(0),
            isFavorite = cursor.getInt(1) != 0,
            favoritePosition = if (cursor.isNull(2)) null else cursor.getLong(2),
            lastPlayedAtMs = cursor.getLong(3),
            playCount = cursor.getInt(4),
        )
    }

    private fun readTrackMigrationState(
        database: SQLiteDatabase,
        remoteId: String,
        requireSyntheticExternalUri: Boolean,
    ): TrackMigrationState? {
        val selection = buildString {
            append("$TRACK_SOURCE_ID = ? AND $TRACK_REMOTE_ID = ?")
            if (requireSyntheticExternalUri) {
                append(" AND $TRACK_CONTENT_URI GLOB ?")
            }
        }
        val arguments = buildList {
            add(LibrarySourceId.DEVICE)
            add(remoteId)
            if (requireSyntheticExternalUri) add("content://media/external/*")
        }.toTypedArray()
        return database.query(
            TRACKS_TABLE,
            arrayOf(
                TRACK_ID,
                TRACK_IS_FAVORITE,
                TRACK_FAVORITE_POSITION,
                TRACK_LAST_PLAYED_AT_MS,
                TRACK_PLAY_COUNT,
            ),
            selection,
            arguments,
            null,
            null,
            null,
        ).use { cursor ->
            if (!cursor.moveToFirst()) {
                null
            } else {
                TrackMigrationState(
                    trackId = cursor.getLong(0),
                    isFavorite = cursor.getInt(1) != 0,
                    favoritePosition = if (cursor.isNull(2)) null else cursor.getLong(2),
                    lastPlayedAtMs = cursor.getLong(3),
                    playCount = cursor.getInt(4),
                )
            }
        }
    }

    // Tags are normalized here rather than at scan time, so rows stored by earlier versions with
    // MediaStore's placeholder read the same as new ones without a migration or a full rescan.
    private fun Cursor.toAudioTrack(): AudioTrack = AudioTrack(
        id = getLong(getColumnIndexOrThrow(TRACK_ID)),
        contentUri = getString(getColumnIndexOrThrow(TRACK_CONTENT_URI)),
        title = getString(getColumnIndexOrThrow(TRACK_TITLE)),
        artist = normalizedTag(getString(getColumnIndexOrThrow(TRACK_ARTIST))),
        album = normalizedTag(getString(getColumnIndexOrThrow(TRACK_ALBUM))),
        durationMs = getLong(getColumnIndexOrThrow(TRACK_DURATION_MS)),
        albumId = getLongOrNull(TRACK_ALBUM_ID),
        albumArtworkUri = getStringOrNull(TRACK_ALBUM_ARTWORK_URI),
        dateModifiedSeconds = getLong(getColumnIndexOrThrow(TRACK_DATE_MODIFIED_SECONDS)),
        artworkRevision = getLong(getColumnIndexOrThrow(TRACK_ARTWORK_REVISION)),
        albumArtist = normalizedTag(getString(getColumnIndexOrThrow(TRACK_ALBUM_ARTIST))),
        trackNumber = getIntOrNull(TRACK_NUMBER),
        discNumber = getIntOrNull(TRACK_DISC_NUMBER),
        year = getIntOrNull(TRACK_YEAR),
        genre = normalizedTag(getString(getColumnIndexOrThrow(TRACK_GENRE))),
        fileName = getString(getColumnIndexOrThrow(TRACK_FILE_NAME)),
        folderName = getString(getColumnIndexOrThrow(TRACK_FOLDER_NAME)),
        fileSizeBytes = getLong(getColumnIndexOrThrow(TRACK_SIZE_BYTES)),
        mimeType = getString(getColumnIndexOrThrow(TRACK_MIME_TYPE)),
        codec = getString(getColumnIndexOrThrow(TRACK_CODEC)),
        channelCount = getIntOrNull(TRACK_CHANNEL_COUNT),
        bitDepth = getIntOrNull(TRACK_BIT_DEPTH),
        sampleRateHz = getIntOrNull(TRACK_SAMPLE_RATE_HZ),
        bitrate = getIntOrNull(TRACK_BITRATE),
        isFavorite = getInt(getColumnIndexOrThrow(TRACK_IS_FAVORITE)) != 0,
        favoritePosition = getLongOrNull(TRACK_FAVORITE_POSITION),
        lastPlayedAtMs = getLong(getColumnIndexOrThrow(TRACK_LAST_PLAYED_AT_MS)),
        playCount = getInt(getColumnIndexOrThrow(TRACK_PLAY_COUNT)),
        // The version 4 step reads rows before version 5 adds this column.
        locationKey = getColumnIndex(TRACK_LOCATION_KEY).takeIf { it >= 0 && !isNull(it) }?.let(::getString),
    )

    /** Exactly the columns a scan writes, taken from [toContentValues], so a reattach copies all of them. */
    private val scannedTrackColumns: Set<String> by lazy {
        LibraryTrackCandidate(
            remoteId = "", contentUri = "", title = "", artist = "", album = "", durationMs = 0, fingerprint = "",
        ).toContentValues(SourceScanSession(sourceId = "", epoch = 0)).keySet()
    }

    private fun LibraryTrackCandidate.toContentValues(session: SourceScanSession): ContentValues = ContentValues().apply {
        put(TRACK_REMOTE_ID, remoteId)
        put(TRACK_CONTENT_URI, contentUri)
        put(TRACK_TITLE, title)
        put(TRACK_ARTIST, artist)
        put(TRACK_ALBUM, album)
        put(TRACK_DURATION_MS, durationMs)
        putNullableLong(TRACK_ALBUM_ID, albumId)
        putNullableString(TRACK_ALBUM_ARTWORK_URI, albumArtworkUri)
        put(TRACK_DATE_MODIFIED_SECONDS, dateModifiedSeconds)
        put(TRACK_SIZE_BYTES, sizeBytes)
        put(TRACK_MIME_TYPE, mimeType)
        put(TRACK_ALBUM_ARTIST, albumArtist)
        putNullableInt(TRACK_NUMBER, trackNumber)
        putNullableInt(TRACK_DISC_NUMBER, discNumber)
        putNullableInt(TRACK_YEAR, year)
        put(TRACK_GENRE, genre)
        put(TRACK_FILE_NAME, fileName)
        put(TRACK_FOLDER_NAME, folderName)
        put(TRACK_CODEC, codec)
        putNullableInt(TRACK_CHANNEL_COUNT, channelCount)
        putNullableInt(TRACK_BIT_DEPTH, bitDepth)
        putNullableInt(TRACK_SAMPLE_RATE_HZ, sampleRateHz)
        putNullableInt(TRACK_BITRATE, bitrate)
        put(TRACK_FINGERPRINT, fingerprint)
        put(TRACK_ARTWORK_REVISION, session.epoch)
        put(TRACK_SEEN_EPOCH, session.epoch)
        putNullableString(TRACK_LOCATION_KEY, locationKey)
    }

    private fun Cursor.getStringOrNull(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getString(index)
    }

    private fun Cursor.getLongOrNull(column: String): Long? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getLong(index)
    }

    private fun Cursor.getIntOrNull(column: String): Int? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getInt(index)
    }

    private fun ContentValues.putNullableString(key: String, value: String?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun ContentValues.putNullableLong(key: String, value: Long?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun ContentValues.putNullableInt(key: String, value: Int?) {
        if (value == null) putNull(key) else put(key, value)
    }

    private fun readPlaylistTrackIds(playlistId: Long): List<Long> =
        readPlaylistTrackIds(readableDatabase, playlistId)

    private fun readPlaylistTrackIds(database: SQLiteDatabase, playlistId: Long): List<Long> = database.query(
        PLAYLIST_ITEMS_TABLE,
        arrayOf(PLAYLIST_ITEM_TRACK_ID),
        "$PLAYLIST_ITEM_PLAYLIST_ID = ?",
        arrayOf(playlistId.toString()),
        null,
        null,
        "$PLAYLIST_ITEM_POSITION ASC, $PLAYLIST_ITEM_ADDED_AT_MS ASC",
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(cursor.getLong(0))
        }
    }

    private fun normalizePlaylistPositions(database: SQLiteDatabase, playlistId: Long) {
        val ids = database.query(
            PLAYLIST_ITEMS_TABLE,
            arrayOf(PLAYLIST_ITEM_TRACK_ID),
            "$PLAYLIST_ITEM_PLAYLIST_ID = ?",
            arrayOf(playlistId.toString()),
            null,
            null,
            "$PLAYLIST_ITEM_POSITION ASC, $PLAYLIST_ITEM_ADDED_AT_MS ASC",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getLong(0))
            }
        }
        ids.forEachIndexed { index, trackId ->
            database.update(
                PLAYLIST_ITEMS_TABLE,
                ContentValues().apply { put(PLAYLIST_ITEM_POSITION, index) },
                "$PLAYLIST_ITEM_PLAYLIST_ID = ? AND $PLAYLIST_ITEM_TRACK_ID = ?",
                arrayOf(playlistId.toString(), trackId.toString()),
            )
        }
    }

    private fun touchPlaylist(database: SQLiteDatabase, playlistId: Long) {
        database.update(
            PLAYLISTS_TABLE,
            ContentValues().apply { put(PLAYLIST_UPDATED_AT_MS, System.currentTimeMillis()) },
            "$PLAYLIST_ID = ?",
            arrayOf(playlistId.toString()),
        )
    }

    private fun migrateToVersion2(db: SQLiteDatabase) {
        listOf(
            "$TRACK_ALBUM_ARTIST TEXT NOT NULL DEFAULT ''",
            "$TRACK_NUMBER INTEGER",
            "$TRACK_DISC_NUMBER INTEGER",
            "$TRACK_YEAR INTEGER",
            "$TRACK_GENRE TEXT NOT NULL DEFAULT ''",
            "$TRACK_FILE_NAME TEXT NOT NULL DEFAULT ''",
            "$TRACK_FOLDER_NAME TEXT NOT NULL DEFAULT ''",
            "$TRACK_CODEC TEXT NOT NULL DEFAULT ''",
            "$TRACK_CHANNEL_COUNT INTEGER",
            "$TRACK_BIT_DEPTH INTEGER",
            "$TRACK_SAMPLE_RATE_HZ INTEGER",
            "$TRACK_BITRATE INTEGER",
            "$TRACK_IS_FAVORITE INTEGER NOT NULL DEFAULT 0",
            "$TRACK_LAST_PLAYED_AT_MS INTEGER NOT NULL DEFAULT 0",
            "$TRACK_PLAY_COUNT INTEGER NOT NULL DEFAULT 0",
        ).forEach { definition ->
            db.execSQL("ALTER TABLE $TRACKS_TABLE ADD COLUMN $definition")
        }
        db.execSQL("CREATE INDEX index_library_tracks_album ON $TRACKS_TABLE($TRACK_ALBUM)")
        db.execSQL("CREATE INDEX index_library_tracks_artist ON $TRACKS_TABLE($TRACK_ARTIST)")
        db.execSQL("CREATE INDEX index_library_tracks_folder ON $TRACKS_TABLE($TRACK_FOLDER_NAME)")
        db.execSQL("CREATE INDEX index_library_tracks_recent ON $TRACKS_TABLE($TRACK_LAST_PLAYED_AT_MS)")
        createPlaylistTables(db)
    }

    /**
     * v2 added fields that are populated by provider/container metadata reads, but its original
     * migration retained the old fingerprints and MediaStore generation. Existing rows could
     * therefore be treated as unchanged forever. v3 invalidates only those cache validators so
     * the next normal scan refreshes metadata without discarding favorites, history, or playlists.
     */
    private fun invalidateCatalogForMetadataReconciliation(db: SQLiteDatabase) {
        db.execSQL("UPDATE $SOURCES_TABLE SET $SOURCE_GENERATION = NULL")
        db.execSQL("UPDATE $TRACKS_TABLE SET $TRACK_FINGERPRINT = ''")
    }

    private fun createPlaylistTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $PLAYLISTS_TABLE (
                $PLAYLIST_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $PLAYLIST_NAME TEXT NOT NULL COLLATE NOCASE UNIQUE,
                $PLAYLIST_CREATED_AT_MS INTEGER NOT NULL,
                $PLAYLIST_UPDATED_AT_MS INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $PLAYLIST_ITEMS_TABLE (
                $PLAYLIST_ITEM_PLAYLIST_ID INTEGER NOT NULL,
                $PLAYLIST_ITEM_TRACK_ID INTEGER NOT NULL,
                $PLAYLIST_ITEM_POSITION INTEGER NOT NULL,
                $PLAYLIST_ITEM_ADDED_AT_MS INTEGER NOT NULL,
                PRIMARY KEY ($PLAYLIST_ITEM_PLAYLIST_ID, $PLAYLIST_ITEM_TRACK_ID),
                FOREIGN KEY ($PLAYLIST_ITEM_PLAYLIST_ID) REFERENCES $PLAYLISTS_TABLE($PLAYLIST_ID)
                    ON DELETE CASCADE,
                FOREIGN KEY ($PLAYLIST_ITEM_TRACK_ID) REFERENCES $TRACKS_TABLE($TRACK_ID)
                    ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_playlist_items_order ON $PLAYLIST_ITEMS_TABLE($PLAYLIST_ITEM_PLAYLIST_ID, $PLAYLIST_ITEM_POSITION)",
        )
    }

    companion object {
        private const val DATABASE_NAME = "library-catalog.db"
        private const val DATABASE_VERSION = 5
        private const val DEVICE_SOURCE_NAME = "Device music"
        private const val STORAGE_SOURCE_NAME = "All storage"

        private const val SOURCES_TABLE = "library_sources"
        private const val SOURCE_ID = "source_id"
        private const val SOURCE_KIND = "source_kind"
        private const val SOURCE_DISPLAY_NAME = "display_name"
        private const val SOURCE_TREE_URI = "tree_uri"
        private const val SOURCE_SCAN_STATE = "scan_state"
        private const val SOURCE_GENERATION = "generation"
        private const val SOURCE_SCAN_EPOCH = "scan_epoch"
        private const val SOURCE_LAST_SCANNED_AT = "last_scanned_at"

        private const val TRACKS_TABLE = "library_tracks"
        private const val TRACK_ID = "track_id"
        private const val TRACK_SOURCE_ID = "source_id"
        private const val TRACK_REMOTE_ID = "remote_id"
        private const val TRACK_CONTENT_URI = "content_uri"
        private const val TRACK_TITLE = "title"
        private const val TRACK_ARTIST = "artist"
        private const val TRACK_ALBUM = "album"
        private const val TRACK_DURATION_MS = "duration_ms"
        private const val TRACK_ALBUM_ID = "album_id"
        private const val TRACK_ALBUM_ARTWORK_URI = "album_artwork_uri"
        private const val TRACK_DATE_MODIFIED_SECONDS = "date_modified_seconds"
        private const val TRACK_SIZE_BYTES = "size_bytes"
        private const val TRACK_MIME_TYPE = "mime_type"
        private const val TRACK_ALBUM_ARTIST = "album_artist"
        private const val TRACK_NUMBER = "track_number"
        private const val TRACK_DISC_NUMBER = "disc_number"
        private const val TRACK_YEAR = "year"
        private const val TRACK_GENRE = "genre"
        private const val TRACK_FILE_NAME = "file_name"
        private const val TRACK_FOLDER_NAME = "folder_name"
        private const val TRACK_CODEC = "codec"
        private const val TRACK_CHANNEL_COUNT = "channel_count"
        private const val TRACK_BIT_DEPTH = "bit_depth"
        private const val TRACK_SAMPLE_RATE_HZ = "sample_rate_hz"
        private const val TRACK_BITRATE = "bitrate"
        private const val TRACK_IS_FAVORITE = "is_favorite"
        private const val TRACK_FAVORITE_POSITION = "favorite_position"
        private const val TRACK_LAST_PLAYED_AT_MS = "last_played_at_ms"
        private const val TRACK_PLAY_COUNT = "play_count"
        private const val TRACK_FINGERPRINT = "fingerprint"
        private const val TRACK_ARTWORK_REVISION = "artwork_revision"
        private const val TRACK_SEEN_EPOCH = "seen_epoch"
        private const val TRACK_LOCATION_KEY = "location_key"
        private const val LOCATION_INDEX = "index_library_tracks_location"
        private const val UNRESOLVED_LEGACY_MEDIASTORE_PREFIX = "legacy-unresolved:"
        private const val DISPLACED_MEDIASTORE_PREFIX = "mediastore-displaced:"
        private const val HIDDEN_FOLDER_PREFIX = "folder-hidden:"
        private const val STORAGE_EXCLUDED_PREFIX = "${HIDDEN_FOLDER_PREFIX}storage-excluded:"

        /** Below SQLite's oldest limit of 999 arguments per statement. */
        private const val SQL_ARGUMENT_CHUNK = 500

        private const val PLAYLISTS_TABLE = "library_playlists"
        private const val PLAYLIST_ID = "playlist_id"
        private const val PLAYLIST_NAME = "name"
        private const val PLAYLIST_CREATED_AT_MS = "created_at_ms"
        private const val PLAYLIST_UPDATED_AT_MS = "updated_at_ms"

        private const val PLAYLIST_ITEMS_TABLE = "library_playlist_items"
        private const val PLAYLIST_ITEM_PLAYLIST_ID = "playlist_id"
        private const val PLAYLIST_ITEM_TRACK_ID = "track_id"
        private const val PLAYLIST_ITEM_POSITION = "position"
        private const val PLAYLIST_ITEM_ADDED_AT_MS = "added_at_ms"
        /** Favorites, listening history or a playlist place: what a scan must never delete. */
        private const val HOLDS_USER_STATE = "($TRACK_IS_FAVORITE != 0 OR $TRACK_PLAY_COUNT > 0 OR " +
            "$TRACK_LAST_PLAYED_AT_MS > 0 OR $TRACK_ID IN (SELECT $PLAYLIST_ITEM_TRACK_ID FROM $PLAYLIST_ITEMS_TABLE))"

        private val SOURCE_COLUMNS = arrayOf(
            SOURCE_ID,
            SOURCE_KIND,
            SOURCE_DISPLAY_NAME,
            SOURCE_TREE_URI,
            SOURCE_SCAN_STATE,
            SOURCE_GENERATION,
            SOURCE_SCAN_EPOCH,
        )
        private val TRACK_COLUMNS = arrayOf(
            TRACK_ID,
            TRACK_CONTENT_URI,
            TRACK_TITLE,
            TRACK_ARTIST,
            TRACK_ALBUM,
            TRACK_DURATION_MS,
            TRACK_ALBUM_ID,
            TRACK_ALBUM_ARTWORK_URI,
            TRACK_DATE_MODIFIED_SECONDS,
            TRACK_ARTWORK_REVISION,
            TRACK_SIZE_BYTES,
            TRACK_MIME_TYPE,
            TRACK_ALBUM_ARTIST,
            TRACK_NUMBER,
            TRACK_DISC_NUMBER,
            TRACK_YEAR,
            TRACK_GENRE,
            TRACK_FILE_NAME,
            TRACK_FOLDER_NAME,
            TRACK_CODEC,
            TRACK_CHANNEL_COUNT,
            TRACK_BIT_DEPTH,
            TRACK_SAMPLE_RATE_HZ,
            TRACK_BITRATE,
            TRACK_IS_FAVORITE,
            TRACK_FAVORITE_POSITION,
            TRACK_LAST_PLAYED_AT_MS,
            TRACK_PLAY_COUNT,
            TRACK_LOCATION_KEY,
        )

        /** Rows waiting for their own source to find their file again; none of them plays. */
        private const val NOT_HIDDEN = "($TRACK_REMOTE_ID NOT GLOB '$HIDDEN_FOLDER_PREFIX*' AND " +
            "$TRACK_REMOTE_ID NOT GLOB '$DISPLACED_MEDIASTORE_PREFIX*')"

        /**
         * The location of a row stored before #359, from what it holds: a folder row's document ID, or from
         * Android 10 a device row's volume, relative path and file name. Null for hidden rows, whose remote
         * ID no longer names their file, and for an Android 9 device row, whose folder is only its own name.
         */
        internal fun storedLocationKey(
            sourceId: String,
            remoteId: String,
            contentUri: String,
            folderName: String,
            fileName: String,
            sdkInt: Int,
        ): String? {
            if (remoteId.startsWith(HIDDEN_FOLDER_PREFIX) || remoteId.startsWith(DISPLACED_MEDIASTORE_PREFIX)) return null
            if (sourceId != LibrarySourceId.DEVICE) return documentLocationKey(Uri.parse(contentUri).authority, remoteId)
            if (sdkInt < Build.VERSION_CODES.Q) return null
            val volume = mediaStoreVolumeName(contentUri) ?: return null
            return mediaStoreLocationKey(volume, folderName, fileName)
        }
    }
}

internal data class StoredLibrarySource(
    val id: String,
    val kind: LibrarySourceKind,
    val displayName: String,
    val treeUri: String?,
    val scanState: LibraryScanState,
    val generation: String?,
    val scanEpoch: Long,
    val trackCount: Int,
)

/** What a folder row's file looks like to [planFolderReattachments]. */
internal data class FolderTrackIdentity(
    val trackId: Long,
    val fileName: String,
    val sizeBytes: Long,
    /** The document's last-modified time, which a rename or a move within the folder keeps. */
    val modifiedSeconds: Long,
    val holdsUserState: Boolean,
    /** The scan epoch that last listed the row. */
    val seenEpoch: Long,
    /** The scan epoch that last wrote the row: inserted it, or rewrote it for a changed fingerprint. */
    val writtenEpoch: Long,
    /** Hidden by an earlier completed scan that did not list its file. */
    val hidden: Boolean = false,
    val insertedThisScan: Boolean = false,
)

/**
 * Pairs an old folder row (user data, not listed by the completed scan) with a listed row when both
 * hold the same file: first by file name, size and modified time (moved to another folder), then by
 * size and modified time (renamed). Duration alone is no identity: an uncompressed rip's duration
 * follows from its size.
 *
 * The listed row must be new, so a file that sat beside the old one all along keeps its own row:
 * inserted by this scan, or by a paused or failed scan since the old row was last seen. A row
 * rewritten in place also carries a newer written epoch, so one written by this scan counts only
 * when inserted. A hidden row was missed by a completed scan that already paired whatever was new
 * then, so only a row inserted by this scan can take it over.
 *
 * A key shared by more than one row on either side, counting rows with or without user data and
 * rows the first key already paired, pairs nothing: the data stays hidden rather than moving to the
 * wrong file. Returns (old track ID, listed track ID).
 */
internal fun planFolderReattachments(
    missing: List<FolderTrackIdentity>,
    listed: List<FolderTrackIdentity>,
    scanEpoch: Long,
): List<Pair<Long, Long>> {
    fun isNewSince(old: FolderTrackIdentity, new: FolderTrackIdentity) = new.insertedThisScan ||
        (!old.hidden && new.writtenEpoch > old.seenEpoch && new.writtenEpoch < scanEpoch)
    val keys = listOf<(FolderTrackIdentity) -> Any?>(
        { track -> track.fileName.takeIf(String::isNotEmpty)?.let { Triple(it, track.sizeBytes, track.modifiedSeconds) } },
        { track -> track.sizeBytes to track.modifiedSeconds },
    )
    val oldRows = missing.filter { it.sizeBytes > 0 && it.modifiedSeconds > 0 }
    val newRows = listed.filter { it.sizeBytes > 0 && it.modifiedSeconds > 0 }
    val pairs = mutableListOf<Pair<Long, Long>>()
    val pairedOld = HashSet<Long>()
    val pairedNew = HashSet<Long>()
    for (key in keys) {
        val newByKey = newRows.groupBy(key)
        for ((value, olds) in oldRows.groupBy(key)) {
            val old = olds.singleOrNull() ?: continue
            val new = newByKey[value]?.singleOrNull() ?: continue
            if (value == null || !old.holdsUserState || !isNewSince(old, new)) continue
            if (old.trackId in pairedOld || new.trackId in pairedNew) continue
            pairs += old.trackId to new.trackId
            pairedOld += old.trackId
            pairedNew += new.trackId
        }
    }
    return pairs
}

/** What [planUnmatchedRecords] needs to know of a row. */
internal data class RecordTrackIdentity(
    val trackId: Long,
    val sourceId: String,
    val contentUri: String,
    val folderName: String,
    val fileName: String,
    val sizeBytes: Long,
    val modifiedSeconds: Long,
    /** The scan epoch that last listed the row. */
    val seenEpoch: Long,
    val holdsUserState: Boolean,
)

/**
 * The scans a hidden row must have missed before it waits for a choice. A cleared MediaStore lists
 * its files again over a while, and the first scan after it hides rows it reattaches by the next.
 */
internal const val MISSED_SCANS_BEFORE_CHOICE = 2L

/**
 * Pairs each hidden row the user should place (#139) with the listed rows it could be. Scans hide a
 * row that holds user data but whose file they cannot tell apart: a key shared by more than one row
 * pairs nothing, so the data never moves to the wrong file (#136 R9, #164). The user decides here.
 *
 * A hidden row qualifies when it holds user data, the last scan of its source completed, it missed
 * [MISSED_SCANS_BEFORE_CHOICE] scans, and listed rows of its source share its file key while more
 * than one row on one side has that key. A key that one hidden and one listed row share was left
 * unpaired for another reason, and a row with no listed match may still be waiting for its file:
 * both stay with the scans. The key is the one each source's scan pairs files by: volume, folder,
 * file name and size on the device, and file name, size and modified time in an added folder.
 *
 * [completedScanEpochs] holds the scan epoch of each source whose last scan completed.
 */
internal fun planUnmatchedRecords(
    hidden: List<RecordTrackIdentity>,
    listed: List<RecordTrackIdentity>,
    completedScanEpochs: Map<String, Long>,
): Map<Long, List<Long>> {
    val listedByKey = listed.groupBy(RecordTrackIdentity::fileKey)
    val hiddenCountByKey = hidden.groupingBy(RecordTrackIdentity::fileKey).eachCount()
    return hidden.asSequence()
        .filter { row -> row.canWaitForChoice(completedScanEpochs) }
        .mapNotNull { row ->
            val key = row.fileKey()
            val candidates = listedByKey[key].orEmpty()
            val ambiguous = candidates.size > 1 || candidates.size == 1 && hiddenCountByKey.getValue(key) > 1
            if (ambiguous) row.trackId to candidates.map(RecordTrackIdentity::trackId) else null
        }
        .toMap()
}

/** A hidden row with the user's data and a file name, missed by enough completed scans of its source. */
internal fun RecordTrackIdentity.canWaitForChoice(completedScanEpochs: Map<String, Long>): Boolean {
    val scanEpoch = completedScanEpochs[sourceId]
    return holdsUserState && fileName.isNotEmpty() && scanEpoch != null && scanEpoch - seenEpoch >= MISSED_SCANS_BEFORE_CHOICE
}

private fun RecordTrackIdentity.fileKey(): List<Any?> = if (sourceId == LibrarySourceId.DEVICE) {
    listOf(sourceId, mediaStoreVolumeName(contentUri), folderName, fileName, sizeBytes)
} else {
    listOf(sourceId, fileName, sizeBytes, modifiedSeconds)
}

internal data class SourceScanSession(
    val sourceId: String,
    val epoch: Long,
) {
    /** Rows this scan inserted, which [planFolderReattachments] tells apart from rows it rewrote. */
    val insertedTrackIds = HashSet<Long>()
}

internal class MediaStoreScanSession(
    val session: SourceScanSession,
    val identities: MediaStoreIdentityIndex,
    /** The locations the device library had rows for when the scan began (#359). */
    val deviceLocationKeys: Set<String> = emptySet(),
) {
    private val offeredRemoteIds = HashSet<String>()

    /**
     * False when this scan was already offered the candidate's `_ID`: a row added earlier in the
     * cursor's order while the scan runs makes MediaStore offer the next one twice, and
     * [identities] takes each `_ID` once.
     */
    fun firstOffer(candidate: LibraryTrackCandidate): Boolean = offeredRemoteIds.add(candidate.remoteId)
}

private data class TrackMigrationState(
    val trackId: Long,
    val isFavorite: Boolean,
    val favoritePosition: Long?,
    val lastPlayedAtMs: Long,
    val playCount: Int,
)

/** A row of another source that holds a file's location; [playable] while its source can play it now (#359). */
internal data class LocationOwner(val trackId: Long, val sourceId: String, val playable: Boolean)
