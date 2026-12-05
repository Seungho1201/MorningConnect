package com.example.morningconnect

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer
import java.security.SecureRandom
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 같은 칸 사람과 BLE 광고만으로 주고받는 메시지 (연결 없이).
 * 폰마다 지금 상태 하나를 계속 광고하고, 동시에 주변 광고를 스캔해서 상대 상태를 읽는다.
 *
 *   넘겨주는 사람: Presence → Offer(자리 알림) → Match(받는 사람 지정 + 인증 비밀값) → Match(confirmed)
 *   받는 사람:    Presence → Accept('갈게요') → Presence ……………………………………→ Swapped(교체 완료 누름·취소)
 *   채팅:      Talk (최근 내 말 몇 개). 따로 확장 광고로 잠깐 내보냄 / Quiet (조용히 갈래요, 켜 둔 동안 계속)
 *   미니게임:    Game (내 판 상태). 판에 있는 동안 따로 확장 광고로 계속 내보냄 / Invite ('게임해요', 연결된 상대에게 잠깐)
 */
sealed class SeatMsg {
    abstract val from: Int   // 보낸 폰의 앱 안 번호 (블루투스 주소는 자꾸 바뀌어서 따로 둠)

    // 평소: 나 여기 있어요 + 룩 (채팅 참여자 이름용)
    class Presence(override val from: Int, val peer: Peer, val clock: TrainClock? = null) : SeatMsg()

    // seat: 넘겨주는 사람의 내 자리 좌석 (SeatLocation.code, 모르면 -1), tags: 소품 태그 (LookTag 비트, 지금은 0),
    // strip: 오늘의 룩 색상 띠 (ColorStripLook.pack, 모르면 -1), line: 넘겨주는 사람이 탄 호선. 예전 버전 광고에는 넷 다 없음 (호선은 1)
    class Offer(
        override val from: Int, val session: Int, val dest: Int, val giver: Peer,
        val seat: Int = -1, val tags: Int = 0, val strip: Int = -1, val line: Int = Line.number,
    ) : SeatMsg()

    class Accept(override val from: Int, val session: Int, val receiver: Peer) : SeatMsg()

    class Match(
        override val from: Int, val session: Int, val receiver: Int, val secret: ByteArray, val confirmed: Boolean,
    ) : SeatMsg()

    data class Swapped(override val from: Int, val session: Int, val on: Boolean = true) : SeatMsg()  // on=false: 다시 눌러 취소

    // 넘겨주는 사람이 연결 중 하차역을 바꿈 (내릴 역에 왔는데 더 가서 내림): 상대 폰도 하차역을 맞추게 잠시 광고
    data class Dest(override val from: Int, val session: Int, val dest: Int) : SeatMsg()

    // 연결된 뒤 한쪽이 해제함: 상대 폰도 연결을 풀게 잠시 광고
    data class Leave(override val from: Int, val session: Int) : SeatMsg()

    // 채팅: (번호, 내용) 최근 것부터. 받는 쪽은 (보낸 폰, 번호)로 중복을 거름
    class Talk(override val from: Int, val sender: Peer, val lines: List<Pair<Int, String>>) : SeatMsg()

    // 조용히 갈래요: on 인 동안 계속 광고, 끄면(on=false) 잠시 알리고 멈춤. 연결된 상대 채팅 화면이 회색으로 덮임
    data class Quiet(override val from: Int, val on: Boolean) : SeatMsg()

    // 게임해요: 연결된 상대(to)에게 미니게임 하자고 잠깐 광고. id 가 새로울 때만 받는 쪽에 알림 하나
    data class Invite(override val from: Int, val to: Int, val id: Int) : SeatMsg()

    // 미니게임: 내 판 상태. 방장은 players 에 참가자 목록(자기가 맨 앞), 참가자는 빈 목록으로 '들어갈게요'
    data class Game(
        override val from: Int, val player: Peer, val room: Int, val kind: Int, val seed: Int,
        val phase: Int, val score: Int, val players: List<Int>,
    ) : SeatMsg() {
        val isHost get() = players.firstOrNull() == from

        companion object {
            const val OPEN = 0
            const val PLAYING = 1
            const val DONE = 2
        }
    }
}

/**
 * 광고에 담는 바이트 형식. 레거시 광고(31바이트)의 제조사 데이터에 들어가도록 최대 [MAX]바이트.
 * 채팅·미니게임은 확장 광고(BLE 5)라 [EXT_MAX]바이트까지.
 * [MAGIC](2) + 종류(1) + 보낸 폰(4) + 종류별 내용
 */
object SeatCodec {
    // shortcut: 0xFFFF 는 블루투스 SIG 의 테스트용 회사 ID. 출시하려면 할당받은 회사 ID로 바꿔야 함
    const val COMPANY = 0xFFFF
    val MAGIC = byteArrayOf('M'.code.toByte(), 'C'.code.toByte())
    const val MAX = 24
    const val EXT_MAX = 240  // 확장 광고 한 조각(254바이트)에 들어가게
    private const val STRIP_BITS = 20               // 오늘의 룩 색상 띠 (5부위 × 4비트)
    private const val STRIP_UNKNOWN = 0xFFFFF       // 색 모름 (부위마다 15)

