package com.example.smb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.example.model.DiscoveredNetworkHost
import com.example.network.NetworkUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

class SmbDiscoveryManager(private val context: Context) {

    private val _hosts = MutableStateFlow<List<DiscoveredNetworkHost>>(emptyList())
    val hosts: StateFlow<List<DiscoveredNetworkHost>> = _hosts.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private var nsdManager: NsdManager? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    fun startMdnsDiscovery() {
        stopMdnsDiscovery()
        try {
            val mgr = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = mgr
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String?) {}
                override fun onServiceFound(service: NsdServiceInfo?) {
                    if (service == null) return
                    @Suppress("DEPRECATION")
                    mgr.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
                        override fun onServiceResolved(resolved: NsdServiceInfo?) {
                            val host = resolved?.host?.hostAddress ?: return
                            val port = if (resolved.port > 0) resolved.port else 445
                            val name = resolved.serviceName ?: host
                            addOrUpdateHost(
                                DiscoveredNetworkHost(
                                    name = name,
                                    host = host,
                                    port = port,
                                    serviceType = "mDNS SMB"
                                )
                            )
                        }
                    })
                }
                override fun onServiceLost(service: NsdServiceInfo?) {}
                override fun onDiscoveryStopped(serviceType: String?) {}
                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            }
            discoveryListener = listener
            mgr.discoverServices("_smb._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
        }
    }

    fun stopMdnsDiscovery() {
        try {
            discoveryListener?.let { nsdManager?.stopServiceDiscovery(it) }
        } catch (_: Exception) {
        }
        discoveryListener = null
    }

    suspend fun scanLocalSubnetSmb() = withContext(Dispatchers.IO) {
        _isScanning.value = true
        try {
            val localIp = NetworkUtils.getLocalIpAddress(context)
            val prefix = localIp.substringBeforeLast('.', "")
            if (prefix.isEmpty() || localIp == "127.0.0.1") {
                return@withContext
            }
            val semaphore = Semaphore(32)
            coroutineScope {
                (1..254).map { octet ->
                    async {
                        val candidateIp = "$prefix.$octet"
                        if (candidateIp == localIp) return@async null
                        semaphore.withPermit {
                            if (isPortOpen(candidateIp, 445, 280)) {
                                DiscoveredNetworkHost(
                                    name = "SMB Host ($candidateIp)",
                                    host = candidateIp,
                                    port = 445,
                                    serviceType = "TCP :445"
                                )
                            } else {
                                null
                            }
                        }
                    }
                }.awaitAll().filterNotNull().forEach { discovered ->
                    addOrUpdateHost(discovered)
                }
            }
        } finally {
            _isScanning.value = false
        }
    }

    private fun isPortOpen(ip: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun addOrUpdateHost(item: DiscoveredNetworkHost) {
        _hosts.update { current ->
            val filtered = current.filterNot { it.host == item.host && it.port == item.port }
            filtered + item
        }
    }
}
