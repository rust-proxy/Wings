package rs.wings.android.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.map
import rs.wings.android.R
import rs.wings.android.data.AppData
import rs.wings.android.service.VpnController
import rs.wings.shared.data.ProxyRepository
import rs.wings.shared.viewmodel.PanelAction
import rs.wings.shared.viewmodel.PanelError
import rs.wings.shared.viewmodel.ProxyPanel

data class PanelMessage(
	val resource: Int,
	val detail: String,
)

class PanelViewModel(
	repository: ProxyRepository = AppData.core,
	vpn: VpnController = AppData.vpn,
) : ViewModel() {
	private val panel = ProxyPanel(repository, vpn.session, viewModelScope)
	val uiState = panel.uiState
	val effects =
		panel.effects.map { failure ->
			val resource =
				when (failure.reason) {
					PanelError.LoadProxies -> R.string.home_api_error
					PanelError.SelectProxy -> R.string.home_select_proxy_failed
				}
			PanelMessage(resource, failure.detail)
		}

	fun onAction(action: PanelAction) = panel.onAction(action)

	suspend fun observe() = panel.observe()
}
