package com.finspark.app.data.local.backup

import android.app.Application
import com.finspark.app.data.local.prefs.WebDavConfig
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WebDavClientTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun defaultClient_rejectsCleartextHttpUrls() = runTest {
        val strictClient = WebDavClient()
        val httpConfig = WebDavConfig(
            serverUrl = "http://dav.example.com/dav",
            remoteDir = "FinSpark",
            username = "user",
            password = "pwd",
        )
        val res = strictClient.testConnection(httpConfig)
        assertTrue(res is WebDavResult.Failure)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun testConnection_uploadWithMkcol_listWithXmlPullParser_andDownload() = runTest {
        val client = WebDavClient(
            httpClient = WebDavClient.defaultHttpClient(),
            allowHttpForTesting = true,
        )
        val config = WebDavConfig(
            serverUrl = server.url("/dav").toString(),
            remoteDir = "FinSpark/Snapshots",
            username = "alice",
            password = "app-password",
        )

        // 1. testConnection -> 207 Multi-Status
        server.enqueue(MockResponse().setResponseCode(207))
        assertTrue(client.testConnection(config) is WebDavResult.Success)
        val connReq = server.takeRequest()
        assertEquals("PROPFIND", connReq.method)
        assertEquals("0", connReq.getHeader("Depth"))
        assertTrue(connReq.getHeader("Authorization")!!.startsWith("Basic "))

        // 2. uploadSnapshot -> MKCOL FinSpark (405 exists) -> MKCOL Snapshots (201 created) -> PUT file (201)
        server.enqueue(MockResponse().setResponseCode(405))
        server.enqueue(MockResponse().setResponseCode(201))
        server.enqueue(MockResponse().setResponseCode(201))

        val uploadRes = client.uploadSnapshot(
            config = config,
            fileName = "finspark_backup_20261222_121530.json",
            jsonContent = """{"schemaVersion":1}""",
        )
        assertEquals(WebDavResult.Success("finspark_backup_20261222_121530.json"), uploadRes)
        assertEquals("MKCOL", server.takeRequest().method)
        assertEquals("MKCOL", server.takeRequest().method)
        val putReq = server.takeRequest()
        assertEquals("PUT", putReq.method)
        assertTrue(putReq.path!!.endsWith("/dav/FinSpark/Snapshots/finspark_backup_20261222_121530.json"))
        assertEquals("""{"schemaVersion":1}""", putReq.body.readUtf8())

        // Reject unsafe path traversal file name
        assertTrue(
            client.uploadSnapshot(config, "../evil.json", "{}") is WebDavResult.Failure,
        )

        // 3. listSnapshots -> PROPFIND Depth: 1 XML parsing with mixed namespaces
        val propfindXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response>
                <d:href>/dav/FinSpark/Snapshots/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/FinSpark/Snapshots/finspark_backup_20261220_090000.json</d:href>
                <d:propstat><d:prop>
                  <d:getcontentlength>1024</d:getcontentlength>
                  <d:getlastmodified>Sun, 20 Dec 2026 09:00:00 GMT</d:getlastmodified>
                  <d:resourcetype/>
                </d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/FinSpark/Snapshots/notes.txt</d:href>
                <d:propstat><d:prop><d:getcontentlength>12</d:getcontentlength></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/FinSpark/Snapshots/finspark_backup_20261222_121530.json</d:href>
                <d:propstat><d:prop>
                  <d:getcontentlength>2048</d:getcontentlength>
                  <d:getlastmodified>Tue, 22 Dec 2026 12:15:30 GMT</d:getlastmodified>
                </d:prop></d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(207).setBody(propfindXml))

        val listRes = client.listSnapshots(config)
        assertTrue(listRes is WebDavResult.Success)
        val snapshots = (listRes as WebDavResult.Success).data
        assertEquals(2, snapshots.size)
        // Newest snapshot sorted first
        assertEquals("finspark_backup_20261222_121530.json", snapshots[0].fileName)
        assertEquals(2048L, snapshots[0].sizeBytes)
        assertEquals("finspark_backup_20261220_090000.json", snapshots[1].fileName)
        assertEquals("PROPFIND", server.takeRequest().method)

        // 4. downloadSnapshot -> GET & path traversal rejection
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"schemaVersion":1,"ok":true}"""))
        val dlRes = client.downloadSnapshot(config, "finspark_backup_20261222_121530.json")
        assertEquals(WebDavResult.Success("""{"schemaVersion":1,"ok":true}"""), dlRes)
        assertEquals("GET", server.takeRequest().method)
        assertTrue(client.downloadSnapshot(config, "../secret.json") is WebDavResult.Failure)

        // 5. MKCOL 301 must not be rewritten to GET by redirects; 404 list returns empty; malformed XML fails
        server.enqueue(MockResponse().setResponseCode(301).addHeader("Location", "/dav/FinSpark/"))
        server.enqueue(MockResponse().setResponseCode(201))
        assertTrue(client.ensureDirectory(config) is WebDavResult.Success)
        assertEquals("MKCOL", server.takeRequest().method)
        assertEquals("MKCOL", server.takeRequest().method)

        server.enqueue(MockResponse().setResponseCode(404))
        assertEquals(WebDavResult.Success(emptyList<WebDavSnapshot>()), client.listSnapshots(config))
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(207).setBody("<broken-xml"))
        assertTrue(client.listSnapshots(config) is WebDavResult.Failure)
        server.takeRequest()

        // 6. Auth failure -> 401
        server.enqueue(MockResponse().setResponseCode(401))
        val authFail = client.testConnection(config)
        assertTrue(authFail is WebDavResult.Failure && authFail.httpCode == 401)
    }

    @Test
    fun `rejects oversized response body and parses fragmented XML text nodes`() = runTest {
        val client = WebDavClient(
            httpClient = WebDavClient.defaultHttpClient(),
            allowHttpForTesting = true,
        )
        val config = WebDavConfig(
            serverUrl = server.url("/dav").toString(),
            remoteDir = "FinSpark/Snapshots",
            username = "alice",
            password = "app-password",
        )
        val oversized = ByteArray(WebDavClient.MAX_RESPONSE_BYTES + 1) { 'a'.code.toByte() }
        server.enqueue(MockResponse().setResponseCode(200).setBody(okio.Buffer().write(oversized)))
        val dlFail = client.downloadSnapshot(config, "finspark_backup_20261222_121530.json")
        assertTrue(dlFail is WebDavResult.Failure)
        assertTrue((dlFail as WebDavResult.Failure).message.contains("10 MB"))
        server.takeRequest()

        // Chunked response without Content-Length must also be bounded while streaming
        server.enqueue(MockResponse().setResponseCode(200).setChunkedBody(okio.Buffer().write(oversized), 16 * 1024))
        val chunkedFail = client.downloadSnapshot(config, "finspark_backup_20261222_121530.json")
        assertTrue(chunkedFail is WebDavResult.Failure)
        assertTrue((chunkedFail as WebDavResult.Failure).message.contains("10 MB"))
        server.takeRequest()

        val entityXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response>
                <d:href>/dav/FinSpark/Snapshots/finspark_backup_20261225_010203.json</d:href>
                <d:propstat><d:prop>
                  <d:getcontentlength>40&#x39;6</d:getcontentlength>
                  <d:getlastmodified>Fri, 25 Dec 2026 &#x30;1:02:03 GMT</d:getlastmodified>
                </d:prop></d:propstat>
                <d:propstat><d:prop>
                  <d:getcontentlength/>
                  <d:getlastmodified/>
                </d:prop></d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()
        val parsed = WebDavClient.parsePropfindSnapshots(entityXml) as WebDavResult.Success
        assertEquals(1, parsed.data.size)
        assertEquals(4096L, parsed.data[0].sizeBytes)
        assertEquals("Fri, 25 Dec 2026 01:02:03 GMT", parsed.data[0].lastModified)
    }
}
