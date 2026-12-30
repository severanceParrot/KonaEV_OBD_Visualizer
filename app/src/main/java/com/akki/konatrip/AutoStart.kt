package com.akki.konatrip

import android.app.Activity
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.Context
import android.content.IntentSender

/**
 * Starts trip recording when the phone connects to the car's Bluetooth, and stops it when it disconnects.
 * Uses Android's companion-device presence, which is allowed to start the recording service from the background.
 */
class CarPresenceService : CompanionDeviceService() {
    // Another car of yours coming near isn't the one the app is set to
    private fun mine(mac: String?) = Cars.prefs(this, "kona").getString("carMac", null).let { it == null || mac == null || it.equals(mac, true) }
    override fun onDeviceAppeared(info: AssociationInfo) { if (mine(info.deviceMacAddress?.toString())) appeared() }
    override fun onDeviceDisappeared(info: AssociationInfo) { if (mine(info.deviceMacAddress?.toString())) disappeared() }
    @Deprecated("API < 33") override fun onDeviceAppeared(address: String) { if (mine(address)) appeared() }
    @Deprecated("API < 33") override fun onDeviceDisappeared(address: String) { if (mine(address)) disappeared() }

    private fun appeared() { if (Prefs.dongle(this) != null) runCatching { TripService.start(this) } }
    // Leaving the car: stop, which closes and saves the trip straight away
    private fun disappeared() { runCatching { TripService.stop(this) } }
}

object AutoStart {
    fun car(c: Context) = Cars.prefs(c, "kona").getString("carName", null)

    /** Shows Android's own "choose a device" sheet listing Bluetooth devices; [launch] starts it. */
    fun pick(a: Activity, launch: (IntentSender) -> Unit) {
        val cdm = a.getSystemService(CompanionDeviceManager::class.java)
        val req = AssociationRequest.Builder().addDeviceFilter(BluetoothDeviceFilter.Builder().build()).setSingleDevice(false).build()
        cdm.associate(req, a.mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(sender: IntentSender) = launch(sender)
            override fun onAssociationCreated(info: AssociationInfo) {
                val mac = info.deviceMacAddress?.toString()?.uppercase() ?: return
                cdm.startObservingDevicePresence(mac)
                Cars.prefs(a, "kona").edit()
                    .putString("carName", info.displayName?.toString() ?: mac).putString("carMac", mac).apply()
            }
            override fun onFailure(error: CharSequence?) {}
        })
    }

    fun forget(c: Context) {
        val cdm = c.getSystemService(CompanionDeviceManager::class.java)
        val mac = Cars.prefs(c, "kona").getString("carMac", null) // the other car keeps its own
        cdm.myAssociations.filter { mac == null || it.deviceMacAddress?.toString()?.uppercase() == mac }.forEach { runCatching { it.deviceMacAddress?.toString()?.uppercase()?.let(cdm::stopObservingDevicePresence) }; cdm.disassociate(it.id) }
        Cars.prefs(c, "kona").edit().remove("carName").remove("carMac").apply()
    }
}
