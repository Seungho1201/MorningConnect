package com.example.morningconnect

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogicTest {
    private lateinit var context: Context
    private val seoul = Line.indexOf("서울역")
    private val daebang = Line.indexOf("대방")

    @Before
    fun setUp() {
        Store.resetForTest()
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun line1_seoulToDaebangInFourStops_stopsAtTerminals() {
        assertEquals(62, Line.size)
        assertEquals("소요산", Line.at(0).name); assertEquals("인천", Line.at(Line.size - 1).name)
        assertEquals(4, Line.stopsBetween(seoul, daebang, Line.FORWARD))
        assertEquals("남영", Line.at(Line.step(seoul, 1, Line.FORWARD)).name)
        assertEquals("시청", Line.at(Line.step(seoul, -1, Line.FORWARD)).name)
        // 소요산 방면에서 대방은 이미 지나온 역
        assertEquals(-4, Line.stopsBetween(seoul, daebang, Line.BACKWARD))
        assertEquals("인천 방면", Line.dirName(Line.FORWARD)); assertEquals("소요산 방면", Line.dirName(Line.BACKWARD))
        // 종점에서는 더 가지 않음
        val incheon = Line.indexOf("인천")
        assertEquals(incheon, Line.step(incheon, 1, Line.FORWARD))
        assertEquals(0, Line.ahead(incheon, Line.FORWARD))
        assertEquals(incheon, Line.ahead(incheon, Line.BACKWARD))
    }

    @Test
    fun store_trainTurnsBackAtTerminal() {
        val store = Store.get(context)
        val ms = TrainClock.MS_PER_STOP
        // 동인천 → (1정거장) 인천 도착 → 한 정거장 시간 서 있음 → 소요산 방면으로 1정거장 가면 다시 동인천
        store.clock = TrainClock(Line.indexOf("동인천"), System.currentTimeMillis() - 3 * ms - 1_000, Line.FORWARD)
        assertEquals(Line.BACKWARD, store.clock.dir)
        assertEquals("동인천", Line.at(store.clock.current()).name)
    }

    @Test
    fun deviceId_staysWhileConnected_soPartnerStillRecognizesLeave() {
        val store = Store.get(context)
        val a = store.deviceId()
        assertTrue(a != store.deviceId())  // 연결이 없으면 앱을 켤 때마다 새 번호
        store.handoff = Handoff.create(Role.GIVER, daebang).toJson()
        val b = store.deviceId()
        assertEquals(b, store.deviceId())  // 연결 중엔 앱이 다시 켜져도 같은 번호
        assertEquals(b, BleSeatNetwork(context).me)
    }

    @Test
    fun josa_picksParticleByFinalConsonant() {
        assertEquals("사당으로", "사당".josa("으로", "로"))
        assertEquals("교대로", "교대".josa("으로", "로"))
        assertEquals("신림으로", "신림".josa("으로", "로"))
        assertEquals("을지로4가로", "을지로4가".josa("으로", "로"))
        assertEquals("500P가", "500P".josa("이", "가"))
    }

    @Test
    fun trainClock_movesOneStationPerInterval() {
        val start = 1_000_000L
        val clock = TrainClock(seoul, start, Line.FORWARD)
        assertEquals(seoul, clock.current(start))
        assertEquals("남영", Line.at(clock.current(start + TrainClock.MS_PER_STOP)).name)
        assertEquals(daebang, clock.current(start + 4 * TrainClock.MS_PER_STOP + 1))
        assertEquals(start + 4 * TrainClock.MS_PER_STOP, clock.arrivalAt(daebang, start))
        // 종점에 닿으면 거기서 멈춤
        assertEquals(Line.indexOf("인천"), clock.current(start + 100 * TrainClock.MS_PER_STOP))
        assertEquals(0.5f, clock.progress(start + TrainClock.MS_PER_STOP / 2), 0.001f)
        assertEquals(8, TrainClock.minutesFor(4))
    }

    @Test
    fun store_pointsTrustAndDestination() {
        val store = Store.get(context)
        assertEquals(Store.WELCOME_POINTS, store.points)
        assertEquals(100, store.trust)

        store.addPoints(100, "test")
        assertEquals(Store.WELCOME_POINTS + 100, store.points)
        assertEquals("test", store.history().first().label)

        repeat(42) { store.keepPromise(gave = true) }
        store.breakPromise()
        assertEquals(98, store.trust) // 42/43
        assertEquals(42, store.seatsGiven)

        val now = System.currentTimeMillis()
        store.clock = TrainClock(seoul, now, Line.FORWARD)
        store.destination = Destination(daebang, 2, store.clock.arrivalAt(daebang, now))
        assertEquals(4, store.stopsLeft(now))
        // 도착 후 잠시 지나면 하차역은 지워진다
        assertNull(store.stopsLeft(now + 4 * TrainClock.MS_PER_STOP + Store.ARRIVED_GRACE_MS))
        assertNull(store.destination)
    }

    @Test
    fun look_summaryAndJsonRoundTrip() {
        assertEquals("검정 패딩 · 청바지 · 흰 운동화", Look.DEFAULT.summary())
        val look = Look.DEFAULT.with("가방", Item(3, "백팩")).with("상의", Item(3, "코트"))
        assertEquals("베이지 코트 · 청바지 · 베이지 백팩 · 흰 운동화", look.summary())
        assertEquals(look, Look.fromJson(look.toJson()))
    }

    @Test
    fun news_parsesGoogleRss() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel><title>Google 뉴스</title>
              <item>
                <title>지하철 2호선 출근길 정상 운행 - 연합뉴스</title>
                <link>https://news.google.com/a</link>
                <pubDate>Tue, 24 Nov 2026 00:10:00 GMT</pubDate>
                <source url="https://www.yna.co.kr">연합뉴스</source>
              </item>
              <item>
                <title>오늘 날씨 맑음</title>
                <link>https://news.google.com/b</link>
                <pubDate>bad date</pubDate>
              </item>
            </channel></rss>
        """.trimIndent()
        val list = NewsRepo.parse(rss.byteInputStream())
        assertEquals(2, list.size)
        assertEquals("지하철 2호선 출근길 정상 운행", list[0].title)
        assertEquals("연합뉴스", list[0].source)
        assertTrue(list[0].publishedAt > 0)
        assertEquals(0L, list[1].publishedAt)
        assertEquals("12분 전", NewsRepo.ago(1_000_000L, 1_000_000L + 12 * 60_000))
    }

    @Test
    fun springInterpolator_overshootsThenSettles() {
        // 교체 완료 버튼 뒤집기: 애플 springDuration 0.5초 · bounce 0.3 과 같게 살짝 넘쳤다 멈춤
        val s = SpringInterpolator(500, 0.3f)
        assertEquals(0f, s.getInterpolation(0f), 0.001f)
        assertEquals(1f, s.getInterpolation(1f), 0.001f)
        val peak = (0..200).maxOf { s.getInterpolation(it / 200f) }
        assertTrue("peak $peak", peak in 1.02f..1.08f)  // 감쇠비 0.7 → 약 4.6% 넘침
        assertEquals(1f, s.getInterpolation(0.98f), 0.01f)  // 끝은 거의 멈춰 있음
        // 실제 값(1.13초 · 0.4): 처음 뒷면(1)에 닿는 때가 약 0.5초 = 예전 0.4초보다 20% 느림
        val flip = SpringInterpolator(1130, 0.4f)
        val arrive = (0..1000).first { flip.getInterpolation(it / 1000f) >= 1f } / 1000f * flip.totalMs
        assertEquals(500f, arrive, 30f)
        // 안 튕김(SMOOTH): 넘치지 않고 끝에 닿음
        val smooth = SpringInterpolator(Spring.MS, Spring.SMOOTH)
        assertTrue((0..200).all { smooth.getInterpolation(it / 200f) <= 1.0001f })
        assertEquals(1f, smooth.getInterpolation(0.98f), 0.01f)
        // 처음 속도(손을 뗄 때 속도): 시작 기울기가 그 속도
        val fling = SpringInterpolator(Spring.MS, Spring.SNAPPY, velocity = 4f)
        val dt = 0.002f
        assertEquals(4f, fling.getInterpolation(dt * 1000 / fling.totalMs) / dt, 0.3f)
    }

    @Test
    fun liveUpdate_nearbyCountThenSeatOffer() {
        // 켜져 있는 동안의 실시간 알림: 평소엔 같은 칸 인원, 누가 '곧 내려요'를 알리면 그 자리
        assertEquals("2명", SeatService.live(2, null).chip)
        val h = Handoff.create(Role.RECEIVER, Line.indexOf("대방"))
        val offer = SeatService.live(2, h)
        assertEquals("자리", offer.chip)
        assertEquals(h.id, offer.offerId)  // '바로 연결'이 이 자리 알림으로 연결
        // 내가 '곧 내려요'를 알리는 중이면 인원 대신 연결 중
        val sending = SeatService.live(1, null, sendingTo = Line.indexOf("창동"))
        assertEquals("연결 중", sending.title)
        assertEquals("연결 중", sending.chip)
        assertTrue(sending.text.startsWith("창동에서"))
        // 연결되면 연결 완료 + 상대 거리
        val matched = SeatService.live(1, null, partnerFar = "바로 옆 · 약 1m")
        assertEquals("연결 완료", matched.chip)
        assertEquals("상대 바로 옆 · 약 1m", matched.text)
        assertTrue(offer.text.startsWith("대방에서"))
    }

    @Test
    fun gps_passedStationsSetPositionThenDirection() {
        val store = context.store
        val now = System.currentTimeMillis()
        val chang = Line.indexOf("창동"); val nok = Line.indexOf("녹천")
        val c = Line.at(chang); val n = Line.at(nok)
        store.clock = TrainClock(Line.indexOf("서울역"), now, Line.BACKWARD)  // 방향을 반대로 알고 있음
        StationTracker.onFix(context, 37.30, 127.30, now)  // 역에서 먼 곳은 무시
        assertTrue(store.passed.isEmpty())
        // 첫 역: 위치만 그 역으로 (방향은 그대로)
        StationTracker.onFix(context, c.lat, c.lng, now)
        assertEquals(chang, store.clock.current(now))
        assertEquals(Line.BACKWARD, store.clock.dir)
        // 두 번째 역(녹천, 노선도에서 인천 쪽): 인천 방면으로 정해짐. 역 중심에서 100m 쯤 벗어나도 그 역
        StationTracker.onFix(context, n.lat + 0.001, n.lng, now + 120_000)
        assertEquals(Line.FORWARD, store.clock.dir)
        assertEquals(nok, store.clock.current(now + 120_000))
        // 다시 창동 쪽으로: 소요산 방면. 지난 역은 최근 3개
        StationTracker.onFix(context, c.lat, c.lng, now + 240_000)
        assertEquals(Line.BACKWARD, store.clock.dir)
        assertEquals(listOf(chang, nok, chang), store.passed.map { it.first })
        // 15분 넘게 지난 역은 버림 (어제 탄 역과 섞이지 않게)
        StationTracker.onFix(context, n.lat, n.lng, now + 240_000 + 16 * 60_000)
        assertEquals(listOf(nok), store.passed.map { it.first })
        assertEquals(chang, Line.nearest(c.lat, c.lng).first)
    }

    @Test
    fun talk_othersLineNotifiesOnlyWhenTalkScreenClosed() {
        shadowOf(context as Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val nm = shadowOf(context.getSystemService(NotificationManager::class.java))
        val net = BleSeatNetwork(context)
        val other = SeatMsg.Talk(net.me + 1, Peer(Look.DEFAULT, 1, 1, device = 1), listOf(1 to "안녕하세요"))
        fun text() = nm.allNotifications.single().extras.getCharSequence(Notification.EXTRA_TEXT).toString()

        App.visible = 0  // 앱 밖 (다른 테스트가 띄운 화면이 남아 있을 수 있음)
        net.heard(other)
        assertEquals("안녕하세요", text())
        assertTrue(net.unreadTalk)  // 홈 링의 채팅 빨간 점

        net.onTalk = {}  // 채팅 화면이 열려 있으면 알림 대신 화면에
        net.heard(SeatMsg.Talk(other.from, other.sender, listOf(2 to "또 왔어요")))
        assertEquals("안녕하세요", text())

        net.onTalk = null
        net.blocked += other.from  // 신고한 사람 말은 알리지 않음
        net.heard(SeatMsg.Talk(other.from, other.sender, listOf(3 to "신고됨")))
        assertEquals("안녕하세요", text())
    }

    @Test
    fun offer_otherLineNotShown() {
        // 다른 호선 폰의 자리 알림은 같은 칸일 수 없어 띄우지 않음
        val net = BleSeatNetwork(context)
        val shown = mutableListOf<Handoff>()
        net.onOffer = { shown += it }
        val giver = Peer(Look.DEFAULT, 1, 1, device = 7)
        net.maybeOffer(SeatMsg.Offer(7, 100, 3, giver, line = 5))
        assertTrue(shown.isEmpty())
        net.maybeOffer(SeatMsg.Offer(7, 101, 3, giver, line = 1))
        assertEquals(1, shown.size)
    }

    @Test
    fun partnerFar_byLostSignalOrDistance() {
        assertFalse(SeatService.partnerFar(1_000, 1.0))      // 바로 옆
        assertFalse(SeatService.partnerFar(10_000, null))    // 잠깐 안 보임 (화면이 꺼져 스캔이 느릴 때)
        assertTrue(SeatService.partnerFar(16_000, null))     // 15초 넘게 신호 없음
        assertTrue(SeatService.partnerFar(null, null))       // 오래돼 잊음
        assertTrue(SeatService.partnerFar(1_000, 25.0))      // 20m 넘게 떨어짐
    }

    @Test
    fun askSwap_atOrAfterGiversStopOrFar() {
        val nor = Line.indexOf("노량진")
        val f = Line.FORWARD
        assertNull(SeatService.askSwapTitle(Line.step(nor, -1, f), nor, f, far = false))  // 하차역 전
        assertEquals("노량진에 도착했어요", SeatService.askSwapTitle(nor, nor, f, far = false))  // 하차역에 닿으면 바로
        assertEquals("노량진을 지났어요", SeatService.askSwapTitle(Line.step(nor, 1, f), nor, f, far = false))
        assertEquals("노량진을 지났어요", SeatService.askSwapTitle(Line.step(nor, 1, f), nor, f, far = true))
        assertEquals("상대와 멀어졌어요", SeatService.askSwapTitle(Line.step(nor, -1, f), nor, f, far = true))
        assertEquals("노량진을 지났어요", SeatService.askSwapTitle(Line.step(nor, -1, f), nor, -f, far = false))  // 소요산 방면
    }

    @Test
    fun game_inviteNotifiesOnlyTargetOnce() {
        shadowOf(context as Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val nm = shadowOf(manager)
        val net = BleSeatNetwork(context)
        context.store.handoff = Handoff.create(Role.GIVER, 3).apply { stage = Stage.MATCHED; partner = Peer(Look.DEFAULT, 1, 1, device = net.me + 1) }.toJson()
        net.heardInvite(SeatMsg.Invite(net.me + 1, net.me + 2, 7))  // 다른 사람에게 보낸 것
        net.heardInvite(SeatMsg.Invite(net.me + 3, net.me, 7))      // 지금 상대가 아닌 사람 (끝난 연결의 상대 등)
        assertTrue(nm.allNotifications.isEmpty())
        net.heardInvite(SeatMsg.Invite(net.me + 1, net.me, 7))
        assertEquals("상대가 같이 게임하자고 해요", nm.allNotifications.single().extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        manager.cancelAll()
        net.heardInvite(SeatMsg.Invite(net.me + 1, net.me, 7))  // 같은 광고가 반복돼 들어옴
        assertTrue(nm.allNotifications.isEmpty())
        net.heardInvite(SeatMsg.Invite(net.me + 1, net.me, 8))  // 다시 누름
        assertEquals(1, nm.allNotifications.size)
    }

    @Test
    fun talk_partnerQuietOnAndOff() {
        val net = BleSeatNetwork(context)
        var changed = 0
        net.onQuiet = { changed++ }
        net.heardQuiet(SeatMsg.Quiet(5, true))
        net.heardQuiet(SeatMsg.Quiet(5, true))  // 광고가 반복돼 여러 번 와도 화면은 한 번만
        assertTrue(net.isQuiet(5))
        assertFalse(net.isQuiet(6))
        net.heardQuiet(SeatMsg.Quiet(5, false))
        assertFalse(net.isQuiet(5))
        assertEquals(2, changed)
    }
}
