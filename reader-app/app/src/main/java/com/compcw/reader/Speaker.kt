package com.compcw.reader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.Locale

data class Sentence(val s: Int, val e: Int, val text: String)

/** 책 읽어주기. 태블릿에 들어 있는 음성(TTS)을 써서 인터넷 없이도 읽는다. */
class Speaker(private val ctx: Context, private val page: Page) {
    /** 책 화면에 부탁하는 일 */
    interface Page {
        fun sentences(from: Int, done: (List<Sentence>) -> Unit)
        fun say(s: Sentence?)
        fun follow(off: Int)
        /** 다음 장을 연다. 다 열리면 startHere 가 불린다. 마지막 장이면 false. */
        fun nextChapter(): Boolean
        fun message(text: String)
        fun needVoice()
        fun rateChanged(rate: Int)
    }

    /** 듣기 막대가 떠 있는지 */
    var open by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    var rate by mutableIntStateOf(100)
    /** 0 = 끔, -1 = 이 장까지, 그 밖에는 분 */
    var timer by mutableIntStateOf(0)
        private set

    private val ui = Handler(Looper.getMainLooper())
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private var tts: TextToSpeech? = null
    private var list = emptyList<Sentence>()
    private var at = 0
    private var first = 0
    private var gen = 0 // 새로 시작할 때마다 늘려서, 늦게 오는 옛 소식을 버린다
    private var stopAt = 0L

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(ATTR)
        .setOnAudioFocusChangeListener { c -> if (c < 0) ui.post { pause() } }
        .build()
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = pause()
    }
    private var listening = false

    fun start(from: Int) {
        open = true
        if (tts != null) {
            speakFrom(from)
            return
        }
        tts = TextToSpeech(ctx.applicationContext) { ok -> ui.post { ready(ok, from) } }
    }

    private fun ready(ok: Int, from: Int) {
        val t = tts ?: return
        val lang = if (ok == TextToSpeech.SUCCESS) t.setLanguage(Locale.KOREA) else TextToSpeech.LANG_NOT_SUPPORTED
        Log.i("Reader", "tts engine=${t.defaultEngine} init=$ok ko=$lang")
        if (lang < TextToSpeech.LANG_AVAILABLE) {
            close()
            page.needVoice()
            return
        }
        t.setAudioAttributes(ATTR)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) = on(id) { began(it) }
            override fun onDone(id: String) = on(id) { if (it == list.lastIndex) chapterEnd() }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) = failed(id)
            override fun onError(id: String, code: Int) = failed(id)
            override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) =
                on(id) { list.getOrNull(it)?.let { s -> page.follow(s.s + start) } }
        })
        speakFrom(from)
    }

    private fun on(id: String, work: (Int) -> Unit) {
        ui.post {
            val (g, i) = id.split(':').map { it.toInt() }
            if (g == gen && playing) work(i)
        }
    }

    private fun failed(id: String) = on(id) {
        pause()
        page.message("읽어주기가 멈췄어요. 다시 눌러 주세요.")
    }

    /** 이 장의 from 글자부터 읽는다. */
    fun speakFrom(from: Int) {
        val g = halt()
        page.sentences(from) { l ->
            if (g != gen || !open) return@sentences
            list = l
            if (l.isEmpty()) {
                playing = true
                chapterEnd()
            } else {
                play(0)
            }
        }
    }

    private fun halt(): Int {
        gen++
        tts?.stop()
        return gen
    }

    private fun play(i: Int) {
        halt()
        if (!playing || !listening) {
            if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                page.message("다른 소리가 나고 있어요.")
                return
            }
            ContextCompat.registerReceiver(ctx, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            listening = true
            now = this
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, SpeakService::class.java)) }
        }
        playing = true
        at = i
        first = i
        queue(i)
        queue(i + 1) // 다음 문장을 미리 넣어 두면 사이가 끊기지 않는다
    }

    private fun queue(i: Int) {
        val s = list.getOrNull(i) ?: return
        tts?.setSpeechRate(rate / 100f)
        tts?.speak(s.text, TextToSpeech.QUEUE_ADD, null, "$gen:$i")
    }

    private fun began(i: Int) {
        if (stopAt > 0 && System.currentTimeMillis() >= stopAt) {
            Log.i("Reader", "sleep: time")
            pause()
            setSleep(0)
            return
        }
        at = i
        page.say(list[i])
        Log.d("Reader", "say $gen:$i")
        if (i != first) queue(i + 1) // 처음 두 문장은 play 가 넣었다
    }

    private fun chapterEnd() {
        if (timer == -1) {
            Log.i("Reader", "sleep: chapter")
            pause()
            setSleep(0)
            return
        }
        list = emptyList()
        if (!page.nextChapter()) {
            close()
            page.message("책을 끝까지 읽었어요")
        }
    }

    fun pause() {
        halt()
        playing = false
        if (listening) {
            listening = false
            ctx.unregisterReceiver(unplugged)
            audio.abandonAudioFocusRequest(focus)
        }
        if (now === this) now = null
        // 켜자마자 끄면 안드로이드가 오류로 보므로 잠깐 뒤에 끈다
        ui.postDelayed({ if (now == null) ctx.stopService(Intent(ctx, SpeakService::class.java)) }, 1500)
    }

    fun toggle(from: Int) {
        when {
            playing -> pause()
            list.isEmpty() -> speakFrom(from)
            else -> play(at.coerceIn(list.indices))
        }
    }

    /** 멈춘 동안 다른 쪽으로 갔으면, 다시 누를 때 그 쪽부터 읽는다. */
    fun forget() {
        if (!playing) list = emptyList()
    }

    fun skip(d: Int) {
        if (list.isNotEmpty()) play((at + d).coerceIn(list.indices))
    }

    fun changeRate(r: Int) {
        rate = r.coerceIn(60, 220)
        page.rateChanged(rate)
        if (playing && list.isNotEmpty()) play(at)
    }

    fun setSleep(t: Int) {
        timer = t
        stopAt = if (t > 0) System.currentTimeMillis() + t * 60_000L else 0
    }

    /** 듣기를 끝내고 막대를 닫는다. */
    fun close() {
        pause()
        setSleep(0)
        list = emptyList()
        open = false
        page.say(null)
    }

    fun release() {
        pause()
        tts?.shutdown()
        tts = null
    }

    companion object {
        /** 지금 소리를 내는 것. 알림의 '멈춤'이 쓴다. */
        var now: Speaker? = null
        private val ATTR: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    }
}

/** 화면이 꺼지거나 다른 앱으로 가도 읽기가 끊기지 않게 하는 알림 서비스 */
class SpeakService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("speak", "책 읽어주기", NotificationManager.IMPORTANCE_LOW))
        val flag = PendingIntent.FLAG_IMMUTABLE
        val stop = PendingIntent.getService(this, 1, Intent(this, SpeakService::class.java).setAction("stop"), flag)
        val back = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flag)
        val n = Notification.Builder(this, "speak")
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle("책을 읽어 주는 중").setContentIntent(back).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "멈춤", stop).build())
            .build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (i?.action == "stop" || Speaker.now == null) {
            Speaker.now?.pause()
            stopSelf()
        }
        return START_NOT_STICKY
    }
}
