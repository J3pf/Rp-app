package dev.j3pf.rp.push

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.j3pf.rp.data.secure.SecretStore
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Singleton
import kotlin.coroutines.resume

/** Sabor `fcm`: token de Firebase si hay `google-services.json`; si no, `null` (sólo canal directo). */
@Module
@InstallIn(SingletonComponent::class)
object PushTokenModule {
    private const val TOKEN_FETCH_TIMEOUT_MS = 5_000L

    @Provides
    @Singleton
    fun tokenProvider(
        @ApplicationContext context: Context,
        secrets: SecretStore,
    ): PushTokenProvider =
        object : PushTokenProvider {
            override suspend fun currentToken(): String? {
                if (secrets.current()?.isDirect == true) return null
                if (FirebaseApp.getApps(context).isEmpty()) return null
                return withTimeoutOrNull(TOKEN_FETCH_TIMEOUT_MS) {
                    suspendCancellableCoroutine { cont ->
                        FirebaseMessaging.getInstance().token.addOnCompleteListener { t ->
                            if (cont.isActive) cont.resume(if (t.isSuccessful) t.result else null)
                        }
                    }
                }
            }
        }
}
