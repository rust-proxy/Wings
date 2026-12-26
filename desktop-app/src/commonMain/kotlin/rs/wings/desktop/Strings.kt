package rs.wings.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.jetbrains.compose.resources.StringResource
import rs.wings.desktop.resources.Res
import rs.wings.desktop.resources.about
import rs.wings.desktop.resources.add
import rs.wings.desktop.resources.addProfile
import rs.wings.desktop.resources.advancedOptions
import rs.wings.desktop.resources.backToGroups
import rs.wings.desktop.resources.cancel
import rs.wings.desktop.resources.catppuccinFlavor
import rs.wings.desktop.resources.choose
import rs.wings.desktop.resources.closeWindow
import rs.wings.desktop.resources.collapseNavigation
import rs.wings.desktop.resources.colorMode
import rs.wings.desktop.resources.colorTheme
import rs.wings.desktop.resources.connections
import rs.wings.desktop.resources.connectionsFailed
import rs.wings.desktop.resources.connectionsIdle
import rs.wings.desktop.resources.connectionsPage
import rs.wings.desktop.resources.connectionsUpgrade
import rs.wings.desktop.resources.controllerStatus
import rs.wings.desktop.resources.copied
import rs.wings.desktop.resources.copyAddress
import rs.wings.desktop.resources.copyFailed
import rs.wings.desktop.resources.coreExit
import rs.wings.desktop.resources.currentNode
import rs.wings.desktop.resources.dark
import rs.wings.desktop.resources.details
import rs.wings.desktop.resources.dismiss
import rs.wings.desktop.resources.download
import rs.wings.desktop.resources.duration
import rs.wings.desktop.resources.editSubscription
import rs.wings.desktop.resources.en
import rs.wings.desktop.resources.expandNavigation
import rs.wings.desktop.resources.filterConnections
import rs.wings.desktop.resources.getStarted
import rs.wings.desktop.resources.goOverview
import rs.wings.desktop.resources.gpuRendering
import rs.wings.desktop.resources.hideDetails
import rs.wings.desktop.resources.host
import rs.wings.desktop.resources.installService
import rs.wings.desktop.resources.invalidName
import rs.wings.desktop.resources.invalidProfile
import rs.wings.desktop.resources.language
import rs.wings.desktop.resources.lastMinute
import rs.wings.desktop.resources.lastUpdated
import rs.wings.desktop.resources.light
import rs.wings.desktop.resources.localProfile
import rs.wings.desktop.resources.manageProfiles
import rs.wings.desktop.resources.manual
import rs.wings.desktop.resources.matched
import rs.wings.desktop.resources.maximizeWindow
import rs.wings.desktop.resources.memory
import rs.wings.desktop.resources.minimizeWindow
import rs.wings.desktop.resources.missingCore
import rs.wings.desktop.resources.missingProfile
import rs.wings.desktop.resources.mode
import rs.wings.desktop.resources.moreActions
import rs.wings.desktop.resources.msiRequired
import rs.wings.desktop.resources.networkSettings
import rs.wings.desktop.resources.noConnections
import rs.wings.desktop.resources.noGroups
import rs.wings.desktop.resources.noMatch
import rs.wings.desktop.resources.noNodes
import rs.wings.desktop.resources.noProfiles
import rs.wings.desktop.resources.node
import rs.wings.desktop.resources.nodes
import rs.wings.desktop.resources.overview
import rs.wings.desktop.resources.pause
import rs.wings.desktop.resources.peakRate
import rs.wings.desktop.resources.performance
import rs.wings.desktop.resources.preferencesError
import rs.wings.desktop.resources.profile
import rs.wings.desktop.resources.profileEditFailed
import rs.wings.desktop.resources.profileName
import rs.wings.desktop.resources.profileReadFailed
import rs.wings.desktop.resources.profileSize
import rs.wings.desktop.resources.profileValid
import rs.wings.desktop.resources.profiles
import rs.wings.desktop.resources.protocol
import rs.wings.desktop.resources.proxies
import rs.wings.desktop.resources.proxiesIdle
import rs.wings.desktop.resources.proxyHint
import rs.wings.desktop.resources.proxyUrl
import rs.wings.desktop.resources.refresh
import rs.wings.desktop.resources.remoteProfile
import rs.wings.desktop.resources.remove
import rs.wings.desktop.resources.removeFailed
import rs.wings.desktop.resources.removeProfile
import rs.wings.desktop.resources.removeService
import rs.wings.desktop.resources.rename
import rs.wings.desktop.resources.renderingBackend
import rs.wings.desktop.resources.renderingFallback
import rs.wings.desktop.resources.renderingRestart
import rs.wings.desktop.resources.restoreWindow
import rs.wings.desktop.resources.resume
import rs.wings.desktop.resources.route
import rs.wings.desktop.resources.running
import rs.wings.desktop.resources.save
import rs.wings.desktop.resources.scale
import rs.wings.desktop.resources.searchNodes
import rs.wings.desktop.resources.serviceFailure
import rs.wings.desktop.resources.serviceTimeout
import rs.wings.desktop.resources.settings
import rs.wings.desktop.resources.sortDelay
import rs.wings.desktop.resources.start
import rs.wings.desktop.resources.starting
import rs.wings.desktop.resources.startupExit
import rs.wings.desktop.resources.startupFailed
import rs.wings.desktop.resources.startupTimeout
import rs.wings.desktop.resources.statsUpgrade
import rs.wings.desktop.resources.stop
import rs.wings.desktop.resources.stopped
import rs.wings.desktop.resources.subscribe
import rs.wings.desktop.resources.subscriptionFailed
import rs.wings.desktop.resources.subscriptionUrl
import rs.wings.desktop.resources.system
import rs.wings.desktop.resources.testDelay
import rs.wings.desktop.resources.testing
import rs.wings.desktop.resources.theme
import rs.wings.desktop.resources.timeout
import rs.wings.desktop.resources.totalDownload
import rs.wings.desktop.resources.totalUpload
import rs.wings.desktop.resources.traffic
import rs.wings.desktop.resources.trafficStopped
import rs.wings.desktop.resources.trustSubscription
import rs.wings.desktop.resources.tun
import rs.wings.desktop.resources.unexpectedExit
import rs.wings.desktop.resources.upgradeService
import rs.wings.desktop.resources.upload
import rs.wings.desktop.resources.userAgent
import rs.wings.desktop.resources.verify
import rs.wings.desktop.resources.version
import rs.wings.desktop.resources.waitingTraffic
import rs.wings.desktop.resources.zh

