package dev.j3pf.rp

import android.content.Context
import androidx.room.Room
import dev.j3pf.rp.data.db.RpDatabase
import dev.j3pf.rp.data.secure.SecretStore
import dev.j3pf.rp.data.secure.Session
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** [SecretStore] en memoria: Tink/Keystore no existen en las pruebas JVM. */
class FakeSecretStore(
    context: Context,
    initialSession: Session?,
) : SecretStore(context) {
    private val deviceKeys = mutableMapOf<String, String>()
    private val machinePubkeys = mutableMapOf<String, String>()
    private val machinePins = mutableMapOf<String, String>()

    init {
        sessionState.value = initialSession
    }

    override fun current(): Session? = sessionState.value

    override fun save(session: Session) {
        markSessionChangeWasFreshSave(true)
        sessionState.value = session
    }

    override fun clear() {
        deviceKeys.clear()
        machinePubkeys.clear()
        machinePins.clear()
        super.clear()
    }

    override fun readDeviceKey(tag: String): String? = deviceKeys[tag]

    override fun writeDeviceKey(
        tag: String,
        value: String,
    ) {
        deviceKeys[tag] = value
    }

    override fun loadMachinePubkeys(): Map<String, String> = machinePubkeys.toMap()

    override fun saveMachinePubkeys(pubkeys: Map<String, String>) {
        machinePubkeys.clear()
        machinePubkeys.putAll(pubkeys)
    }

    override fun clearMachinePubkeys() {
        machinePubkeys.clear()
    }

    override fun loadMachinePins(): Map<String, String> = machinePins.toMap()

    override fun saveMachinePins(pins: Map<String, String>) {
        machinePins.clear()
        machinePins.putAll(pins)
    }

    override fun clearMachinePins() {
        machinePins.clear()
    }

    fun set(s: Session?) {
        sessionState.value = s
    }
}

fun testSession(
    baseUrl: String,
    relayId: String = "r1",
) = Session(
    relayId = relayId,
    relayUrl = baseUrl.trimEnd('/'),
    relayName = "test",
    deviceId = "01DEVICE",
    deviceToken = "tok-123",
    pushKey = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
)

fun inMemoryDb(context: Context): RpDatabase =
    Room.inMemoryDatabaseBuilder(context, RpDatabase::class.java).allowMainThreadQueries().build()

fun testClient(): OkHttpClient =
    OkHttpClient
        .Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
