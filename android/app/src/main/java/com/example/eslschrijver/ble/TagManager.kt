package com.example.eslschrijver.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import com.example.eslschrijver.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class KnownTag(val address: String, val name: String)

data class FoundTag(val device: BluetoothDevice, val name: String, val rssi: Int)

sealed interface TagState {
    data object Idle : TagState
    data class Busy(val text: String, val percent: Int? = null) : TagState
    /** Het lampje is aan; de verbinding blijft open tot een volgende opdracht. */
    data class Lit(val text: String) : TagState
    data class Done(val text: String) : TagState
    data class Failed(val text: String) : TagState
}

data class LedColor(val red: Boolean, val green: Boolean, val blue: Boolean) {
    val isOff get() = this == OFF

    companion object {
        val OFF = LedColor(red = false, green = false, blue = false)
    }
}

/** Zoekt tags en voert één opdracht tegelijk uit: verbinden, versturen, verbreken. */
@SuppressLint("MissingPermission")
class TagManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = context.getSharedPreferences("tag", Context.MODE_PRIVATE)
    private var job: Job? = null
    private var lastAction: (() -> Unit)? = null

    private val _state = MutableStateFlow<TagState>(TagState.Idle)
    val state: StateFlow<TagState> = _state

    private val _tag = MutableStateFlow(loadTag())
    val tag: StateFlow<KnownTag?> = _tag

    fun scan(): Flow<FoundTag> = callbackFlow {
        val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(TagException(context.getString(R.string.error_bluetooth_off)))
            return@callbackFlow
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name ?: return
                if (name.startsWith("ATC_", ignoreCase = true)) {
                    trySend(FoundTag(result.device, name, result.rssi))
                }
            }

            override fun onScanFailed(errorCode: Int) {
                close(TagException(context.getString(R.string.error_scan)))
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    /** Koppelt een gekozen tag: controleert het schermformaat en onthoudt hem daarna. */
    fun pair(found: FoundTag): Unit = start({ pair(found) }) {
        withSession(found.device) { session ->
            val answer = ask(session, EslProtocol.CMD_READ_CONFIG, EslProtocol.MSG_CONFIG)
            val size = EslProtocol.parseDisplaySize(answer) ?: fail(R.string.error_no_answer)
            if (size != EslProtocol.DisplaySize(EslProtocol.WIDTH, EslProtocol.HEIGHT)) {
                throw TagException(context.getString(R.string.error_wrong_size, size.width, size.height))
            }
        }
        saveTag(KnownTag(found.device.address, found.name))
        context.getString(R.string.status_paired, found.name)
    }

    fun sendImage(image: ByteArray): Unit = start({ sendImage(image) }) {
        withSession(findTag()) { session -> upload(session, image) }
    }

    /** Bedient het lampje en houdt de verbinding open totdat iets anders wordt gestart. */
    fun startLed(color: LedColor, steady: Boolean): Unit = start({ startLed(color, steady) }) {
        var drops = 0
        while (true) {
            var litSince = 0L
            try {
                withSession(findTag()) { session ->
                    keepLit(session, color, steady) { litSince = SystemClock.elapsedRealtime() }
                }
            } catch (e: TagException) {
                // Viel de verbinding weg terwijl het lampje aan was, ga dan vanzelf verder.
                if (litSince == 0L) {
                    if (drops == 0) throw e
                    fail(R.string.error_led_lost)
                }
                if (SystemClock.elapsedRealtime() - litSince > 30_000) drops = 0
                if (++drops > MAX_DROPS) fail(R.string.error_led_lost)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        ""
    }

    private suspend fun keepLit(session: TagSession, color: LedColor, steady: Boolean, onLit: () -> Unit) {
        _state.value = TagState.Busy(context.getString(R.string.status_led))
        val pins = readLedPins(session)
        for (pin in listOf(pins.red, pins.green, pins.blue)) {
            command(session, listOf(EslProtocol.configurePin(pin)))
        }
        try {
            light(session, pins, color)
            onLit()
            _state.value = TagState.Lit(
                context.getString(if (steady) R.string.status_led_steady else R.string.status_led_blink)
            )
            while (true) {
                if (steady) {
                    // Herhalen, want de tag kan het lampje ook zelf even gebruiken.
                    delay(3_000)
                } else {
                    delay(250)
                    light(session, pins, LedColor.OFF, only = color)
                    delay(350)
                }
                light(session, pins, color, only = if (steady) ALL_LEDS else color)
            }
        } finally {
            withContext(NonCancellable) {
                try {
                    light(session, pins, LedColor.OFF)
                } catch (_: TagException) {
                    // De verbinding is al weg; uitzetten kan dan niet meer.
                }
            }
        }
    }
    fun stopLed() {
        val lit = _state.value is TagState.Lit
        start(::stopLed) {
            // Brandt het lampje via deze verbinding, dan is het bij het stoppen al uitgezet.
            if (!lit) {
                withSession(findTag()) { session ->
                    _state.value = TagState.Busy(context.getString(R.string.status_led))
                    val pins = readLedPins(session)
                    light(session, pins, LedColor.OFF)
                }
            }
            context.getString(R.string.status_led_off)
        }
    }

    private suspend fun readLedPins(session: TagSession): EslProtocol.LedPins {
        val config = ask(session, EslProtocol.CMD_READ_CONFIG, EslProtocol.MSG_CONFIG)
        val pins = ask(session, EslProtocol.CMD_READ_PINS, EslProtocol.MSG_DEBUG)
        return EslProtocol.parseLedPins(pins, config) ?: fail(R.string.error_no_led)
    }

    /** Zet de kleuren uit [only] aan of uit; de andere pinnen blijven zoals ze zijn. */
    private suspend fun light(
        session: TagSession, pins: EslProtocol.LedPins, color: LedColor, only: LedColor = ALL_LEDS,
    ) = command(session, buildList {
        if (only.red) add(EslProtocol.setPin(pins.red, color.red != pins.activeLow))
        if (only.green) add(EslProtocol.setPin(pins.green, color.green != pins.activeLow))
        if (only.blue) add(EslProtocol.setPin(pins.blue, color.blue != pins.activeLow))
    })

    /** Stuurt opdrachten direct na elkaar, zodat gemengde kleuren tegelijk schakelen. */
    private suspend fun command(session: TagSession, commands: List<ByteArray>) {
        repeat(3) {
            commands.forEach { session.write(it) }
            var answered = 0
            while (answered < commands.size) {
                val answer = session.receive(2_000) ?: break
                if (EslProtocol.messageType(answer) != EslProtocol.MSG_DEBUG) continue
                if (!EslProtocol.isDebugAnswer(answer, commands[0])) fail(R.string.error_led)
                answered++
            }
            if (answered == commands.size) return
        }
        fail(R.string.error_no_answer)
    }
    fun retry() {
        lastAction?.invoke()
    }

    private fun start(again: () -> Unit, action: suspend () -> String) {
        val previous = job?.takeIf { it.isActive }
        if (previous != null && _state.value !is TagState.Lit) return
        lastAction = again
        if (previous != null) _state.value = TagState.Busy(context.getString(R.string.status_led))
        job = scope.launch {
            // Een brandend lampje gaat eerst netjes uit.
            previous?.cancelAndJoin()
            _state.value = try {
                TagState.Done(action())
            } catch (e: CancellationException) {
                throw e
            } catch (e: TagException) {
                TagState.Failed(e.message.orEmpty())
            } catch (_: SecurityException) {
                TagState.Failed(context.getString(R.string.error_permission))
            }
        }
    }

    private suspend fun findTag(): BluetoothDevice {
        val known = _tag.value ?: fail(R.string.error_no_tag)
        return waitForTag(known.address, known.name)
    }

    private suspend fun waitForTag(address: String, name: String): BluetoothDevice {
        _state.value = TagState.Busy(context.getString(R.string.status_searching, name))
        val found = withTimeoutOrNull(30_000) { scan().first { it.device.address == address } }
        return (found ?: throw TagException(context.getString(R.string.error_not_found, name))).device
    }

    private suspend fun <T> withSession(device: BluetoothDevice, block: suspend (TagSession) -> T): T {
        var target = device
        repeat(CONNECT_TRIES) { attempt ->
            _state.value = TagState.Busy(context.getString(R.string.status_connecting))
            val session = TagSession(context, target)
            try {
                session.open()
                return block(session)
            } catch (e: TagUnreachableException) {
                if (attempt == CONNECT_TRIES - 1) throw e
            } finally {
                withContext(NonCancellable) { session.close() }
            }
            // De tag zendt maar eens per 2 seconden uit. Verbind pas weer als hij echt te horen is.
            target = waitForTag(target.address, target.name ?: context.getString(R.string.tag))
        }
        fail(R.string.error_connect)
    }

    private suspend fun upload(session: TagSession, image: ByteArray): String {
        showProgress(0)
        session.write(EslProtocol.announceImage(image))
        var block = -1
        var part = 0
        var errors = 0
        var packets = emptyList<ByteArray>()
        while (true) {
            val message = session.receive(20_000) ?: fail(R.string.error_no_answer)
            when (EslProtocol.messageType(message)) {
                EslProtocol.MSG_BLOCK_REQUEST -> {
                    block = EslProtocol.requestedBlock(message)
                    packets = EslProtocol.blockPackets(image, block)
                    if (packets.isEmpty()) fail(R.string.error_upload)
                    part = 0
                    if (++errors > MAX_ERRORS) fail(R.string.error_upload)
                    session.write(EslProtocol.CMD_BLOCK_ACCEPTED)
                    delay(50)
                    session.write(packets[0])
                }

                EslProtocol.MSG_PART_OK -> {
                    part++
                    showProgress(((block * 4096 + part * 230) * 100 / image.size).coerceIn(0, 100))
                    if (part < packets.size) session.write(packets[part])
                }

                EslProtocol.MSG_PART_ERROR -> {
                    if (++errors > MAX_ERRORS || part !in packets.indices) fail(R.string.error_upload)
                    delay(100)
                    session.write(packets[part])
                }

                EslProtocol.MSG_UPLOAD_DONE -> {
                    finish(session)
                    return context.getString(R.string.status_sent)
                }

                EslProtocol.MSG_ALREADY_PRESENT -> {
                    finish(session)
                    return context.getString(R.string.status_already_present)
                }
            }
        }
    }

    private suspend fun finish(session: TagSession) {
        // Het beeld is al ontvangen; een verbroken verbinding is hier geen fout meer.
        try {
            session.write(EslProtocol.CMD_FINISHED)
            delay(500)
        } catch (_: TagException) {
        }
    }

    /** Stelt een vraag en herhaalt die als het antwoord uitblijft. */
    private suspend fun ask(session: TagSession, question: ByteArray, answerType: Int): ByteArray {
        repeat(3) {
            session.write(question)
            var message = session.receive(4_000)
            while (message != null) {
                if (EslProtocol.messageType(message) == answerType) return message
                message = session.receive(4_000)
            }
        }
        fail(R.string.error_no_answer)
    }

    private fun showProgress(percent: Int) {
        _state.value = TagState.Busy(context.getString(R.string.status_sending, percent), percent)
    }

    private fun fail(error: Int): Nothing = throw TagException(context.getString(error))

    private fun loadTag(): KnownTag? {
        val address = prefs.getString("address", null) ?: return null
        return KnownTag(address, prefs.getString("name", null) ?: address)
    }

    private fun saveTag(tag: KnownTag) {
        prefs.edit {
            putString("address", tag.address)
            putString("name", tag.name)
        }
        _tag.value = tag
    }

    private companion object {
        const val MAX_ERRORS = 20
        const val CONNECT_TRIES = 3
        const val MAX_DROPS = 3
        val ALL_LEDS = LedColor(red = true, green = true, blue = true)
    }
}