internal val desktopStringResources: Map<String, StringResource> =
	mapOf(
		"connectionsPage" to Res.string.connectionsPage,
		"connectionsUpgrade" to Res.string.connectionsUpgrade,
		"connectionsFailed" to Res.string.connectionsFailed,
		"noConnections" to Res.string.noConnections,
		"noMatch" to Res.string.noMatch,
		"filterConnections" to Res.string.filterConnections,
		"subscribe" to Res.string.subscribe,
		"subscriptionUrl" to Res.string.subscriptionUrl,
		"trustSubscription" to Res.string.trustSubscription,
		"profileName" to Res.string.profileName,
		"lastUpdated" to Res.string.lastUpdated,
		"add" to Res.string.add,
		"remove" to Res.string.remove,
		"cancel" to Res.string.cancel,
		"removeProfile" to Res.string.removeProfile,
		"invalidProfile" to Res.string.invalidProfile,
		"subscriptionFailed" to Res.string.subscriptionFailed,
		"profileReadFailed" to Res.string.profileReadFailed,
		"preferencesError" to Res.string.preferencesError,
		"removeFailed" to Res.string.removeFailed,
		"theme" to Res.string.theme,
		"gpuRendering" to Res.string.gpuRendering,
		"renderingFallback" to Res.string.renderingFallback,
		"renderingRestart" to Res.string.renderingRestart,
		"system" to Res.string.system,
		"dark" to Res.string.dark,
		"light" to Res.string.light,
		"scale" to Res.string.scale,
		"overview" to Res.string.overview,
		"expandNavigation" to Res.string.expandNavigation,
		"collapseNavigation" to Res.string.collapseNavigation,
		"backToGroups" to Res.string.backToGroups,
		"minimizeWindow" to Res.string.minimizeWindow,
		"maximizeWindow" to Res.string.maximizeWindow,
		"restoreWindow" to Res.string.restoreWindow,
		"closeWindow" to Res.string.closeWindow,
		"proxies" to Res.string.proxies,
		"profiles" to Res.string.profiles,
		"settings" to Res.string.settings,
		"mode" to Res.string.mode,
		"download" to Res.string.download,
		"upload" to Res.string.upload,
		"connections" to Res.string.connections,
		"memory" to Res.string.memory,
		"statsUpgrade" to Res.string.statsUpgrade,
		"stopped" to Res.string.stopped,
		"startupFailed" to Res.string.startupFailed,
		"unexpectedExit" to Res.string.unexpectedExit,
		"starting" to Res.string.starting,
		"running" to Res.string.running,
		"stop" to Res.string.stop,
		"start" to Res.string.start,
		"profile" to Res.string.profile,
		"choose" to Res.string.choose,
		"refresh" to Res.string.refresh,
		"testDelay" to Res.string.testDelay,
		"noGroups" to Res.string.noGroups,
		"testing" to Res.string.testing,
		"timeout" to Res.string.timeout,
		"missingProfile" to Res.string.missingProfile,
		"missingCore" to Res.string.missingCore,
		"startupExit" to Res.string.startupExit,
		"startupTimeout" to Res.string.startupTimeout,
		"coreExit" to Res.string.coreExit,
		"controllerStatus" to Res.string.controllerStatus,
		"invalidName" to Res.string.invalidName,
		"manual" to Res.string.manual,
		"tun" to Res.string.tun,
		"installService" to Res.string.installService,
		"upgradeService" to Res.string.upgradeService,
		"removeService" to Res.string.removeService,
		"serviceFailure" to Res.string.serviceFailure,
		"profileSize" to Res.string.profileSize,
		"msiRequired" to Res.string.msiRequired,
		"serviceTimeout" to Res.string.serviceTimeout,
		"profileValid" to Res.string.profileValid,
		"verify" to Res.string.verify,
		"rename" to Res.string.rename,
		"editSubscription" to Res.string.editSubscription,
		"save" to Res.string.save,
		"localProfile" to Res.string.localProfile,
		"remoteProfile" to Res.string.remoteProfile,
		"noProfiles" to Res.string.noProfiles,
		"userAgent" to Res.string.userAgent,
		"proxyUrl" to Res.string.proxyUrl,
		"proxyHint" to Res.string.proxyHint,
		"profileEditFailed" to Res.string.profileEditFailed,
		"dismiss" to Res.string.dismiss,
		"currentNode" to Res.string.currentNode,
		"node" to Res.string.node,
		"nodes" to Res.string.nodes,
		"searchNodes" to Res.string.searchNodes,
		"sortDelay" to Res.string.sortDelay,
		"noNodes" to Res.string.noNodes,
		"pause" to Res.string.pause,
		"resume" to Res.string.resume,
		"matched" to Res.string.matched,
		"totalDownload" to Res.string.totalDownload,
		"totalUpload" to Res.string.totalUpload,
		"copyAddress" to Res.string.copyAddress,
		"copied" to Res.string.copied,
		"copyFailed" to Res.string.copyFailed,
		"language" to Res.string.language,
		"zh" to Res.string.zh,
		"en" to Res.string.en,
		"getStarted" to Res.string.getStarted,
		"manageProfiles" to Res.string.manageProfiles,
		"goOverview" to Res.string.goOverview,
		"addProfile" to Res.string.addProfile,
		"proxiesIdle" to Res.string.proxiesIdle,
		"connectionsIdle" to Res.string.connectionsIdle,
		"traffic" to Res.string.traffic,
		"lastMinute" to Res.string.lastMinute,
		"waitingTraffic" to Res.string.waitingTraffic,
		"trafficStopped" to Res.string.trafficStopped,
		"host" to Res.string.host,
		"protocol" to Res.string.protocol,
		"route" to Res.string.route,
		"duration" to Res.string.duration,
		"details" to Res.string.details,
		"hideDetails" to Res.string.hideDetails,
		"advancedOptions" to Res.string.advancedOptions,
		"moreActions" to Res.string.moreActions,
		"networkSettings" to Res.string.networkSettings,
		"performance" to Res.string.performance,
		"colorTheme" to Res.string.colorTheme,
		"colorMode" to Res.string.colorMode,
		"catppuccinFlavor" to Res.string.catppuccinFlavor,
		"renderingBackend" to Res.string.renderingBackend,
		"peakRate" to Res.string.peakRate,
		"about" to Res.string.about,
		"version" to Res.string.version,
	)

private var strings by mutableStateOf(loadLocalizedStrings("system", desktopStringResources))

internal fun useLanguage(language: String) {
	strings = loadLocalizedStrings(language, desktopStringResources)
}

internal fun label(key: String): String = checkNotNull(strings[key]) { "Missing string key: $key" }
