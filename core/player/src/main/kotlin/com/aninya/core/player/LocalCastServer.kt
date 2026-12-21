package com.aninya.core.player

import android.util.Log
import com.aninya.core.model.VideoStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class DlnaDevice(
    val udn: String,
    val friendlyName: String,
    val location: String,
    val avTransportControlUrl: String,
)

data class CastServerState(
    val isRunning: Boolean = false,
    val webUrl: String? = null,
    val streamUrl: String? = null,
    val port: Int = 0,
    val title: String = "",
    val episodeLabel: String? = null,
    val devices: List<DlnaDevice> = emptyList(),
    val isScanning: Boolean = false,
    val activeDeviceName: String? = null,
    val error: String? = null,
)

/**
 * Лёгкий локальный LAN HTTP-сервер + SSDP/UPnP DLNA MediaRenderer discovery & SOAP Cast.
 *
 * - `GET /` — тёмная HTML5-страница Web-Cast (`<video>` + `hls.js` CDN fallback) для любого браузера/Smart TV.
 * - `GET /stream` — проксирует активный HLS-плейлист (с переписыванием сегментов/ключей на `/proxy?u=...`)
 *   или MP4/MKV с `Range`-поддержкой и HTTP-заголовками расширения (`Referer`, `User-Agent`, `Cookie`).
 * - `GET /proxy?u=<base64url>` — проксирует сегменты, ключи и вложенные мастер-плейлисты HLS.
 * - `discoverDlnaDevices()` / `castToDlnaDevice()` — SSDP поиск `AVTransport:1` и отправка SOAP `SetAVTransportURI` + `Play`.
 */
