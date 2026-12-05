package com.example.morningconnect

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * 앱을 켜 두거나 백그라운드에 있어도 같은 칸 사람을 찾는 포그라운드 서비스.
 * 켜져 있는 동안 [SeatNetwork.instance] 가 [BleSeatNetwork] 이고, 새 자리 알림이 오면 알림을 띄운다.
 * 알림의 '끄기'로 멈추고, 앱을 다시 열면 다시 켜진다.
 */
class SeatService : Service() {
    override fun onBind(intent: Intent?) = null

    // 블루투스가 꺼져도 서비스·연결은 그대로 두고, 다시 켜지면 바로 이어서 찾음
    // (블루투스가 잠깐 죽었다 곧바로 살아나는 경우가 있음 — 에뮬레이터는 몇 시간마다)
    private val bluetoothState = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val net = SeatNetwork.instance as? BleSeatNetwork ?: return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_TURNING_OFF -> net.bluetoothOff()
                BluetoothAdapter.STATE_ON -> net.start()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this, bluetoothState, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                // 위치 권한이 있으면 위치 종류도 함께: 앱이 뒤에 있어도 GPS 로 지나는 역을 알아봄
                val location = if (StationTracker.allowed(this)) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
                startForeground(ONGOING_ID, ongoing(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or location)
            } else {
                startForeground(ONGOING_ID, ongoing())
            }
        } catch (e: RuntimeException) {
            // 권한을 그사이 거뒀거나 백그라운드에서 시작이 막힌 경우
            stopSelf()
            return START_NOT_STICKY
        }
        val net = SeatNetwork.instance as? BleSeatNetwork ?: BleSeatNetwork(applicationContext)
        if (!net.start()) {
            net.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        net.onOffer = ::notifyOffer
        net.onTaken = { id -> getSystemService(NotificationManager::class.java).cancel(TAG, id.hashCode()) }
        net.onLeft = ::partnerLeft
        net.onSwapped = { from, session, on -> partnerSwapped(this, from, session, on) }
        net.onDest = { from, session, dest -> partnerDestChanged(this, from, session, dest) }
        SeatNetwork.instance = net
        refreshNow()
        SeatWidget.update(this)
        StationTracker.start(this)  // GPS 로 지나는 역 (위치 권한이 있을 때만)
        // 앱이 다시 켜져도, 자리 교체 완료를 눌러 둔 상태면 상대에게 계속 알림
        Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED && it.swapped }?.let { net.swapped(it, done = false) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        StationTracker.stop()
        ticker.removeCallbacks(refresh)
        unregisterReceiver(bluetoothState)
        (SeatNetwork.instance as? BleSeatNetwork)?.stop()
        SeatNetwork.instance = SimulatedSeatNetwork()
        SeatWidget.update(this)  // 위젯도 '주변 찾기 꺼짐'으로
        super.onDestroy()
    }

    // 켜져 있는 동안의 알림 = 실시간 업데이트(Live Update). 같은 칸 인원·자리 알림이 바뀔 때만 다시 띄움
    private val ticker = Handler(Looper.getMainLooper())
    private var shownLive: Live? = null
    private val refresh = object : Runnable {
        override fun run() {
            val live = now(this@SeatService)
            if (live != shownLive) {
                getSystemService(NotificationManager::class.java).notify(ONGOING_ID, ongoing(live))
                SeatWidget.update(this@SeatService)  // 홈 화면 위젯도 같은 상태로
            }
            checkAskSwap()
            ticker.postDelayed(this, LIVE_REFRESH_MS)
        }
    }

    // 자리를 바꿨는지 묻는 질문 하나 (어느 연결 · 제목 = 까닭)
    data class AskSwap(val id: String, val title: String)

    // 연결 중 자리를 바꿨는지 물음: 넘겨주는 사람의 하차역 도착 → 지남 → 상대가 크게 멀어짐(FAR_HOLD_MS), 까닭마다 한 번.
    // 답할 때까지 pendingAsk 로 남아 홈이 뜨면(알림을 누르거나 돌아오거나 화면을 돌려도) 다시 물음. 그 연결이 끝나면 지움.
    // 상대 GPS 는 주고받지 않음 (서버가 없고, 블루투스 밖으로 멀어지면 어차피 못 받음): 블루투스 신호로 판단
    private var farSince = 0L
    private fun checkAskSwap() {
        val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED }
        if (pendingAsk != null && pendingAsk?.id != h?.id) clearAsk(this)
        if (h == null) { farSince = 0L; return }
        val clock = store.clock
        val ask = AskSwap(h.id, askSwapTitle(clock.current(), h.destStation, clock.dir, farFor(h)) ?: return)
        if (ask in answeredAsks || ask == pendingAsk) return
        pendingAsk = ask
        onAskSwap?.let { it(); return }  // 홈이 떠 있으면 바로 물음
        notifyAskSwap(this, ask.title)
    }

    // 상대가 크게 멀어진 채 FAR_HOLD_MS 가 지남
    private fun farFor(h: Handoff): Boolean {
        val p = h.partner?.device
        val net = SeatNetwork.instance as? BleSeatNetwork
        val far = when {
            p == null -> false
            FakeCar.isFake(h) -> FakeCar.distance(h) >= FAR_M
            else -> net != null && net.scanning && partnerFar(net.seenAgo(p), net.distance(p))  // 블루투스가 꺼져 있으면 모름
        }
        if (!far) { farSince = 0L; return false }
        val now = SystemClock.elapsedRealtime()
        if (farSince == 0L) farSince = now
        if (now - farSince < FAR_HOLD_MS) return false
        farSince = 0L
        return true
    }

    private fun refreshNow() {
        ticker.removeCallbacks(refresh)
        ticker.post(refresh)
    }

    private fun ongoing(live: Live = now(this)): Notification {
        shownLive = live
        val n = NotificationCompat.Builder(this, channel(this, BG_CHANNEL))
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(live.title)
            .setContentText(live.text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(activity(this, 10, home(this)))  // 누르면 홈 (자리 알림은 링 위 프로필로 떠 있음)
            // 실시간 업데이트로 올려 달라고 요청: 상태 표시줄 칩·잠금 화면, 삼성은 Now Bar (지원 안 하는 폰은 무시)
            // shortcut: androidx.core 1.10 이라 NotificationCompat.setRequestPromotedOngoing 이 없어 같은 키를 직접 넣음. core 를 올리면 그걸로
            .addExtras(Bundle().apply { putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true) })
            .apply {
                // 누가 '곧 내려요'를 알렸으면 '끄기' 대신 '바로 연결' (홈을 열며 곧장 '갈게요')
                val offer = live.offerId
                if (offer != null) addAction(
                    R.drawable.ic_link, "바로 연결",
                    activity(this@SeatService, 14, home(this@SeatService).putExtra(MainActivity.EXTRA_ACCEPT, offer)),
                ) else addAction(
                    R.drawable.ic_stop, "끄기",
                    PendingIntent.getService(this@SeatService, 11, Intent(this@SeatService, SeatService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE),
                )
            }
            .build()
        // 상태 표시줄 칩 글자 (Android 16 부터)
        return if (Build.VERSION.SDK_INT >= 36) Notification.Builder.recoverBuilder(this, n).setShortCriticalText(live.chip).build() else n
    }

    // 연결된 상대가 해제함: 이 폰도 연결을 풂 (해제한 쪽만 약속 불이행). 지금 연결 상대가 보낸 것만 믿음
    private fun partnerLeft(from: Int, session: String) {
        val store = store
        val h = Handoff.fromJson(store.handoff) ?: return
        if (h.id != session || h.stage != Stage.MATCHED || h.partner?.device != from) return
        store.handoff = null
        (SeatNetwork.instance as? BleSeatNetwork)?.connectionEnded()  // 조용히 갈래요·게임해요도 이 연결과 함께 끝
        onPartnerChanged?.let { it(); return }
        // 앱의 다른 화면(채팅·미니게임 등)이 떠 있으면 그 화면들을 닫고 원래 홈으로
        if (App.visible > 0) startActivity(home(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        post(this, ONGOING_ID + 2, "상대가 연결을 해제했어요", "자리 인계가 취소됐어요", activity(this, 13, home(this)))
    }

    // 받는 사람: 같은 칸 사람이 '곧 내려요'를 알렸을 때
    private fun notifyOffer(h: Handoff) {
        refreshNow()  // 실시간 알림도 바로 '자리가 곧 비어요'로
        val store = store
        if (store.handoff != null) return  // 이미 자리를 주고받는 중
        onOfferInApp?.let { it(h); return }  // 게임 화면이 떠 있으면 그 위에 바로 띄움
        post(
            this, h.id.hashCode(), "같은 칸 자리가 곧 비어요",
            "${Line.at(h.destStation).name}에서 내릴 예정이에요 · 눌러서 확인",
            activity(this, h.id.hashCode(), home(this)),  // 누르면 홈: 링 위 그 사람 프로필을 눌러 '갈게요'
        )
    }

    companion object {
        private const val TAG = "seat"
        private const val CHANNEL = "seat_ding"
        private const val BG_CHANNEL = "seat_bg"
        private const val TALK_CHANNEL = "talk_ding"
        private const val GAME_CHANNEL = "game_ding"
        private const val ONGOING_ID = 2
        private const val TALK_ID = ONGOING_ID + 3  // +1 연결 완료, +2 상대 해제
        private const val INVITE_ID = ONGOING_ID + 4
        private const val ASK_SWAP_ID = ONGOING_ID + 5
        private const val LIVE_REFRESH_MS = 1_000L  // 같은 칸 인원·자리 알림이 바뀌었는지 보는 간격

        // 실시간 알림 내용. chip = 상태 표시줄 칩 글자 (7자 안쪽만 다 보임)
        data class Live(val title: String, val text: String, val chip: String, val offerId: String? = null)

        // sendingTo: 내가 '곧 내려요'를 알리는 중이면 내릴 역. partnerFar: 연결됐으면 상대와의 거리 문구
        fun live(nearby: Int, offer: Handoff?, sendingTo: Int? = null, partnerFar: String? = null) = when {
            partnerFar != null -> Live("연결 완료", "상대 $partnerFar", "연결 완료")
            sendingTo != null -> Live("연결 중", "${Line.at(sendingTo).name}에서 내린다고 알리는 중 · '갈게요'를 기다려요", "연결 중")
            offer != null -> Live(
                "같은 칸 자리가 곧 비어요", "${Line.at(offer.destStation).name}에서 내리는 분이 있어요 · 눌러서 확인", "자리", offer.id,
            )
            else -> Live("같은 칸 ${nearby}명", "자리를 넘기는 사람이 나오면 바로 알려 드려요", "${nearby}명")
        }
        private const val ACTION_STOP = "com.example.morningconnect.SEAT_STOP"

        // 지금 같은 칸 상태 (실시간 알림 · 홈 화면 위젯): 인원, 누가 '곧 내려요'를 알렸으면 그 자리 (이미 주고받는 중이면 안 띄움),
        // 내가 알리는 중이면 연결 중, 연결됐으면 연결 완료 + 상대 거리
        fun now(context: Context): Live {
            val store = context.store
            val net = SeatNetwork.instance as? BleSeatNetwork
            val offer = if (store.handoff == null) net?.offers()?.firstOrNull()?.second else null
            val sendingTo = if (SendDown.waiting) store.destination?.station else null
            val partner = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED }?.partner
            val partnerFar = partner?.let { distanceText(net?.distance(it.device)) }
            return live(net?.nearby()?.size ?: 0, offer, sendingTo, partnerFar)
        }

        val permissions: List<String>
            get() = buildList {
                if (Build.VERSION.SDK_INT >= 31) {
                    add(Manifest.permission.BLUETOOTH_SCAN)
                    add(Manifest.permission.BLUETOOTH_ADVERTISE)
                    add(Manifest.permission.BLUETOOTH_CONNECT)  // 블루투스 켜기 요청에 필요
                } else {
                    add(Manifest.permission.ACCESS_FINE_LOCATION)  // Android 11 이하는 BLE 스캔에 위치 권한
                }
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }

        fun missingPermissions(context: Context) = permissions.filter {
            // 알림 권한은 없어도 찾기는 됨
            it != Manifest.permission.POST_NOTIFICATIONS &&
                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }

        fun bluetoothOn(context: Context) =
            context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

        fun hasBle(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)

        // 권한이 있고 블루투스가 켜져 있으면 시작 (이미 켜져 있으면 그대로)
        fun start(context: Context): Boolean {
            if (!hasBle(context) || missingPermissions(context).isNotEmpty() || !bluetoothOn(context)) return false
            // 서비스가 뜨기 전에 바로 '곧 내려요'를 알려도 블루투스로 나가게 (서비스가 이 네트워크를 이어서 씀)
            if (SeatNetwork.instance !is BleSeatNetwork) SeatNetwork.instance = BleSeatNetwork(context.applicationContext)
            ContextCompat.startForegroundService(context, Intent(context, SeatService::class.java))
            return true
        }

        val running get() = (SeatNetwork.instance as? BleSeatNetwork)?.scanning == true

        // 둘 다 교체 완료를 눌러 끝난 시각 (홈 가운데 버튼이 잠깐 초록 '교체 완료!')
        var swapDoneAt = 0L

        // 알림 대신 화면 안에서 자리 알림을 받을 화면 (미니게임 중)
        var onOfferInApp: ((Handoff) -> Unit)? = null

        // 앱이 떠 있을 때 상대가 연결을 해제하거나 자리 교체 완료를 누르면 (알림 대신 화면에서 바로)
        var onPartnerChanged: (() -> Unit)? = null

        // 연결된 상대가 크게 멀어짐: 신호가 LOST_MS 넘게 없거나 FAR_M 넘게 떨어짐. 이게 FAR_HOLD_MS 이어지면 자리를 바꿨는지 물음
        const val FAR_M = 20.0
        const val LOST_MS = 15_000L
        const val FAR_HOLD_MS = 20_000L
        fun partnerFar(seenAgoMs: Long?, meters: Double?) = seenAgoMs == null || seenAgoMs > LOST_MS || (meters ?: 0.0) >= FAR_M

        // 자리를 바꿨는지 물을 까닭 = 물을 때 제목 (없으면 null): 넘겨주는 사람의 하차역에 도착 · 지남 / 상대가 크게 멀어짐.
        // 하차역에 닿는 순간 하차역 설정이 지워져 화면엔 표시가 없으니, 지날 때까지 기다리지 않고 도착하면 바로 물음
        fun askSwapTitle(cur: Int, dest: Int, dir: Int, far: Boolean) = when {
            Line.stopsBetween(cur, dest, dir) < 0 -> "${Line.at(dest).name.josa("을", "를")} 지났어요"
            cur == dest -> "${Line.at(dest).name}에 도착했어요"
            far -> "상대와 멀어졌어요"
            else -> null
        }

        // 묻는 중인 질문. 답하면 answeredAsks 로 옮겨 같은 까닭은 다시 묻지 않음
        var pendingAsk: AskSwap? = null
        val answeredAsks = HashSet<AskSwap>()

        // 홈이 떠 있으면 알림 대신 화면에서 바로 물음 (pendingAsk 를 봄)
        var onAskSwap: (() -> Unit)? = null

        // 앱이 뒤에 있거나 다른 화면일 때: 누르면 홈 (홈이 pendingAsk 를 보고 물음)
        fun notifyAskSwap(context: Context, title: String) = post(
            context, ASK_SWAP_ID, title, "자리를 바꿨나요? 눌러서 알려 주세요", activity(context, 16, home(context)),
        )

        fun clearAskNotification(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(TAG, ASK_SWAP_ID)

        // 묻던 연결이 끝남: 질문과 알림을 지움
        fun clearAsk(context: Context) { pendingAsk = null; clearAskNotification(context) }

        // 넘겨주는 사람: 앱이 뒤에 있을 때 누가 '갈게요'를 눌렀다고 알림
        fun notifyMatched(context: Context) = post(
            context, ONGOING_ID + 1, "연결이 완료됐어요!", "상대가 자리 앞으로 오고 있어요 · 눌러서 서로 찾기",
            activity(context, 12, home(context)),
        )

        // 채팅 화면이 닫혀 있을 때 같은 칸 사람이 말하면 (마지막 말로 바꿔 띄움). 누르면 채팅
        fun notifyTalk(context: Context, line: BleSeatNetwork.TalkLine) = post(
            context, TALK_ID, "채팅 · ${line.look.nick}",
            if (isRude(line.text)) "부적절한 표현이 있어 가려진 메시지예요" else line.text,
            activity(context, 14, Intent(context, TalkActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)),
            TALK_CHANNEL,
        )

        // 연결된 상대가 미니게임 '게임해요'를 보냄. 누르면 미니게임
        fun notifyInvite(context: Context, nick: String?) = post(
            context, INVITE_ID, "미니게임", "${nick?.let { "${it}님이" } ?: "상대가"} 같이 게임하자고 해요",
            // CLEAR_TOP 없이: 게임 중(PlayActivity)이면 그 판이 닫히지 않게 위에 띄움
            activity(context, 15, Intent(context, GameActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)),
            GAME_CHANNEL,
        )

        fun clearTalk(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(TAG, TALK_ID)

        private fun post(
            context: Context, id: Int, title: String, text: String, open: PendingIntent,
            channelId: String = CHANNEL,
        ) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val n = NotificationCompat.Builder(context, channel(context, channelId))
                .setSmallIcon(R.drawable.ic_notify)  // 알림 아이콘 = 앱 로고 (흰 실루엣)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setSound(dingUri(context))  // Android 8 미만 (8부터는 채널 소리)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            context.getSystemService(NotificationManager::class.java).notify(TAG, id, n)
        }

        // 알림을 누르면 홈으로 (위에 열린 화면은 닫고, 떠 있던 홈은 그대로 씀)
        private fun home(context: Context) =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        private fun activity(context: Context, code: Int, intent: Intent) = PendingIntent.getActivity(
            context, code, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        private fun channel(context: Context, id: String): String {
            if (Build.VERSION.SDK_INT >= 26) {
                val (name, importance) = when (id) {
                    CHANNEL -> "같은 칸 자리 알림" to NotificationManager.IMPORTANCE_HIGH
                    TALK_CHANNEL -> "채팅" to NotificationManager.IMPORTANCE_HIGH
                    GAME_CHANNEL -> "미니게임" to NotificationManager.IMPORTANCE_HIGH
                    else -> "같은 칸 찾기 (켜져 있는 동안)" to NotificationManager.IMPORTANCE_LOW
                }
                context.getSystemService(NotificationManager::class.java)
                    .createNotificationChannel(NotificationChannel(id, name, importance).apply { if (id != BG_CHANNEL) ding(context) })
            }
            return id
        }
    }
}

// 곧 내려요 (넘겨주는 사람): 같은 칸에 알리고 '갈게요'를 기다림. 홈을 떠나도 계속 기다리고, 앱이 꺼지면 끝
object SendDown {
    private var pending: SeatNetwork.Cancel? = null
    var onMatched: (() -> Unit)? = null  // 홈이 떠 있으면 바로 연결 화면으로 (아니면 알림)
    val waiting get() = pending != null

    fun start(context: Context) {
        val app = context.applicationContext
        val store = app.store
        val d = store.destination ?: return
        val h = Handoff.create(Role.GIVER, d.station)
        store.handoff = h.toJson()
        val onAccepted = { peer: Peer ->
            // 가장 먼저 '갈게요'를 누른 사람과 연결
            pending = null
            h.partner = peer
            h.stage = Stage.MATCHED
            store.handoff = h.toJson()
            onMatched?.invoke() ?: SeatService.notifyMatched(app)
        }
        // 같은 칸에 실제 사람이 없으면 (디버그 빌드) 가짜 승객이 '갈게요'
        pending = if (FakeCar.active(app)) FakeCar.broadcast(onAccepted) else SeatNetwork.instance.broadcast(h, onAccepted)
    }

    // 아직 아무도 수락하지 않았으니 신뢰도 영향 없음
    fun cancel(context: Context) {
        pending?.cancel()
        pending = null
        context.store.handoff = null
    }
}

// 연결 후 해제: 약속을 어긴 것으로 기록(신뢰도 하락)하고 이 연결로 내던 광고를 멈춤 (연결 화면 '취소' · 홈 3초 누르기 공통)
fun cancelMatch(context: Context, h: Handoff) {
    SeatNetwork.instance.leave(h)  // 연결은 3초 눌러 끊어야 끝나서 신뢰도는 건드리지 않음
    h.stage = Stage.CANCELLED
    context.store.handoff = null
}

// 자리 교체 완료: 둘 다 눌러야 끝 (연결이 풀리고 홈이 원래대로). 상대가 먼저 눌렀으면 내가 누르는 순간 끝
fun pressSwap(context: Context, h: Handoff) {
    if (h.swapped) return
    h.swapped = true
    if (h.partnerSwapped) return finishSwap(context, h)
    SeatNetwork.instance.swapped(h, done = false)
    context.store.handoff = h.toJson()
}

// 교체 완료를 다시 눌러 취소 (아직 상대가 안 눌렀을 때만 가능, 둘 다 누르면 바로 끝나므로)
fun cancelSwap(context: Context, h: Handoff) {
    if (!h.swapped) return
    h.swapped = false
    SeatNetwork.instance.unswapped(h)
    context.store.handoff = h.toJson()
}

// 연결된 상대가 교체 완료를 누름(on)·취소함. 지금 연결 상대가 보낸 것만 믿음 (광고가 반복돼 여러 번 들어옴)
fun partnerSwapped(context: Context, from: Int, session: String, on: Boolean = true) {
    val h = Handoff.fromJson(context.store.handoff) ?: return
    if (h.id != session || h.stage != Stage.MATCHED || h.partner?.device != from || h.partnerSwapped == on) return
    h.partnerSwapped = on
    if (h.swapped && on) finishSwap(context, h) else context.store.handoff = h.toJson()
    SeatService.onPartnerChanged?.invoke()
}

// 연결된 넘겨주는 사람이 하차역을 미룸: 내 연결의 하차역도 맞추고, 옛 하차역으로 묻던 질문은 지움
fun partnerDestChanged(context: Context, from: Int, session: String, dest: Int) {
    val h = Handoff.fromJson(context.store.handoff) ?: return
    if (h.id != session || h.stage != Stage.MATCHED || h.role != Role.RECEIVER || h.partner?.device != from || h.destStation == dest) return
    h.destStation = dest
    context.store.handoff = h.toJson()
    SeatService.clearAsk(context)
    android.widget.Toast.makeText(context, "상대가 ${Line.at(dest).name}에서 내리기로 바꿨어요", android.widget.Toast.LENGTH_LONG).show()
    SeatService.onPartnerChanged?.invoke()
}

// 둘 다 교체 완료를 눌렀을 때, 또는 상대가 멀어져 내가 '바꿨어요'라고 했을 때 (상대는 이미 블루투스 밖이라 혼자 끝냄)
fun finishSwap(context: Context, h: Handoff) {
    SeatNetwork.instance.swapped(h, done = true)
    // 자리 교체가 끝나면 착석 여부도 바뀜: 받은 사람은 이제 앉아 있음(위치는 아직 모름), 넘겨준 사람은 곧 내림(다음에 탈 때 다시 물음)
    context.store.seat = if (h.role == Role.RECEIVER) SeatSpot(seated = true, side = SeatSpot.UNKNOWN, block = SeatSpot.UNKNOWN) else null
    context.store.keepPromise(gave = h.role == Role.GIVER)  // 약속 이행 기록 (신뢰도)
    SwapDone.last = h.role
    context.store.handoff = null
    SeatService.swapDoneAt = SystemClock.elapsedRealtime()
}

// ── 자리 교체 완료: QR ──
// 넘겨주는 사람이 QR(연결 번호 + 연결할 때 나눠 가진 비밀값)을 보여 주고, 받는 사람이 찍으면 두 폰 모두 끝남

fun swapQrText(h: Handoff) = "morningconnect:swap:${h.id}:${h.secret}"

// 찍은 QR이 지금 연결의 것인지 (다른 연결·다른 QR이면 false)
fun swapQrMatches(h: Handoff, text: String?) = text == swapQrText(h)

// 받는 사람: QR을 찍으면 상대가 보여 준 것으로 보고 바로 끝냄 (상대 폰에는 완료가 블루투스로 전해짐)
fun completeByQr(context: Context, h: Handoff) {
    h.partnerSwapped = true
    pressSwap(context, h)
}

// 방금 끝난 자리 교체에서 내 역할 (홈이 한 번 읽고 지움: 받은 사람은 앉은 위치를 묻고, 넘겨준 사람은 인사)
object SwapDone {
    var last: Role? = null
}
