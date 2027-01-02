package dev.j3pf.rp.di

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.j3pf.rp.data.db.AgentDraftDao
import dev.j3pf.rp.data.db.AgentQueuedMessageDao
import dev.j3pf.rp.data.db.AgentSeenDao
import dev.j3pf.rp.data.db.HeldDraftDao
import dev.j3pf.rp.data.db.RoomAgentSeenStore
import dev.j3pf.rp.data.db.RoomChatQueueStore
import dev.j3pf.rp.data.db.RoomDraftStore
import dev.j3pf.rp.data.db.RoomHeldDraftStore
import dev.j3pf.rp.data.db.RpDatabase
import dev.j3pf.rp.data.ports.AgentSeenStore
import dev.j3pf.rp.data.ports.ChatQueueStore
import dev.j3pf.rp.data.ports.DraftStore
import dev.j3pf.rp.data.ports.HeldDraftStore
import dev.j3pf.rp.ui.mesh.layout.MeshLayoutEngine
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    @AppScope
    fun appScope(): CoroutineScope {
        val handler =
            CoroutineExceptionHandler { _, throwable ->
                Log.e("RpAppScope", "Uncaught coroutine exception", throwable)
            }
        return CoroutineScope(SupervisorJob() + Dispatchers.Default + handler)
    }

    @Provides
    @Singleton
    fun okHttp(): OkHttpClient =
        OkHttpClient
            .Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS) // WS: no read timeout; relay already drives 25 s server pings
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .pingInterval(45, TimeUnit.SECONDS)
            .minWebSocketMessageToCompress(1024L)
            .retryOnConnectionFailure(true)
            .build()

    internal const val DATABASE_LOG_TAG = "RpDatabase"

    private val destructiveMigrationCallback =
        object : RoomDatabase.Callback() {
            override fun onDestructiveMigration(db: SupportSQLiteDatabase) {
                Log.w(
                    DATABASE_LOG_TAG,
                    "Destructive database migration triggered (version=${db.version}); local cache tables were reset",
                )
            }
        }

    @Provides
    @Singleton
    fun database(
        @ApplicationContext ctx: Context,
    ): RpDatabase =
        Room
            .databaseBuilder(ctx, RpDatabase::class.java, "rp.db")
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .addMigrations(
                RpDatabase.MIGRATION_1_2,
                RpDatabase.MIGRATION_2_3,
                RpDatabase.MIGRATION_3_4,
                RpDatabase.MIGRATION_4_5,
            ).addCallback(destructiveMigrationCallback)
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()

    @Provides fun machineDao(db: RpDatabase) = db.machines()

    @Provides fun agentDao(db: RpDatabase) = db.agents()

    @Provides fun promptDao(db: RpDatabase) = db.prompts()

    @Provides fun chatDao(db: RpDatabase) = db.chat()

    @Provides fun outboxDao(db: RpDatabase) = db.outbox()

    @Provides fun dedupDao(db: RpDatabase) = db.dedup()

    @Provides fun agentDraftDao(db: RpDatabase): AgentDraftDao = db.agentDrafts()

    @Provides fun heldDraftDao(db: RpDatabase): HeldDraftDao = db.heldDrafts()

    @Provides fun agentSeenDao(db: RpDatabase): AgentSeenDao = db.agentSeen()

    @Provides fun agentQueuedMessageDao(db: RpDatabase): AgentQueuedMessageDao = db.agentQueuedMessages()

    @Provides
    @Singleton
    fun draftStore(dao: AgentDraftDao): DraftStore = RoomDraftStore(dao)

    @Provides
    @Singleton
    fun heldDraftStore(dao: HeldDraftDao): HeldDraftStore = RoomHeldDraftStore(dao)

    @Provides
    @Singleton
    fun agentSeenStore(dao: AgentSeenDao): AgentSeenStore = RoomAgentSeenStore(dao)

    @Provides
    @Singleton
    fun chatQueueStore(dao: AgentQueuedMessageDao): ChatQueueStore = RoomChatQueueStore(dao)

    @Provides @Singleton
    fun meshLayoutEngine(): MeshLayoutEngine = MeshLayoutEngine()
}