class LocalCastServer(
    baseOkHttpClient: OkHttpClient,
) {
    private val proxyClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val soapClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    private var activeStream: VideoStream? = null

    @Volatile
    private var activeTitle: String = "AniNya"

    @Volatile
    private var activeEpisodeLabel: String? = null

    @Volatile
    private var localRootDir: File? = null

    private val _state = MutableStateFlow(CastServerState())
    val state: StateFlow<CastServerState> = _state.asStateFlow()

    fun start(
        stream: VideoStream,
        title: String,
        episodeLabel: String? = null,
    ): String? {
        activeStream = stream
        activeTitle = title.ifBlank { "AniNya" }
        activeEpisodeLabel = episodeLabel?.takeIf { it.isNotBlank() }
        localRootDir = if (MpvPlayerEngine.isLocalStreamUrl(stream.url) && !stream.url.startsWith("fd")) {
            val rawPath = if (stream.url.startsWith("file://", ignoreCase = true)) {
                runCatching { URI(stream.url).path }.getOrNull() ?: stream.url.removePrefix("file://")
            } else {
                stream.url
            }
            File(rawPath).canonicalFile.parentFile
        } else {
            null
        }

        if (running.get() && serverSocket?.isClosed == false) {
            val existingWeb = _state.value.webUrl
            _state.update {
                it.copy(
                    title = activeTitle,
                    episodeLabel = activeEpisodeLabel,
                    error = null,
                )
            }
            return existingWeb
        }

        return runCatching {
            val lanIp = findLanIpv4Address() ?: "127.0.0.1"
            val socket = ServerSocket(0)
            socket.reuseAddress = true
            val port = socket.localPort
            serverSocket = socket
            running.set(true)

            val webUrl = "http://$lanIp:$port/"
            val streamUrl = "http://$lanIp:$port/stream"

            _state.update {
                it.copy(
                    isRunning = true,
                    webUrl = webUrl,
                    streamUrl = streamUrl,
                    port = port,
                    title = activeTitle,
                    episodeLabel = activeEpisodeLabel,
                    error = null,
                )
            }

            acceptJob?.cancel()
            acceptJob = scope.launch {
                while (isActive && running.get()) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        if (!running.get()) break else continue
                    }
                    launch { handleClient(client) }
                }
            }
            webUrl
        }.onFailure { err ->
            Log.w(TAG, "Failed to start LocalCastServer", err)
            _state.update { it.copy(isRunning = false, error = err.message ?: "Не удалось запустить локальный сервер") }
        }.getOrNull()
    }

    fun stop() {
        running.set(false)
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeStream = null
        localRootDir = null
        _state.update {
            CastServerState(devices = it.devices)
        }
    }

    fun release() {
        stop()
        scope.cancel()
    }

    suspend fun discoverDlnaDevices(timeoutMs: Long = 2_500L): List<DlnaDevice> = withContext(Dispatchers.IO) {
        _state.update { it.copy(isScanning = true, error = null) }
        val locations = linkedSetOf<String>()
        var datagramSocket: DatagramSocket? = null
        try {
            datagramSocket = DatagramSocket().apply {
                reuseAddress = true
                soTimeout = 450
            }
            val group = InetAddress.getByName(SSDP_ADDR)
            val targets = listOf(
                "urn:schemas-upnp-org:service:AVTransport:1",
                "urn:schemas-upnp-org:device:MediaRenderer:1",
            )
            for (st in targets) {
                val query = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: $SSDP_ADDR:$SSDP_PORT\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 2\r\n")
                    append("ST: $st\r\n")
                    append("\r\n")
                }.toByteArray(Charsets.UTF_8)
                datagramSocket.send(DatagramPacket(query, query.size, group, SSDP_PORT))
            }

            val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(800L, 6_000L)
            val buffer = ByteArray(4096)
            while (System.currentTimeMillis() < deadline && isActive) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    datagramSocket.receive(packet)
                    val response = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val loc = response.lineSequence()
                        .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                        ?.substringAfter(':')
                        ?.trim()
                    if (!loc.isNullOrBlank() && (loc.startsWith("http://") || loc.startsWith("https://"))) {
                        locations += loc
                    }
                } catch (_: SocketTimeoutException) {
                    // Продолжаем до deadline
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "SSDP discovery error", e)
        } finally {
            runCatching { datagramSocket?.close() }
        }

        val devices = mutableListOf<DlnaDevice>()
        val seenUdns = mutableSetOf<String>()
        for (location in locations) {
            val parsed = runCatching { fetchAndParseDeviceDescription(location) }.getOrNull()
            if (parsed != null && seenUdns.add(parsed.udn)) {
                devices += parsed
            }
        }

        _state.update { it.copy(devices = devices, isScanning = false) }
        devices
    }

    suspend fun castToDlnaDevice(device: DlnaDevice): Result<Unit> = withContext(Dispatchers.IO) {
        val streamUrl = _state.value.streamUrl
            ?: return@withContext Result.failure(IllegalStateException("Сервер трансляции не запущен"))
        val title = buildString {
            append(activeTitle)
            activeEpisodeLabel?.let { append(" - $it") }
        }
        val mime = guessMimeType(activeStream?.url.orEmpty())
        val didlMetadata = buildDidlLiteMetadata(title, streamUrl, mime)

        val setUriBody = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:SetAVTransportURI xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                  <CurrentURI>${escapeXml(streamUrl)}</CurrentURI>
                  <CurrentURIMetaData>${escapeXml(didlMetadata)}</CurrentURIMetaData>
                </u:SetAVTransportURI>
              </s:Body>
            </s:Envelope>
        """.trimIndent()

        val playBody = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:Play xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                  <Speed>1</Speed>
                </u:Play>
              </s:Body>
            </s:Envelope>
        """.trimIndent()

        runCatching {
            sendSoapAction(device.avTransportControlUrl, "SetAVTransportURI", setUriBody)
            sendSoapAction(device.avTransportControlUrl, "Play", playBody)
            _state.update { it.copy(activeDeviceName = device.friendlyName, error = null) }
        }.onFailure { err ->
            Log.w(TAG, "DLNA cast failed for ${device.friendlyName}", err)
            _state.update { it.copy(error = "DLNA ошибка: ${err.message ?: "устройство отклонило поток"}") }
        }
    }

    private fun sendSoapAction(controlUrl: String, action: String, xmlBody: String) {
        val req = Request.Builder()
            .url(controlUrl)
            .header("Content-Type", "text/xml; charset=\"utf-8\"")
            .header("SOAPACTION", "\"urn:schemas-upnp-org:service:AVTransport:1#$action\"")
            .post(xmlBody.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .build()
        soapClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} on $action")
            }
        }
    }

    private fun fetchAndParseDeviceDescription(location: String): DlnaDevice? {
        val req = Request.Builder().url(location).get().build()
        val xml = soapClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body.string()
        }
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        var friendlyName: String? = null
        var udn: String? = null
        var insideService = false
        var currentServiceType: String? = null
        var currentControlUrl: String? = null
        var avTransportControlUrl: String? = null

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase()) {
                        "friendlyname" -> if (friendlyName == null) friendlyName = parser.nextText().trim()
                        "udn" -> if (udn == null) udn = parser.nextText().trim()
                        "service" -> {
                            insideService = true
                            currentServiceType = null
                            currentControlUrl = null
                        }
                        "servicetype" -> if (insideService) currentServiceType = parser.nextText().trim()
                        "controlurl" -> if (insideService) currentControlUrl = parser.nextText().trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("service", ignoreCase = true)) {
                        if (
                            currentServiceType?.contains("AVTransport:1", ignoreCase = true) == true &&
                            !currentControlUrl.isNullOrBlank()
                        ) {
                            avTransportControlUrl = resolveUrl(location, currentControlUrl)
                        }
                        insideService = false
                    }
                }
            }
            eventType = parser.next()
        }

        val control = avTransportControlUrl ?: return null
        return DlnaDevice(
            udn = udn ?: location,
            friendlyName = friendlyName?.ifBlank { null } ?: URI(location).host ?: "DLNA TV",
            location = location,
            avTransportControlUrl = control,
        )
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            runCatching {
                sock.soTimeout = 15_000
                val input = BufferedInputStream(sock.getInputStream())
                val output = BufferedOutputStream(sock.getOutputStream())
                val requestLine = readAsciiLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawTarget = parts[1]

                val headers = linkedMapOf<String, String>()
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                }

                if (method == "OPTIONS") {
                    writeSimpleResponse(output, 204, "No Content", "text/plain", ByteArray(0), headOnly = true)
                    return
                }
                if (method != "GET" && method != "HEAD") {
                    writeSimpleResponse(output, 405, "Method Not Allowed", "text/plain", "Method Not Allowed".toByteArray(), method == "HEAD")
                    return
                }
                val headOnly = method == "HEAD"
                val path = rawTarget.substringBefore('?')
                val query = rawTarget.substringAfter('?', "")

                when (path) {
                    "/", "/index.html" -> serveWebPlayer(output, headOnly)
                    "/stream" -> {
                        val stream = activeStream
                        if (stream == null) {
                            writeSimpleResponse(output, 404, "Not Found", "text/plain", "No active stream".toByteArray(), headOnly)
                        } else {
                            serveTargetUrl(stream.url, stream.headers, headers["range"], output, headOnly)
                        }
                    }
                    "/proxy" -> {
                        val stream = activeStream
                        val encoded = parseQueryParam(query, "u")
                        val decodedUrl = encoded?.let(::decodeBase64Url)
                        if (stream == null || decodedUrl.isNullOrBlank()) {
                            writeSimpleResponse(output, 400, "Bad Request", "text/plain", "Invalid proxy target".toByteArray(), headOnly)
                        } else {
                            serveTargetUrl(decodedUrl, stream.headers, headers["range"], output, headOnly)
                        }
                    }
                    else -> writeSimpleResponse(output, 404, "Not Found", "text/plain", "Not Found".toByteArray(), headOnly)
                }
                output.flush()
            }
        }
    }

    private fun serveWebPlayer(output: OutputStream, headOnly: Boolean) {
        val stream = activeStream
        val isHls = stream?.url?.contains(".m3u8", ignoreCase = true) == true
        val titleHtml = escapeHtml(activeTitle)
        val epHtml = activeEpisodeLabel?.let { escapeHtml(it) }.orEmpty()
        val hlsScriptTag = if (isHls) """<script src="https://cdn.jsdelivr.net/npm/hls.js@1"></script>""" else ""
        val epSubDiv = if (epHtml.isNotBlank()) """<div class="sub">$epHtml</div>""" else ""
        val html = """
            <!DOCTYPE html>
            <html lang="ru">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width,initial-scale=1" />
              <title>$titleHtml — AniNya Cast</title>
              <style>
                :root { color-scheme: dark; }
                * { box-sizing: border-box; }
                body {
                  margin: 0; min-height: 100vh; background: #09090d; color: #f4f4f8;
                  font-family: system-ui, -apple-system, Segoe UI, Roboto, sans-serif;
                  display: flex; flex-direction: column; align-items: center; justify-content: center;
                  padding: 16px;
                }
                .header { width: 100%; max-width: 1120px; margin-bottom: 12px; display: flex; justify-content: space-between; align-items: baseline; gap: 12px; }
                .brand { color: #a78bfa; font-weight: 700; font-size: 14px; letter-spacing: 0.04em; text-transform: uppercase; }
                h1 { margin: 4px 0 0; font-size: 20px; font-weight: 600; }
                .sub { color: #a1a1b5; font-size: 14px; margin-top: 2px; }
                video {
                  width: 100%; max-width: 1120px; max-height: 80vh; background: #000;
                  border-radius: 14px; box-shadow: 0 18px 48px rgba(0,0,0,0.65); outline: none;
                }
                .hint { margin-top: 10px; font-size: 12px; color: #8c8ca0; }
              </style>
              $hlsScriptTag
            </head>
            <body>
              <div class="header">
                <div>
                  <div class="brand">AniNya Web Cast</div>
                  <h1>$titleHtml</h1>
                  $epSubDiv
                </div>
              </div>
              <video id="player" controls autoplay playsinline></video>
              <div class="hint" id="status">Подключение потока...</div>
              <script>
                (function() {
                  var video = document.getElementById('player');
                  var status = document.getElementById('status');
                  var src = '/stream';
                  var isHls = ${if (isHls) "true" else "false"};
                  if (isHls && window.Hls && Hls.isSupported()) {
                    var hls = new Hls({ enableWorker: true, lowLatencyMode: false });
                    hls.loadSource(src);
                    hls.attachMedia(video);
                    hls.on(Hls.Events.MANIFEST_PARSED, function() {
                      status.textContent = 'HLS подключён';
                      video.play().catch(function(){});
                    });
                    hls.on(Hls.Events.ERROR, function(_, data) {
                      if (data && data.fatal) status.textContent = 'Ошибка HLS: ' + data.details;
                    });
                  } else {
                    video.src = src;
                    video.addEventListener('loadedmetadata', function() {
                      status.textContent = 'Воспроизведение готово';
                    });
                    video.play().catch(function(){});
                  }
                })();
              </script>
            </body>
            </html>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        writeSimpleResponse(output, 200, "OK", "text/html; charset=utf-8", html, headOnly)
    }

    private fun serveTargetUrl(
        targetUrl: String,
        streamHeaders: Map<String, String>,
        rangeHeader: String?,
        output: OutputStream,
        headOnly: Boolean,
    ) {
        if (MpvPlayerEngine.isLocalStreamUrl(targetUrl)) {
            serveLocalFile(targetUrl, rangeHeader, output, headOnly)
            return
        }
        if (!targetUrl.startsWith("http://", ignoreCase = true) && !targetUrl.startsWith("https://", ignoreCase = true)) {
            writeSimpleResponse(output, 403, "Forbidden", "text/plain", "Unsupported scheme".toByteArray(), headOnly)
            return
        }

        val reqBuilder = Request.Builder().url(targetUrl)
        streamHeaders.forEach { (k, v) ->
            val sanitized = v.replace("\r", "").replace("\n", "")
            reqBuilder.header(k, sanitized)
        }
        if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.header("Range", rangeHeader)
        }
        if (headOnly) {
            reqBuilder.head()
        } else {
            reqBuilder.get()
        }

        try {
            proxyClient.newCall(reqBuilder.build()).execute().use { upstream ->
                val contentType = upstream.header("Content-Type") ?: guessMimeType(targetUrl)
                val looksLikeHls = targetUrl.contains(".m3u8", ignoreCase = true) ||
                    contentType.contains("mpegurl", ignoreCase = true)

                if (looksLikeHls && upstream.isSuccessful && !headOnly) {
                    val bodyText = upstream.body.string()
                    if (bodyText.trimStart().startsWith("#EXTM3U")) {
                        val rewritten = rewriteHlsPlaylist(bodyText, upstream.request.url.toString())
                        val bytes = rewritten.toByteArray(Charsets.UTF_8)
                        writeSimpleResponse(output, 200, "OK", "application/vnd.apple.mpegurl; charset=utf-8", bytes, false)
                        return
                    } else {
                        val bytes = bodyText.toByteArray(Charsets.UTF_8)
                        writeSimpleResponse(output, upstream.code, upstream.message.ifBlank { "OK" }, contentType, bytes, false)
                        return
                    }
                }

                val statusText = upstream.message.ifBlank { if (upstream.code == 206) "Partial Content" else "OK" }
                val headerBlock = buildString {
                    append("HTTP/1.1 ${upstream.code} $statusText\r\n")
                    append("Content-Type: $contentType\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Accept-Ranges: ${upstream.header("Accept-Ranges") ?: "bytes"}\r\n")
                    upstream.header("Content-Range")?.let { append("Content-Range: $it\r\n") }
                    upstream.header("Content-Length")?.let { append("Content-Length: $it\r\n") }
                    append("Connection: close\r\n\r\n")
                }
                output.write(headerBlock.toByteArray(Charsets.US_ASCII))
                if (!headOnly) {
                    val buf = ByteArray(16 * 1024)
                    val stream = upstream.body.byteStream()
                    while (true) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Proxy upstream error for $targetUrl", e)
            writeSimpleResponse(output, 502, "Bad Gateway", "text/plain", "Upstream error".toByteArray(), headOnly)
        }
    }

    private fun serveLocalFile(
        rawUrl: String,
        rangeHeader: String?,
        output: OutputStream,
        headOnly: Boolean,
    ) {
        if (rawUrl.startsWith("fd://", ignoreCase = true) || rawUrl.startsWith("fdclose://", ignoreCase = true)) {
            writeSimpleResponse(output, 400, "Bad Request", "text/plain", "Direct FD streams cannot be cast".toByteArray(), headOnly)
            return
        }
        val path = if (rawUrl.startsWith("file://", ignoreCase = true)) {
            runCatching { URI(rawUrl).path }.getOrNull() ?: rawUrl.removePrefix("file://")
        } else {
            rawUrl
        }
        val file = runCatching { File(path).canonicalFile }.getOrNull()
        val allowedRoot = localRootDir?.canonicalFile
        if (
            file == null ||
            !file.exists() ||
            !file.isFile ||
            allowedRoot == null ||
            !file.path.startsWith(allowedRoot.path)
        ) {
            writeSimpleResponse(output, 404, "Not Found", "text/plain", "File not found".toByteArray(), headOnly)
            return
        }

        val mime = guessMimeType(file.name)
        if (file.extension.equals("m3u8", ignoreCase = true) && !headOnly) {
            val text = file.readText(Charsets.UTF_8)
            val rewritten = rewriteLocalHlsPlaylist(text, file.parentFile ?: allowedRoot)
            writeSimpleResponse(output, 200, "OK", "application/vnd.apple.mpegurl; charset=utf-8", rewritten.toByteArray(Charsets.UTF_8), false)
            return
        }

        val totalLen = file.length()
        var start = 0L
        var end = (totalLen - 1L).coerceAtLeast(0L)
        var partial = false

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", ignoreCase = true)) {
            val spec = rangeHeader.substringAfter('=').substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val startStr = spec.substring(0, dash).trim()
                val endStr = spec.substring(dash + 1).trim()
                val parsedStart = startStr.toLongOrNull()
                val parsedEnd = endStr.toLongOrNull()
                when {
                    parsedStart != null -> {
                        start = parsedStart.coerceIn(0L, end)
                        end = (parsedEnd ?: end).coerceIn(start, end)
                        partial = true
                    }
                    parsedEnd != null -> {
                        start = (totalLen - parsedEnd).coerceAtLeast(0L)
                        partial = true
                    }
                }
            }
        }

        val contentLen = (end - start + 1L).coerceAtLeast(0L)
        val statusLine = if (partial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
        val headerBlock = buildString {
            append("$statusLine\r\n")
            append("Content-Type: $mime\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (partial) {
                append("Content-Range: bytes $start-$end/$totalLen\r\n")
            }
            append("Content-Length: $contentLen\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headerBlock.toByteArray(Charsets.US_ASCII))
        if (!headOnly && contentLen > 0L) {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                val buf = ByteArray(16 * 1024)
                var remaining = contentLen
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val read = raf.read(buf, 0, toRead)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                    remaining -= read
                }
            }
        }
    }

    private fun writeSimpleResponse(
        output: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
        headOnly: Boolean,
    ) {
        val headerBlock = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headerBlock.toByteArray(Charsets.US_ASCII))
        if (!headOnly && body.isNotEmpty()) {
            output.write(body)
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        var prev = -1
        while (true) {
            val ch = input.read()
            if (ch == -1) return if (sb.isEmpty()) null else sb.toString()
            if (ch == '\n'.code) {
                if (prev == '\r'.code && sb.isNotEmpty()) {
                    sb.setLength(sb.length - 1)
                }
                return sb.toString()
            }
            sb.append(ch.toChar())
            prev = ch
            if (sb.length > 8192) return sb.toString()
        }
    }

    companion object {
        private const val TAG = "AniNyaCast"
        private const val SSDP_ADDR = "239.255.255.250"
        private const val SSDP_PORT = 1900
        private val HLS_URI_ATTR_REGEX = Regex("""URI="([^"]+)"""")

        internal fun encodeBase64Url(value: String): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))

        internal fun decodeBase64Url(encoded: String): String? = runCatching {
            String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8)
        }.getOrNull()

        internal fun resolveUrl(baseUrl: String, relativeOrAbsolute: String): String {
            val trimmed = relativeOrAbsolute.trim()
            if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
                return trimmed
            }
            return runCatching { URI(baseUrl).resolve(trimmed).toString() }.getOrDefault(trimmed)
        }

        internal fun rewriteHlsPlaylist(
            playlistText: String,
            baseUrl: String,
            proxyPathPrefix: String = "/proxy?u=",
        ): String {
            return playlistText.lineSequence().joinToString("\n") { rawLine ->
                val trimmed = rawLine.trim()
                when {
                    trimmed.isEmpty() -> rawLine
                    trimmed.startsWith("#") -> {
                        HLS_URI_ATTR_REGEX.replace(rawLine) { match ->
                            val resolved = resolveUrl(baseUrl, match.groupValues[1])
                            """URI="${proxyPathPrefix}${encodeBase64Url(resolved)}""""
                        }
                    }
                    else -> {
                        val resolved = resolveUrl(baseUrl, trimmed)
                        "${proxyPathPrefix}${encodeBase64Url(resolved)}"
                    }
                }
            }
        }

        private fun rewriteLocalHlsPlaylist(playlistText: String, baseDir: File): String {
            return playlistText.lineSequence().joinToString("\n") { rawLine ->
                val trimmed = rawLine.trim()
                when {
                    trimmed.isEmpty() -> rawLine
                    trimmed.startsWith("#") -> {
                        HLS_URI_ATTR_REGEX.replace(rawLine) { match ->
                            val target = File(baseDir, match.groupValues[1]).absolutePath
                            """URI="/proxy?u=${encodeBase64Url(target)}""""
                        }
                    }
                    else -> {
                        val target = if (trimmed.startsWith("/")) trimmed else File(baseDir, trimmed).absolutePath
                        "/proxy?u=${encodeBase64Url(target)}"
                    }
                }
            }
        }

        private fun parseQueryParam(query: String, key: String): String? {
            if (query.isBlank()) return null
            return query.split('&')
                .firstOrNull { it.startsWith("$key=") }
                ?.substringAfter('=')
                ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
        }

        internal fun findLanIpv4Address(): String? {
            val candidates = mutableListOf<Pair<Int, String>>()
            runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                while (interfaces.hasMoreElements()) {
                    val nif = interfaces.nextElement()
                    if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                    val name = nif.name.lowercase()
                    val priority = when {
                        name.startsWith("wlan") -> 0
                        name.startsWith("eth") -> 1
                        name.startsWith("ap") || name.startsWith("swlan") -> 2
                        else -> 3
                    }
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                            addr.hostAddress?.let { ip -> candidates += priority to ip }
                        }
                    }
                }
            }
            return candidates.minByOrNull { it.first }?.second
        }

        private fun guessMimeType(urlOrName: String): String = when {
            urlOrName.contains(".m3u8", ignoreCase = true) -> "application/vnd.apple.mpegurl"
            urlOrName.contains(".mp4", ignoreCase = true) -> "video/mp4"
            urlOrName.contains(".mkv", ignoreCase = true) -> "video/x-matroska"
            urlOrName.contains(".webm", ignoreCase = true) -> "video/webm"
            urlOrName.contains(".ts", ignoreCase = true) -> "video/mp2t"
            urlOrName.contains(".m4s", ignoreCase = true) -> "video/iso.segment"
            urlOrName.contains(".key", ignoreCase = true) || urlOrName.contains(".bin", ignoreCase = true) -> "application/octet-stream"
            else -> "video/mp4"
        }

        private fun buildDidlLiteMetadata(title: String, streamUrl: String, mime: String): String = """
            <DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">
              <item id="0" parentID="-1" restricted="1">
                <dc:title>${escapeXml(title)}</dc:title>
                <upnp:class>object.item.videoItem</upnp:class>
                <res protocolInfo="http-get:*:$mime:*">${escapeXml(streamUrl)}</res>
              </item>
            </DIDL-Lite>
        """.trimIndent()

        private fun escapeXml(text: String): String = text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

        private fun escapeHtml(text: String): String = escapeXml(text)
    }
}
