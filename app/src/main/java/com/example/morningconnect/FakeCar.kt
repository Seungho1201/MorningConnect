package com.example.morningconnect

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.random.Random

/**
 * 시뮬레이션 (디버그 빌드만): 같은 칸에 블루투스로 잡히는 실제 사람이 없을 때, 가짜 승객들이 실제처럼 반응한다.
 * - 앉아 있는 사람이 '곧 내려요'를 알리면 몇 초 뒤 누군가 '갈게요'를 눌러 연결됨
 * - 서 있는 사람에게는 잠시 뒤 같은 칸 자리 알림(프로필)이 뜨고, 누르면 연결됨
 * - 연결 후에는 상대와의 거리가 점점 가까워지고, 자리 교체 완료는 QR로: 내가 QR을 보여 주면 상대가 곧 찍고, 내가 찍을 때는 찍는 척만 함
 * 실제 사람이 한 명이라도 잡히면 쓰지 않음 (두 폰으로 실제 테스트할 때 섞이지 않게).
 */
object FakeCar {
    const val FAKE_DEVICE = -7          // 가짜 상대의 폰 번호 (연결 정보에 저장돼서 앱을 다시 켜도 가짜인 걸 앎)
    private const val PEOPLE = 5        // 같은 칸에 있는 것으로 보일 인원
    private const val OFFER_LIFE_MS = 45_000L  // 자리 알림이 떠 있는 시간 (그 뒤엔 다른 사람이 받은 걸로 보고 사라짐)

    private val main = Handler(Looper.getMainLooper())
    private val random = Random.Default
    private var enabled: Boolean? = null

    // 디버그 빌드만. 단위 테스트(Robolectric)에서는 꺼서 가짜 승객의 타이머가 테스트 사이에 끼어들지 않게
    private fun enabled(context: Context) = enabled
        ?: (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 && android.os.Build.FINGERPRINT != "robolectric")
            .also { enabled = it }

    // 지금 시뮬레이션을 쓰는지: 디버그 빌드 + 블루투스로 잡히는 실제 사람이 없음
    fun active(context: Context): Boolean {
        if (!enabled(context)) return false
        val real = (SeatNetwork.instance as? BleSeatNetwork)?.nearby().orEmpty()
        return real.isEmpty()
    }

    fun isFake(h: Handoff?) = h?.partner?.device == FAKE_DEVICE

    // 홈 '같은 칸 N명'
    fun nearbyCount(context: Context) = if (active(context)) PEOPLE else null

    private fun later(minMs: Long, maxMs: Long, block: () -> Unit): SeatNetwork.Cancel {
        val r = Runnable(block)
        main.postDelayed(r, random.nextLong(minMs, maxMs))
        return SeatNetwork.Cancel { main.removeCallbacks(r) }
    }

    private fun peer(): Peer {
        val look = randomColorLook(random).toAvatarLook()  // 내 오늘의 룩과 같은 형식 (색만)
        val total = random.nextInt(5, 60)
        return Peer(look, total - random.nextInt(0, 3).coerceAtMost(total), total, FAKE_DEVICE)
    }

    // ── 앉아 있는 사람: '곧 내려요' → 몇 초 뒤 '갈게요' ──

    fun broadcast(onAccepted: (Peer) -> Unit) = later(3_000, 6_000) { onAccepted(peer()) }

    // ── 서 있는 사람: 같은 칸 자리 알림 ──

    private val offers = LinkedHashMap<String, Handoff>()
    private var nextOffer: SeatNetwork.Cancel? = null

    // 홈이 그릴 때마다 부름. 서 있고 아직 아무와도 연결 전이면 잠시 뒤 한 명이 '곧 내려요'를 알림
    // listening: 자리 알림을 받을 때 (내가 '곧 내려요'를 알리는 중이 아닐 때)
    fun offers(context: Context, listening: Boolean, onChange: () -> Unit): List<Handoff> {
        if (!listening || !active(context) || context.store.handoff != null) {
            nextOffer?.cancel(); nextOffer = null
            offers.clear()
            return emptyList()
        }
        if (offers.isEmpty() && nextOffer == null) nextOffer = later(5_000, 9_000) {
            nextOffer = null
            val clock = context.store.clock
            val cur = clock.current()
            val dest = Line.step(cur, random.nextInt(1, 4), clock.dir)
            val h = Handoff.create(Role.RECEIVER, dest).apply {
                partner = peer()
                partnerSeat = random.nextInt(SeatLocation.COUNT)  // 가짜 승객도 내 자리가 있음
                partnerStrip = ColorStripLook.from(partner!!.look).pack()  // 아바타와 같은 색
            }
            offers[h.id] = h
            main.postDelayed({ if (offers.remove(h.id) != null) onChange() }, OFFER_LIFE_MS)
            onChange()
        }
        return offers.values.toList()
    }

    // 프로필을 눌러 '갈게요': 잠깐 뒤 연결 확정
    fun accept(h: Handoff, onResult: (Boolean) -> Unit) = later(700, 1_300) {
        offers.remove(h.id)
        onResult(true)
    }

    // 받는 내가 가짜 상대의 QR을 찍음 (에뮬레이터 카메라로는 찍을 수 없어 찍는 척만): 잠깐 뒤 완료
    fun scan(onScanned: () -> Unit) = later(1_200, 1_800, onScanned)

    // ── 연결 후 ──

    private val matchedAt = HashMap<String, Long>()

    // 상대가 다가옴: 처음 약 7m에서 30초쯤 걸려 바로 옆까지
    fun distance(h: Handoff): Double {
        val t0 = matchedAt.getOrPut(h.id) { SystemClock.elapsedRealtime() }
        val sec = (SystemClock.elapsedRealtime() - t0) / 1000.0
        return (7.0 - sec * 0.22).coerceAtLeast(0.8)
    }

    // 넘겨주는 내가 QR을 보여 주면, 받는 상대가 몇 초 뒤 찍음 → 연결이 끝남
    fun partnerScansLater(context: Context) {
        val app = context.applicationContext
        later(3_000, 5_000) {
            val h = Handoff.fromJson(app.store.handoff) ?: return@later
            if (!isFake(h)) return@later
            matchedAt.remove(h.id)
            partnerSwapped(app, FAKE_DEVICE, h.id)
        }
    }
}
