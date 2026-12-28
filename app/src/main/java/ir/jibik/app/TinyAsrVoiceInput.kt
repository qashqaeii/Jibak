package ir.jibik.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.graphics.Color
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** Only this JNI bridge is used: no Android SpeechRecognizer / Google dependency. */
internal object TinyAsrNative {
    val session = Mutex()
    val inference = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    val isAvailable: Boolean = runCatching { System.loadLibrary("jibik_tinyasr") }.isSuccess
    external fun stream(modelPath: String, vadPath: String, bridge: TinyAsrStreamBridge): String
    external fun transcribe(modelPath: String, vadPath: String, pcm: ShortArray): String
}

/** Bounded by the 30-second capture limit; JNI consumes chunks on its dedicated worker. */
internal class TinyAsrStreamBridge(private val preview: (String) -> Unit) {
    private val queue = java.util.concurrent.LinkedBlockingQueue<ShortArray>()
    fun offer(chunk: ShortArray) { queue.offer(chunk) }
    fun finish() { queue.offer(ShortArray(0)) }
    @androidx.annotation.Keep fun nextChunk(): ShortArray = queue.take()
    @androidx.annotation.Keep fun publish(text: String) = preview(text)
}

/** Captures no more than 30 seconds to a temporary in-memory buffer. */
@SuppressLint("MissingPermission")
private fun recordPcm(
    stop: AtomicBoolean,
    onRecorder: (AudioRecord?) -> Unit,
    onChunk: (ShortArray) -> Unit,
    onLevel: (List<Float>, Int) -> Unit,
): Unit {
    val min = AudioRecord.getMinBufferSize(
        16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
    )
    require(min > 0) { "این دستگاه ضبط ۱۶ کیلوهرتز را پشتیبانی نمی‌کند." }
    val recorder = AudioRecord(
        MediaRecorder.AudioSource.MIC, 16_000,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        maxOf(4_096, min),
    )
    var total = 0
    var voiced = 0
    var silence = 0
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
            val chunk = buffer.copyOf(n)
            onChunk(chunk)
            total += n
            val rms = kotlin.math.sqrt((0 until n).sumOf { buffer[it].toDouble() * buffer[it] } / n) / 32768.0
            val envelope = (0 until n step 256).map { start ->
                val end = minOf(start + 256, n)
                val energy = kotlin.math.sqrt((start until end).sumOf { buffer[it].toDouble() * buffer[it] } / (end - start)) / 32768.0
                ((20.0 * kotlin.math.log10(energy.coerceAtLeast(0.00001)) + 55.0) / 45.0).toFloat().coerceIn(0f, 1f)
            }
            onLevel(envelope, total / 16000)
            if (rms > 0.012) { voiced += n; silence = 0 } else silence += n
            if (voiced >= 8000 && silence >= 32000) break
        }
    } finally {
        onRecorder(null)
        runCatching {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        }
        recorder.release()
    }
    if (total < 8_000) error("برای تشخیص، حداقل نیم ثانیه صحبت کن.")

}

