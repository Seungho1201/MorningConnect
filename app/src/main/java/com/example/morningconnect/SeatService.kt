package com.example.morningconnect

import android.Manifest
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
                startForeground(ONGOING_ID, ongoing(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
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
        net.onSwapped = { from, session -> partnerSwapped(this, from, session) }
        SeatNetwork.instance = net
        // 앱이 다시 켜져도, 자리 교체 완료를 눌러 둔 상태면 상대에게 계속 알림
        Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED && it.swapped }?.let { net.swapped(it, done = false) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(bluetoothState)
        (SeatNetwork.instance as? BleSeatNetwork)?.stop()
        SeatNetwork.instance = SimulatedSeatNetwork()
        super.onDestroy()
    }

    private fun ongoing() = NotificationCompat.Builder(this, channel(this, BG_CHANNEL))
        .setSmallIcon(R.drawable.ic_bluetooth)
        .setContentTitle("같은 칸 자리 알림을 받고 있어요")
        .setContentText("블루투스로 가까운 사람을 찾는 중")
        .setOngoing(true)
        .setContentIntent(activity(this, 10, Intent(this, MainActivity::class.java)))
        .addAction(
            R.drawable.ic_stop, "끄기",
            PendingIntent.getService(this, 11, Intent(this, SeatService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE),
        )
        .build()

    // 연결된 상대가 해제함: 이 폰도 연결을 풂 (해제한 쪽만 약속 불이행). 지금 연결 상대가 보낸 것만 믿음
    private fun partnerLeft(from: Int, session: String) {
        val store = store
        val h = Handoff.fromJson(store.handoff) ?: return
        if (h.id != session || h.stage != Stage.MATCHED || h.partner?.device != from) return
        store.handoff = null
        onPartnerChanged?.let { it(); return }
        post(this, ONGOING_ID + 2, "상대가 연결을 해제했어요", "자리 인계가 취소됐어요", activity(this, 13, Intent(this, MainActivity::class.java)))
    }

    // 받는 사람: 같은 칸 사람이 '곧 내려요'를 알렸을 때
    private fun notifyOffer(h: Handoff) {
        val store = store
        if (store.handoff != null) return  // 이미 자리를 주고받는 중
        onOfferInApp?.let { it(h); return }  // 게임 화면이 떠 있으면 그 위에 바로 띄움
        val open = Intent(this, ReceiveActivity::class.java).putExtra(ReceiveActivity.EXTRA_HANDOFF, h.toJson().toString())
        post(
            this, h.id.hashCode(), "같은 칸 자리가 곧 비어요",
            "${Line.at(h.destStation).name}에서 내릴 예정이에요 · 눌러서 확인",
            activity(this, h.id.hashCode(), open),
        )
    }

    companion object {
        private const val TAG = "seat"
        private const val CHANNEL = "seat"
        private const val BG_CHANNEL = "seat_bg"
        private const val ONGOING_ID = 2
        private const val ACTION_STOP = "com.example.morningconnect.SEAT_STOP"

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
            ContextCompat.startForegroundService(context, Intent(context, SeatService::class.java))
            return true
        }

        val running get() = (SeatNetwork.instance as? BleSeatNetwork)?.scanning == true

        // 알림 대신 화면 안에서 자리 알림을 받을 화면 (미니게임 중)
        var onOfferInApp: ((Handoff) -> Unit)? = null

        // 앱이 떠 있을 때 상대가 연결을 해제하거나 자리 교체 완료를 누르면 (알림 대신 화면에서 바로)
        var onPartnerChanged: (() -> Unit)? = null

        // 넘겨주는 사람: 앱이 뒤에 있을 때 누가 '갈게요'를 눌렀다고 알림
        fun notifyMatched(context: Context) = post(
            context, ONGOING_ID + 1, "연결됐어요", "상대가 자리 앞으로 오고 있어요 · 눌러서 서로 찾기",
            activity(context, 12, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)),
        )

        private fun post(context: Context, id: Int, title: String, text: String, open: PendingIntent) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val n = NotificationCompat.Builder(context, channel(context, CHANNEL))
                .setSmallIcon(R.drawable.ic_bluetooth)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            context.getSystemService(NotificationManager::class.java).notify(TAG, id, n)
        }

        private fun activity(context: Context, code: Int, intent: Intent) = PendingIntent.getActivity(
            context, code, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        private fun channel(context: Context, id: String): String {
            if (Build.VERSION.SDK_INT >= 26) {
                val (name, importance) = if (id == CHANNEL) "같은 칸 자리 알림" to NotificationManager.IMPORTANCE_HIGH
                else "같은 칸 찾기 (켜져 있는 동안)" to NotificationManager.IMPORTANCE_LOW
                context.getSystemService(NotificationManager::class.java)
                    .createNotificationChannel(NotificationChannel(id, name, importance))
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

// 연결된 상대가 자리 교체 완료를 누름. 지금 연결 상대가 보낸 것만 믿음 (광고가 반복돼 여러 번 들어옴)
fun partnerSwapped(context: Context, from: Int, session: String) {
    val h = Handoff.fromJson(context.store.handoff) ?: return
    if (h.id != session || h.stage != Stage.MATCHED || h.partner?.device != from || h.partnerSwapped) return
    h.partnerSwapped = true
    if (h.swapped) finishSwap(context, h) else context.store.handoff = h.toJson()
    SeatService.onPartnerChanged?.invoke()
}

private fun finishSwap(context: Context, h: Handoff) {
    SeatNetwork.instance.swapped(h, done = true)
    // 자리 교체가 끝나면 착석 여부도 바뀜: 받은 사람은 이제 앉아 있음(위치는 아직 모름), 넘겨준 사람은 곧 내림(다음에 탈 때 다시 물음)
    context.store.seat = if (h.role == Role.RECEIVER) SeatSpot(seated = true, side = SeatSpot.UNKNOWN, block = SeatSpot.UNKNOWN) else null
    context.store.keepPromise(gave = h.role == Role.GIVER)  // 약속 이행 기록 (신뢰도)
    SwapDone.last = h.role
    context.store.handoff = null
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
