package dev.ross.remote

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

    override fun createPublisherForAllAvailable() = publisher(null)
    override fun createPublisherFor(controlIds: List<String>) = publisher(controlIds.distinct().take(100))

    // All callbacks are serialized on main, including demand from Binder threads.
    // Listing or watching favorites never takes a TV connection lease.
    private fun publisher(ids: List<String>?) = Flow.Publisher<Control> { subscriber ->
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

    internal fun buildControl(id: String, key: Key?, listing: Boolean): Control {
        val item = Control.StatelessBuilder(id, QuickAccess.open(this, "controls"))
            .setDeviceType(DeviceTypes.TYPE_REMOTE_CONTROL)
            .setTitle(getString(key?.res ?: R.string.tv_remote))
            .setStructure(getString(R.string.tv_remote)).build()
        if (listing) return item
        val ready = key != null && localAllowed()
        return Control.StatefulBuilder(item).apply {
            if (ready) {
                setStatus(Control.STATUS_OK)
                setStatusText(getString(R.string.control_action))
                setControlTemplate(StatelessTemplate(id))
            } else setStatus(Control.STATUS_DISABLED)
            if (android.os.Build.VERSION.SDK_INT >= 33) setAuthRequired(!ready)
        }.build()
    }

    override fun performControlAction(controlId: String, action: ControlAction, consumer: Consumer<Int>) {
        // A tap can outlive the binding. The session owns the bounded request.
        session.scope.launch {
            val key = session.remote.state.value.controlKey(controlId)
            val accepted = key != null && action is CommandAction && action.templateId == controlId &&
                session.quick(key, null, false, controlId)
            consumer.accept(if (accepted) ControlAction.RESPONSE_OK else ControlAction.RESPONSE_FAIL)
        }
    }
}
