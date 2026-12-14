// Lunixis. SPDX-License-Identifier: AGPL-3.0-or-later
package dev.kryvanta.lunixis

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import dev.kryvanta.suite.ContinuityProtocol

/**
 * Advertises the active Laptop Mode Web Hub via mDNS / DNS-SD (`_http._tcp.` + `_kryvanta._tcp.`)
 * so LAN browsers and Kryvanta Continuity peers can locate Lunixis automatically.
 */
class MdnsAdvertiser(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val listeners = mutableListOf<NsdManager.RegistrationListener>()

    @Synchronized
    fun start(port: Int) {
        val manager = nsd ?: return
        if (port <= 0) return
        stop()
        register(manager, "Lunixis", "_http._tcp.", port)
        register(manager, "Lunixis", ContinuityProtocol.SERVICE_TYPE, port)
    }

    private fun register(manager: NsdManager, name: String, type: String, port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = type
            setPort(port)
        }
        val reg = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                Log.i(TAG, "mDNS registered ${serviceInfo.serviceName} (${serviceInfo.serviceType}) :$port")
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        listeners += reg
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, reg) }
            .onFailure { listeners.remove(reg) }
    }

    @Synchronized
    fun stop() {
        val regs = listeners.toList()
        listeners.clear()
        regs.forEach { reg -> runCatching { nsd?.unregisterService(reg) } }
    }

    private companion object {
        const val TAG = "Lunixis/mDNS"
    }
}
