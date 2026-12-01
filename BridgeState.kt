package com.nikkilink.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class UiBridgeState(
    val connected: Boolean = false,
    val pcName: String = "Searching on Wi-Fi...",
    val pcBaseUrl: String = "",
    val isLocked: Boolean = false,
    val pcAgentLog: String = "Ready — Auto-connects on same Wi-Fi.",
    val visionAnswer: String = "Tap 'Scan Laptop Screen' for an instant AI breakdown.",
    val clipboardText: String = "",
    val accessibilityEnabled: Boolean = false,
    val statusNote: String = "Looking for your laptop on Wi-Fi...",
    val manualIp: String = ""
)

object BridgeState {
    private val _ui = MutableStateFlow(UiBridgeState())
    val ui = _ui.asStateFlow()

    fun update(transform: (UiBridgeState) -> UiBridgeState) {
        _ui.value = transform(_ui.value)
    }
}
