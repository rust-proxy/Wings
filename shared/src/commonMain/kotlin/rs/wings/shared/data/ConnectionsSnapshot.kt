package rs.wings.shared.data

data class ConnectionsSnapshot<T>(
	val connections: List<T>,
	val downloadTotal: Long,
	val uploadTotal: Long,
)
