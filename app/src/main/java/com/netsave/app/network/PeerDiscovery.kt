package com.netsave.app.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Publishes this phone's local NET SAVE service and discovers peers on the same LAN.
 * Discovery is limited to the current local network; it does not require internet access.
 */
class PeerDiscovery(context: Context) {
    companion object {
        const val SERVICE_TYPE = "_netsave._tcp."
        const val SERVICE_NAME = "NET-SAVE"
        const val SERVICE_PORT = 8787
    }

    private val manager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val executor: Executor = Executors.newSingleThreadExecutor()
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null

    fun publish(onResult: (Boolean) -> Unit = {}) {
        if (registration != null) return
        val info = NsdServiceInfo().apply {
            serviceName = SERVICE_NAME
            serviceType = SERVICE_TYPE
            port = SERVICE_PORT
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = onResult(true)
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                registration = null
                onResult(false)
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) { registration = null }
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { }
        }
        registration = listener
        manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    fun discover(onPeer: (NsdServiceInfo) -> Unit, onError: (Int) -> Unit = {}) {
        if (discovery != null) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) { }
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType.contains("netsave")) {
                    manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = onError(errorCode)
                        override fun onServiceResolved(info: NsdServiceInfo) = onPeer(info)
                    })
                }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) { }
            override fun onDiscoveryStopped(serviceType: String) { discovery = null }
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                discovery = null
                manager.stopServiceDiscovery(this)
                onError(errorCode)
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                manager.stopServiceDiscovery(this)
                onError(errorCode)
            }
        }
        discovery = listener
        manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    fun stop() {
        discovery?.let { manager.stopServiceDiscovery(it) }
        discovery = null
        registration?.let { manager.unregisterService(it) }
        registration = null
    }
}
