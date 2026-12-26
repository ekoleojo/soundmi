package com.shiftandchangemedia.soundmi.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import jcifs.smb.SmbRandomAccessFile
import java.io.IOException
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

data class SmbAuth(
    val username: String = "",
    val password: String = "",
    val domain: String = ""
)

object TrackAuthRegistry {
    private val headersByUri = ConcurrentHashMap<String, Map<String, String>>()
    private val smbAuthByPrefix = ConcurrentHashMap<String, SmbAuth>()

    fun registerHeaders(uri: String, headers: Map<String, String>) {
        if (headers.isNotEmpty()) {
            headersByUri[uri] = headers
        }
    }

    fun getHeaders(uri: String): Map<String, String> = headersByUri[uri] ?: emptyMap()

    fun registerSmbAuth(uri: String, auth: SmbAuth) {
        smbAuthByPrefix[uri] = auth
        // Also register host/share prefix for child files
        runCatching {
            val parsed = Uri.parse(uri)
            val host = parsed.host ?: return@runCatching
            smbAuthByPrefix["smb://$host"] = auth
        }
    }

    fun getSmbAuth(uri: String): SmbAuth {
        smbAuthByPrefix[uri]?.let { return it }
        runCatching {
            val parsed = Uri.parse(uri)
            val host = parsed.host
            if (host != null) {
                smbAuthByPrefix["smb://$host"]?.let { return it }
            }
        }
        return SmbAuth()
    }

    fun buildCifsContext(auth: SmbAuth): CIFSContext {
        val props = Properties().apply {
            setProperty("jcifs.smb.client.minVersion", "SMB202")
            setProperty("jcifs.smb.client.maxVersion", "SMB311")
            setProperty("jcifs.smb.client.enableSMB2", "true")
            setProperty("jcifs.smb.client.responseTimeout", "15000")
            setProperty("jcifs.smb.client.connTimeout", "10000")
        }
        val base = BaseContext(PropertyConfiguration(props))
        return if (auth.username.isBlank()) {
            base.withGuestCrendentials()
        } else {
            base.withCredentials(
                NtlmPasswordAuthenticator(
                    auth.domain.ifBlank { null },
                    auth.username,
                    auth.password
                )
            )
        }
    }
}

@OptIn(UnstableApi::class)
class SmbDataSource : BaseDataSource(/* isNetwork = */ true) {
    private var currentUri: Uri? = null
    private var raf: SmbRandomAccessFile? = null
    private var bytesRemaining: Long = 0
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        currentUri = uri
        transferInitializing(dataSpec)

        val uriStr = uri.toString()
        val auth = TrackAuthRegistry.getSmbAuth(uriStr)
        val cifsContext = TrackAuthRegistry.buildCifsContext(auth)

        val smbFile = SmbFile(uriStr, cifsContext)
        val totalLen = smbFile.length()
        if (dataSpec.position > totalLen) {
            throw IOException("SMB seek position beyond EOF")
        }
        val randomAccess = SmbRandomAccessFile(smbFile, "r")
        if (dataSpec.position > 0) {
            randomAccess.seek(dataSpec.position)
        }
        raf = randomAccess
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else {
            totalLen - dataSpec.position
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val toRead = min(length.toLong(), bytesRemaining).toInt()
        val readCount = raf?.read(buffer, offset, toRead) ?: -1
        if (readCount == -1) return C.RESULT_END_OF_INPUT
        bytesRemaining -= readCount
        bytesTransferred(readCount)
        return readCount
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        try {
            raf?.close()
        } finally {
            raf = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}

@OptIn(UnstableApi::class)
class SoundmiDataSourceFactory(private val context: Context) : DataSource.Factory {
    override fun createDataSource(): DataSource {
        return RoutingDataSource(context.applicationContext)
    }

    private class RoutingDataSource(private val appContext: Context) : DataSource {
        private var delegate: DataSource? = null
        private val listeners = mutableListOf<androidx.media3.datasource.TransferListener>()

        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
            listeners.add(transferListener)
            delegate?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val uriStr = dataSpec.uri.toString()
            val scheme = dataSpec.uri.scheme?.lowercase() ?: ""
            val ds: DataSource = when (scheme) {
                "smb" -> SmbDataSource()
                "http", "https" -> {
                    val httpFactory = DefaultHttpDataSource.Factory()
                        .setUserAgent("Soundmi/1.0 (Android TV)")
                        .setAllowCrossProtocolRedirects(true)
                        .setConnectTimeoutMs(15_000)
                        .setReadTimeoutMs(20_000)
                    val headers = TrackAuthRegistry.getHeaders(uriStr)
                    if (headers.isNotEmpty()) {
                        httpFactory.setDefaultRequestProperties(headers)
                    }
                    httpFactory.createDataSource()
                }
                else -> DefaultDataSource.Factory(appContext).createDataSource()
            }
            listeners.forEach { ds.addTransferListener(it) }
            delegate = ds
            return ds.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        }

        override fun getUri(): Uri? = delegate?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            delegate?.responseHeaders ?: emptyMap()

        override fun close() {
            try {
                delegate?.close()
            } finally {
                delegate = null
            }
        }
    }
}
