package com.arcflicker

import android.app.Application
import com.arcflicker.ble.KeySniffer
import com.arcflicker.ble.Transmitter
import com.arcflicker.data.Store
import com.arcflicker.flicker.FadeEngine
import com.arcflicker.flicker.FlickerEngine
import com.arcflicker.schedule.Scheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class ArcApp : Application() {
    lateinit var store: Store; private set
    lateinit var transmitter: Transmitter; private set
    lateinit var govee: com.arcflicker.govee.Govee; private set
    lateinit var sniffer: KeySniffer; private set
    lateinit var engine: FlickerEngine; private set
    lateinit var fadeEngine: FadeEngine; private set

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        govee = com.arcflicker.govee.Govee(this, store)
        transmitter = Transmitter(this, store, govee)
        // Govee lights' Wi-Fi addresses can change; look them up again at start.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { govee.refreshAddresses() }
        sniffer = KeySniffer(this) { store.key.value }
        engine = FlickerEngine(store.params, transmitter::send)
        // Keep the schedule alarm up to date whenever schedules or routines change.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            combine(store.schedules, store.routines) { _, _ -> }.collect { runCatching { Scheduler.sync(this@ArcApp) } }
        }
        // One app shortcut per routine (Bixby, home screen).
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            store.routines.collect { com.arcflicker.shortcut.RoutineShortcuts.sync(this@ArcApp, it) }
        }
        // Keep the watch's routine list up to date.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            combine(store.watchRoutines, store.routines) { _, _ -> }.collect { com.arcflicker.watch.WatchSync.push(this@ArcApp) }
        }
        fadeEngine = FadeEngine(store.fade, { store.tx.value.parallel }) { t, d, h -> transmitter.send(t, d, holdMs = h) }
    }
}
