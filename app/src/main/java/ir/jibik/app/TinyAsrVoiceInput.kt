package ir.jibik.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** Only this JNI bridge is used: no Android SpeechRecognizer / Google dependency. */
internal object TinyAsrNative {
    val isAvailable: Boolean = runCatching { System.loadLibrary("jibik_tinyasr") }.isSuccess
    external fun transcribe(modelPath: String, vadPath: String, pcm: ShortArray): String
}

/** Captures no more than 30 seconds to a temporary in-memory buffer. */
@SuppressLint("MissingPermission")
private fun recordPcm(
    stop: AtomicBoolean,
    onRecorder: (AudioRecord?) -> Unit,
): ShortArray {
    val min = AudioRecord.getMinBufferSize(
        16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
    )
    require(min > 0) { "این دستگاه ضبط ۱۶ کیلوهرتز را پشتیبانی نمی‌کند." }
    val recorder = AudioRecord(
        MediaRecorder.AudioSource.MIC, 16_000,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        maxOf(4_096, min),
    )
    val pieces = ArrayList<ShortArray>()
    var total = 0
    try {
        check(recorder.state == AudioRecord.STATE_INITIALIZED) { "میکروفون راه‌اندازی نشد." }
        recorder.startRecording()
        check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "ضبط صدا شروع نشد." }
        onRecorder(recorder)
        val buffer = ShortArray(2_048)
        while (!stop.get() && total < 16_000 * 30) {
            val n = recorder.read(buffer, 0, minOf(buffer.size, 16_000 * 30 - total))
            if (stop.get()) break
            check(n >= 0) { "خواندن از میکروفون ناموفق بود: $n" }
            if (n == 0) continue
            pieces.add(buffer.copyOf(n))
            total += n
        }
    } finally {
        onRecorder(null)
        runCatching {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        }
        recorder.release()
    }
    if (total < 8_000) error("برای تشخیص، حداقل نیم ثانیه صحبت کن.")
    return ShortArray(total).also { pcm ->
        var position = 0
        for (piece in pieces) {
            piece.copyInto(pcm, position)
            position += piece.size
        }
    }
}

@Composable
internal fun TinyAsrVoiceInput(
    enabled: Boolean,
    onRecognized: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stop = remember { AtomicBoolean(false) }
    var recorder by remember { mutableStateOf<AudioRecord?>(null) }
    var currentJob by remember { mutableStateOf<Job?>(null) }
    var recording by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var percent by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("آزمایش مدل فارسی TinyASR تلگرام • پردازش روی گوشی") }
    var lastTranscript by remember { mutableStateOf<String?>(null) }

    val beginRecording: () -> Unit = begin@{
        if (busy || recording || !enabled) return@begin
        if (!TinyAsrNative.isAvailable) {
            status = "کتابخانه بومی TinyASR در این نسخه نصب نشده است."
            return@begin
        }
        stop.set(false)
        busy = true
        currentJob = scope.launch {
            try {
                status = "آماده‌سازی مدل فارسی..."
                val ready = withContext(Dispatchers.IO) {
                    TinyAsrAssets.ensure(context.applicationContext) { value -> percent = value }
                }
                recording = true
                busy = false
                status = "در حال شنیدن... برای پایان روی توقف بزن."
                val pcm = withContext(Dispatchers.IO) {
                    recordPcm(stop) { active -> recorder = active }
                }
                recording = false
                busy = true
                status = "در حال تبدیل گفتار به متن روی دستگاه..."
                val result = withContext(Dispatchers.Default) {
                    TinyAsrNative.transcribe(ready.model, ready.vad, pcm)
                }
                if (result.startsWith("TINYASR_ERROR:")) {
                    error(result.removePrefix("TINYASR_ERROR:"))
                }
                if (result.isBlank()) {
                    status = "گفتار قابل تشخیصی دریافت نشد. دوباره امتحان کن."
                } else {
                    lastTranscript = result
                    onRecognized(result)
                    status = "متن به فرم منتقل شد؛ قبل از ثبت مبلغ و توضیحات را بررسی کن."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = "خطای تشخیص گفتار: " + (error.message ?: "خطای نامشخص")
            } finally {
                recording = false
                busy = false
                recorder = null
            }
        }
    }
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { allowed ->
        if (allowed) beginRecording()
        else status = "اجازه دسترسی به میکروفون داده نشد."
    }

    DisposableEffect(Unit) {
        onDispose {
            stop.set(true)
            runCatching { recorder?.stop() }
            currentJob?.cancel()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                enabled = enabled && (!busy || recording),
                onClick = {
                    if (recording) {
                        stop.set(true)
                        runCatching { recorder?.stop() }
                        status = "در حال پایان ضبط..."
                    } else if (ContextCompat.checkSelfPermission(
                            context, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                    ) beginRecording()
                    else permission.launch(Manifest.permission.RECORD_AUDIO)
                },
            ) { Text(if (recording) "توقف ضبط" else "ورود صوتی آزمایشی") }
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = JibikStyle.forest)
        }
        Text(status + if (busy && percent in 1..99) " ($percent٪)" else "",
            fontSize = 12.sp, color = JibikStyle.muted, lineHeight = 18.sp)
        lastTranscript?.let {
            Text("متن تشخیص‌داده‌شده: $it", fontSize = 12.sp,
                color = JibikStyle.ink, lineHeight = 19.sp)
        }
    }
}
