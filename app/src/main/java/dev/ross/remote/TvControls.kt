package dev.ross.remote

import android.content.ComponentName
import android.content.Context
import android.service.controls.Control
import android.service.controls.ControlsProviderService
import android.service.controls.DeviceTypes
import android.service.controls.actions.CommandAction
import android.service.controls.actions.ControlAction
import android.service.controls.templates.StatelessTemplate
import androidx.annotation.RequiresApi
import java.security.MessageDigest
import java.util.concurrent.Flow
import java.util.function.Consumer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

// Favorites for another TV must go inactive, even after process death.
internal val controlKeys = listOf(Key.MUTE, Key.VOLDOWN, Key.VOLUP, Key.PAUSE, Key.PLAY)

internal fun State.controlIds(): Map<String, Key> {
    if (!prefs.locked || !prefs.deviceControls || !saved || setup || tv?.quickEligible() != true)
        return emptyMap()
    val fingerprint = MessageDigest.getInstance("SHA-256")
        .digest((tv.id + "|" + tv.pin).toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    return controlKeys.associateBy { "$fingerprint.${it.name}" }
}

internal fun State.controlKey(id: String) = controlIds()[id]

@RequiresApi(30)
class TvControls : ControlsProviderService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private val catalog by lazy { TvCatalog(applicationContext, scope) }
    override fun createPublisherForAllAvailable() = catalog.publisher(null)
    override fun createPublisherFor(controlIds: List<String>) = catalog.publisher(controlIds.distinct())

    override fun performControlAction(controlId: String, action: ControlAction, consumer: Consumer<Int>) =
        catalog.perform(controlId, action, consumer)
}

@RequiresApi(30)
internal class TvCatalog(private val context: Context, private val scope: CoroutineScope) {
    private val session get() = context.session

    // All callbacks are serialized on main, including demand from Binder threads.
    // Listing or watching favorites never takes a TV connection lease.
    fun publisher(ids: List<String>?) = Flow.Publisher<Control> { subscriber ->
        val demand = MutableStateFlow(0L)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            session.remote.state.map { it.controlIds() }.distinctUntilChanged()
                .take(if (ids == null) 1 else Int.MAX_VALUE).collect { available ->
                    for (id in ids ?: available.keys) {
                        demand.first { it > 0 }
                        demand.value--
                        subscriber.onNext(buildControl(id, available[id], ids == null))
                    }
                }
            subscriber.onComplete()
        }
        subscriber.onSubscribe(object : Flow.Subscription {
            override fun request(n: Long) {
                scope.launch {
                    if (job.isCompleted || job.isCancelled) return@launch
                    if (n <= 0) {
                        job.cancel()
                        subscriber.onError(IllegalArgumentException("Positive demand required"))
                    } else {
                        demand.value += minOf(n, Long.MAX_VALUE - demand.value)
                        job.start()
                    }
                }
            }
            override fun cancel() = job.cancel()
        })
    }

    private fun buildControl(id: String, key: Key?, listing: Boolean): Control {
        val item = Control.StatelessBuilder(id, QuickAccess.open(context, "controls"))
            .setDeviceType(DeviceTypes.TYPE_REMOTE_CONTROL)
            .setTitle(context.getString(key?.res ?: R.string.tv_remote))
            .setStructure(context.getString(R.string.tv_remote)).build()
        if (listing) return item
        val ready = key != null && context.localAllowed()
        return Control.StatefulBuilder(item).apply {
            if (ready) {
                setStatus(Control.STATUS_OK)
                setStatusText(context.getString(R.string.control_action))
                setControlTemplate(StatelessTemplate(id))
            } else setStatus(Control.STATUS_DISABLED)
            if (android.os.Build.VERSION.SDK_INT >= 33) setAuthRequired(!ready)
        }.build()
    }

    fun requestMute() {
        val id = session.remote.state.value.controlIds().entries.firstOrNull { it.value == Key.MUTE }?.key ?: return
        if (context.lockedNow || !context.localAllowed()) return
        ControlsProviderService.requestAddControl(context, ComponentName(context, TvControls::class.java),
            buildControl(id, Key.MUTE, true))
    }

    fun perform(controlId: String, action: ControlAction, consumer: Consumer<Int>) {
        // A tap can outlive the binding. The session owns the bounded request.
        scope.launch {
            val key = session.remote.state.value.controlKey(controlId)
            if (key == null || action !is CommandAction || action.templateId != controlId) {
                consumer.accept(ControlAction.RESPONSE_FAIL)
                return@launch
            }
            session.scope.launch {
                val accepted = session.quick(key, null, false, controlId)
                consumer.accept(if (accepted) ControlAction.RESPONSE_OK else ControlAction.RESPONSE_FAIL)
            }
        }
    }
}
