package rs.wings.android.viewmodel

import androidx.lifecycle.ViewModel
import rs.wings.android.data.AppData
import rs.wings.android.data.ConnectionsRepository
import rs.wings.android.service.VpnController
import rs.wings.shared.data.toSnapshot
import rs.wings.shared.viewmodel.ConnectionsPanel
import uniffi.wings_controller.Connection

typealias ConnectionRefresh = rs.wings.shared.viewmodel.ConnectionRefresh
typealias ConnectionsUiState = rs.wings.shared.viewmodel.ConnectionsUiState<Connection>

class ConnectionsViewModel(
	repository: ConnectionsRepository = AppData.core,
	vpn: VpnController = AppData.vpn,
) : ViewModel() {
	private val panel = ConnectionsPanel(vpn.session) { repository.getConnections().toSnapshot() }
	val uiState = panel.uiState

	suspend fun observe() = panel.observe()
}
