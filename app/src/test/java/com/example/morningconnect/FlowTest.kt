package com.example.morningconnect

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

// 자리 넘기기 전체 흐름 (상대방은 SimulatedSeatNetwork)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FlowTest {
    private lateinit var context: Context
    private lateinit var store: Store
    private val sadang = Line.indexOf("대방")  // 서울역에서 인천 방면 4정거장

    @Before
    fun setUp() {
        Store.resetForTest()
        context = ApplicationProvider.getApplicationContext()
        SendDown.cancel(context)
        SeatService.swapDoneAt = 0L
        SeatService.pendingAsk = null
        SeatService.answeredAsks.clear()
        store = Store.get(context)
        val now = System.currentTimeMillis()
        store.clock = TrainClock(Line.indexOf("서울역"), now, Line.FORWARD)
        store.destination = Destination(sadang, 2, store.clock.arrivalAt(sadang, now))
    }

    private fun idle(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
    private fun latestDialog() = ShadowDialog.getLatestDialog() as AlertDialog

    @Test
    fun giver_notifyThenConnect_centerTapDoesNothing() {
        // 하차역을 정해 두면 홈의 곧 내려요를 누르자마자 같은 칸에 알림 (따로 화면 없음)
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            a.findViewById<android.view.View>(R.id.center).performClick()
            assertNull(shadowOf(a).nextStartedActivity)
            assertEquals(Stage.WAITING, Handoff.fromJson(store.handoff)!!.stage)
            assertEquals("알리는 중", a.findViewById<android.widget.TextView>(R.id.centerTitle).text)
            idle(7)
            // 연결되면 홈에 남아 링 메뉴가 보이고, 가운데 버튼은 짧게 누르면 아무 일 없음
            assertNull(shadowOf(a).nextStartedActivity)
            assertEquals("연결 완료", a.findViewById<android.widget.TextView>(R.id.centerTitle).text)
            assertTrue(a.findViewById<android.view.View>(R.id.partnerLook).isShown)
            // 연결 애니메이션이 끝나면 버튼은 원래 크기, 메뉴는 제자리
            assertEquals(1f, a.findViewById<android.view.View>(R.id.center).scaleX, 0.01f)
            assertEquals(0f, a.findViewById<android.view.View>(R.id.game).translationX, 0.01f)
            assertEquals(1f, a.findViewById<android.view.View>(R.id.game).alpha, 0.01f)
            // 새 창 없음 (앱을 열 때 뜬 착석 여부 시트는 그대로)
            val before = ShadowDialog.getLatestDialog()
            a.findViewById<android.view.View>(R.id.center).performClick()
            assertNull(shadowOf(a).nextStartedActivity)
            assertTrue(ShadowDialog.getLatestDialog() === before)
        }
        val h = Handoff.fromJson(store.handoff)!!
        assertEquals(Stage.MATCHED, h.stage)
        assertTrue(h.partner != null)
    }

    @Test
    fun receiver_accept_goesHomeConnected() {
        ActivityScenario.launch(ReceiveActivity::class.java).onActivity { a ->
            a.findViewById<android.view.View>(R.id.go).performClick()
            idle(2)
            assertEquals(MainActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
        }
        val h = Handoff.fromJson(store.handoff)!!
        assertEquals(Role.RECEIVER, h.role)
        assertEquals(Stage.MATCHED, h.stage)
    }

    @Test
    fun cancelWhileWaiting_keepsTrust() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            a.findViewById<android.view.View>(R.id.center).performClick()
            a.findViewById<android.view.View>(R.id.center).performClick() // 알림 취소
            idle(7)
            assertNull(shadowOf(a).nextStartedActivity)
            assertEquals("곧 내려요", a.findViewById<android.widget.TextView>(R.id.centerTitle).text)
        }
        assertNull(store.handoff)
        assertEquals(0, store.promisesTotal)
    }

    @Test
    fun arrivalAlarmAction_sendsRightAway() {
        val intent = android.content.Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_SEND_DOWN, true)
        ActivityScenario.launch<MainActivity>(intent).onActivity {
            assertEquals(Stage.WAITING, Handoff.fromJson(store.handoff)!!.stage)
        }
    }

    @Test
    fun receiver_cardShowsPartnersStopInsteadOfSettingOwn() {
        // 자리를 이어받는 사람은 연결 중 '하차역 설정하기' 대신 상대가 내릴 역이 보임 (눌러서 바꾸지 않음)
        store.destination = null
        val stop = Line.step(store.clock.current(), 2, store.clock.dir)
        store.handoff = Handoff.create(Role.RECEIVER, stop).apply { stage = Stage.MATCHED; partner = Peer(Look.DEFAULT, 1, 1, device = 42) }.toJson()
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            idle(1)
            val picker = a.findViewById<android.widget.LinearLayout>(R.id.picker)
            val rows = (0 until picker.childCount).map { picker.getChildAt(it).contentDescription?.toString().orEmpty() }
            assertTrue(rows.toString(), rows.any { it.startsWith("상대가 내릴 역 ${Line.at(stop).name}") })
            assertTrue(rows.none { it == "하차역 설정하기" })
        }
    }

    @Test
    fun askSwap_onlyForThatConnection_yesFinishesHere() {
        // 묻던 질문이 남아 있으면 홈에 오면 물음. '바꿨어요'면 상대 확인 없이 교체 완료로 끝남 (약속 이행 +1)
        val h = Handoff.create(Role.RECEIVER, sadang).apply { stage = Stage.MATCHED; partner = Peer(Look.DEFAULT, 1, 1, device = 42) }
        store.handoff = h.toJson()
        val kept = store.promisesKept
        // 끝난 다른 연결의 질문은 묻지 않음 (새 연결을 끝내 버리지 않게)
        SeatService.pendingAsk = SeatService.AskSwap("00000000", "상대와 멀어졌어요")
        ActivityScenario.launch(MainActivity::class.java).use { it.onActivity { idle(1); assertNull(ShadowDialog.getLatestDialog()) } }
        SeatService.pendingAsk = SeatService.AskSwap(h.id, "상대와 멀어졌어요")
        ActivityScenario.launch(MainActivity::class.java).onActivity {
            idle(1)
            val d = latestDialog()
            assertTrue(d.isShowing)
            d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            idle(1)
            assertNull(store.handoff)
            assertEquals(kept + 1, store.promisesKept)
            assertNull(SeatService.pendingAsk)
            assertTrue(SeatService.AskSwap(h.id, "상대와 멀어졌어요") in SeatService.answeredAsks)
        }
    }

    @Test
    fun askSwap_connectionEndedWhileAsking_recordsNothing() {
        // 묻는 사이 상대가 연결을 끊음: 창이 닫히고, 그 전에 '바꿨어요'를 눌러도 아무것도 기록하지 않음
        val h = Handoff.create(Role.RECEIVER, sadang).apply { stage = Stage.MATCHED; partner = Peer(Look.DEFAULT, 1, 1, device = 42) }
        store.handoff = h.toJson()
        val kept = store.promisesKept
        SeatService.pendingAsk = SeatService.AskSwap(h.id, "대방을 지났어요")
        ActivityScenario.launch(MainActivity::class.java).onActivity {
            idle(1)
            val d = latestDialog()
            store.handoff = null  // 상대가 해제 (partnerLeft)
            d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            idle(1)
            assertEquals(kept, store.promisesKept)
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun home_routeCardKeepsHeight_nearDestinationOrTerminal() {
        // 접힌 노선 카드는 줄이 줄어도(하차역이 바로 다음 역 · 종점 바로 앞 · 하차역 없음) 높이가 그대로
        var rows = 0
        fun height(): Int {
            var h = 0
            ActivityScenario.launch(MainActivity::class.java).use {
                it.onActivity { a ->
                    idle(1)
                    h = a.findViewById<android.view.View>(R.id.pickerScroll).height
                    rows = a.findViewById<android.widget.LinearLayout>(R.id.picker).childCount
                }
            }
            return h
        }
        val now = System.currentTimeMillis()
        val full = height()  // 하차역이 4정거장 뒤: 지난 역 · 지금 역 · 다음 두 역 · 하차역
        assertTrue(full > 0)
        val next = Line.step(store.clock.current(), 1, Line.FORWARD)
        store.destination = Destination(next, 2, store.clock.arrivalAt(next, now))
        assertEquals(full, height())
        assertEquals(5, rows)  // 지난 역 · 지금 역 · 하차역 + 남는 두 줄에 하차역 다음 역(흐린 회색)
        store.destination = null
        assertEquals(full, height())
        store.clock = TrainClock(Line.size - 2, now, Line.FORWARD)  // 종점 바로 앞
        assertEquals(full, height())
    }

    @Test
    fun home_withoutDestination_picksStopInCard() {
        store.destination = null
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            val picker = a.findViewById<android.widget.LinearLayout>(R.id.picker)
            fun rows() = (0 until picker.childCount).map(picker::getChildAt)
            fun choices() = rows().filter { it.contentDescription?.endsWith("하차역으로 정하기") == true }
            // 노선 카드 맨 아래 줄은 '하차역 설정하기'. 곧 내려요를 누르면 화면을 넘기지 않고 카드를 펼쳐 하차역 고르기
            assertEquals("하차역 설정하기", rows().last().contentDescription)
            a.findViewById<android.view.View>(R.id.center).performClick()
            assertNull(shadowOf(a).nextStartedActivity)
            assertNull(store.handoff)
            assertEquals(Line.ahead(store.clock.current(), store.clock.dir), choices().size)  // 지금 역 다음부터 종점까지
            assertTrue(rows().any { it.contentDescription == "하차역 알림 설정" })
            choices()[2].performClick()  // 3정거장 뒤
            idle(1)
            assertEquals(Line.step(store.clock.current(), 3, store.clock.dir), store.destination!!.station)
            assertTrue(choices().isEmpty())  // 접힘
        }
    }

    @Test
    fun home_connected_destRowDoesNotOpenList() {
        // 연결 중에는 하차역 줄을 눌러도 목록이 펼쳐지지 않음
        store.handoff = Handoff.create(Role.GIVER, sadang).apply { stage = Stage.MATCHED; partner = Peer(Look.DEFAULT, 1, 1) }.toJson()
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            idle(1)
            val picker = a.findViewById<android.widget.LinearLayout>(R.id.picker)
            fun rows() = (0 until picker.childCount).map(picker::getChildAt)
            rows().first { it.contentDescription?.startsWith("내릴 역") == true }.performClick()
            idle(1)
            assertTrue(rows().none { it.contentDescription?.endsWith("하차역으로 정하기") == true })
        }
    }

    @Test
    fun home_destRow_reopensPickerInCard() {
        // 하차역(대방)이 있을 때 노선 끝의 내릴 역 줄을 누르면 카드를 펼쳐 다른 역으로 바꿀 수 있고, '접기'로 그대로 닫음
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            val picker = a.findViewById<android.widget.LinearLayout>(R.id.picker)
            fun rows() = (0 until picker.childCount).map(picker::getChildAt)
            rows().first { it.contentDescription?.startsWith("내릴 역") == true }.performClick()
            idle(1)
            assertNull(shadowOf(a).nextStartedActivity)
            assertTrue(rows().any { it.contentDescription?.startsWith("대방, 내릴 역") == true })  // 지금 하차역 표시
            rows().first { it.contentDescription == "하차역 고르기 접기" }.performClick()
            idle(1)
            assertEquals(sadang, store.destination!!.station)
            assertTrue(rows().none { it.contentDescription?.endsWith("하차역으로 정하기") == true })
        }
    }

    @Test
    fun home_tapOutsideOpenList_foldsOnly() {
        // 펼친 하차역 목록 밖(아래 '곧 내려요' 자리)을 누르면 목록만 접히고, 그 누름은 버튼에 가지 않음
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            val picker = a.findViewById<android.widget.LinearLayout>(R.id.picker)
            fun rows() = (0 until picker.childCount).map(picker::getChildAt)
            rows().first { it.contentDescription?.startsWith("내릴 역") == true }.performClick()
            idle(1)
            assertTrue(rows().any { it.contentDescription?.endsWith("하차역으로 정하기") == true })
            val center = a.findViewById<android.view.View>(R.id.center)
            val at = IntArray(2).also(center::getLocationOnScreen)
            val x = at[0] + center.width / 2f; val y = at[1] + center.height * 0.9f  // 카드에 안 덮인 버튼 아래쪽
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val ev = android.view.MotionEvent.obtain(0, 0, action, x, y, 0)
                a.dispatchTouchEvent(ev); ev.recycle()
            }
            idle(1)
            assertTrue(rows().none { it.contentDescription?.endsWith("하차역으로 정하기") == true })
            assertEquals(sadang, store.destination!!.station)
            assertTrue(!SendDown.waiting)  // '곧 내려요'가 눌리지 않음
        }
    }

    @Test
    fun home_swipeSideways_movesBetweenPages() {
        // 뉴스(0) ← 홈(1) → 오늘의 룩(2): 미는 동안 화면이 손가락을 따라가고, 3분의 1 넘게 밀고 놓으면 옆 화면으로
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            val home = a.findViewById<android.view.View>(R.id.content)
            fun swipe(part: Float, release: Boolean = true) = swipe(a, a.window.decorView.width * part, release)
            swipe(0.3f, release = false)
            assertTrue(home.translationX > 0f)  // 놓기 전에도 따라 움직임
            touch(a, android.view.MotionEvent.ACTION_UP, a.window.decorView.width * 0.8f)
            idle(1)
            assertEquals(0, a.currentPage)
            val news = a.findViewById<android.view.View>(R.id.pageNews)
            swipe(0.45f, release = false)
            assertTrue(news.scaleX > 1f)  // 뉴스보다 왼쪽 화면은 없어서 대신 늘어남
            assertEquals(0f, news.translationX, 0.5f)
            touch(a, android.view.MotionEvent.ACTION_UP, a.window.decorView.width * 0.95f)
            idle(1)
            assertEquals(1f, news.scaleX, 0.001f)  // 놓으면 돌아옴
            assertEquals(0, a.currentPage)
            swipe(-0.45f); idle(1)
            assertEquals(1, a.currentPage)
            assertEquals(0f, home.translationX, 0.5f)
            swipe(-0.45f); idle(1)
            assertEquals(2, a.currentPage)
            swipe(0.1f); idle(1)
            assertEquals(2, a.currentPage)  // 조금만 밀면 제자리
            swipe(0.45f); idle(1)
            assertEquals(1, a.currentPage)
            assertNull(shadowOf(a).nextStartedActivity)  // 새 화면을 띄우지 않고 옆으로 넘김
        }
    }

    @Test
    fun lookActivity_backWithoutChanges_closes() {
        // 홈 밖에서 따로 띄운 오늘의 룩: 안 바꿨으면 뒤로 가기로 바로 닫힘
        ActivityScenario.launch(LookActivity::class.java).onActivity { a ->
            a.onBackPressedDispatcher.onBackPressed()
            assertTrue(a.isFinishing)
        }
    }

    private var touchTime = 0L
    private fun touch(a: android.app.Activity, action: Int, x: Float) {
        touchTime += 16
        val ev = android.view.MotionEvent.obtain(0, touchTime, action, x, 300f, 0)
        a.dispatchTouchEvent(ev); ev.recycle()
    }

    // 화면 가운데에서 옆으로 밂 (누름 → 움직임 몇 번 → 뗌)
    private fun swipe(a: android.app.Activity, dx: Float, release: Boolean = true) {
        val x = a.window.decorView.width / 2f
        touch(a, android.view.MotionEvent.ACTION_DOWN, x)
        for (k in 1..6) touch(a, android.view.MotionEvent.ACTION_MOVE, x + dx * k / 6)
        if (release) touch(a, android.view.MotionEvent.ACTION_UP, x + dx)
    }

    @Test
    fun home_hiddenStops_noFoldButton() {
        // 서울역 → 대방 4정거장: 다음 두 역 뒤 중간 역은 펼치기 버튼 없이 점선으로만 (펼쳐 보려면 하차역 줄을 누름)
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            val picker = a.findViewById<android.widget.LinearLayout>(R.id.picker)
            val rows = (0 until picker.childCount).map(picker::getChildAt)
            assertTrue(rows.none { it.contentDescription?.contains("펼치기") == true })
            assertTrue(rows.last().contentDescription!!.startsWith("내릴 역 대방"))
            assertEquals(5, rows.size)  // 지난 역 · 지금 역 · 다음 두 역 · 하차역
        }
    }

    @Test
    fun home_bottomLookOpensLook_partnerLookShowsPartner() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            assertTrue(a.findViewById<android.view.View>(R.id.look).isShown)  // 연결 전에도 하단에
            assertTrue(a.findViewById<android.view.View>(R.id.navNews).isShown)
            a.findViewById<android.view.View>(R.id.look).performClick()
            idle(1)
            assertEquals(2, a.currentPage)  // 오른쪽 옆 화면(오늘의 룩)으로 넘어감
        }
        val partner = Look.DEFAULT.with("상의", Item(3, "코트"))
        store.handoff = Handoff.create(Role.GIVER, sadang).apply { stage = Stage.MATCHED; this.partner = Peer(partner, 1, 1) }.toJson()
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            assertEquals(partner, a.findViewById<CharacterView>(R.id.partnerAvatar).look)
            // 연결되면 하단 오늘의 룩은 링 자리로 (하단은 빈자리)
            assertTrue(!a.findViewById<android.view.View>(R.id.look).isShown)
            assertTrue(a.findViewById<android.view.View>(R.id.myLook).isShown)
            assertTrue(!a.findViewById<android.view.View>(R.id.navNews).isShown)
            assertTrue(a.findViewById<android.view.View>(R.id.news).isShown)
            a.findViewById<android.view.View>(R.id.partnerLook).performClick()
            assertTrue(latestDialog().isShowing)
        }
    }

    @Test
    fun home_swapNeedsBothPresses_thenHomeGoesBack() {
        val partner = Peer(Look.DEFAULT, 1, 1, device = 42)
        val h = Handoff.create(Role.GIVER, sadang).apply { stage = Stage.MATCHED; this.partner = partner }
        store.handoff = h.toJson()
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            val swap = a.findViewById<android.view.View>(R.id.swap)
            swap.performClick()
            idle(2)  // 뒤집기 애니메이션(스프링)이 멈출 때까지
            // 나만 누름: 뒤집혀 초록 뒷면이 나오고 연결은 그대로
            assertTrue(Handoff.fromJson(store.handoff)!!.swapped)
            assertTrue(swap.contentDescription.contains("누름"))
            assertEquals(0f, swap.rotationY, 0.01f)
            // 초록일 때 다시 누르면 취소하고 원래 모양으로, 또 누르면 다시 초록
            swap.performClick(); idle(2)
            assertTrue(!Handoff.fromJson(store.handoff)!!.swapped)
            assertTrue(!swap.contentDescription.contains("누름"))
            swap.performClick(); idle(2)
            assertTrue(Handoff.fromJson(store.handoff)!!.swapped)
            partnerSwapped(a, 7, h.id)  // 연결 상대가 아닌 폰이 보낸 건 무시
            assertNotNull(store.handoff)
            // 상대도 누르면 연결이 끝나고 홈이 원래대로
            partnerSwapped(a, 42, h.id)
            assertNull(store.handoff)
            assertTrue(!swap.isShown)
            assertTrue(a.findViewById<android.view.View>(R.id.look).isShown)
            // 가운데 버튼이 초록 '교체 완료!'에서 2.5초에 걸쳐 원래대로
            assertEquals("교체 완료!", a.findViewById<TextView>(R.id.centerTitle).text)
            idle(3)
            assertEquals("곧 내려요", a.findViewById<TextView>(R.id.centerTitle).text)
            // 두 메뉴가 가운데 버튼 밑으로 내려온 뒤 역명판은 다시 위 층 (터치를 받게)
            assertEquals(0f, a.findViewById<android.view.View>(R.id.signboard).translationZ, 0.01f)
        }
        // 상대가 먼저 누름: 내가 누르는 순간 끝
        val h2 = Handoff.create(Role.RECEIVER, sadang).apply { stage = Stage.MATCHED; this.partner = partner }
        store.handoff = h2.toJson()
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            partnerSwapped(a, 42, h2.id)
            partnerSwapped(a, 42, h2.id, on = false)  // 상대가 다시 눌러 취소
            assertTrue(!Handoff.fromJson(store.handoff)!!.partnerSwapped)
            partnerSwapped(a, 42, h2.id)
            assertTrue(Handoff.fromJson(store.handoff)!!.partnerSwapped)
            a.findViewById<android.view.View>(R.id.swap).performClick()
            assertNull(store.handoff)
        }
    }

    @Test
    fun home_menuButtonHiddenForNow() {
        // 마이 페이지로 가는 왼쪽 위 메뉴는 임시로 숨겨 둠
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            assertTrue(!a.findViewById<android.view.View>(R.id.my).isShown)
        }
    }

    @Test
    fun home_holdConnectedCenter3s_disconnects() {
        store.handoff = Handoff.create(Role.GIVER, sadang).apply { stage = Stage.MATCHED; partner = Peer(Look.DEFAULT, 1, 1) }.toJson()
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            val c = a.findViewById<android.view.View>(R.id.center)
            fun ev(action: Int) = android.view.MotionEvent.obtain(0, 0, action, c.width / 2f, c.height / 2f, 0)
            // 짧게 누르면 아무 일 없이 연결 유지
            c.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN))
            c.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP))
            idle(1)
            assertNull(ShadowDialog.getLatestDialog())
            assertTrue(store.handoff != null)
            // 계속 누르고 있으면 해제
            c.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN))
            idle(4)
            assertNull(store.handoff)
            c.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP))
            idle(1)
            assertNull(ShadowDialog.getLatestDialog())
            assertNull(shadowOf(a).nextStartedActivity)
            assertTrue(!a.findViewById<android.view.View>(R.id.partnerLook).isShown)
            assertTrue(!a.findViewById<android.view.View>(R.id.holdRing).isShown)
        }
        assertEquals(0, store.promisesTotal)  // 연결은 끊어야 끝나서 신뢰도는 그대로
        assertEquals(100, store.trust)
    }

    @Test
    fun home_centerShrinksWhilePressed() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            val c = a.findViewById<android.view.View>(R.id.center)
            fun ev(action: Int) = android.view.MotionEvent.obtain(0, 0, action, c.width / 2f, c.height / 2f, 0)
            c.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN))
            idle(1)
            assertEquals(MainActivity.CENTER_BIG * MainActivity.PRESSED, c.scaleX, 0.01f)
            c.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_CANCEL))
            idle(1)
            assertEquals(MainActivity.CENTER_BIG, c.scaleX, 0.01f)
        }
    }

    @Test
    fun home_ringMenusOnlyWhenConnected() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            assertTrue(!a.findViewById<android.view.View>(R.id.partnerLook).isShown)
            assertTrue(!a.findViewById<android.view.View>(R.id.game).isShown)
            assertTrue(!a.findViewById<android.view.View>(R.id.ring).isShown)
            assertEquals(MainActivity.CENTER_BIG, a.findViewById<android.view.View>(R.id.center).scaleX, 0.01f)
        }
        store.handoff = Handoff.create(Role.GIVER, sadang).apply { stage = Stage.MATCHED; partner = Peer(Look.DEFAULT, 1, 1) }.toJson()
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            assertTrue(a.findViewById<android.view.View>(R.id.partnerLook).isShown)
            assertTrue(a.findViewById<android.view.View>(R.id.game).isShown)
            assertTrue(a.findViewById<android.view.View>(R.id.ring).isShown)
        }
    }

    @Test
    fun home_connected_ringDoesNotRotate_swipeMovesPages() {
        store.handoff = Handoff.create(Role.GIVER, sadang).apply { stage = Stage.MATCHED; partner = Peer(Look.DEFAULT, 1, 1) }.toJson()
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            idle(1)
            val menu = a.findViewById<OrbitMenu>(R.id.menu)
            val cx = menu.width / 2f; val cy = menu.height / 2f; val r = 140 * a.resources.displayMetrics.density
            fun ev(action: Int, deg: Double, t: Long): android.view.MotionEvent {
                val rad = Math.toRadians(deg)
                return android.view.MotionEvent.obtain(0, t, action, (cx + r * Math.sin(rad)).toFloat(), (cy - r * Math.cos(rad)).toFloat(), 0)
            }
            // 오른쪽 아래 빈 원 위에서 원을 따라 끌어도 링은 그대로
            menu.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN, 108.0, 0))
            for (i in 1..12) menu.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_MOVE, 108.0 + i * 5, i * 16L))
            menu.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP, 168.0, 13 * 16L))
            idle(1)
            assertEquals(0f, menu.offset, 0.01f)

            // 연결 중에도 좌우로 밀면 옆 화면으로
            swipe(a, -a.window.decorView.width * 0.45f); idle(1)
            assertEquals(2, a.currentPage)
            swipe(a, a.window.decorView.width * 0.45f); idle(1)
            assertEquals(1, a.currentPage)

            // 링 버튼을 누르면 해당 화면으로
            a.findViewById<android.view.View>(R.id.news).performClick()
            idle(1)
            assertEquals(0, a.currentPage)  // 왼쪽 옆 화면(뉴스)으로 넘어감
        }
    }

    @Test
    fun widget_sendDown_opensHomeWithoutBluetooth_cancelsWhileWaiting() {
        val manager = shadowOf(AppWidgetManager.getInstance(context))
        val id = manager.createWidget(SeatWidget::class.java, R.layout.widget_seat)
        fun text(v: Int) = manager.getViewFor(id).findViewById<TextView>(v).text.toString()
        assertEquals("주변 찾기 꺼짐", text(R.id.status))
        assertEquals("곧 내려요", text(R.id.sendDownText))
        fun press(action: String) = Robolectric.buildActivity(WidgetActivity::class.java,
            Intent(context, WidgetActivity::class.java).setAction(action)).create().get()
        // 블루투스를 못 켜면(테스트 환경) 홈을 열어 거기서 알림
        val a = press(SeatWidget.ACTION_SEND_DOWN)
        assertTrue(a.isFinishing)
        val home = shadowOf(a).nextStartedActivity
        assertEquals(MainActivity::class.java.name, home.component?.className)
        assertTrue(home.getBooleanExtra(MainActivity.EXTRA_SEND_DOWN, false))
        // 알리는 중이면 위젯이 '알림 취소'가 되고, 누르면 앱을 열지 않고 바로 취소
        SendDown.start(context)
        SeatWidget.update(context)
        assertEquals("알림 취소", text(R.id.sendDownText))
        val b = press(SeatWidget.ACTION_SEND_DOWN)
        assertNull(shadowOf(b).nextStartedActivity)
        assertTrue(!SendDown.waiting)
        assertNull(store.handoff)
        assertEquals("곧 내려요", text(R.id.sendDownText))
        // 주변 찾기도 블루투스를 못 켜면 홈에서 권한 · 블루투스부터
        assertTrue(shadowOf(press(SeatWidget.ACTION_FIND)).nextStartedActivity.getBooleanExtra(MainActivity.EXTRA_FIND, false))
        // 서 있으면(자리 찾는 중) 곧 내려요가 흐려지고, 눌러도 보내지 않고 홈만 엶 (알리기 요청은 안 넘김)
        store.seat = SeatSpot(seated = false)
        SeatWidget.update(context)
        assertEquals("곧 내려요, 서 있음이라 알릴 수 없어요", manager.getViewFor(id).findViewById<android.view.View>(R.id.sendDown).contentDescription)
        val c = shadowOf(press(SeatWidget.ACTION_SEND_DOWN)).nextStartedActivity
        assertEquals(MainActivity::class.java.name, c.component?.className)
        assertTrue(!c.getBooleanExtra(MainActivity.EXTRA_SEND_DOWN, false))
        assertTrue(!SendDown.waiting)
        assertNull(store.handoff)
        // 연결되면 '찾는 중' 로딩 표시를 멈추고 '찾기 완료'
        store.handoff = Handoff.create(Role.GIVER, sadang).apply { stage = Stage.MATCHED; partner = Peer(Look.DEFAULT, 1, 1, device = 42) }.toJson()
        SeatWidget.update(context)
        assertEquals("찾기 완료", text(R.id.findText))
        assertEquals(android.view.View.GONE, manager.getViewFor(id).findViewById<android.view.View>(R.id.findSpin).visibility)
    }
}
