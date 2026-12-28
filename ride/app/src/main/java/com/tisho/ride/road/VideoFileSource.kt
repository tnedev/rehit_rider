package com.tisho.ride.road

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec

/** Lets the player read a [VideoFile], whether it is one file or in pieces on a memory card. */
@OptIn(UnstableApi::class)
class VideoFileSource(private val video: VideoFile) : BaseDataSource(false) {
    private var reader: VideoFile.Reader? = null
    private var uri: Uri? = null
    private var pos = 0L
    private var left = 0L

    override fun open(spec: DataSpec): Long {
        transferInitializing(spec)
        val r = video.Reader().also { reader = it }
        uri = spec.uri
        pos = spec.position
        if (pos > r.length) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        left = if (spec.length == C.LENGTH_UNSET.toLong()) r.length - pos else minOf(spec.length, r.length - pos)
        transferStarted(spec)
        return left
    }

    override fun read(b: ByteArray, offset: Int, n: Int): Int {
        if (n == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val got = reader!!.read(pos, b, offset, minOf(n.toLong(), left).toInt())
        if (got < 0) return C.RESULT_END_OF_INPUT
        pos += got; left -= got
        bytesTransferred(got)
        return got
    }

    override fun getUri() = uri

    override fun close() {
        val was = reader ?: return
        reader = null; uri = null
        was.close()
        transferEnded()
    }
}
