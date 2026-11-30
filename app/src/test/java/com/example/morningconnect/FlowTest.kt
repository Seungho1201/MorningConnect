package com.example.morningconnect

import android.content.Context
import android.content.DialogInterface
import android.os.Looper
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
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
    private val sadang = Line2.indexOf("사당")

    @Before
    fun setUp() {
        Store.resetForTest()
        context = ApplicationProvider.getApplicationContext()
        SendDown.cancel(context)
        store = Store.get(context)
        val now = System.currentTimeMillis()
        store.clock = TrainClock(Line2.indexOf("강남"), now, Line2.OUTER)
        store.destination = Destination(sadang, 2, store.clock.arrivalAt(sadang, now))
    }

    private fun idle(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
    private fun latestDialog() = ShadowDialog.getLatestDialog() as AlertDialog

    @Test
    fun giver_notifyMatchConfirmShowCertificate_earns100() {
        // 하차역을 정해 두면 홈의 곧 내려요를 누르자마자 같은 칸에 알림 (따로 화면 없음)
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            a.findViewById<android.view.View>(R.id.center).performClick()
            assertNull(shadowOf(a).nextStartedActivity)
            assertEquals(Stage.WAITING, Handoff.fromJson(store.handoff)!!.stage)
            assertEquals("알리는 중", a.findViewById<android.widget.TextView>(R.id.centerTitle).text)
            idle(7)
            // 연결되면 홈에 남아 링 메뉴가 보이고, 가운데 버튼이 같은 색·번호 화면을 엶
            assertNull(shadowOf(a).nextStartedActivity)
            assertEquals("연결됐어요", a.findViewById<android.widget.TextView>(R.id.centerTitle).text)
            assertTrue(a.findViewById<android.view.View>(R.id.partnerLook).isShown)
            // 연결 애니메이션이 끝나면 버튼은 원래 크기, 메뉴는 제자리
            assertEquals(1f, a.findViewById<android.view.View>(R.id.center).scaleX, 0.01f)
            assertEquals(0f, a.findViewById<android.view.View>(R.id.game).translationX, 0.01f)
            assertEquals(1f, a.findViewById<android.view.View>(R.id.game).alpha, 0.01f)
            a.findViewById<android.view.View>(R.id.center).performClick()
            assertEquals(MatchActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
        }
        val h = Handoff.fromJson(store.handoff)!!
        assertEquals(Stage.MATCHED, h.stage)
        assertTrue(h.partner != null)

        ActivityScenario.launch(MatchActivity::class.java).onActivity { a ->
            assertTrue(!a.findViewById<android.view.View>(R.id.cert).isEnabled)
            a.findViewById<android.view.View>(R.id.step2).performClick()  // 묻는 창 없이 바로
            idle(1)
            assertEquals(Stage.CONFIRMED, Handoff.fromJson(store.handoff)!!.stage)

            a.findViewById<android.view.View>(R.id.cert).performClick()
            idle(6)
            val next = shadowOf(a).nextStartedActivity
            assertEquals(DoneActivity::class.java.name, next.component!!.className)
            assertEquals(Role.GIVER.name, next.getStringExtra(DoneActivity.EXTRA_ROLE))
        }
        assertEquals(Store.WELCOME_POINTS + 100, store.points)
        assertEquals(1, store.seatsGiven)
        assertEquals(100, store.trust)
        assertNull(store.handoff)
    }

    @Test
    fun receiver_acceptWaitConfirmByNumber_pays50() {
        ActivityScenario.launch(ReceiveActivity::class.java).onActivity { a ->
            a.findViewById<android.view.View>(R.id.go).performClick()
            idle(2)
            assertEquals(MainActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
        }
        val h = Handoff.fromJson(store.handoff)!!
        assertEquals(Role.RECEIVER, h.role)

        ActivityScenario.launch(MatchActivity::class.java).onActivity { a ->
            idle(8) // 넘겨주는 사람의 하차 재확인
            assertEquals(Stage.CONFIRMED, Handoff.fromJson(store.handoff)!!.stage)
            assertTrue(a.findViewById<android.view.View>(R.id.cert).isEnabled)

            // 카메라 대신 번호로 확인: 틀린 번호는 거절
            a.findViewById<android.view.View>(R.id.certHint).performClick()
            var d = latestDialog()
            d.findEditText().setText("${(h.number % 89) + 10}")
            d.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            idle(1)
            assertEquals(Store.WELCOME_POINTS, store.points)

            a.findViewById<android.view.View>(R.id.certHint).performClick()
            d = latestDialog()
            d.findEditText().setText(h.number.toString())
            d.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            idle(1)
            assertEquals(DoneActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
        }
        assertEquals(Store.WELCOME_POINTS - Store.TRANSFER, store.points)
        assertEquals(1, store.seatsReceived)
    }

    @Test
    fun cancelAfterMatch_lowersTrust() {
        store.handoff = Handoff.create(Role.GIVER, sadang).apply {
            stage = Stage.MATCHED
            partner = Peer(Look.DEFAULT, 10, 10)
        }.toJson()
        ActivityScenario.launch(MatchActivity::class.java).onActivity { a ->
            a.findViewById<android.view.View>(R.id.cancel).performClick()
            latestDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            idle(1)
        }
        assertEquals(0, store.trust) // 0/1
        assertEquals(1, store.promisesTotal)
        assertNull(store.handoff)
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
    fun home_withoutDestination_picksStopInCard() {
        store.destination = null
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            // 곧 내려요를 누르면 화면을 넘기지 않고 노선 카드에서 하차역 고르기
            a.findViewById<android.view.View>(R.id.center).performClick()
            assertNull(shadowOf(a).nextStartedActivity)
            val picker = a.findViewById<android.widget.LinearLayout>(R.id.picker)
            assertTrue(a.findViewById<android.view.View>(R.id.pickerSettings).isShown)
            assertEquals(Line2.size, picker.childCount)  // 이전 역부터 한 바퀴
            picker.getChildAt(4).performClick()  // 이전·지금 다음으로 3정거장 뒤
            idle(1)
            assertEquals(Line2.step(store.clock.current(), 3, store.clock.dir), store.destination!!.station)
            assertTrue(!a.findViewById<android.view.View>(R.id.pickerSettings).isShown)  // 접힘
        }
    }

    @Test
    fun home_bottomLookOpensLook_partnerLookShowsPartner() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            assertTrue(a.findViewById<android.view.View>(R.id.look).isShown)  // 연결 전에도 하단에
            assertTrue(a.findViewById<android.view.View>(R.id.navPhoto).isShown)
            assertTrue(a.findViewById<android.view.View>(R.id.navNews).isShown)
            a.findViewById<android.view.View>(R.id.look).performClick()
            assertEquals(LookActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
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
            // 짧게 누르면 그대로 연결 화면, 연결은 유지
            c.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN))
            c.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP))
            idle(1)
            assertEquals(MatchActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
            assertTrue(store.handoff != null)
            // 계속 누르고 있으면 해제, 손을 떼도 연결 화면이 안 열림
            c.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN))
            idle(4)
            assertNull(store.handoff)
            c.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP))
            idle(1)
            assertNull(shadowOf(a).nextStartedActivity)
            assertTrue(!a.findViewById<android.view.View>(R.id.partnerLook).isShown)
            assertTrue(!a.findViewById<android.view.View>(R.id.holdRing).isShown)
        }
        assertEquals(1, store.promisesTotal)  // 약속 불이행
        assertEquals(0, store.trust)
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
    fun home_dragRotatesMenuAndSnaps_tapStillWorks() {
        store.handoff = Handoff.create(Role.GIVER, sadang).apply { stage = Stage.MATCHED; partner = Peer(Look.DEFAULT, 1, 1) }.toJson()
        ActivityScenario.launch(MainActivity::class.java).onActivity { a ->
            idle(1)
            val menu = a.findViewById<OrbitMenu>(R.id.menu)
            val cx = menu.width / 2f; val cy = menu.height / 2f; val r = 140 * a.resources.displayMetrics.density
            fun ev(action: Int, deg: Double, t: Long): android.view.MotionEvent {
                val rad = Math.toRadians(deg)
                return android.view.MotionEvent.obtain(0, t, action, (cx + r * Math.sin(rad)).toFloat(), (cy - r * Math.cos(rad)).toFloat(), 0)
            }
            // 오른쪽 아래 빈 원 위에서 시계 방향으로 약 60° 끌기
            menu.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN, 108.0, 0))
            for (i in 1..12) menu.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_MOVE, 108.0 + i * 5, i * 16L))
            assertTrue(menu.offset > 40f)
            menu.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP, 168.0, 13 * 16L))
            idle(1)
            assertEquals(0f, menu.offset % 60f, 0.01f) // 가까운 자리에 맞춰 멈춤 (링 6칸)
            assertTrue(menu.offset != 0f)

            // 돌린 뒤에도 버튼을 누르면 해당 화면으로
            a.findViewById<android.view.View>(R.id.news).performClick()
            assertEquals(NewsActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
        }
    }

    private fun AlertDialog.findEditText(): EditText {
        fun find(v: android.view.View): EditText? = when (v) {
            is EditText -> v
            is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
            else -> null
        }
        return find(window!!.decorView)!!
    }
}
