package org.lineageos.pcprint.net

import android.content.Context
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lineageos.pcprint.core.ServiceRecord
import org.lineageos.pcprint.core.ServiceRecords
import org.lineageos.pcprint.core.drivers.DriverTargets

private const val TAG = "PcPrint"

/**
 * Printers and scanners on the local network, by DNS-SD over mDNS (Bonjour): _ipp, _ipps, _uscan and
 * _uscans. Each service found is followed with a service info callback, which brings its addresses and
 * TXT record and tells when it goes away. Start and stop are counted: the app and the print service
 * share one discovery.
 */
class NetworkDiscovery(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val executor = Executors.newSingleThreadExecutor()
    private val _records = MutableStateFlow<Map<String, ServiceRecord>>(emptyMap())
    val records: StateFlow<Map<String, ServiceRecord>> = _records
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val followed = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
    private var users = 0

    @Synchronized
    fun start() {
        users++
        if (users == 1) startListeners()
    }

    @Synchronized
    fun stop() {
        users = (users - 1).coerceAtLeast(0)
        if (users == 0) stopListeners()
    }

    /** Looks again from scratch: devices that stopped answering go away, new ones show up. */
    @Synchronized
    fun restart() {
        if (users == 0) return
        stopListeners()
        startListeners()
    }

    private fun startListeners() {
        TYPES.forEach { type ->
            val listener = DiscoveryListener()
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, null as Network?, executor, listener) }
                .onSuccess { listeners += listener }
                .onFailure { Log.w(TAG, "Cannot discover $type", it) }
        }
    }

    private fun stopListeners() {
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        listeners.clear()
        followed.values.forEach { runCatching { nsd.unregisterServiceInfoCallback(it) } }
        followed.clear()
        _records.value = emptyMap()
    }

    private fun keyOf(info: NsdServiceInfo) = "${ServiceRecords.normalizeType(info.serviceType)}/${info.serviceName}"

    @Synchronized
    private fun follow(info: NsdServiceInfo) {
        val key = keyOf(info)
        if (key in followed) return
        val callback = InfoCallback(key)
        runCatching { nsd.registerServiceInfoCallback(info, executor, callback) }
            .onSuccess { followed[key] = callback }
            .onFailure { Log.w(TAG, "Cannot resolve $key", it) }
    }

    @Synchronized
    private fun forget(key: String) {
        followed.remove(key)?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
        _records.value = _records.value - key
    }

    private fun update(key: String, info: NsdServiceInfo) {
        val address = pickAddress(info.hostAddresses) ?: return
        val txt = info.attributes.mapValues { (_, v) -> v?.toString(Charsets.UTF_8).orEmpty() }
        val record = ServiceRecord(ServiceRecords.normalizeType(info.serviceType), info.serviceName, hostOf(address), info.port, txt)
        synchronized(this) { _records.value = _records.value + (key to record) }
    }

    /** IPv4 first; an IPv6 address keeps its zone so a link-local one can be reached. */
    private fun pickAddress(addresses: List<InetAddress>): InetAddress? =
        addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull { it is Inet6Address && !it.isLinkLocalAddress }
            ?: addresses.firstOrNull()

    private fun hostOf(address: InetAddress): String = address.hostAddress.orEmpty()

    private inner class DiscoveryListener : NsdManager.DiscoveryListener {
        override fun onServiceFound(info: NsdServiceInfo) = follow(info)

        override fun onServiceLost(info: NsdServiceInfo) = forget(keyOf(info))

        override fun onDiscoveryStarted(type: String) = Unit

        override fun onDiscoveryStopped(type: String) = Unit

        override fun onStartDiscoveryFailed(type: String, error: Int) {
            Log.w(TAG, "Discovery of $type failed: $error")
        }

        override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
    }

    private inner class InfoCallback(private val key: String) : NsdManager.ServiceInfoCallback {
        override fun onServiceInfoCallbackRegistrationFailed(error: Int) {
            Log.w(TAG, "Cannot follow $key: $error")
        }

        override fun onServiceUpdated(info: NsdServiceInfo) = update(key, info)

        override fun onServiceLost() = forget(key)

        override fun onServiceInfoCallbackUnregistered() = Unit
    }

    companion object {
        /** Raw and LPD printers only matter to the drivers' queues. */
        private val TYPES = listOf(
            ServiceRecords.IPP, ServiceRecords.IPPS, ServiceRecords.USCAN, ServiceRecords.USCANS, DriverTargets.PDL, DriverTargets.LPD,
        )
    }
}