    private const val PRESENCE: Byte = 0
    private const val OFFER: Byte = 1
    private const val ACCEPT: Byte = 2
    private const val MATCH: Byte = 3
    private const val SWAPPED: Byte = 4
    private const val TALK: Byte = 5
    private const val GAME: Byte = 6
    private const val LEAVE: Byte = 7
    private const val QUIET: Byte = 8
    private const val INVITE: Byte = 9
    private const val DEST: Byte = 10  // 예전 버전은 모르는 종류라 그냥 버림

    fun encode(m: SeatMsg): ByteArray {
        val b = ByteBuffer.allocate(if (m is SeatMsg.Talk || m is SeatMsg.Game) EXT_MAX else MAX).put(MAGIC)
        when (m) {
            is SeatMsg.Presence -> {
                b.put(PRESENCE).putInt(m.from); putPeer(b, m.peer)
                // 열차 위치: 출발역(7비트) + 소요산 방면이면 맨 위 비트, 출발 시각(초), 호선 번호
                m.clock?.let { c ->
                    b.put((c.origin or if (c.dir == Line.BACKWARD) 0x80 else 0).toByte()).putInt((c.startedAt / 1000).toInt()).put(Line.number.toByte())
                    putBag2(b, m.peer)  // 맨 끝이라 예전 버전은 읽지 않고 넘김
                }
            }
            is SeatMsg.Offer -> {
                b.put(OFFER).putInt(m.from).putInt(m.session)
                b.put(m.dest.toByte())
                putPeer(b, m.giver)
                b.put(m.seat.toByte()).put(m.tags.toByte())  // 좌석 모르면 0xFF
                // 오늘의 룩 색 3바이트: 상의 · 하의 · 신발 · 가방 · 모자 4비트씩 (15 = 안 고름, 모르면 다 15) + 남는 맨 위 4비트에 호선
                val strip = (if (m.strip < 0) STRIP_UNKNOWN else m.strip) or (m.line shl STRIP_BITS)
                repeat(ColorStripLook.PACK_BYTES) { k -> b.put(((strip shr (8 * k)) and 0xFF).toByte()) }
            }
            is SeatMsg.Accept -> { b.put(ACCEPT).putInt(m.from).putInt(m.session); putPeer(b, m.receiver); putBag2(b, m.receiver) }
            is SeatMsg.Match -> b.put(MATCH).putInt(m.from).putInt(m.session).putInt(m.receiver)
                .put(m.secret).put(if (m.confirmed) 1 else 0)
            is SeatMsg.Swapped -> b.put(SWAPPED).putInt(m.from).putInt(m.session).put(if (m.on) 1 else 0)
            is SeatMsg.Leave -> b.put(LEAVE).putInt(m.from).putInt(m.session)
            is SeatMsg.Quiet -> b.put(QUIET).putInt(m.from).put(if (m.on) 1 else 0)
            is SeatMsg.Invite -> b.put(INVITE).putInt(m.from).putInt(m.to).putInt(m.id)
            is SeatMsg.Dest -> b.put(DEST).putInt(m.from).putInt(m.session).put(m.dest.toByte())
            is SeatMsg.Talk -> {
                b.put(TALK).putInt(m.from); putPeer(b, m.sender)
                // 들어가는 만큼만 (최근 것부터)
                for ((seq, text) in m.lines) {
                    val t = text.toByteArray(Charsets.UTF_8)
                    if (t.size > 255 || b.remaining() < 3 + t.size) break
                    b.putShort(seq.toShort()).put(t.size.toByte()).put(t)
                }
            }
            is SeatMsg.Game -> {
                b.put(GAME).putInt(m.from); putPeer(b, m.player)
                b.putInt(m.room).put(m.kind.toByte()).putInt(m.seed).put(m.phase.toByte()).putInt(m.score)
                b.put(m.players.size.toByte()); m.players.forEach { b.putInt(it) }
            }
        }
        return b.array().copyOf(b.position())
    }

