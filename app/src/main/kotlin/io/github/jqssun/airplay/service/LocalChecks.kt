// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.service

import androidx.media3.common.PlaybackException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal enum class LocalProblem(val stage: String, val hint: String) {
    SMB_LOGIN("共享登录", "核对 Mac 地址、共享名称、账户和读取权限。"),
    SMB_READ("影片读取", "确认电脑仍在线且文件未变更。先刷新目录，再从原位置重试。"),
    CLIP_SEND("短片传输", "检查剩余空间和家庭网络，重新配对后再发一部短片。"),
    CLIP_LIMIT("短片时长", "请选择 10 分钟以内、256 MiB 以内的 MP4、MOV 或 M4V。"),
    FORMAT("视频格式", "电视未能识别片源。可在 Mac 用 QuickTime 导出兼容性更好的 H.264 版本。"),
    VIDEO("画面解码", "试播内置样片。若样片正常，换用 H.264 视频或降低片源分辨率。"),
    AUDIO("声音输出", "检查电视声音输出。若有其他可用音轨，尝试切换音轨或使用 AAC。"),
    ACCESS("片源访问", "请确认链接未过期且无需登录。受限内容请回原应用播放。"),
    NETWORK("网络读取", "确认发送设备在线，检查网络后再试。可使用双向连接测试对比。"),
    OTHER("本地播放", "先试播放本机样片，再换用普通 H.264 与 AAC 的 MP4 对比。");

    companion object {
        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        fun playback(error: PlaybackException) = when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> ACCESS
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> NETWORK
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> AUDIO
            PlaybackException.ERROR_CODE_DECODING_FAILED, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                if ((error as? androidx.media3.exoplayer.ExoPlaybackException)?.rendererFormat
                        ?.sampleMimeType?.startsWith("audio/") == true) AUDIO else VIDEO
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> FORMAT
            else -> OTHER
        }
    }
}

internal enum class Source(val label: String) { LIBRARY("媒体库"), CLIP("短片"), LINK("直链"), RENDERER("DLNA"), SAMPLE("试播") }
internal data class LocalResult(val source: Source, val problem: LocalProblem) {
    fun summary() = "${source.label} · ${problem.stage}\n${problem.hint}"
}

internal class LocalChecks {
    private val list = MutableStateFlow<List<LocalResult>>(emptyList())
    val issues = list.asStateFlow()
    fun record(source: Source, problem: LocalProblem) {
        val result = LocalResult(source, problem)
        list.update { (listOf(result) + it.filterNot { entry -> entry == result }).take(5) }
    }
    fun clear() { list.value = emptyList() }
}

internal fun CastReport.summary(): String = buildString {
    appendLine("${mode.label} · ${durationMs / 1000} 秒 · ${end?.label ?: "进行中"}")
    appendLine(issue ?: if (durationMs < 2000) "采样时间较短" else "未发现明显异常")
    if (mode == CastMode.MIRROR) {
        appendLine("输入 ${mirror.input} 帧，解码 ${mirror.output} 帧，丢帧 ${mirror.drops} 帧，异常 ${mirror.errors} 次")
        appendLine(mirror.timing)
    }
    if (mode == CastMode.VIDEO) appendLine("等待 $bufferMs 毫秒，重试 $retries 次，恢复 $resumed 次")
    if (audioSampled) appendLine("声音缓冲不足 $underruns 次，解码异常 $audioErrors 次")
    appendLine(quality.linkSummary)
    quality.waitSummary?.let { appendLine(it) }
    append(advice)
}
