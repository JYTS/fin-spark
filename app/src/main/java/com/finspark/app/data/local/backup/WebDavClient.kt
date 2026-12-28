package com.finspark.app.data.local.backup

import com.finspark.app.data.local.prefs.WebDavConfig
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringReader
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

data class WebDavSnapshot(
    val fileName: String,
    val sizeBytes: Long?,
    val lastModified: String?,
)

sealed interface WebDavResult<out T> {
    data class Success<T>(val data: T) : WebDavResult<T>
    data class Failure(val message: String, val httpCode: Int? = null) : WebDavResult<Nothing>
}

/**
 * HTTPS-only WebDAV snapshot client (Nutstore/Nextcloud/standard RFC 4918 WebDAV).
 * Never logs Authorization headers or passwords.
 */
class WebDavClient internal constructor(
    private val httpClient: OkHttpClient,
    private val allowHttpForTesting: Boolean,
) {
    constructor(httpClient: OkHttpClient = defaultHttpClient()) : this(
        httpClient = httpClient,
        allowHttpForTesting = false,
    )

    suspend fun testConnection(config: WebDavConfig): WebDavResult<Unit> = withContext(Dispatchers.IO) {
        val baseUrl = validateConfigAndBaseUrl(config)
            ?: return@withContext configError(config)

        val request = baseRequestBuilder(baseUrl, config)
            .header("Depth", "0")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE))
            .build()

        executeSafely(request) { code, _ ->
            when (code) {
                in 200..299, 207 -> WebDavResult.Success(Unit)
                401, 403 -> WebDavResult.Failure("WebDAV 认证失败，请检查账号或应用专用密码", code)
                404 -> WebDavResult.Failure("WebDAV 根目录不存在，请检查服务地址", code)
                else -> WebDavResult.Failure("WebDAV 连接失败（HTTP $code）", code)
            }
        }
    }

    suspend fun ensureDirectory(config: WebDavConfig): WebDavResult<Unit> = withContext(Dispatchers.IO) {
        val baseUrl = validateConfigAndBaseUrl(config)
            ?: return@withContext configError(config)
        val segments = remoteDirSegments(config.remoteDir)
        if (segments.isEmpty()) return@withContext WebDavResult.Success(Unit)

        var currentBuilder = baseUrl.newBuilder()
        for (segment in segments) {
            currentBuilder = currentBuilder.addPathSegment(segment)
            val dirUrl = currentBuilder.build()
            val request = baseRequestBuilder(dirUrl, config)
                .method("MKCOL", ByteArray(0).toRequestBody(null))
                .build()
            val stepResult = executeSafely(request) { code, _ ->
                when (code) {
                    // 201 Created, 405 Method Not Allowed / 301 / 200 (directory already exists)
                    200, 201, 204, 301, 405 -> WebDavResult.Success(Unit)
                    401, 403 -> WebDavResult.Failure("WebDAV 认证失败或无目录创建权限", code)
                    else -> WebDavResult.Failure("创建远端目录失败（HTTP $code）", code)
                }
            }
            if (stepResult is WebDavResult.Failure) return@withContext stepResult
        }
        WebDavResult.Success(Unit)
    }

    suspend fun uploadSnapshot(
        config: WebDavConfig,
        fileName: String,
        jsonContent: String,
    ): WebDavResult<String> = withContext(Dispatchers.IO) {
        if (!isSafeSnapshotFileName(fileName)) {
            return@withContext WebDavResult.Failure("非法备份文件名")
        }
        val dirResult = ensureDirectory(config)
        if (dirResult is WebDavResult.Failure) return@withContext dirResult

        val fileUrl = buildFileUrl(config, fileName)
            ?: return@withContext WebDavResult.Failure("WebDAV 地址必须为有效的 HTTPS 链接")

        val request = baseRequestBuilder(fileUrl, config)
            .put(jsonContent.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        executeSafely(request) { code, _ ->
            when (code) {
                in 200..299 -> WebDavResult.Success(fileName)
                401, 403 -> WebDavResult.Failure("WebDAV 认证失败或无写入权限", code)
                else -> WebDavResult.Failure("上传快照失败（HTTP $code）", code)
            }
        }
    }

    suspend fun listSnapshots(config: WebDavConfig): WebDavResult<List<WebDavSnapshot>> = withContext(Dispatchers.IO) {
        if (config.username.isBlank() || config.password.isBlank()) {
            return@withContext WebDavResult.Failure("请先填写 WebDAV 用户名与应用密码")
        }
        val dirUrl = buildDirectoryUrl(config)
            ?: return@withContext WebDavResult.Failure("WebDAV 地址必须为有效的 HTTPS 链接")

        val request = baseRequestBuilder(dirUrl, config)
            .header("Depth", "1")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE))
            .build()

        executeSafely(request) { code, body ->
            when (code) {
                in 200..299, 207 -> parsePropfindSnapshots(body)
                404 -> WebDavResult.Success(emptyList())
                401, 403 -> WebDavResult.Failure("WebDAV 认证失败，请检查账号或应用专用密码", code)
                else -> WebDavResult.Failure("获取远端快照列表失败（HTTP $code）", code)
            }
        }
    }

    suspend fun downloadSnapshot(
        config: WebDavConfig,
        fileName: String,
    ): WebDavResult<String> = withContext(Dispatchers.IO) {
        if (config.username.isBlank() || config.password.isBlank()) {
            return@withContext WebDavResult.Failure("请先填写 WebDAV 用户名与应用密码")
        }
        if (!isSafeSnapshotFileName(fileName)) {
            return@withContext WebDavResult.Failure("非法快照文件名")
        }
        val fileUrl = buildFileUrl(config, fileName)
            ?: return@withContext WebDavResult.Failure("WebDAV 地址必须为有效的 HTTPS 链接")

        val request = baseRequestBuilder(fileUrl, config)
            .get()
            .build()

        executeSafely(request) { code, body ->
            when (code) {
                in 200..299 -> WebDavResult.Success(body)
                404 -> WebDavResult.Failure("远端快照文件不存在", code)
                401, 403 -> WebDavResult.Failure("WebDAV 认证失败", code)
                else -> WebDavResult.Failure("下载快照失败（HTTP $code）", code)
            }
        }
    }

    private class ResponseTooLargeException : IOException("WebDAV response exceeded max size")

    private suspend fun <T> executeSafely(
        request: Request,
        handler: (code: Int, body: String) -> WebDavResult<T>,
    ): WebDavResult<T> = suspendCancellableCoroutine { continuation ->
        val call = httpClient.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }

        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    continuation.resume(WebDavResult.Failure("网络请求失败，请检查网络或 WebDAV 服务地址"))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { res ->
                            val bodyString = readBoundedBody(call, res, MAX_RESPONSE_BYTES)
                            handler(res.code, bodyString)
                        }
                    } catch (e: CancellationException) {
                        if (continuation.isActive) {
                            continuation.cancel(e)
                        }
                        return
                    } catch (_: ResponseTooLargeException) {
                        WebDavResult.Failure("WebDAV 响应体超过 10 MB 上限")
                    } catch (_: IOException) {
                        WebDavResult.Failure("网络请求失败，请检查网络或 WebDAV 服务地址")
                    } catch (_: Exception) {
                        WebDavResult.Failure("WebDAV 请求处理异常")
                    }
                    if (continuation.isActive) {
                        continuation.resume(result)
                    }
                }
            },
        )
    }

    private fun readBoundedBody(call: Call, response: Response, maxBytes: Int): String {
        val body = response.body ?: return ""
        val declaredLen = body.contentLength()
        if (declaredLen > maxBytes) {
            throw ResponseTooLargeException()
        }
        val stream = body.byteStream()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            if (call.isCanceled()) throw IOException("canceled")
            val read = stream.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > maxBytes) {
                throw ResponseTooLargeException()
            }
            out.write(buffer, 0, read)
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun baseRequestBuilder(url: HttpUrl, config: WebDavConfig): Request.Builder {
        val auth = Credentials.basic(config.username, config.password, StandardCharsets.UTF_8)
        return Request.Builder()
            .url(url)
            .header("Authorization", auth)
    }

    private fun validateConfigAndBaseUrl(config: WebDavConfig): HttpUrl? {
        if (config.username.isBlank() || config.password.isBlank()) return null
        return parseAndValidateBaseUrl(config)
    }

    private fun configError(config: WebDavConfig): WebDavResult.Failure =
        if (parseAndValidateBaseUrl(config) == null) {
            WebDavResult.Failure("WebDAV 地址必须为有效的 HTTPS 链接")
        } else {
            WebDavResult.Failure("请先填写 WebDAV 用户名与应用密码")
        }

    private fun parseAndValidateBaseUrl(config: WebDavConfig): HttpUrl? {
        val raw = config.serverUrl.trim()
        val parsed = raw.toHttpUrlOrNull() ?: return null
        if (!allowHttpForTesting && parsed.scheme != "https") return null
        return parsed
    }

    private fun buildDirectoryUrl(config: WebDavConfig): HttpUrl? {
        val base = parseAndValidateBaseUrl(config) ?: return null
        val builder = base.newBuilder()
        for (segment in remoteDirSegments(config.remoteDir)) {
            builder.addPathSegment(segment)
        }
        // Trailing slash ensures RFC 4918 collection PROPFIND works across strict servers
        if (!builder.build().encodedPath.endsWith("/")) {
            builder.addPathSegment("")
        }
        return builder.build()
    }

    private fun buildFileUrl(config: WebDavConfig, fileName: String): HttpUrl? {
        val base = parseAndValidateBaseUrl(config) ?: return null
        val builder = base.newBuilder()
        for (segment in remoteDirSegments(config.remoteDir)) {
            builder.addPathSegment(segment)
        }
        builder.addPathSegment(fileName)
        return builder.build()
    }

    private fun remoteDirSegments(remoteDir: String): List<String> =
        remoteDir.split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }

    companion object {
        const val MAX_RESPONSE_BYTES: Int = 10 * 1024 * 1024 // 10 MiB
        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SNAPSHOT_NAME_REGEX = Regex("^finspark_backup_[0-9]{8}_[0-9]{6}\\.json$")

        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8" ?>
<D:propfind xmlns:D="DAV:">
  <D:prop>
    <D:getcontentlength/>
    <D:getlastmodified/>
    <D:resourcetype/>
  </D:prop>
</D:propfind>"""

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()

        internal fun isSafeSnapshotFileName(fileName: String): Boolean =
            SNAPSHOT_NAME_REGEX.matches(fileName)

        internal fun parsePropfindSnapshots(xml: String): WebDavResult<List<WebDavSnapshot>> {
            if (xml.isBlank()) return WebDavResult.Success(emptyList())
            val results = mutableListOf<WebDavSnapshot>()
            try {
                val factory = XmlPullParserFactory.newInstance().apply {
                    isNamespaceAware = true
                }
                val parser = factory.newPullParser()
                parser.setInput(StringReader(xml))

                var insideResponse = false
                val hrefBuffer = StringBuilder()
                val sizeBuffer = StringBuilder()
                val lastModifiedBuffer = StringBuilder()
                var sizeBytes: Long? = null
                var lastModified: String? = null
                var isCollection = false
                var currentTag: String? = null

                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> {
                            val local = parser.name.lowercase()
                            currentTag = local
                            when (local) {
                                "response" -> {
                                    insideResponse = true
                                    hrefBuffer.setLength(0)
                                    sizeBuffer.setLength(0)
                                    lastModifiedBuffer.setLength(0)
                                    sizeBytes = null
                                    lastModified = null
                                    isCollection = false
                                }
                                "href" -> if (insideResponse) hrefBuffer.setLength(0)
                                "getcontentlength" -> if (insideResponse) sizeBuffer.setLength(0)
                                "getlastmodified" -> if (insideResponse) lastModifiedBuffer.setLength(0)
                                "collection" -> if (insideResponse) isCollection = true
                            }
                        }
                        XmlPullParser.TEXT -> {
                            if (insideResponse && currentTag != null) {
                                val text = parser.text.orEmpty()
                                if (text.isNotEmpty()) {
                                    when (currentTag) {
                                        "href" -> hrefBuffer.append(text)
                                        "getcontentlength" -> sizeBuffer.append(text)
                                        "getlastmodified" -> lastModifiedBuffer.append(text)
                                    }
                                }
                            }
                        }
                        XmlPullParser.END_TAG -> {
                            val local = parser.name.lowercase()
                            when (local) {
                                "getcontentlength" -> if (insideResponse) {
                                    val parsedSize = sizeBuffer.toString().trim().toLongOrNull()
                                    if (parsedSize != null) {
                                        sizeBytes = parsedSize
                                    }
                                }
                                "getlastmodified" -> if (insideResponse) {
                                    val parsedLastMod = lastModifiedBuffer.toString().trim()
                                    if (parsedLastMod.isNotEmpty()) {
                                        lastModified = parsedLastMod
                                    }
                                }
                                "response" -> if (insideResponse) {
                                    val href = hrefBuffer.toString().trim()
                                    if (!isCollection && href.isNotEmpty()) {
                                        val candidate = extractFileNameFromHref(href)
                                        if (candidate != null && isSafeSnapshotFileName(candidate)) {
                                            results.add(
                                                WebDavSnapshot(
                                                    fileName = candidate,
                                                    sizeBytes = sizeBytes,
                                                    lastModified = lastModified,
                                                ),
                                            )
                                        }
                                    }
                                    insideResponse = false
                                }
                            }
                            currentTag = null
                        }
                    }
                    event = parser.next()
                }
            } catch (_: Exception) {
                return WebDavResult.Failure("解析 WebDAV 快照列表响应失败")
            }
            return WebDavResult.Success(
                results
                    .distinctBy { it.fileName }
                    .sortedByDescending { it.fileName },
            )
        }

        private fun extractFileNameFromHref(href: String): String? {
            val pathPart = href.substringBefore('?').substringBefore('#').trimEnd('/')
            val rawSegment = pathPart.substringAfterLast('/')
            if (rawSegment.isBlank()) return null
            return runCatching {
                URLDecoder.decode(rawSegment, StandardCharsets.UTF_8.name())
            }.getOrNull()
        }
    }
}
