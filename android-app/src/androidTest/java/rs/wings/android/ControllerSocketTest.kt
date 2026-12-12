package rs.wings.android

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import rs.wings.android.data.FfiClashRepository
import java.io.File

class ControllerSocketTest {
	@Test
	fun packagedControllerReadsOverviewOverAndroidSocket() =
		runBlocking {
			val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
			val socket = File(cache, "test-${System.nanoTime()}.sock")
			try {
				LocalSocket().use { bound ->
					bound.bind(LocalSocketAddress(socket.path, LocalSocketAddress.Namespace.FILESYSTEM))
					LocalServerSocket(bound.fileDescriptor).use { listener ->
						val server =
							async(Dispatchers.IO) {
								val poll = StructPollfd()
								poll.fd = bound.fileDescriptor
								poll.events = OsConstants.POLLIN.toShort()
								check(Os.poll(arrayOf(poll), 5000) == 1) { "Controller did not connect" }
								listener.accept().use { client ->
									client.soTimeout = 5000
									val reader = client.inputStream.bufferedReader()
									assertEquals("GET /connections HTTP/1.1", reader.readLine())
									while (!reader.readLine().isNullOrEmpty()) { }
									val body = """{"memory":7,"connections":[{}],"uploadTotal":2,"downloadTotal":3}"""
									client.outputStream.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray())
								}
							}
						val stats = FfiClashRepository(socket.path).getOverview()
						server.await()
						assertEquals(1, stats.connectionCount)
						assertEquals(7L, stats.memory?.inuse)
					}
				}
			} finally {
				socket.delete()
			}
		}
}