    // 모르는 형식이거나 값이 범위를 벗어나면 null
    fun decode(bytes: ByteArray): SeatMsg? = try {
        val b = ByteBuffer.wrap(bytes)
        if (b.get() != MAGIC[0] || b.get() != MAGIC[1]) null
        else {
            val type = b.get()
            val from = b.int
            when (type) {
                PRESENCE -> {
                    var peer = getPeer(b, from)
                    val clock = if (b.remaining() < 5) null else {
                        val v = b.get().toInt() and 0xFF
                        val started = (b.int.toLong() and 0xFFFFFFFFL) * 1000
                        val line = if (b.hasRemaining()) b.get().toInt() else 1  // 예전 버전 광고는 1호선
                        // 다른 호선(역 번호가 다름)의 열차 위치는 따르지 않음
                        peer = getBag2(b, peer)
                        if (line != Line.number || (v and 0x7F) >= Line.size) null
                        else TrainClock(v and 0x7F, started, if (v and 0x80 != 0) Line.BACKWARD else Line.FORWARD)
                    }
                    SeatMsg.Presence(from, peer, clock)
                }
                OFFER -> {
                    val session = b.int
                    val dest = b.get().toInt()
                    val giver = getPeer(b, from)
                    val seat = if (b.hasRemaining()) (b.get().toInt() and 0xFF).let { if (SeatLocation.fromCode(it) == null) -1 else it } else -1
                    val tags = if (b.hasRemaining()) b.get().toInt() and 0xFF else 0
                    val packed = if (b.remaining() >= ColorStripLook.PACK_BYTES)
                        (0 until ColorStripLook.PACK_BYTES).fold(0) { acc, k -> acc or ((b.get().toInt() and 0xFF) shl (8 * k)) }
                    else -1
                    val strip = if (packed < 0) -1 else (packed and STRIP_UNKNOWN).let { if (it == STRIP_UNKNOWN) -1 else it }
                    // 호선: 맨 위 4비트. 예전 버전은 0(색 있음) 또는 15(색 모름) → 1호선
                    val line = if (packed < 0) 1 else (packed ushr STRIP_BITS).let { if (it in 1..9) it else 1 }
                    require(line != Line.number || dest in 0 until Line.size)  // 다른 호선의 하차역 번호는 여기서 따지지 않음
                    SeatMsg.Offer(from, session, dest, giver, seat, tags, strip, line)
                }
                ACCEPT -> SeatMsg.Accept(from, b.int, getBag2(b, getPeer(b, from)))
                MATCH -> SeatMsg.Match(from, b.int, b.int, ByteArray(8).also { b.get(it) }, b.get().toInt() == 1)
                SWAPPED -> SeatMsg.Swapped(from, b.int, b.get().toInt() != 0)
                LEAVE -> SeatMsg.Leave(from, b.int)
                QUIET -> SeatMsg.Quiet(from, b.get().toInt() != 0)
                INVITE -> SeatMsg.Invite(from, b.int, b.int)
                DEST -> SeatMsg.Dest(from, b.int, (b.get().toInt() and 0xFF).also { require(it < Line.size) })
                TALK -> SeatMsg.Talk(from, getPeer(b, from), buildList {
                    while (b.hasRemaining()) {
                        val seq = b.short.toInt() and 0xFFFF
                        val t = ByteArray(b.get().toInt() and 0xFF).also { b.get(it) }
                        add(seq to String(t, Charsets.UTF_8))
                    }
                })
                GAME -> {
                    val peer = getPeer(b, from)
                    val room = b.int
                    val kind = b.get().toInt()
                    val seed = b.int
                    val phase = b.get().toInt()
                    val score = b.int
                    val n = b.get().toInt()
                    require(kind in MiniGame.entries.indices && phase in 0..2 && n in 0..MiniGame.MAX_PLAYERS)
                    SeatMsg.Game(from, peer, room, kind, seed, phase, score, List(n) { b.int })
                }
                else -> null
            }
        }
    } catch (e: RuntimeException) {
        null  // 짧거나 잘못된 광고
    }

    // 룩: 종류마다 1바이트 (색 4비트 + 종류 3비트), 신뢰도: 약속 이행/전체 (각 1바이트)
    private fun putPeer(b: ByteBuffer, p: Peer) {
        LookCatalog.categories.forEach { cat ->
            val item = p.look[cat]
            val kind = LookCatalog.kinds.getValue(cat).indexOf(item.kind).coerceAtLeast(0)
            b.put(((item.color shl 3) or kind).toByte())
        }
        // 255번이 넘으면 비율을 지키며 줄임
        val total = p.total.coerceAtMost(255)
        val kept = if (p.total > 255) p.kept * 255 / p.total else p.kept
        b.put(kept.toByte()).put(total.toByte())
    }

    // 두 번째 가방 1바이트 (아바타 룩의 '가방2'): 색<<3 | 가방 종류 번호, 없으면 0xFF.
    // 자리 알림(Offer)은 24바이트가 꽉 차서 못 넣음 → 받는 쪽이 같은 폰의 최근 Presence 에서 붙임
    private fun putBag2(b: ByteBuffer, p: Peer) {
        val item = p.look.items["가방2"]?.takeIf { it.worn }
        val kind = item?.let { LookCatalog.kinds.getValue("가방").indexOf(it.kind) } ?: -1
        b.put(if (item == null || kind <= 0) 0xFF.toByte() else ((item.color shl 3) or kind).toByte())
    }

    private fun getBag2(b: ByteBuffer, p: Peer): Peer {
        if (!b.hasRemaining()) return p
        val v = b.get().toInt() and 0xFF
        val kind = LookCatalog.kinds.getValue("가방").getOrNull(v and 7)
        val color = v ushr 3
        if (v == 0xFF || kind == null || kind == NONE || color !in CLOTH_COLORS.indices) return p
        return Peer(p.look.with("가방2", Item(color, kind)), p.kept, p.total, p.device)
    }

    private fun getPeer(b: ByteBuffer, device: Int): Peer {
        val items = LookCatalog.categories.associateWith { cat ->
            val v = b.get().toInt() and 0xFF
            val kind = LookCatalog.kinds.getValue(cat).getOrNull(v and 7)
            val color = v ushr 3
            require(kind != null && color in CLOTH_COLORS.indices)
            Item(color, kind)
        }
        val kept = b.get().toInt() and 0xFF
        val total = b.get().toInt() and 0xFF
        require(kept <= total)
        return Peer(Look(items), kept, total, device)
    }

