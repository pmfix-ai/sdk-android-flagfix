package com.pmfixagency.eloko.android

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.pmfixagency.eloko.kotlin.Connectivity
import com.pmfixagency.eloko.kotlin.FileEventStorage
import com.pmfixagency.eloko.kotlin.ElokoClient
import com.pmfixagency.eloko.kotlin.ElokoSurveys
import java.io.File

/**
 * Branche le client Kotlin sur Android : disque, réseau, passage en arrière-plan.
 * La clé est une clé client. `start` et `flush` bloquent : ne pas les appeler sur le thread UI.
 */
class ElokoAndroidSession(
    context: Context,
    clientKey: String,
    apiHost: String,
    defaultFlags: Map<String, Any?> = emptyMap(),
    /** Questionnaires in-app : `null` = désactivés. */
    surveyOptions: SurveyOptions? = null,
) {
    private val appContext = context.applicationContext
    private val connectivity = AndroidConnectivity(appContext)
    val client: ElokoClient = ElokoClient(
        sdkKey = clientKey,
        apiHost = apiHost,
        mode = "client",
        storage = FileEventStorage(File(appContext.filesDir, "eloko/session.json")),
        connectivity = connectivity,
        defaultFlags = defaultFlags,
    )
    private var stopConnectivity: (() -> Unit)? = null

    /** Moteur des questionnaires, si `surveyOptions` est fourni (mode headless possible via `onSurvey`). */
    val surveys: ElokoSurveys? = surveyOptions?.let { ElokoSurveys(client, platform = "ANDROID", locale = it.locale) }
    private val presenter: ElokoSurveyPresenter? = surveyOptions?.takeIf { it.dialog }?.let { options ->
        ElokoSurveyPresenter(
            appContext as Application,
            surveys!!,
            locale = options.locale,
            trackActivities = options.trackActivities,
        )
    }
    private val lifecycle = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) {
            client.flush()
        }

        override fun onStart(owner: LifecycleOwner) {
            SurveyIO.execute {
                client.refreshFlags()
                client.flush()
                surveys?.refresh()
            }
        }
    }

    fun start() {
        client.start()
        stopConnectivity = connectivity.observe { online -> client.setOnline(online) }
        surveys?.start()
        presenter?.start()
        surveys?.refresh()
        ProcessLifecycleOwner.get().lifecycle.addObserver(lifecycle)
    }

    fun stop() {
        ProcessLifecycleOwner.get().lifecycle.removeObserver(lifecycle)
        stopConnectivity?.invoke()
        stopConnectivity = null
        presenter?.stop()
        surveys?.stop()
        client.shutdown()
    }
}

/**
 * @param dialog affiche le dialogue Eloko ; `false` = rendu par l'application via `surveys.onSurvey`.
 * @param trackActivities utilise le nom de l'activité au premier plan comme écran courant.
 */
data class SurveyOptions(
    val locale: String? = null,
    val dialog: Boolean = true,
    val trackActivities: Boolean = true,
)

class AndroidConnectivity(context: Context) : Connectivity {
    private val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val listeners = mutableListOf<(Boolean) -> Unit>()
    private var online = current()
    private var registered = false
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = publish(true)
        override fun onLost(network: Network) = publish(current())
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            publish(current())
        }
    }

    override fun isOnline(): Boolean = online

    override fun observe(listener: (Boolean) -> Unit): () -> Unit {
        if (!registered) {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            manager.registerNetworkCallback(request, callback)
            registered = true
        }
        listeners += listener
        listener(online)
        return { listeners.remove(listener) }
    }

    private fun current(): Boolean {
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun publish(value: Boolean) {
        online = value
        listeners.toList().forEach { it(value) }
    }
}
