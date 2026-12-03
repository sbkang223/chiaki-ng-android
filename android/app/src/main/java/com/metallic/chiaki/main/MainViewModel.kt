// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import com.metallic.chiaki.common.*
import com.metallic.chiaki.discovery.DiscoveryManager
import com.metallic.chiaki.discovery.serverMac
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import com.metallic.chiaki.lib.PsnNative
import com.metallic.chiaki.psn.PsnAccount
import kotlinx.coroutines.launch

class MainViewModel(val database: AppDatabase, val preferences: Preferences, private val psnAccount: PsnAccount): ViewModel()
{
	private val psnDevices = MutableStateFlow<List<PsnNative.Device>>(emptyList())
	val psnLoggedIn get() = psnAccount.isLoggedIn

	/** Asks PSN which consoles of the account are available for remote play. */
	fun refreshPsnHosts()
	{
		viewModelScope.launch(Dispatchers.IO) {
			val token = psnAccount.validAccessToken()
			if(token == null)
			{
				psnDevices.value = emptyList()
				return@launch
			}
			val devices = mutableListOf<PsnNative.Device>()
			// PS5 and PS4 are listed separately
			for(ps5 in listOf(true, false))
				PsnNative.listDevices(token, ps5).onSuccess { list ->
					devices += list.filter { it.remotePlayEnabled }.map { it.copy(ps5 = ps5) }
				}
			psnDevices.value = devices
		}
	}

	val discoveryManager = DiscoveryManager().also {
		it.active = preferences.discoveryEnabled
		viewModelScope.launch {
			it.discoveryActive.collect { active ->
				preferences.discoveryEnabled = active
			}
		}
	}

	val displayHosts by lazy {
		combine(
			database.manualHostDao().getAll(),
			database.registeredHostDao().getAll(),
			discoveryManager.discoveredHosts,
			psnDevices
		) { manualHosts, registeredHosts, discoveredHosts, psnDevices ->
			val macRegisteredHosts = registeredHosts.associateBy { it.serverMac }
			val idRegisteredHosts = registeredHosts.associateBy { it.id }
			discoveredHosts.map {
				DiscoveredDisplayHost(it.serverMac?.let { mac -> macRegisteredHosts[mac] }, it)
			} +
			manualHosts.map {
				ManualDisplayHost(it.registeredHost?.let { id -> idRegisteredHosts[id] }, it)
			} +
			// Remote consoles need a local registration (same nickname) for their keys.
			// Skip the ones that are found on the local network anyway.
			psnDevices.mapNotNull { device ->
				val registered = registeredHosts.firstOrNull { it.serverNickname == device.name && it.target.isPS5 == device.ps5 }
					?: return@mapNotNull null
				if(discoveredHosts.any { it.hostName == device.name })
					return@mapNotNull null
				PsnDisplayHost(registered, device.duid, device.name, device.ps5)
			}
		}.asLiveData()
	}

	val discoveryActive by lazy {
		discoveryManager.discoveryActive.asLiveData()
	}

	fun deleteManualHost(manualHost: ManualHost)
	{
		viewModelScope.launch(Dispatchers.IO) {
			try {
				database.manualHostDao().delete(manualHost)
			} catch(_: Exception) {}
		}
	}

	override fun onCleared()
	{
		super.onCleared()
		discoveryManager.dispose()
	}
}