    fun session(h: Handoff) = h.id.toLong(16).toInt()
    fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    fun bytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/**
 * BLE 로 같은 칸 사람과 주고받는 [SeatNetwork]. [SeatService] 가 켜고 끈다.
 * 스캔·광고 콜백과 화면 쪽 호출이 모두 메인 스레드에서 돈다.
 */
// 신호 세기 → 거리 (로그 거리 경로 손실). shortcut: 폰마다 송수신 세기가 달라 ±몇 m 틀림, 정확해야 하면 기종별 1m 값 보정
private const val RSSI_1M = -59     // 1m 떨어졌을 때 흔한 신호 세기 (dBm)
private const val PATH_LOSS = 2.5   // 사람 많은 실내
fun rssiMeters(rssi: Int) = 10.0.pow((RSSI_1M - rssi) / (10 * PATH_LOSS))

// 홈 '연결 완료' 아래에 보이는 상대와의 대략 거리
fun distanceText(m: Double?) = when {
    m == null -> "거리 재는 중"
    m < 1.5 -> "바로 옆 · 약 1m"
    m < 20 -> "약 ${m.roundToInt()}m 거리"
    else -> "20m 이상 떨어짐"
}

@SuppressLint("MissingPermission")  // SeatService 가 권한을 확인한 뒤에만 start()
class BleSeatNetwork(private val context: Context) : SeatNetwork {
    val me = context.store.deviceId()
    private val main = Handler(Looper.getMainLooper())
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val seen = HashMap<Int, Long>()            // 폰 번호 → 마지막으로 본 시각
    private val listeners = mutableListOf<(SeatMsg) -> Unit>()
    private val offered = HashSet<Int>()               // 이미 알림을 띄운 세션
    private val taken = HashSet<Int>()                 // 이미 누군가와 연결된 세션
    private var current: SeatMsg = presence()
    private var advCallback: AdvertiseCallback? = null
    var scanning = false  // 스캔이 살아 있음 = 같은 칸 찾는 중 (홈 '블루투스 꺼짐' 표시 기준)
        private set
    private val looks = HashMap<Int, Look>()           // 폰 번호 → 그 사람 룩 (채팅 이름)
    private val offers = HashMap<Int, Handoff>()       // 폰 번호 → 그 사람이 지금 넘기려는 자리
    private val signal = HashMap<Int, ArrayDeque<Pair<Long, Int>>>()  // 폰 번호 → 최근 (받은 시각, 신호 세기 dBm)

    // 앱 화면이 보이는 동안 쉬지 않고 스캔 (상대 알림·거리가 바로 뜨게, 그동안 배터리를 더 씀). App 이 켜고 끔
    var fastScan = App.visible > 0
        set(value) {
            if (field == value) return
            field = value
            if (scanning) {
                runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
                scanning = false
                start()
            }
        }