@Composable
internal fun TinyAsrVoiceInput(
    enabled: Boolean,
    hint: String = "برای ورود اطلاعات صحبت کن",
    autoStart: Boolean = false,
    onRecognized: (String) -> Unit,
) {
    val latestResult by rememberUpdatedState(onRecognized)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stop = remember { AtomicBoolean(false) }
    val recorder = remember { AtomicReference<AudioRecord?>(null) }
    var currentJob by remember { mutableStateOf<Job?>(null) }
    var recording by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var levels by remember { mutableStateOf(List(25) { 0f }) }
    var seconds by remember { mutableStateOf(0) }
    var percent by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("پردازش خصوصی روی گوشی") }
    var liveText by remember { mutableStateOf("") }
    var lastTranscript by remember { mutableStateOf<String?>(null) }

    val beginRecording: () -> Unit = begin@{
        if (busy || recording || !enabled) return@begin
        if (!TinyAsrNative.isAvailable) {
            status = "کتابخانه بومی TinyASR در این نسخه نصب نشده است."
            return@begin
        }
        if (!TinyAsrNative.session.tryLock()) {
            status = "ورود صوتی دیگری در حال اجراست."
            return@begin
        }
        stop.set(false)
        failed = false
        levels = List(25) { 0f }
        seconds = 0
        percent = 0
        lastTranscript = null
        liveText = ""
        busy = true
        currentJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                status = "آماده‌سازی مدل فارسی..."
                val ready = withContext(Dispatchers.IO) {
                    TinyAsrAssets.ensure(context.applicationContext) { value -> percent = value }
                }
                recording = true
                busy = false
                status = "در حال شنیدن... برای پایان روی توقف بزن."
                val result = kotlinx.coroutines.coroutineScope {
                    val bridge = TinyAsrStreamBridge { text ->
                        if (!stop.get()) liveText = text
                    }
                    val decoding = async(TinyAsrNative.inference) {
                        TinyAsrNative.stream(ready.model, ready.vad, bridge)
                    }
                    try {
                        withContext(Dispatchers.IO) {
                            recordPcm(stop, { active -> recorder.set(active) }, bridge::offer) { level, elapsed ->
                                levels = (levels + level).takeLast(25)
                                seconds = elapsed
                            }
                        }
                    } finally {
                        bridge.finish()
                    }
                    recording = false
                    busy = true
                    status = "در حال نهایی‌سازی متن..."
                    decoding.await()
                }
                if (result.startsWith("TINYASR_ERROR:")) {
                    error(result.removePrefix("TINYASR_ERROR:"))
                }
                if (result.isBlank()) {
                    failed = true
                    status = "گفتار قابل تشخیصی دریافت نشد. دوباره امتحان کن."
                } else {
                    lastTranscript = result
                    latestResult(result)
                    status = "متن آماده است؛ پیش از ذخیره بررسی کن."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failed = true
                status = "تشخیص گفتار انجام نشد. دوباره تلاش کن."
            } finally {
                recording = false
                busy = false
                recorder.set(null)
                TinyAsrNative.session.unlock()
            }
        }
    }
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { allowed ->
        if (allowed) beginRecording()
        else { failed = true; status = "اجازه دسترسی به میکروفون داده نشد." }
    }

    LaunchedEffect(Unit) {
        if (autoStart && enabled) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) beginRecording()
            else permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stop.set(true)
            runCatching { recorder.get()?.stop() }
            currentJob?.cancel()
        }
    }

    val active = recording || busy
    val accent = if (recording) Color(0xFFDC4148) else JibikStyle.forest
    val shape = RoundedCornerShape(18.dp)
    val startOrStop: () -> Unit = {
        if (recording) {
            stop.set(true)
            runCatching { recorder.get()?.stop() }
            status = "در حال پایان ضبط..."
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            beginRecording()
        } else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    Column(
        Modifier.fillMaxWidth()
            .background(accent.copy(alpha = 0.035f), shape)
            .border(1.dp, accent.copy(alpha = if (recording) 0.8f else 0.16f), shape)
            .padding(if (active) 14.dp else 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (active) {
            Text(
                if (recording) "●  در حال ضبط  •  %02d:%02d".format(seconds / 60, seconds % 60) else status,
                modifier = Modifier.background(accent.copy(alpha = 0.09f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp),
                fontSize = 12.sp, color = accent,
            )
        }
        if (recording || !busy) {
            Box(
                Modifier.size(if (active) 80.dp else 56.dp)
                    .background(accent.copy(alpha = 0.10f), CircleShape)
                    .border(1.dp, accent.copy(alpha = 0.20f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                IconButton(
                    enabled = enabled,
                    onClick = startOrStop,
                    modifier = Modifier.size(if (active) 64.dp else 48.dp).background(accent, CircleShape),
                ) {
                    Canvas(Modifier.size(26.dp).semantics { contentDescription = if (recording) "پایان ضبط" else "شروع ضبط" }) {
                        val w = size.width; val h = size.height
                        if (recording) drawRoundRect(Color.White, Offset(w*.24f,h*.24f), Size(w*.52f,h*.52f), CornerRadius(w*.09f))
                        else {
                            drawRoundRect(Color.White, Offset(w*.36f,h*.08f), Size(w*.28f,h*.53f), CornerRadius(w*.14f))
                            drawArc(Color.White, 0f, 180f, false, Offset(w*.22f,h*.26f), Size(w*.56f,h*.48f), style = Stroke(w*.075f, cap = StrokeCap.Round))
                            drawLine(Color.White, Offset(w*.5f,h*.74f), Offset(w*.5f,h*.92f), w*.075f, StrokeCap.Round)
                        }
                    }
                }
            }
        }
        if (recording) {
            val animated = levels.map { level -> animateFloatAsState(level, tween(110), label = "voice level").value }
            Canvas(Modifier.widthIn(max = 220.dp).fillMaxWidth().height(44.dp)) {
                val step = size.width / animated.size
                animated.forEachIndexed { index, level ->
                    val h = size.height * (0.07f + level * 0.93f)
                    val x = step * (index + .5f)
                    drawLine(accent, Offset(x, (size.height-h)/2), Offset(x, (size.height+h)/2), step*.43f, StrokeCap.Round)
                }
            }
            Text("صحبت کن؛ برای پایان دکمه قرمز را بزن.", fontSize = 12.sp, color = JibikStyle.muted)
        } else if (busy) {
            if (percent in 1..99) {
                LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth(), color = accent)
                Text("$percent٪", fontSize = 12.sp, color = accent)
            } else CircularProgressIndicator(Modifier.size(28.dp), color = accent)
        } else {
            Text(if (lastTranscript == null) hint else "برای ضبط دوباره روی میکروفون بزن.", fontSize = 12.sp, color = JibikStyle.muted)
        }
        if (active) TextButton(onClick = {
            stop.set(true)
            runCatching { recorder.get()?.stop() }
            currentJob?.cancel()
            liveText = ""
            status = "ورود صوتی لغو شد."
        }) { Text("لغو") }
        if (!active && (failed || lastTranscript != null)) {
            Text(status, fontSize = 12.sp, color = if (failed) Color(0xFFB3261E) else JibikStyle.muted)
        }
        val preview = lastTranscript ?: liveText
        if (preview.isNotBlank()) {
            Text(if (lastTranscript != null) "متن آماده" else "متن زنده", fontSize = 11.sp, color = JibikStyle.muted)
            Text(preview, modifier = Modifier.fillMaxWidth().background(JibikStyle.forest.copy(alpha = 0.06f), RoundedCornerShape(10.dp)).padding(10.dp), fontSize = 14.sp, color = JibikStyle.ink, lineHeight = 22.sp)
        }
    }
}

/** Global entry opens the same editable transaction draft, never saves automatically. */
@Composable
internal fun JibikGlobalVoiceButton(onClick: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        containerColor = JibikStyle.forest,
        contentColor = androidx.compose.ui.graphics.Color.White,
        icon = {
            Canvas(Modifier.size(22.dp).semantics { contentDescription = "میکروفون" }) {
                val w = size.width; val h = size.height
                val ink = androidx.compose.ui.graphics.Color.White
                drawRoundRect(ink, Offset(w*.36f,h*.08f), Size(w*.28f,h*.53f), CornerRadius(w*.14f))
                drawArc(ink, 0f, 180f, false, Offset(w*.22f,h*.26f), Size(w*.56f,h*.48f), style = Stroke(w*.075f, cap = StrokeCap.Round))
                drawLine(ink, Offset(w*.5f,h*.74f), Offset(w*.5f,h*.92f), w*.075f, StrokeCap.Round)
            }
        },
        text = { Text("ثبت صوتی") },
    )
}
