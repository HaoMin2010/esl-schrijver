package com.example.eslschrijver.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.SystemClock
import com.example.eslschrijver.R
import com.example.eslschrijver.design.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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

        /** 1 is rood, 2 groen en 4 blauw; opgeteld geven ze mengkleuren. */
        fun of(mask: Int) = LedColor(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0)
    }
}

/** Zoekt tags en voert één opdracht tegelijk uit, voor maximaal [MAX_PARALLEL] tags naast elkaar. */
@SuppressLint("MissingPermission")
class TagManager(private val context: Context, val store: TagStore) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var lastAction: ((List<KnownTag>?) -> Unit)? = null

    /** Zoeken en verbinden gaat één voor één; daarna lopen de verbindingen naast elkaar. */
    private val connecting = Mutex()

    /** Tags waarvan het lampje door deze app is aangezet en nog niet zeker uit is. */
    private val maybeLit = mutableSetOf<KnownTag>()

    private val _state = MutableStateFlow<TagState>(TagState.Idle)
    val state: StateFlow<TagState> = _state

    /** Voortgang per tag, op adres. */
    private val _progress = MutableStateFlow<Map<String, TagProgress>>(emptyMap())
    val progress: StateFlow<Map<String, TagProgress>> = _progress
    fun scan(): Flow<FoundTag> = callbackFlow {
        val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(TagException(context.getString(R.string.error_bluetooth_off)))
            return@callbackFlow
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name ?: return
                if (name.startsWith("ATC_", true) || name.startsWith(LargeProtocol.NAME_PREFIX, true)) {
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

    /** Koppelt gekozen tags: controleert het schermformaat en onthoudt ze daarna. */
    fun pair(found: List<FoundTag>) {
        val devices = found.associate { it.device.address to it.device }
        fun run(tags: List<KnownTag>, known: Map<String, BluetoothDevice>): Unit = start(
            again = { failed -> run(failed ?: tags, emptyMap()) },
            targets = { tags },
            devices = known,
            allDone = R.string.status_all_paired,
        ) { tag, device ->
            withSession(tag, device) { session ->
                if (tag.format == Format.LARGE) {
                    if (!session.readModel().startsWith(LargeProtocol.MODEL)) fail(R.string.error_wrong_model)
                    return@withSession
                }
                val answer = ask(session, EslProtocol.CMD_READ_CONFIG, EslProtocol.MSG_CONFIG)
                val size = EslProtocol.parseDisplaySize(answer) ?: fail(R.string.error_no_answer)
                if (size != EslProtocol.DisplaySize(EslProtocol.WIDTH, EslProtocol.HEIGHT)) {
                    throw TagException(context.getString(R.string.error_wrong_size, size.width, size.height))
                }
            }
            store.add(tag.address, tag.code)
            context.getString(R.string.status_paired, tag.label)
        }
        run(found.map { f ->
            store.tags.value.find { it.address == f.device.address } ?: KnownTag(f.device.address, f.name)
        }, devices)
    }

    /**
     * Stuurt hetzelfde ontwerp naar alle aangevinkte tags. [images] maakt het beeld voor een formaat;
     * grote tags bewaren het op plek [slot].
     */
    fun sendImage(slot: Int, images: (Format) -> ByteArray) {
        val ready = HashMap<Format, Deferred<ByteArray>>()
        sendImage(slot, null) { format ->
            ready.getOrPut(format) { scope.async(Dispatchers.Default) { images(format) } }.await()
        }
    }

    private fun sendImage(slot: Int, only: List<KnownTag>?, images: suspend (Format) -> ByteArray): Unit = start(
        again = { sendImage(slot, it, images) },
        targets = { only ?: store.selected },
        allDone = R.string.status_all_sent,
    ) { tag, device ->
        val image = images(tag.format)
        withSession(tag, device) { session ->
            if (tag.format == Format.LARGE) uploadLarge(tag, session, image, slot) else upload(tag, session, image)
        }
    }

    /** Laat op de grote tags een eerder bewaard beeld zien. */
    fun showSlot(slot: Int, only: List<KnownTag>? = null): Unit = start(
        again = { showSlot(slot, it) },
        targets = { only ?: store.selected.filter { it.format == Format.LARGE } },
        allDone = R.string.status_all_shown,
    ) { tag, device ->
        withSession(tag, device) { session ->
            waitUntilIdle(tag, session)
            session.command(LargeProtocol.show(slot))
            waitForRefresh(session)
        }
        context.getString(R.string.status_shown, slot)
    }

    /** Bedient de lampjes en houdt de verbindingen open totdat iets anders wordt gestart. */
    fun startLed(color: LedColor, steady: Boolean, only: List<KnownTag>? = null): Unit = start(
        again = { startLed(color, steady, it) },
        targets = { only ?: store.selected.take(MAX_PARALLEL) },
        allDone = R.string.status_led_off,
    ) { tag, device ->
        lamp(tag, device, if (steady) R.string.status_led_steady else R.string.status_led_blink) { session, pins ->
            light(session, pins, color)
            while (true) {
                if (steady) {
                    // Herhalen, want de tag kan het lampje ook zelf even gebruiken.
                    delay(REFRESH_TIME)
                } else {
                    delay(250)
                    light(session, pins, LedColor.OFF, only = color)
                    delay(350)
                }
                light(session, pins, color, only = if (steady) ALL_LEDS else color)
            }
        }
    }

    /** Speelt een programma van codeblokjes; alle tags volgen dezelfde klok. */
    fun startProgram(program: LedProgram, only: List<KnownTag>? = null) {
        var epoch = 0L
        start(
            again = { startProgram(program, it) },
            targets = { only ?: store.selected.take(MAX_PARALLEL) },
            allDone = R.string.status_led_done,
        ) { tag, device ->
            lamp(tag, device, R.string.status_led_program) { session, pins ->
                if (epoch == 0L) {
                    // Begin pas als elke tag verbonden of mislukt is.
                    withTimeoutOrNull(START_TOGETHER) {
                        _progress.first { all -> all.values.none { it.kind == TagProgress.Kind.BUSY } }
                    }
                    if (epoch == 0L) epoch = SystemClock.elapsedRealtime()
                }
                val index = lastTargets.indexOfFirst { it.address == tag.address }
                play(session, pins, LedPlayer(program, lastTargets.size), index, epoch)
            }
        }
    }

    private suspend fun play(
        session: TagSession, pins: EslProtocol.LedPins?, player: LedPlayer, index: Int, epoch: Long,
    ) {
        var shown = LedColor.OFF
        var refreshed = SystemClock.elapsedRealtime()
        while (true) {
            val now = SystemClock.elapsedRealtime()
            val color = LedColor.of(player.colorAt(now - epoch, index) ?: return)
            val changed = LedColor(color.red != shown.red, color.green != shown.green, color.blue != shown.blue)
            if (!changed.isOff || now - refreshed >= REFRESH_TIME) {
                light(session, pins, color, only = if (changed.isOff) ALL_LEDS else changed)
                shown = color
                refreshed = now
            }
            val left = epoch + player.endAt(now - epoch) - SystemClock.elapsedRealtime()
            delay(left.coerceIn(0, REFRESH_TIME))
        }
    }

    /** Verbindt, laat [play] het lampje bedienen en verbindt opnieuw als de tag wegvalt. */
    private suspend fun lamp(
        tag: KnownTag, device: BluetoothDevice, text: Int,
        play: suspend (TagSession, EslProtocol.LedPins?) -> Unit,
    ): String {
        var known: BluetoothDevice? = device
        var drops = 0
        while (true) {
            var litSince = 0L
            try {
                withSession(tag, known) { session ->
                    keepLit(tag, session, text, { litSince = SystemClock.elapsedRealtime() }) { play(session, it) }
                }
                return context.getString(R.string.status_led_done)
            } catch (e: TagException) {
                // Viel de verbinding weg terwijl het lampje aan was, ga dan vanzelf verder.
                if (litSince == 0L) {
                    if (drops == 0) throw e
                    fail(R.string.error_led_lost)
                }
                if (SystemClock.elapsedRealtime() - litSince > 30_000) drops = 0
                if (++drops > MAX_DROPS) fail(R.string.error_led_lost)
            }
            known = null
        }
    }

    private suspend fun keepLit(
        tag: KnownTag, session: TagSession, text: Int, onLit: () -> Unit,
        play: suspend (EslProtocol.LedPins?) -> Unit,
    ) {
        busy(tag, R.string.status_led)
        val pins = if (tag.format == Format.LARGE) null else readLedPins(session)
        if (pins == null) session.hurry() else for (pin in listOf(pins.red, pins.green, pins.blue)) {
            command(session, listOf(EslProtocol.configurePin(pin)))
        }
        maybeLit += tag
        try {
            light(session, pins, LedColor.OFF)
            onLit()
            report(tag, TagProgress(TagProgress.Kind.LIT, context.getString(text)))
            play(pins)
        } finally {
            withContext(NonCancellable) {
                try {
                    light(session, pins, LedColor.OFF)
                    maybeLit -= tag
                } catch (_: TagException) {
                    // De verbinding is al weg; uitzetten kan dan niet meer.
                }
            }
        }
    }
    fun stopLed(only: List<KnownTag>? = null) {
        val lit = _state.value is TagState.Lit
        start(
            again = ::stopLed,
            // Lampjes die via deze verbindingen brandden, zijn bij het stoppen al uitgezet.
            targets = { only ?: if (lit) maybeLit.toList() else (store.selected + maybeLit).distinctBy { it.address } },
            allDone = R.string.status_led_off,
            noTargets = if (lit) TagState.Done(context.getString(R.string.status_led_off)) else null,
        ) { tag, device ->
            withSession(tag, device) { session ->
                busy(tag, R.string.status_led)
                light(session, if (tag.format == Format.LARGE) null else readLedPins(session), LedColor.OFF)
            }
            maybeLit.removeAll { it.address == tag.address }
            context.getString(R.string.status_led_off)
        }
    }
    private suspend fun readLedPins(session: TagSession): EslProtocol.LedPins {
        val config = ask(session, EslProtocol.CMD_READ_CONFIG, EslProtocol.MSG_CONFIG)
        val pins = ask(session, EslProtocol.CMD_READ_PINS, EslProtocol.MSG_DEBUG)
        return EslProtocol.parseLedPins(pins, config) ?: fail(R.string.error_no_led)
    }

    /** Zet de kleuren uit [only] aan of uit. De grote tag heeft geen [pins] en krijgt steeds alle kleuren. */
    private suspend fun light(
        session: TagSession, pins: EslProtocol.LedPins?, color: LedColor, only: LedColor = ALL_LEDS,
    ) = if (pins == null) session.command(LargeProtocol.led(color)) else command(session, buildList {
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

    /** Herhaalt de laatste opdracht, alleen voor de tags waarbij het misging. */
    fun retry() {
        val failed = _progress.value.filterValues { it.kind == TagProgress.Kind.FAILED }.keys
        lastAction?.invoke(lastTargets.filter { it.address in failed }.ifEmpty { null })
    }

    private var lastTargets = emptyList<KnownTag>()

    private fun start(
        again: (List<KnownTag>?) -> Unit,
        targets: () -> List<KnownTag>,
        allDone: Int,
        devices: Map<String, BluetoothDevice> = emptyMap(),
        noTargets: TagState? = null,
        work: suspend (KnownTag, BluetoothDevice) -> String,
    ) {
        val previous = job?.takeIf { it.isActive }
        if (previous != null && _state.value !is TagState.Lit) return
        lastAction = again
        if (previous != null) _state.value = TagState.Busy(context.getString(R.string.status_led))
        job = scope.launch {
            // Brandende lampjes gaan eerst netjes uit.
            previous?.cancelAndJoin()
            val tags = targets()
            lastTargets = tags
            doneText = context.getString(allDone, tags.size)
            _progress.value = emptyMap()
            if (tags.isEmpty()) {
                _state.value = noTargets ?: TagState.Failed(context.getString(R.string.error_no_tag))
                return@launch
            }
            _progress.value = tags.associate {
                it.address to TagProgress(TagProgress.Kind.BUSY, context.getString(R.string.status_waiting))
            }
            val found = try {
                devices + discover(tags.filter { it.address !in devices })
            } catch (e: TagException) {
                tags.forEach { failed(it, e.message.orEmpty()) }
                return@launch
            } catch (_: SecurityException) {
                tags.forEach { failed(it, context.getString(R.string.error_permission)) }
                return@launch
            }
            val limit = Semaphore(MAX_PARALLEL)
            for (tag in tags) {
                val device = found[tag.address]
                if (device == null) {
                    failed(tag, context.getString(R.string.error_not_found, tag.label))
                } else {
                    launch { limit.withPermit { runOne(tag, device, work) } }
                }
            }
        }
    }

    private suspend fun runOne(
        tag: KnownTag, device: BluetoothDevice, work: suspend (KnownTag, BluetoothDevice) -> String,
    ) = try {
        report(tag, TagProgress(TagProgress.Kind.DONE, work(tag, device)))
    } catch (e: TagException) {
        failed(tag, e.message.orEmpty())
    } catch (_: SecurityException) {
        failed(tag, context.getString(R.string.error_permission))
    }

    // ---------- Voortgang ----------

    private var doneText = ""

    private fun busy(tag: KnownTag, text: Int, vararg args: Any) =
        report(tag, TagProgress(TagProgress.Kind.BUSY, context.getString(text, *args)))

    private fun failed(tag: KnownTag, text: String) = report(tag, TagProgress(TagProgress.Kind.FAILED, text))

    private fun report(tag: KnownTag, progress: TagProgress) {
        _progress.value += tag.address to progress
        _state.value = overall(_progress.value)
    }

    private fun overall(progress: Map<String, TagProgress>): TagState {
        val single = progress.values.singleOrNull()
        if (single != null) return when (single.kind) {
            TagProgress.Kind.BUSY -> TagState.Busy(single.text, single.percent)
            TagProgress.Kind.LIT -> TagState.Lit(single.text)
            TagProgress.Kind.DONE -> TagState.Done(single.text)
            TagProgress.Kind.FAILED -> TagState.Failed(single.text)
        }
        val sum = TagSummary.of(progress.values)
        return when {
            // Zodra er één lampje aan is, moet Stoppen meteen kunnen.
            sum.lit > 0 -> TagState.Lit(context.getString(R.string.status_led_count, sum.lit, sum.total))
            sum.busy > 0 -> TagState.Busy(context.getString(R.string.status_count, sum.done, sum.total), sum.percent)
            sum.failed == 0 -> TagState.Done(doneText)
            else -> TagState.Failed(
                context.getString(
                    R.string.error_some_tags, sum.done, sum.total,
                    lastTargets.filter { progress[it.address]?.kind == TagProgress.Kind.FAILED }
                        .joinToString { it.label },
                )
            )
        }
    }

    // ---------- Zoeken en verbinden ----------

    /** Zoekt alle tags in één keer. Wie na een tijdje stilte ontbreekt, is niet in de buurt. */
    private suspend fun discover(tags: List<KnownTag>): Map<String, BluetoothDevice> {
        val found = mutableMapOf<String, BluetoothDevice>()
        if (tags.isEmpty()) return found
        tags.forEach { busy(it, R.string.status_searching, it.label) }
        val wanted = tags.map { it.address }.toMutableSet()
        var deadline = SystemClock.elapsedRealtime() + SEARCH_TIME
        coroutineScope {
            val results = scan().produceIn(this)
            while (wanted.isNotEmpty()) {
                val left = deadline - SystemClock.elapsedRealtime()
                val result = withTimeoutOrNull(left.coerceAtLeast(0)) { results.receive() } ?: break
                if (!wanted.remove(result.device.address)) continue
                found[result.device.address] = result.device
                deadline = minOf(deadline, SystemClock.elapsedRealtime() + QUIET_TIME)
            }
            results.cancel()
        }
        return found
    }

    private suspend fun waitForTag(tag: KnownTag): BluetoothDevice {
        busy(tag, R.string.status_searching, tag.label)
        val found = withTimeoutOrNull(SEARCH_TIME) { scan().first { it.device.address == tag.address } }
        return (found ?: throw TagException(context.getString(R.string.error_not_found, tag.label))).device
    }

    private suspend fun <T> withSession(tag: KnownTag, device: BluetoothDevice?, block: suspend (TagSession) -> T): T {
        var known = device
        for (attempt in 1..CONNECT_TRIES) {
            // De tag zendt maar eens per 2 seconden uit. Verbind pas weer als hij echt te horen is.
            val session = connecting.withLock {
                val target = known ?: waitForTag(tag)
                known = null
                busy(tag, R.string.status_connecting)
                connect(tag, target, lastTry = attempt == CONNECT_TRIES)
            } ?: continue
            try {
                return block(session)
            } finally {
                withContext(NonCancellable) { session.close() }
            }
        }
        fail(R.string.error_connect)
    }

    /** Geeft null als er geen contact kwam en opnieuw proberen nog zin heeft. */
    private suspend fun connect(tag: KnownTag, target: BluetoothDevice, lastTry: Boolean): TagSession? {
        val session = TagSession(context, target, tag.format)
        var open = false
        try {
            session.open()
            open = true
            return session
        } catch (e: TagUnreachableException) {
            if (lastTry) throw e
            return null
        } finally {
            if (!open) withContext(NonCancellable) { session.close() }
        }
    }
    private suspend fun upload(tag: KnownTag, session: TagSession, image: ByteArray): String {
        showProgress(tag, 0)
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
                    showProgress(tag, ((block * 4096 + part * 230) * 100 / image.size).coerceIn(0, 100))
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

    // ---------- Grote tag ----------

    private suspend fun uploadLarge(tag: KnownTag, session: TagSession, image: ByteArray, slot: Int): String {
        waitUntilIdle(tag, session)
        showProgress(tag, 0)
        session.hurry()
        // De tag wist eerst de oude inhoud van deze plek.
        session.command(LargeProtocol.prepare(slot))
        delay(1_600)
        if (received(session).bytes != 0) fail(R.string.error_upload)
        val total = LargeProtocol.blockCount(image)
        var next = 0
        var errors = 0
        while (next < total) {
            val end = minOf(next + LargeProtocol.BLOCKS_PER_CHECK, total)
            for (block in next until end) {
                // Raakt er veel kwijt, dan moet de tag elk blok bevestigen.
                session.sendBlock(LargeProtocol.packet(image, block), confirmed = errors >= 2)
                if (errors < 2) delay(5)
            }
            val received = received(session)
            next = (received.bytes / LargeProtocol.BLOCK_SIZE).coerceAtMost(end)
            if (next == end && received.error == 0) errors = 0
            else if (++errors > MAX_LOSSES) fail(R.string.error_upload)
            else delay(100)
            showProgress(tag, next * 100 / total)
        }
        session.command(LargeProtocol.commit(image))
        waitForRefresh(session)
        return context.getString(R.string.status_sent_large)
    }

    private suspend fun received(session: TagSession) =
        LargeProtocol.parseReceived(session.readReceived()) ?: fail(R.string.error_upload)

    /** Tijdens het verversen kan de tag geen nieuw beeld tonen. */
    private suspend fun waitUntilIdle(tag: KnownTag, session: TagSession) {
        repeat(45) {
            if (LargeProtocol.isRefreshing(session.readStatus()) != true) return
            busy(tag, R.string.status_refreshing)
            delay(1_000)
        }
        fail(R.string.error_no_answer)
    }

    /** Zonder verbinding begint de tag niet meer met verversen; wacht dus tot hij begonnen is. */
    private suspend fun waitForRefresh(session: TagSession) {
        repeat(20) {
            delay(500)
            if (LargeProtocol.isRefreshing(session.readStatus()) == true) return delay(1_500)
        }
        fail(R.string.error_no_refresh)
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

    private fun showProgress(tag: KnownTag, percent: Int) = report(
        tag, TagProgress(TagProgress.Kind.BUSY, context.getString(R.string.status_sending, percent), percent)
    )

    private fun fail(error: Int): Nothing = throw TagException(context.getString(error))

    companion object {
        const val MAX_PARALLEL = 3
        private const val SEARCH_TIME = 30_000L
        private const val QUIET_TIME = 12_000L
        private const val MAX_ERRORS = 20
        private const val MAX_LOSSES = 8
        private const val CONNECT_TRIES = 3
        private const val MAX_DROPS = 3
        private const val REFRESH_TIME = 3_000L
        private const val START_TOGETHER = 60_000L
        private val ALL_LEDS = LedColor(red = true, green = true, blue = true)
    }
}