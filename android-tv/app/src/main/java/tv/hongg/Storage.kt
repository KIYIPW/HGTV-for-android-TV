package tv.hongg

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString

val Context.settings by preferencesDataStore("preferences")

@Entity data class Entry(@PrimaryKey val name: String, val value: String)
@Entity data class Watch(
    @PrimaryKey val episode: String, val position: Long, val duration: Long,
    val timestamp: Long = System.currentTimeMillis()
)
@Entity data class Favorite(@PrimaryKey val drama: String)
@Entity data class CacheRecord(@PrimaryKey val key: String, val bytes: Long, val lastUsed: Long)
@Entity data class Event(
    @PrimaryKey val trace: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val stage: String, val detail: String
)

@Dao interface Library {
    @Upsert suspend fun put(entry: Entry)
    @Query("SELECT value FROM Entry WHERE name=:name") suspend fun read(name: String): String?
    @Upsert suspend fun save(item: Watch)
    @Query("SELECT * FROM Watch ORDER BY timestamp DESC") fun watches(): Flow<List<Watch>>
    @Query("SELECT position FROM Watch WHERE episode=:key") suspend fun resume(key: String): Long?
    @Upsert suspend fun star(item: Favorite)
    @Delete suspend fun unstar(item: Favorite)
    @Query("SELECT drama FROM Favorite") fun favorites(): Flow<List<String>>
    @Upsert suspend fun index(rows: List<CacheRecord>)
    @Query("DELETE FROM CacheRecord") suspend fun clearIndex()
    @Transaction suspend fun replaceIndex(rows: List<CacheRecord>) {
        clearIndex()
        index(rows)
    }
    @Query("SELECT COALESCE(SUM(bytes),0) FROM CacheRecord") fun cachedBytes(): Flow<Long>
    @Insert suspend fun log(item: Event)
    @Query("DELETE FROM Event WHERE timestamp < :cutoff OR trace NOT IN (SELECT trace FROM Event ORDER BY timestamp DESC LIMIT 200)")
    suspend fun trim(cutoff: Long)
    @Query("SELECT * FROM Event ORDER BY timestamp DESC LIMIT 30") fun events(): Flow<List<Event>>
}
@Database(entities = [Entry::class, Watch::class, Favorite::class, Event::class, CacheRecord::class], version = 1)
abstract class TvDatabase : RoomDatabase() { abstract fun library(): Library }

open class TvApplication : android.app.Application() {
    open val services by lazy { Services(this) }
}

class Services(
    val context: TvApplication,
    val repository: String = BuildConfig.REPOSITORY,
    databaseName: String = "library.db",
    private val api: (Int) -> Web = ::web,
    clock: () -> Long = System::currentTimeMillis
) {
    val database = Room.databaseBuilder(context, TvDatabase::class.java, databaseName).build()
    val library = database.library()
    private val installation = UUID.randomUUID().toString().take(8)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private fun asset(file: String) = context.assets.open(file).bufferedReader().use { it.readText() }
    private val transport = api(15000)
    val store = RuleStore(
        BundleData(json.decodeFromString(asset("manifest.json")), fileNames.associateWith(::asset)),
        asset("config.pub"), BuildConfig.VERSION_CODE,
        { library.put(Entry("history", it)) },
        { name -> transport.text("https://raw.githubusercontent.com/$repository/config-live/remote-config/$name") },
        { it.healthy(api(it.network.timeoutMs)) },
        clock
    )
    val connectivity = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
    fun online(): Boolean = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

    fun record(stage: String, message: String) {
        val version = store.rules.value.version
        scope.launch {
            val info = "session=$installation v$version apk=${BuildConfig.VERSION_CODE} api=${Build.VERSION.SDK_INT} " +
                "${Build.MODEL.take(40)} net=${online()} $message"
            library.log(Event(stage = stage, detail = info))
            library.trim(System.currentTimeMillis() - 7 * 86400000L)
        }
    }

    suspend fun providers(rules: Rules): List<GuardedProvider> = rules.providers(api(rules.network.timeoutMs)).map { adapter ->
        val key = "health/${rules.version}/${adapter.source.id}"
        val health = library.read(key)?.let { json.decodeFromString<SourceHealth>(it) } ?: SourceHealth()
        GuardedProvider(adapter, health, { library.put(Entry(key, json.encodeToString(it))) })
    }

}
