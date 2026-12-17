package io.github.memes4phil.oeffispotti.departures.place

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.CancellationSignal
import android.os.SystemClock
import io.github.memes4phil.oeffispotti.departures.Fix
import io.github.memes4phil.oeffispotti.departures.GeoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn

/**
 * [Positions] from Android's LocationManager. Nothing here is stored or logged, and every request to the system ends
 * with the collector.
 */
class AndroidPositions(context: Context) : Positions {
    private val app = context.applicationContext
    private val manager: LocationManager = app.getSystemService(LocationManager::class.java)

    override fun access(): Access = when {
        granted(Manifest.permission.ACCESS_FINE_LOCATION) -> Access.PRECISE
        granted(Manifest.permission.ACCESS_COARSE_LOCATION) -> Access.APPROXIMATE
        else -> Access.NONE
    }

    private fun granted(permission: String) = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    override fun switchedOn(): Flow<Boolean> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(manager.isLocationEnabled)
            }
        }
        app.registerReceiver(receiver, IntentFilter(LocationManager.MODE_CHANGED_ACTION), Context.RECEIVER_NOT_EXPORTED)
        trySend(manager.isLocationEnabled)
        awaitClose { app.unregisterReceiver(receiver) }
    }

    /** Runs on the main thread, where Android's callbacks arrive too: after the end no callback can start updates. */
    override fun fixes(): Flow<Fix> = callbackFlow {
        val listener = LocationListener { trySend(fix(it)) }
        val signal = CancellationSignal()
        var over = false
        try {
            for (location in lastKnown()) trySend(fix(location))
            val provider = provider()
            if (provider != null) {
                manager.getCurrentLocation(provider, REQUEST, signal, app.mainExecutor) { location: Location? ->
                    if (over) return@getCurrentLocation
                    if (location != null) trySend(fix(location))
                    try {
                        manager.requestLocationUpdates(provider, REQUEST, app.mainExecutor, listener)
                    } catch (e: SecurityException) {
                        close()
                    }
                }
            }
        } catch (e: SecurityException) {
            // The permission went away in between; the screen reads it again when it returns.
            close()
        }
        awaitClose {
            over = true
            signal.cancel()
            manager.removeUpdates(listener)
        }
    }.flowOn(Dispatchers.Main.immediate)

    /** The youngest position any provider still has, if there is one. */
    private fun lastKnown(): List<Location> =
        listOfNotNull(PROVIDERS.filter { manager.hasProvider(it) }.mapNotNull { manager.getLastKnownLocation(it) }.minByOrNull { age(it) })

    /** The first provider that exists and is on; else the first that exists. */
    private fun provider(): String? {
        val there = PROVIDERS.filter { manager.hasProvider(it) }
        return there.firstOrNull { manager.isProviderEnabled(it) } ?: there.firstOrNull()
    }

    private fun fix(l: Location) = Fix(GeoPoint(l.latitude, l.longitude), if (l.hasAccuracy()) l.accuracy else Float.MAX_VALUE, age(l))

    private fun age(l: Location): Long = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    private companion object {
        val PROVIDERS = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)

        /** No smallest distance: somebody who waits at a stop would get no updates, and the screen would call the position old. */
        val REQUEST: LocationRequest = LocationRequest.Builder(30_000L)
            .setQuality(LocationRequest.QUALITY_BALANCED_POWER_ACCURACY)
            .build()
    }
}
