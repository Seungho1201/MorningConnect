package com.example.morningconnect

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
    fun handoff_certificateVerifiesOnlyForSameSession() {
        val h = Handoff.create(Role.GIVER, daebang)
        assertTrue(h.verify(h.certificate()))
        assertTrue(h.number in 10..99)

        val other = Handoff.create(Role.GIVER, daebang)
        assertFalse(h.verify(other.certificate()))
        // 번호를 바꾼 위조 QR
        val parts = h.certificate().split(":")
        assertFalse(h.verify("MC1:${parts[1]}:${(h.number % 89) + 10}:${parts[3]}"))
        assertFalse(h.verify("hello"))

        val restored = Handoff.fromJson(h.toJson())!!
        assertTrue(restored.verify(h.certificate()))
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
}
