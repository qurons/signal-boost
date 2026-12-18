package ai.signalboost.probe

import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.RawConnectivityState
import ai.signalboost.contracts.SystemConnectivityGateway
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.Settings
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Native Android ConnectivityManager adapter (SignalDoc/05_ANDROID_PLATFORM_SPEC.md Sec 6).
 */
class RealAndroidConnectivityGateway(
    context: Context
) : SystemConnectivityGateway {

    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    override fun readConnectivity(): RawConnectivityState {
        val airplaneMode = Settings.Global.getInt(
            appContext.contentResolver,
            Settings.Global.AIRPLANE_MODE_ON,
            0
        ) != 0

        val activeNetwork = connectivityManager.activeNetwork
            ?: return RawConnectivityState(
                activeTransport = NetworkTransport.NONE,
                hasInternetCapability = false,
                internetValidated = false,
                captivePortalDetected = false,
                dnsServerCount = 0,
                isAirplaneModeOn = airplaneMode
            )

        val caps = connectivityManager.getNetworkCapabilities(activeNetwork)
        val linkProps = connectivityManager.getLinkProperties(activeNetwork)

        val transport = when {
            caps == null -> NetworkTransport.UNKNOWN
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkTransport.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkTransport.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkTransport.ETHERNET
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetworkTransport.VPN
            else -> NetworkTransport.OTHER
        }

        return RawConnectivityState(
            activeTransport = transport,
            hasInternetCapability = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            internetValidated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            captivePortalDetected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true,
            dnsServerCount = linkProps?.dnsServers?.size ?: 0,
            isAirplaneModeOn = airplaneMode
        )
    }

    override fun observeConnectivity(): Flow<RawConnectivityState> = callbackFlow {
        trySend(readConnectivity())
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(readConnectivity())
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                trySend(readConnectivity())
            }

            override fun onLost(network: Network) {
                trySend(readConnectivity())
            }
        }
        connectivityManager.registerDefaultNetworkCallback(callback)
        awaitClose {
            connectivityManager.unregisterNetworkCallback(callback)
        }
    }
}