    // 받는 사람 쪽: 새 자리 알림 / 그 자리가 다른 사람과 연결됨
    var onOffer: ((Handoff) -> Unit)? = null
    var onOfferGone: (() -> Unit)? = null  // 알림이 취소·연결돼 빠졌을 때 (홈이 바로 지우게)
    var onLeft: ((from: Int, session: String) -> Unit)? = null  // 연결된 상대가 해제했을 때
    var onSwapped: ((from: Int, session: String, on: Boolean) -> Unit)? = null  // 연결된 상대가 교체 완료를 누름(on)·취소함
    var onTaken: ((String) -> Unit)? = null
    var onDest: ((from: Int, session: String, dest: Int) -> Unit)? = null  // 연결된 넘겨주는 사람이 하차역을 바꿈

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::handle)
        override fun onScanFailed(errorCode: Int) {
            scanning = false
            Log.w(TAG, "scan failed $errorCode")
        }
    }

    // 블루투스가 꺼져 있거나 BLE 광고를 못 하는 폰이면 false
    fun start(): Boolean {
        val a = adapter ?: return false
        if (!a.isEnabled) return false
        val scanner = a.bluetoothLeScanner ?: return false
        if (!scanning) {
            val filter = ScanFilter.Builder()
                .setManufacturerData(SeatCodec.COMPANY, SeatCodec.MAGIC, byteArrayOf(-1, -1))
                .build()
            // 화면이 꺼져도 스캔하려면 필터가 있어야 함. BALANCED: 4초마다 1초씩 (지연 최대 약 4초)
            val settings = ScanSettings.Builder()
                .setScanMode(if (fastScan) ScanSettings.SCAN_MODE_LOW_LATENCY else ScanSettings.SCAN_MODE_BALANCED)
                .apply { if (Build.VERSION.SDK_INT >= 26 && a.isLeExtendedAdvertisingSupported) setLegacy(false) }  // 채팅 확장 광고도 받기
                .build()
            scanner.startScan(listOf(filter), settings, scanCallback)
            scanning = true
        }
        advertise(if (current is SeatMsg.Presence) presence() else current)  // 그사이 바꾼 룩 반영
        // 블루투스를 껐다 켜면 확장 광고도 다시 (조용히 갈래요 · 들어가 있는 판)
        if (quiet) advertiseExt("quiet", SeatMsg.Quiet(me, true))
        game?.let { advertiseExt("game", it) }
        return a.bluetoothLeAdvertiser != null
    }

    // 블루투스가 꺼지면 스캔·광고가 같이 죽음. 주고받던 상태는 두고, 다시 켜지면 start() 로 이어서 찾음
    fun bluetoothOff() { scanning = false; extSets.clear() }  // 확장 광고도 같이 죽음 (start() 가 다시 냄)

    fun stop() {
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        advCallback?.let { cb -> runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(cb) } }
        advCallback = null
        if (Build.VERSION.SDK_INT >= 26) extSets.values.forEach { cb -> runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertisingSet(cb) } }
        extSets.clear()
        offers.clear()
        signal.clear()
        talk.clear()
        unreadTalk = false
        quietSeen.clear()
        game = null
        games.clear()
        scanning = false
        main.removeCallbacksAndMessages(null)
    }

    private fun advertise(msg: SeatMsg) {
        current = msg
        val advertiser = adapter?.bluetoothLeAdvertiser ?: return
        advCallback?.let { runCatching { advertiser.stopAdvertising(it) } }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(
                if (msg is SeatMsg.Presence) AdvertiseSettings.ADVERTISE_MODE_LOW_POWER
                else AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
            )
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(false)
            .build()
        val data = AdvertiseData.Builder()
            .addManufacturerData(SeatCodec.COMPANY, SeatCodec.encode(msg))
            .setIncludeDeviceName(false)
            .build()
        val cb = object : AdvertiseCallback() {
            override fun onStartFailure(errorCode: Int) { Log.w(TAG, "advertise failed $errorCode") }
        }
        advCallback = cb
        runCatching { advertiser.startAdvertising(settings, data, cb) }
            .onFailure { Log.w(TAG, "advertise failed", it) }
    }

    // 지금 광고가 이 세션 것이면 평소 상태로
    private fun idle(session: Int) {
        val c = current
        val mine = when (c) {
            is SeatMsg.Offer -> c.session; is SeatMsg.Accept -> c.session
            is SeatMsg.Match -> c.session; is SeatMsg.Swapped -> c.session; is SeatMsg.Leave -> c.session; is SeatMsg.Dest -> c.session
            is SeatMsg.Presence, is SeatMsg.Talk, is SeatMsg.Game, is SeatMsg.Quiet, is SeatMsg.Invite -> return
        }
        if (mine == session) advertise(presence())
    }

    private fun handle(r: ScanResult) {
        val bytes = r.scanRecord?.getManufacturerSpecificData(SeatCodec.COMPANY) ?: return
        val msg = SeatCodec.decode(bytes) ?: return
        if (msg.from == me) return
        val now = SystemClock.elapsedRealtime()
        seen[msg.from] = now
        signal.getOrPut(msg.from) { ArrayDeque() }.apply {
            addLast(now to r.rssi)
            while (now - first().first > SIGNAL_MS) removeFirst()
        }
        when (msg) {
            is SeatMsg.Presence -> {
                looks[msg.from] = msg.peer.look
                if (offers.remove(msg.from) != null) onOfferGone?.invoke()  // 알림을 취소함
                // 같은 칸 = 같은 열차라 두 폰에 같은 역이 뜨게: 더 최근에 맞춘 쪽 열차 위치를 따름
                // shortcut: 지하라 진짜 위치는 모름 (역당 2분 계산). 역사 비콘을 쓰게 되면 그 위치를 기준으로
                msg.clock?.let { c -> if (c.startedAt / 1000 > context.store.clock.startedAt / 1000) ArrivalAlarm.setClock(context, c) }
            }
            // Presence·Accept 는 두 번째 가방까지 실어 옴. 나머지는 못 실으니 전에 받은 두 번째 가방을 이어 붙임
            is SeatMsg.Offer -> looks[msg.from] = mergeBag2(msg.from, msg.giver.look)
            is SeatMsg.Accept -> looks[msg.from] = msg.receiver.look
            is SeatMsg.Talk -> looks[msg.from] = mergeBag2(msg.from, msg.sender.look)
            is SeatMsg.Game -> looks[msg.from] = mergeBag2(msg.from, msg.player.look)
            else -> Unit
        }
        listeners.toList().forEach { it(msg) }
        when (msg) {
            is SeatMsg.Talk -> heard(msg)
            is SeatMsg.Quiet -> heardQuiet(msg)
            is SeatMsg.Invite -> heardInvite(msg)
            is SeatMsg.Game -> { games[msg.from] = msg to SystemClock.elapsedRealtime(); refreshRoom() }
            is SeatMsg.Offer -> maybeOffer(msg)
            is SeatMsg.Match -> {
                if (offers.values.removeAll { it.id == Handoff.sessionId(msg.session) }) onOfferGone?.invoke()
                if (taken.add(msg.session) && msg.receiver != me) onTaken?.invoke(Handoff.sessionId(msg.session))
            }
            is SeatMsg.Leave -> {
                idle(msg.session)  // 이 연결로 내던 광고(Match 등)를 멈춤
                onLeft?.invoke(msg.from, Handoff.sessionId(msg.session))
            }
            is SeatMsg.Swapped -> onSwapped?.invoke(msg.from, Handoff.sessionId(msg.session), msg.on)
            is SeatMsg.Dest -> onDest?.invoke(msg.from, Handoff.sessionId(msg.session), msg.dest)
            else -> Unit
        }
    }

    // 같은 호선 열차의 자리 알림만 띄움 (다른 호선이면 같은 칸일 수 없음)
    internal fun maybeOffer(o: SeatMsg.Offer) {
        if (o.line != Line.number || o.session in taken || !offered.add(o.session)) return
        val h = Handoff(Handoff.sessionId(o.session), Role.RECEIVER, "", o.dest, partner = withBag2(o.giver))
            .apply { partnerSeat = o.seat; partnerTags = o.tags; partnerStrip = o.strip }
        offers[o.from] = h
        onOffer?.invoke(h)
    }

    // 지금 '곧 내려요'를 알리는 중인 근처 사람 (폰 번호 순). 취소·연결되거나 안 보이면 빠짐
    fun offers(): List<Pair<Int, Handoff>> {
        offers.keys.retainAll(nearby().toSet())
        return offers.toList().sortedBy { it.first }
    }

    private fun listen(block: (SeatMsg) -> Unit): SeatNetwork.Cancel {
        listeners += block
        return SeatNetwork.Cancel { listeners -= block }
    }

    private fun myPeer(): Peer {
        val s = context.store
        return Peer(s.colorLook.toAvatarLook(), s.promisesKept, s.promisesTotal, me)
    }

    private fun presence() = SeatMsg.Presence(me, myPeer(), context.store.clock)

    // 최근에 본 근처 폰 번호 (정렬해서 점 순서가 매번 같게)
    fun nearby(): List<Int> {
        val now = SystemClock.elapsedRealtime()
        seen.values.removeAll { now - it > SEEN_MS }
        return seen.keys.sorted()
    }

    override fun nearbyCount() = nearby().size

    // 이 폰을 마지막으로 본 뒤 지난 시간 (ms). 못 봤거나 오래돼 잊었으면 null
    fun seenAgo(id: Int) = seen[id]?.let { SystemClock.elapsedRealtime() - it }

    // 최근 몇 초 신호 세기의 중앙값으로 (몸·벽에 튀는 값 무시)
    override fun distance(device: Int): Double? {
        val now = SystemClock.elapsedRealtime()
        val q = signal[device] ?: return null
        while (q.isNotEmpty() && now - q.first().first > SIGNAL_MS) q.removeFirst()
        if (q.isEmpty()) return null
        return rssiMeters(q.map { it.second }.sorted()[q.size / 2])
    }

    override fun broadcast(handoff: Handoff, onAccepted: (Peer) -> Unit): SeatNetwork.Cancel {
        val session = SeatCodec.session(handoff)
        advertise(
            context.store.todaySeat.let { mine ->
                val strip = context.store.colorLook.takeIf { !it.isEmpty }?.pack() ?: -1
                SeatMsg.Offer(me, session, handoff.destStation, myPeer(), mine?.location?.code ?: -1, mine?.look?.tags?.let(LookTag::toBits) ?: 0, strip)
            }
        )
        lateinit var stop: SeatNetwork.Cancel
        stop = listen { m ->
            if (m !is SeatMsg.Accept || m.session != session) return@listen
            // 가장 먼저 본 '갈게요' 한 명과 연결. 다른 사람들은 Match 광고를 보고 졌다는 걸 앎
            stop.cancel()
            advertise(SeatMsg.Match(me, session, m.from, SeatCodec.bytes(handoff.secret), false))
            onAccepted(m.receiver)
        }
        return SeatNetwork.Cancel { stop.cancel(); if (current is SeatMsg.Offer) idle(session) }
    }

    override fun accept(handoff: Handoff, onResult: (Boolean) -> Unit): SeatNetwork.Cancel {
        val session = SeatCodec.session(handoff)
        advertise(SeatMsg.Accept(me, session, myPeer()))
        lateinit var stop: SeatNetwork.Cancel
        val timeout = Runnable { stop.cancel(); idle(session); onResult(false) }
        stop = listen { m ->
            if (m !is SeatMsg.Match || m.session != session) return@listen
            stop.cancel()
            main.removeCallbacks(timeout)
            idle(session)
            val mine = m.receiver == me
            if (mine) handoff.secret = SeatCodec.hex(m.secret)
            onResult(mine)
        }
        // 넘겨주는 사람이 알림을 거뒀거나 멀어졌으면 응답이 안 옴
        main.postDelayed(timeout, ACCEPT_TIMEOUT_MS)
        return SeatNetwork.Cancel { stop.cancel(); main.removeCallbacks(timeout); idle(session) }
    }

    override fun leave(handoff: Handoff) {
        val session = SeatCodec.session(handoff)
        connectionEnded()
        advertise(SeatMsg.Leave(me, session))
        main.postDelayed({ idle(session) }, LEAVE_LINGER_MS)  // 화면이 꺼진 상대(BALANCED 스캔)도 받을 만큼
    }

    // 누른 뒤 상대가 누를 때까지 계속 알림. 끝나도 상대가 아직 내 신호를 못 받았을 수 있어 잠시 더 알림
    override fun swapped(handoff: Handoff, done: Boolean) {
        val session = SeatCodec.session(handoff)
        advertise(SeatMsg.Swapped(me, session))
        if (done) { connectionEnded(); main.postDelayed({ idle(session) }, LEAVE_LINGER_MS) }
    }

    // 다시 눌러 취소: 상대가 받을 만큼 잠시 알리고 평소 광고로. 그사이 다시 누르면(광고가 바뀜) 그대로 둠
    override fun unswapped(handoff: Handoff) {
        val msg = SeatMsg.Swapped(me, SeatCodec.session(handoff), on = false)
        advertise(msg)
        main.postDelayed({ if (current === msg) idle(msg.session) }, LEAVE_LINGER_MS)
    }

    // 하차역을 바꿨다고 상대가 받을 만큼 잠시 알리고 평소 광고로 (교체 완료를 눌러 둔 중이면 그 알림으로 돌아감)
    override fun changeDest(handoff: Handoff, dest: Int) {
        val msg = SeatMsg.Dest(me, SeatCodec.session(handoff), dest)
        advertise(msg)
        main.postDelayed({
            if (current !== msg) return@postDelayed
            if (handoff.swapped) advertise(SeatMsg.Swapped(me, msg.session)) else idle(msg.session)
        }, LEAVE_LINGER_MS)
    }

    // ── 채팅: 블루투스가 닿는 같은 칸 사람끼리만. 서버 없이 광고로 주고받고 앱을 끄면 사라짐 ──

    class TalkLine(val from: Int, val look: Look, val text: String, val at: Long = System.currentTimeMillis())  // at = 이 폰이 보내거나 받은 시각

    val talk = mutableListOf<TalkLine>()       // 지금 칸에서 오간 말 (from == me 면 내 말)
    val blocked = HashSet<Int>()               // 신고한 사람 (이 폰에서만 가림)
    var onTalk: ((TalkLine) -> Unit)? = null   // 채팅 화면이 열려 있을 때
    var unreadTalk = false                     // 채팅 화면을 안 보는 사이 남이 말함 (홈 링의 채팅에 빨간 점)
    var onUnread: (() -> Unit)? = null         // 홈이 떠 있을 때 (빨간 점을 바로 띄움)
    private val talkSeen = HashSet<Long>()
    private var talkSeq = 0
    private val myLines = ArrayDeque<Triple<Int, String, Long>>()  // 최근 내 말 (번호, 내용, 보낸 시각), 최근 것부터

    // 확장 광고(BLE 5)를 못 하는 폰은 채팅 불가
    val canTalk get() = Build.VERSION.SDK_INT >= 26 && adapter?.isLeExtendedAdvertisingSupported == true

    fun lookOf(id: Int) = looks[id]

    private fun mergeBag2(from: Int, look: Look): Look =
        if ("가방2" in look.items) look else looks[from]?.items?.get("가방2")?.let { look.with("가방2", it) } ?: look

    private fun withBag2(p: Peer) = Peer(mergeBag2(p.device, p.look), p.kept, p.total, p.device)

    fun say(text: String) {
        val t = text.trim().take(TALK_CHARS)
        if (t.isEmpty() || Build.VERSION.SDK_INT < 26) return
        val now = SystemClock.elapsedRealtime()
        talkSeq = (talkSeq + 1) and 0xFFFF
        myLines.addFirst(Triple(talkSeq, t, now))
        myLines.removeAll { now - it.third > TALK_AIR_MS }
        addLine(TalkLine(me, context.store.look, t))
        // 잇달아 말해도 앞의 말이 묻히지 않게 최근 말을 같이 실어 TALK_AIR_MS 동안 광고
        advertiseExt("talk", SeatMsg.Talk(me, myPeer(), myLines.map { it.first to it.second }), TALK_AIR_MS)
    }

    private val extSets = HashMap<String, AdvertisingSetCallback>()  // "talk", "game"

    // 레거시 광고(Presence 등)와 따로 도는 확장 광고. 같은 key 는 바꿔 끼우고 msg == null 이면 멈춤. airMs = 0 이면 멈출 때까지
    private fun advertiseExt(key: String, msg: SeatMsg?, airMs: Long = 0) {
        if (Build.VERSION.SDK_INT < 26) return
        val advertiser = adapter?.bluetoothLeAdvertiser ?: return
        extSets.remove(key)?.let { runCatching { advertiser.stopAdvertisingSet(it) } }
        if (msg == null) return
        val params = AdvertisingSetParameters.Builder()
            .setLegacyMode(false)
            .setConnectable(false)
            .setScannable(false)
            .setInterval(AdvertisingSetParameters.INTERVAL_LOW)
            .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_MEDIUM)
            .build()
        val data = AdvertiseData.Builder()
            .addManufacturerData(SeatCodec.COMPANY, SeatCodec.encode(msg))
            .setIncludeDeviceName(false)
            .build()
        val cb = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
                if (status != AdvertisingSetCallback.ADVERTISE_SUCCESS) Log.w(TAG, "$key advertise failed $status")
            }
        }
        extSets[key] = cb
        runCatching { advertiser.startAdvertisingSet(params, data, null, null, null, (airMs / 10).toInt(), 0, cb) }
            .onFailure { Log.w(TAG, "$key advertise failed", it) }
    }

    internal fun heard(m: SeatMsg.Talk) {
        m.lines.asReversed().forEach { (seq, text) ->  // 오래된 것부터
            if (talkSeen.add((m.from.toLong() shl 16) or seq.toLong())) addLine(TalkLine(m.from, m.sender.look, text))
        }
    }

    // ── 조용히 갈래요: 켠 사람은 계속 알리고, 연결된 상대의 채팅 화면은 회색으로 덮임 ──

    // 내가 조용히 갈래요를 켬: 켜 둔 동안 계속 광고, 끄면 상대가 받을 만큼만 잠시 '껐어요'를 알림
    var quiet = false
        set(value) {
            if (field == value) return
            field = value
            advertiseExt("quiet", SeatMsg.Quiet(me, value), if (value) 0 else LEAVE_LINGER_MS)
        }
    private val quietSeen = HashMap<Int, Long>()  // 조용히 갈래요를 켠 사람 → 마지막으로 본 시각
    var onQuiet: (() -> Unit)? = null              // 채팅 화면이 열려 있을 때 (덮개를 바로)

    // 이 사람이 조용히 갈래요를 켬 (한동안 광고가 안 보이면 끈 것으로)
    fun isQuiet(id: Int) = quietSeen[id]?.let { SystemClock.elapsedRealtime() - it < ROOM_MS } == true

    internal fun heardQuiet(m: SeatMsg.Quiet) {
        val was = isQuiet(m.from)
        if (m.on) quietSeen[m.from] = SystemClock.elapsedRealtime() else quietSeen.remove(m.from)
        if (was != m.on) onQuiet?.invoke()
    }

    private fun addLine(line: TalkLine) {
        talk += line
        if (talk.size > TALK_KEEP) talk.removeAt(0)
        val open = onTalk
        if (open != null) open(line)
        else if (line.from != me && line.from !in blocked) {
            unreadTalk = true
            onUnread?.invoke()
            if (App.visible == 0) SeatService.notifyTalk(context, line)  // 앱 밖이면 알림 (앱 안이면 빨간 점만)
        }
    }

    // ── 게임해요: 연결된 상대에게 미니게임 하자고 알림 ──

    private val invitesSeen = HashMap<Int, Int>()  // 보낸 폰 → 마지막으로 받은 '게임해요' id (광고가 반복돼도 알림은 한 번)

    fun invite(to: Int) = advertiseExt("invite", SeatMsg.Invite(me, to, SecureRandom().nextInt()), INVITE_AIR_MS)

    // 연결이 끝나면 이 연결에서 켠 것들을 정리 (다음 연결에 남지 않게): 조용히 갈래요 끔 · 게임해요 광고 멈춤
    fun connectionEnded() { quiet = false; advertiseExt("invite", null) }

    // 지금 연결된 상대가 나에게 보낸 것만 (끝난 연결의 상대가 남은 광고로 보낸 것은 무시)
    internal fun heardInvite(m: SeatMsg.Invite) {
        val partner = Handoff.fromJson(context.store.handoff)?.takeIf { it.stage == Stage.MATCHED }?.partner?.device
        if (m.to != me || m.from != partner || invitesSeen.put(m.from, m.id) == m.id) return
        SeatService.notifyInvite(context, lookOf(m.from)?.nick)
    }

    // ── 미니게임: 같은 칸 사람끼리 판을 열고 들어가 같은 문제를 각자 풀고 점수를 비교 ──

    var game: SeatMsg.Game? = null    // 내 판 (없으면 null)
        private set
    private val games = HashMap<Int, Pair<SeatMsg.Game, Long>>()  // 폰 번호 → 그 폰의 판 상태, 본 시각

    // 최근에 본 다른 폰들의 판 상태
    private fun freshGames(): List<SeatMsg.Game> {
        val now = SystemClock.elapsedRealtime()
        games.values.removeAll { now - it.second > ROOM_MS }
        return games.values.map { it.first }
    }

    // 남이 열고 아직 시작 전인 판
    fun openRooms() = freshGames().filter { it.isHost && it.phase == SeatMsg.Game.OPEN }

    // 이 판에 있는 다른 사람들 (방장 포함)
    fun roomPeers(room: Int) = freshGames().filter { it.room == room }

    fun hostGame(kind: MiniGame) = setGame(
        SeatMsg.Game(me, myPeer(), SecureRandom().nextInt(), kind.ordinal, SecureRandom().nextInt(), SeatMsg.Game.OPEN, 0, listOf(me))
    )

    fun joinGame(host: SeatMsg.Game) = setGame(host.copy(from = me, player = myPeer(), phase = SeatMsg.Game.OPEN, score = 0, players = emptyList()))

    fun updateGame(phase: Int, score: Int = 0) { game?.let { setGame(it.copy(phase = phase, score = score)) } }

    fun leaveGame() { game = null; advertiseExt("game", null) }

    private fun setGame(g: SeatMsg.Game) { game = g; advertiseExt("game", g) }

    // 방장: 시작 전에는 내 판에 '들어갈게요' 하고 있는 사람들로 참가자 목록을 맞춤 (먼저 온 순서, 정원까지)
    fun refreshRoom() {
        val g = game ?: return
        if (!g.isHost || g.phase != SeatMsg.Game.OPEN) return
        val joining = freshGames().filter { it.room == g.room && it.players.isEmpty() && it.phase == SeatMsg.Game.OPEN }.map { it.from }
        val players = (g.players.filter { it == me || it in joining } + joining.filter { it !in g.players })
            .take(MiniGame.entries[g.kind].maxPlayers)
        if (players != g.players) setGame(g.copy(players = players))
    }

    companion object {
        private const val TAG = "BleSeatNetwork"
        const val TALK_CHARS = 60          // 한글 60자 = 180바이트라 광고 하나에 들어감
        const val TALK_AIR_MS = 20_000L    // 말 하나를 광고하는 시간 (BALANCED 스캔이 놓치지 않을 만큼)
        const val INVITE_AIR_MS = 20_000L  // '게임해요'를 광고하는 시간 (같은 까닭). 그동안 버튼은 '보냈어요'
        const val TALK_KEEP = 200
        const val SEEN_MS = 30_000L
        const val SIGNAL_MS = 5_000L
        const val ROOM_MS = 15_000L        // 판 광고가 이만큼 안 보이면 나간 것으로
        const val ACCEPT_TIMEOUT_MS = 20_000L
        const val LEAVE_LINGER_MS = 10_000L
    }
}
