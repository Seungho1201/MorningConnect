package com.example.morningconnect

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.FragmentContainerView
import androidx.lifecycle.Lifecycle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.animation.doOnEnd
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import com.example.morningconnect.databinding.ActivityMainBinding
import com.example.morningconnect.databinding.ItemOfferBinding
import com.example.morningconnect.databinding.ItemRouteBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.transition.platform.MaterialContainerTransformSharedElementCallback
import kotlin.math.abs
import kotlin.math.exp

// 홈 (고정 화면): 노선 카드 아래가 연결 전에는 '곧 내려요' + 역명판, 연결 후에는 기능별 패널(H안) + 자리 교체 완료 버튼
class MainActivity : AppCompatActivity(), PageHost {
    companion object {
        const val EXTRA_SEND_DOWN = "sendDown"
        private const val NEWS = 0
        private const val HOME = 1
        private const val LOOK = 2
        private const val PAGE_MS = 417L        // 옆 화면 넘기기 스프링 (노선 카드 펼치기와 같은 빠르기)
        private const val SWIPE_FLING_DP = 500  // 이 속도(dp/초) 넘게 튕기면 3분의 1 안 밀었어도 넘어감
        private const val STRETCH_MAX = 0.08f   // 끝 화면에서 더 밀 때 가장 많이 늘어나는 비율
        private const val BREATH_MIN = 0.85f    // 버튼 뒤 빛이 숨 쉬며 가장 작아질 때 (가장 클 때가 원래 크기)
        private const val BREATH_MS = 2200L     // 들이쉬기(또는 내쉬기) 한 번
        private const val ASK_SEAT_ON_LAUNCH = true  // 앱에 들어오면 좌석 고르기 시트 (꼭 골라야 닫힘). false 면 오른쪽 위 '자리' 버튼으로만
        const val EXTRA_ACCEPT = "accept"  // 실시간 알림의 '바로 연결': 이 자리 알림(세션 id)에 바로 '갈게요'
        const val EXTRA_FIND = "find"      // 위젯의 '주변 찾기': 권한 · 블루투스 켜기부터 (앱 밖에서는 못 물어서)
        const val CENTER_BIG = 190f / 168f  // 연결 전 가운데 버튼 크기 (168dp → 190dp)
        private const val CENTER_NEED_DP = 230  // 연결 전 가운데 버튼이 줄지 않으려면 필요한 높이 (190dp + 여유)
        // 곧 내려요를 남는 공간 안에서 이만큼 아래로. 착석 여부 버튼(48dp)을 뺀 만큼 더 내림
        // (틀이 48 늘어 가운데가 24 내려가고, 나머지 24는 여기서: 28 → 52)
        private const val MENU_DROP_DP = 52
        private const val PRESS_MS = 250L  // 가운데 버튼 누를 때 스프링 길이 (손에 바로 반응하게 기본 0.5초보다 짧게)
        private const val CELEBRATE_MS = 2_500L  // 교체가 끝나면 가운데 버튼이 초록에서 원래 색으로 돌아오는 시간
        // 노선 카드 역 줄 높이 (item_route). 처음 스펙(48·60)에서 세로 10% 줄임
        private const val PAST_ROW_DP = 43
        private const val NOW_ROW_DP = 54
        private const val NEXT_ROW_DP = 43
        private const val DEST_ROW_DP = 54
        private const val CLOSE_ROW_DP = 48     // 하차역 고르기의 '접기' 줄 (버튼이라 터치 영역 48dp)
        private const val SHOWN_NEXT = 2        // 접었을 때 보이는 다음 역 수
        // 세로가 짧은 화면: '곧 내려요'가 들어갈 높이가 모자라면 노선 카드를 단계별로 줄임 (큰 화면은 스펙 그대로)
        // 1단계 지난 역 줄 숨김(-43) · 2단계 지금 역·하차역 줄 54→47(-14) · 3단계 다음 역 1개만(-43)
        private val COMPACT_SAVE_DP = intArrayOf(43, 14, 43)
        private const val COMPACT_ROW_DP = 47
        private const val PICKER_MAX_DP = 420   // 펼칠 때 아래 버튼들이 내려가는 만큼의 목록 높이 (목록은 내려간 버튼 바로 위까지 더 늘어남)
        private const val BOARD_MS = 417L       // 노선 카드 펼치기·접기 스프링: 기본(Spring.MS 500)보다 20% 빠르게 (500 / 1.2)
        private const val ABOVE_CENTER_DP = 12  // 펼친 카드 아래 끝 ↔ 내려간 '곧 내려요' 버튼 사이
        private const val LIST_SCALE = 0.85f    // 펼친 목록 길이: 내려간 버튼 바로 위까지의 85% (버튼 자리는 그대로)
        private const val CENTER_SHOWN = 0.65f  // 펼쳤을 때 '곧 내려요' 버튼이 화면 아래에 걸쳐 보이는 비율 (제목까지 보이게)
        const val PRESSED = 0.9f     // 누르는 동안 가운데 버튼 크기 (지금 크기 대비)
        const val HOLD_MS = 3_000L    // 연결 완료를 이만큼 누르면 해제
        private const val HOLD_DELAY_MS = 150L  // 이보다 짧게 누르는 건 그냥 클릭
        private const val HOLD_STEPS = 1000
        // 교체 완료 버튼 뒤집기 = 애플 UIView.animate(springDuration: 1.13, bounce: 0.4).
        // 뒷면까지 0.5초, 그 뒤 약 17° 더 돌았다 돌아오며 멈춤
        private const val FLIP_MS = 1130L
        private const val FLIP_BOUNCE = 0.4f
    }

    private lateinit var binding: ActivityMainBinding
    private val ticker = Handler(Looper.getMainLooper())
    private val badges = LinkedHashMap<String, View>()  // 링 위에 띄운 자리 알림 (세션 id → 프로필)
    private var accepting: SeatNetwork.Cancel? = null   // 링 위 프로필을 눌러 '갈게요' 보내는 중
    private var choosing = false                         // 원래 방식: 노선 카드를 펼쳐 앞으로 갈 역 전부 중에서 하차역 고르기
    private var menuFitted = false                       // 원형 메뉴 크기를 한 번 맞췄는지 (그다음부터는 부드럽게)
    private var stopsFor: List<Any?>? = null  // 역 목록을 만든 (지금 역, 하차역, 펼침, 줄임 단계). 바뀌면 다시 만듦
    private var compact = 0                   // 노선 카드 줄임 단계 (0 = 스펙 그대로). 한 번 올리면 내리지 않음 (왔다 갔다 하지 않게)
    private var nowIndex = 1                  // 역 목록에서 지금 역 줄의 위치 (지난 역 줄을 숨기면 0)
    private val shownNext get() = if (compact >= 3) 1 else SHOWN_NEXT
    private var menusShown: Boolean? = null   // 링 메뉴를 보여 주는 중인지 (null = 아직 한 번도 안 그림)
    private var disconnectAction: Int? = null
    private var holdStart = 0L                // 연결 완료를 누르기 시작한 시각 (0 = 안 누름)
    // 3초는 실제 시계로 잼: 애니메이션 끄기 설정이어도 누르자마자 풀리지 않게
    private val holdTick = object : Runnable {
        override fun run() {
            val t = SystemClock.uptimeMillis() - holdStart - HOLD_DELAY_MS
            if (t >= 0) with(binding) {
                if (!held) { held = true; holdRing.isVisible = true; centerSub.text = "계속 누르면 연결 해제" }
                holdRing.setProgressCompat((t * HOLD_STEPS / HOLD_MS).toInt().coerceAtMost(HOLD_STEPS), false)
            }
            if (t >= HOLD_MS) { stopHold(); disconnect() } else ticker.postDelayed(this, 16)
        }
    }
    private var flip: ValueAnimator? = null
    private var flipping = false              // 교체 완료 버튼이 뒤집히는 중 (그동안은 홈을 다시 그리지 않음)
    private var held = false                  // 진행바가 돌기 시작했으면 손을 뗄 때 클릭으로 안 봄
    private var autoAccepting = false         // 서 있을 때 자리 알림에 자동으로 '갈게요'를 보내기 직전
    private var celebrate: ValueAnimator? = null  // 교체 완료! 가운데 버튼 색 (초록 → 흰색)
    private val tick = object : Runnable {
        override fun run() {
            render()
            ticker.postDelayed(this, 2_000)
        }
    }

    // 같은 칸 찾기: 권한 → 블루투스 켜기 → 서비스 시작
    private val blePermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (SeatService.missingPermissions(this).isEmpty()) startBle() else toast("블루투스 권한이 있어야 같은 칸 사람을 찾을 수 있어요")
        runAfterPermissions()
    }
    // 권한 묻기가 끝나면 할 일 (앱 시작 때 좌석 고르기). 한 번만
    private var afterPermissions: (() -> Unit)? = null
    private fun runAfterPermissions() { val f = afterPermissions; afterPermissions = null; f?.invoke() }
    // GPS 로 지나는 역 알아보기: 위치 권한 (없어도 앱은 그대로, 열차 위치는 시간 계산으로)
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (StationTracker.allowed(this)) { StationTracker.start(this); SeatService.start(this) }  // 서비스도 위치 종류로 다시
    }
    private var askedLocation = false
    private val enableBt = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (SeatService.start(this)) render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setExitSharedElementCallback(MaterialContainerTransformSharedElementCallback())  // 링 버튼 → 채팅 · 미니게임 화면
        window.sharedElementsUseOverlay = false
        binding = ActivityMainBinding.inflate(layoutInflater)
        // 뉴스 · 홈 · 오늘의 룩을 옆으로 나란히 (손가락을 따라 밀려 넘어감, placePages)
        pages = listOf(FragmentContainerView(this).apply { id = R.id.pageNews }, binding.root,
            FragmentContainerView(this).apply { id = R.id.pageLook })
        val strip = FrameLayout(this).apply { pages.forEach { addView(it, FrameLayout.LayoutParams(-1, -1)) } }
        setScreen(strip, binding.root)
        // 테마 기본 공유 요소 나가기 전환(약 0.25초)이 끝나야 채팅이 커지기 시작해서 끔 (setContentView 뒤에 해야 테마 값을 덮어씀)
        window.sharedElementExitTransition = null
        if (savedInstanceState == null) supportFragmentManager.beginTransaction()
            .add(R.id.pageNews, NewsPage()).add(R.id.pageLook, LookPage()).commitNow()
        page = savedInstanceState?.getInt("page", HOME) ?: HOME
        strip.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (pageAnim == null && !paging) placePages() }
        onBackPressedDispatcher.addCallback(this, pageBack)
        pageChanged()
        // 가운데 버튼 뒤 빛: 숨 쉬듯 천천히 줄었다 늘어남 (가장 클 때가 원래 크기). 양 끝에서 부드럽게 멈췄다 돌아서게 사인 곡선
        breath = ObjectAnimator.ofPropertyValuesHolder(binding.halo,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, BREATH_MIN),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, BREATH_MIN),
        ).apply {
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            duration = BREATH_MS; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
            start()
        }

        with(binding) {
            menu.rotatable = false  // 링 메뉴는 돌리지 않음 (연결 중에도 좌우로 밀면 옆 화면으로)
            pickerScroll.setOnScrollChangeListener { _: View, _: Int, _: Int, _: Int, _: Int -> placeTrain() }
            center.scaleX = CENTER_BIG; center.scaleY = CENTER_BIG  // 168dp 원을 190dp 로
            center.setOnClickListener { if (held) held = false else onSendDown() }
            holdToDisconnect()
            look.setOnClickListener { goTo(LOOK) }
            // 연결 뒤 링의 오늘의 룩 · 뉴스: 채팅 · 미니게임처럼 버튼이 커지며 그 화면이 됨 (아래 줄 버튼은 옆으로 넘김)
            myLook.setOnClickListener { openFromRing<LookActivity>(myLook) }
            partnerLook.setOnClickListener { showPartnerLook() }
            swap.setOnClickListener {
                if (flipping) return@setOnClickListener
                val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED } ?: return@setOnClickListener
                // 누르면 초록 뒷면으로, 초록일 때 다시 누르면 취소하고 원래 모양으로. 상대가 먼저 눌렀으면 다 뒤집힌 뒤 링이 닫힘
                if (h.swapped) cancelSwap(this@MainActivity, h) else pressSwap(this@MainActivity, h)
                if (h.swapped && FakeCar.isFake(h)) FakeCar.partnerScansLater(this@MainActivity)  // 시뮬레이션 상대도 곧 누름
                flipSwap(done = h.swapped)
            }
            news.setOnClickListener { openFromRing<NewsActivity>(news) }
            navNews.setOnClickListener { goTo(NEWS) }
            navSeat.setOnClickListener { askSeatSpot { render() } }  // 내 좌석 확인 · 바꾸기
            // 채팅 · 미니게임: 버튼이 스프링으로 커지며 그 화면이 됨 (growFromRing)
            talk.setOnClickListener { nearbyOnly("채팅", "대화할") { openFromRing<TalkActivity>(talk) } }
            game.setOnClickListener { nearbyOnly("미니게임", "게임할") { openFromRing<GameActivity>(game) } }
            my.setOnClickListener { open<MyActivity>() }
            // 마이 페이지로 가는 메뉴는 임시로 숨김 (이 줄만 지우면 다시 보임)
            my.isVisible = false
            line.setOnClickListener { askDirection() }
            testDial()
            carCount.setOnClickListener { if (!SeatService.running) askBle() }
            menuBox.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) fitMenu(r - l, b - t)
            }
            menu.setItems(ringItems())
        }
        // '서 있어요'는 이제 고르지 않음: 예전에 저장된 서 있음은 지움 (자리는 내 자리 화면에서 고르면 앉아 있음)
        if (store.seat?.seated == false) store.seat = null
        val asking = savedInstanceState == null && SeatService.hasBle(this) && startBle(onLaunch = !intent.getBooleanExtra(EXTRA_FIND, false))
        if (savedInstanceState == null) fromNotification(intent)
        // 앱에 들어오면 지금 앉은 좌석부터 고르게 (꼭 골라야 닫힘). 알림의 '같은 칸에 알리기'로 들어왔거나 이미 연결 중이면 묻지 않음
        // 권한을 묻는 중이면 권한부터 끝내고 (설명 '나중에' 또는 시스템 권한 창 닫힘) 그다음에 좌석
        if (ASK_SEAT_ON_LAUNCH && savedInstanceState == null && !SendDown.waiting && Handoff.fromJson(store.handoff)?.stage != Stage.MATCHED) {
            val askSeat = { if (!isFinishing && store.handoff == null) askSeatSpot(required = true) { render() } }
            if (asking) afterPermissions = askSeat else binding.root.post(askSeat)
        }
    }

    // 하차 알림의 '같은 칸에 알리기'
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (page != HOME) goTo(HOME)  // 알림·다른 화면에서 홈으로 오면 옆 화면에 있었어도 홈으로
        if (intent.getBooleanExtra(EXTRA_FIND, false) && !SeatService.running) startBle()
        fromNotification(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", page)
    }

    // 알림에서 온 요청: 하차 알림의 '같은 칸에 알리기', 실시간 알림의 '바로 연결'(링 위 프로필을 누른 것과 같음)
    private fun fromNotification(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_SEND_DOWN, false) && !SendDown.waiting) onSendDown()
        intent.getStringExtra(EXTRA_ACCEPT)?.let { id ->
            val h = (SeatNetwork.instance as? BleSeatNetwork)?.offers()?.firstOrNull { it.second.id == id }?.second
            if (h != null && store.handoff == null) acceptOffer(h) else toast("그 자리 알림은 이미 끝났어요")
        }
        intent.removeExtra(EXTRA_SEND_DOWN)
        intent.removeExtra(EXTRA_ACCEPT)
    }

    // 자리를 바꿨는지 물음 (SeatService.pendingAsk: 넘겨주는 사람의 하차역 도착·지남 또는 상대가 크게 멀어짐).
    // 답할 때까지 질문이 남아 창이 그냥 닫혀도(화면 회전 등) 홈에 오면 다시 물음.
    // '바꿨어요'면 상대 확인 없이 여기서 교체 완료로 끝냄 (상대가 블루투스 밖이면 교체 완료를 주고받을 수 없음)
    private var askDialog: com.google.android.material.bottomsheet.BottomSheetDialog? = null
    private var askSheet: com.example.morningconnect.databinding.SheetAskSwapBinding? = null
    private var asking: SeatService.AskSwap? = null
    private fun matchedId() = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED }?.id

    private fun showAskSwap() {
        val ask = SeatService.pendingAsk ?: return
        if (isFinishing || matchedId() != ask.id) return  // 끝난 연결의 질문
        SeatService.clearAskNotification(this)  // 화면에서 묻는 중이라 알림은 필요 없음
        asking = ask
        askSheet?.takeIf { askDialog?.isShowing == true }?.let { fillAsk(it, ask); return }  // 묻는 중에 까닭이 바뀜 (도착 → 지남)
        val s = com.example.morningconnect.databinding.SheetAskSwapBinding.inflate(layoutInflater)
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this).apply {
            setContentView(s.root)
            behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }
        fillAsk(s, ask)
        // 답하지 않고 닫으면(뒤로 · 바깥 누름) 질문이 남아 홈에 다시 오면 또 물음
        s.yes.setOnClickListener { answerAsk(swapped = true); dialog.dismiss() }
        s.no.setOnClickListener { answerAsk(swapped = false); dialog.dismiss() }
        dialog.setOnDismissListener { if (askDialog === dialog) { askDialog = null; askSheet = null } }
        askDialog = dialog; askSheet = s
        dialog.show()
    }

    // 묻는 시트 내용: 까닭(하차역 도착 · 지남 / 상대와 멀어짐) · 연결된 상대 · 내 역할에 맞는 질문
    private fun fillAsk(s: com.example.morningconnect.databinding.SheetAskSwapBinding, ask: SeatService.AskSwap) {
        val h = Handoff.fromJson(store.handoff)?.takeIf { it.id == ask.id }
        val clock = store.clock
        val station = h?.let { Line.at(it.destStation).name }
        val atStation = h != null && Line.stopsBetween(clock.current(), h.destStation, clock.dir) <= 0
        s.title.text = ask.title
        s.chip.isVisible = station != null
        s.chip.text = if (h?.role == Role.GIVER) "$station · 내릴 역" else "$station · 상대가 내릴 역"
        // 하차역 까닭은 주황 핀, 멀어짐은 노선색 블루투스
        s.iconBox.setBackgroundResource(if (atStation) R.drawable.circle_dest else R.drawable.sign_icon)
        s.icon.setImageResource(if (atStation) R.drawable.ic_pin_fill else R.drawable.ic_bluetooth)
        s.icon.imageTintList = getColorStateList(if (atStation) R.color.dest_color else R.color.line_color)

        val giver = h?.role != Role.RECEIVER
        s.partnerCard.isVisible = h?.partner != null
        h?.partnerAvatarLook?.let { s.partner.look = it }
        s.partnerLabel.text = if (giver) "자리를 받을 분" else "자리를 넘겨줄 분"
        s.partnerLook.text = h?.let(::partnerText).orEmpty().ifEmpty { "오늘의 룩을 정하지 않았어요" }
        s.question.text = if (giver) "자리를 넘겨줬나요?" else "자리에 앉았나요?"
        s.desc.text = (if (giver) "넘겨줬으면" else "앉았으면") + " 교체 완료로 연결을 마칠게요.\n" +
            if (giver && atStation) "아직이면 더 가서 내릴 역을 다시 정해요." else "아직이면 연결은 그대로 둬요."
        s.yes.text = if (giver) "네, 넘겨줬어요" else "네, 앉았어요"
    }

    private fun answerAsk(swapped: Boolean) {
        val ask = asking ?: return
        SeatService.answeredAsks += ask
        if (SeatService.pendingAsk == ask) SeatService.pendingAsk = null
        if (swapped) {
            // 창이 떠 있는 사이 연결이 끝났거나 바뀌었으면 아무것도 기록하지 않음
            val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED && it.id == ask.id }
            if (h != null) finishSwap(this, h) else toast("이미 끝난 연결이에요")
        } else {
            // 넘겨주는 사람이 하차역에 왔거나 지났는데 아직 안 바꿈 = 더 가서 내림 → 새 하차역을 정하게
            val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED && it.id == ask.id && it.role == Role.GIVER }
            val clock = store.clock
            if (h != null && Line.stopsBetween(clock.current(), h.destStation, clock.dir) <= 0) askNewDest(h)
        }
        render()
    }

    // 더 가서 내릴 역 고르기 (진행 방향 앞의 역). 고르면 내 하차역 · 연결의 하차역을 바꾸고 상대에게 알림.
    // 안 고르고 닫으면 그대로: 다음 역을 지나면 '지났어요'로 다시 묻고, 그때 또 고를 수 있음
    private fun askNewDest(h: Handoff) {
        val clock = store.clock
        val cur = clock.current()
        val ahead = (1..Line.ahead(cur, clock.dir)).map { Line.step(cur, it, clock.dir) }
        if (ahead.isEmpty()) return toast("종점이라 더 갈 역이 없어요")
        val s = com.example.morningconnect.databinding.SheetNewDestBinding.inflate(layoutInflater)
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this).apply {
            setContentView(s.root)
            behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }
        ahead.forEachIndexed { i, st ->
            s.stations.addView(LinearLayout(this).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = 56.dp
                setPadding(16.dp, 0, 16.dp, 0)
                background = getDrawable(R.drawable.ripple_row)
                contentDescription = "${Line.at(st).name}, ${i + 1}정거장 뒤"
                addView(TextView(this@MainActivity).apply {
                    text = Line.at(st).name
                    textSize = 16f; typeface = font(700); setTextColor(getColor(R.color.text_main))
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(this@MainActivity).apply {
                    text = "${i + 1}정거장"
                    textSize = 14f; setTextColor(getColor(R.color.text_sub2))
                })
                setOnClickListener { dialog.dismiss(); changeDest(h.id, st) }
            })
        }
        if (ahead.size > 6) s.scroll.layoutParams.height = (56 * 6 + 8).dp  // 6줄 넘으면 그 안에서 스크롤
        s.later.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun changeDest(id: String, station: Int) {
        // 고르는 사이 연결이 끝났으면 내 하차역만 바꾸지 않고 그만둠
        val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED && it.id == id } ?: return toast("이미 끝난 연결이에요")
        val clock = store.clock
        store.destination = Destination(station, store.alertBefore, clock.arrivalAt(station))
        ArrivalAlarm.schedule(this)
        h.destStation = station
        store.handoff = h.toJson()
        SeatService.clearAsk(this)  // 옛 하차역으로 묻던 질문·알림은 지움 (새 하차역에 오면 다시 물음)
        SeatNetwork.instance.changeDest(h, station)
        toast("${Line.at(station).name}에서 내리는 걸로 바꿨어요. 상대에게도 알렸어요")
        render()
    }

    // 원형 메뉴(400x400dp)를 남는 공간(폭·높이)에 맞게 줄임. 고정 화면이라 작은 폰에서도 스크롤 없이 다 보이게
    private fun fitMenu(width: Int = binding.menuBox.width, height: Int = binding.menuBox.height) {
        if (width <= 0 || height <= 0) return
        if (shrinkBoardFor(height, CENTER_NEED_DP)) return  // 카드를 줄이면 다시 배치된 뒤 이 함수가 또 불림
        // 연결 전엔 가운데 버튼(190dp)만 들어가면 됨 (둘레의 프로필은 좁으면 같이 줄어듦).
        // 연결되면 링 메뉴 전체(400dp)가 이 틀 안에 들어가게 (틀 밖으로 나간 버튼은 눌리지 않음)
        val ring = menusShown == true
        val scale = minOf(1f, (width - 4.dp).toFloat() / 400.dp, height.toFloat() / (if (ring) 400 else CENTER_NEED_DP).dp)
        // 연결 전: 곧 내려요를 살짝 아래로 (남는 공간 안에서만). 연결 후: 틀 가운데
        val drop = if (ring) 0f else ((height - 400.dp * scale) / 2).coerceIn(0f, MENU_DROP_DP.dp.toFloat())
        val m = binding.menu
        if (!menuFitted) {
            m.scaleX = scale; m.scaleY = scale; m.translationY = drop
            menuFitted = true
        } else {
            // 노선 카드가 펼쳐지고 접힐 때 같은 속도로 따라감 (한 번에 튀지 않게)
            m.animate().scaleX(scale).scaleY(scale).translationY(drop).spring(Spring.SMOOTH).start()
        }
    }

    override fun onResume() {
        super.onResume()
        breath.resume()
        SeatService.start(this)  // 알림에서 껐어도 앱을 다시 열면 켬 (권한·블루투스가 준비된 경우만)
        StationTracker.start(this)  // 화면이 보이는 동안 GPS 로 지나는 역 (서비스가 없어도)
        SeatService.onOfferInApp = { render() }  // 홈이 떠 있으면 알림 대신 링 위에 바로 띄움
        (SeatNetwork.instance as? BleSeatNetwork)?.apply {
            onOfferGone = { render() }  // 취소되면 바로 사라지게
            onUnread = { render() }  // 새 채팅 말: 링의 채팅에 바로 빨간 점
        }
        SendDown.onMatched = { render() }
        SeatService.onPartnerChanged = { render() }
        SeatService.onAskSwap = ::showAskSwap
        showAskSwap()  // 다른 화면·앱 밖에서 생긴 질문 (알림을 눌렀거나 그냥 돌아옴)
        tick.run()
    }

    override fun onDestroy() {
        accepting?.cancel()
        super.onDestroy()
    }

    // 하차역 목록이 펼쳐져 있을 때 카드 밖을 누르면 접기만 함 (그 손가락은 아래 버튼 등에 전달하지 않음)
    // 하차역 목록이 펼쳐져 있을 때 카드 밖을 누르면 접기만 함 (그 손가락은 아래 버튼 등에 전달하지 않음).
    // 연결 전엔 홈을 옆으로 밀면 아래 메뉴 화면으로: 오른쪽으로 밀면 왼쪽 메뉴(뉴스), 왼쪽으로 밀면 오른쪽 메뉴(오늘의 룩)
    private var outsideTouch = false
    private val swipe = SideDrag(this, onDrag = ::dragPages, onRelease = ::releasePages)
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            val at = IntArray(2).also(binding.board::getLocationOnScreen)
            outsideTouch = choosing && (ev.rawX < at[0] || ev.rawX > at[0] + binding.board.width ||
                ev.rawY < at[1] || ev.rawY > at[1] + binding.board.height)
            if (outsideTouch) showChooser(false)
        }
        if (outsideTouch) return true
        return swipe.handle(ev, enabled = page != HOME || !choosing) { super.dispatchTouchEvent(it) } ||
            super.dispatchTouchEvent(ev)
    }

    // ---------- 옆 화면 (뉴스 ← 홈 → 오늘의 룩) ----------
    // 화면 i 의 위치 = (i - page) × 폭 + shift. 미는 동안 shift 가 손가락을 그대로 따라가고, 놓으면 스프링으로 제자리(0)
    private lateinit var pages: List<View>
    private var page = HOME
    private var shift = 0f
    private var dragFrom = 0f
    private var paging = false
    private var pageAnim: ValueAnimator? = null
    private lateinit var breath: ObjectAnimator
    internal val currentPage get() = page

    private fun placePages() {
        val w = pages[HOME].width.toFloat().takeIf { it > 0 } ?: return
        pages.forEachIndexed { i, v ->
            v.translationX = (i - page) * w + shift
            v.isInvisible = abs(v.translationX) >= w  // 화면 밖은 그리지 않음
        }
    }

    private fun dragPages(dx: Float) {
        if (!paging) { paging = true; pageAnim?.cancel(); pages.forEach { it.animate().cancel() }; dragFrom = shift }
        val w = pages[HOME].width.toFloat()
        // 바로 옆 화면까지만 (뉴스에서 더 왼쪽, 오늘의 룩에서 더 오른쪽은 없음). 끝 화면에서 더 밀면 늘이기 효과
        val raw = dragFrom + dx
        shift = raw.coerceIn(if (page == LOOK) 0f else -w, if (page == NEWS) 0f else w)
        stretch(if (page == HOME) 0f else raw - shift)
        placePages()
    }

    // 끝 화면에서 더 밀면: 화면이 미는 쪽으로 늘어남 (안드로이드 늘이기 효과처럼, 많이 밀수록 덜 늘어남). 놓으면 스프링으로 돌아옴
    private fun stretch(over: Float) {
        val v = pages[page]
        val w = v.width.toFloat().takeIf { it > 0 } ?: return
        v.pivotX = if (over > 0) 0f else w
        v.scaleX = 1f + STRETCH_MAX * (1f - exp(-abs(over) / w * 3f))
    }

    // 놓을 때: 3분의 1 넘게 밀었거나 그쪽으로 튕겼으면 옆 화면으로, 아니면 제자리로
    private fun releasePages(velocityX: Float) {
        paging = false
        pages[page].takeIf { it.scaleX != 1f }?.animate()?.scaleX(1f)?.spring(Spring.BOUNCY, PAGE_MS)?.start()
        val w = pages[HOME].width.toFloat()
        val fling = SWIPE_FLING_DP.dp
        val target = when {
            shift < -w / 3 || (shift < 0 && velocityX < -fling) -> page + 1
            shift > w / 3 || (shift > 0 && velocityX > fling) -> page - 1
            else -> page
        }.coerceIn(NEWS, LOOK)
        goTo(target, velocityX)
    }

    private fun goTo(target: Int, velocityX: Float = 0f) {
        val w = pages[HOME].width.toFloat()
        shift += (target - page) * w  // 보이는 자리는 그대로, 기준만 새 화면으로
        val from = page
        page = target
        pageAnim?.cancel()
        pageChanged()
        val start = shift
        if (start == 0f || w == 0f) { shift = 0f; placePages(); pageSettled(from); return }
        // 손을 뗀 속도를 이어받음 (애플 initialSpringVelocity: 남은 거리 기준 초당 비율)
        val v = (-velocityX / start).coerceIn(-30f, 30f)
        pageAnim = ValueAnimator.ofFloat(start, 0f).spring(Spring.SMOOTH, PAGE_MS, v).apply {
            addUpdateListener { shift = it.animatedValue as Float; placePages() }
            doOnEnd { if (pageAnim === it) { pageAnim = null; pageSettled(from) } }
            start()
        }
    }

    // 보이는 화면만 '켜짐'(RESUMED: 뉴스 시간 갱신 등), 뒤로 가기는 옆 화면에서 홈으로, 화면 읽기는 보이는 화면만
    private fun pageChanged() {
        pageBack.isEnabled = page != HOME
        pages.forEachIndexed { i, v ->
            v.importantForAccessibility = if (i == page) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val fm = supportFragmentManager
        val news = fm.findFragmentById(R.id.pageNews) ?: return
        val look = fm.findFragmentById(R.id.pageLook) ?: return
        fm.beginTransaction()
            .setMaxLifecycle(news, if (page == NEWS) Lifecycle.State.RESUMED else Lifecycle.State.STARTED)
            .setMaxLifecycle(look, if (page == LOOK) Lifecycle.State.RESUMED else Lifecycle.State.STARTED)
            .commitAllowingStateLoss()
    }

    // 다 넘어간 뒤: 오늘의 룩에서 고치던 걸 두고 나왔으면 저장할지 물음 (계속 고르기면 다시 오늘의 룩으로)
    private fun pageSettled(from: Int) {
        if (page == HOME) render()
        if (from == LOOK && page != LOOK) lookPage()?.leave(stay = { goTo(LOOK) }) { render() }
    }

    private fun lookPage() = supportFragmentManager.findFragmentById(R.id.pageLook) as? LookPage

    private val pageBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            val look = lookPage()
            if (page == LOOK && look != null) look.leave { goTo(HOME) } else goTo(HOME)
        }
    }

    override fun closePage() = goTo(HOME)

    override fun onPause() {
        breath.pause()  // 안 보이는 동안 숨쉬기 멈춤
        if (!SeatService.running) StationTracker.stop()  // 서비스가 돌면 서비스가 계속 받음
        stopHold()
        SeatService.onOfferInApp = null
        (SeatNetwork.instance as? BleSeatNetwork)?.apply { onOfferGone = null; onUnread = null }
        SendDown.onMatched = null
        SeatWidget.update(this)  // 앱에서 바꾼 하차역 · 호선 · 연결 상태를 홈 화면 위젯에도
        SeatService.onPartnerChanged = null
        SeatService.onAskSwap = null
        ticker.removeCallbacksAndMessages(null)  // 2초마다 그리기 + 자동 '갈게요' 대기 (돌아오면 다시)
        autoAccepting = false
        // 빛 애니메이션 멈춤 (돌아오면 다시 그림)
        badges.values.forEach(binding.menu::removeView)
        badges.clear()
        binding.menu.setBadges(emptyList())
        super.onPause()
    }

    private fun render() {
        // 묻던 연결이 끝났으면(상대가 해제 등) 질문 창을 닫음
        askDialog?.takeIf { it.isShowing && matchedId() != asking?.id }?.dismiss()
        if (flipping) return  // 뒤집기가 끝나면 다시 그림 (도중에 초록으로 바뀌거나 링이 닫히지 않게)
        val store = store
        val clock = store.clock
        val now = System.currentTimeMillis()
        val cur = clock.current(now)
        with(binding) {
            lineNumber.text = Line.number.toString()
            lineName.text = "호선 ${Line.dirName(clock.dir)}"
            // 곧 내려요를 알리고 기다리는 중: 가운데 버튼을 누르면 취소. 내릴 역을 지났거나 앱이 꺼졌다 켜졌으면 끝
            if (SendDown.waiting && store.stopsLeft(now) == null) SendDown.cancel(this@MainActivity)
            if (!SendDown.waiting && Handoff.fromJson(store.handoff)?.stage == Stage.WAITING) store.handoff = null
            val waiting = SendDown.waiting
            // 연결되면 노선 카드 아래가 기능별 패널로 바뀜 (곧 내려요·역명판은 숨김)
            val matched = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED }
            showMenus(matched != null)
            // 자리 교체가 막 끝남: 가운데 버튼이 초록 '교체 완료!'에서 원래대로
            val sinceSwap = SystemClock.elapsedRealtime() - SeatService.swapDoneAt
            val celebrating = matched == null && SeatService.swapDoneAt > 0 && sinceSwap in 0 until CELEBRATE_MS
            if (celebrating && celebrate == null) celebrate(CELEBRATE_MS - sinceSwap)
            centerIcon.isVisible = (!waiting && accepting == null) || matched != null
            val net = SeatNetwork.instance as? BleSeatNetwork
            // '곧 내려요'를 알린 사람은 원 둘레에 프로필 (이미 자리를 주고받는 중이면 안 띄움)
            // 착석 시트에서 '서 있어요'를 골랐으면 가운데 원은 '곧 내려요'가 아니라 빈 자리를 기다리는 상태
            val standing = store.seat?.seated == false
            // 같은 칸에 실제 사람이 없으면 (디버그 빌드) 가짜 승객의 자리 알림도 함께
            val offers = if (store.handoff == null) net?.offers().orEmpty().map { it.second } +
                FakeCar.offers(this@MainActivity, !waiting) { render() } else emptyList()  // 내가 알리는 중이 아니면 가짜 승객 자리 알림도
            centerIcon.setImageResource(when {
                matched != null -> R.drawable.ic_link
                celebrating -> R.drawable.ic_check
                standing && !waiting -> R.drawable.ic_handle
                else -> R.drawable.ic_arrow_down
            })
            centerTitle.textSize = if (standing && !waiting && accepting == null && !celebrating) 22f else 26.5f
            when {
                matched != null -> renderMatched(matched)
                accepting != null -> {
                    centerTitle.text = "연결하는 중"
                    centerSub.text = "잠시만 기다려 주세요"
                    center.contentDescription = "연결하는 중"
                }
                waiting -> {
                    centerTitle.text = "알리는 중"
                    centerSub.text = "누르면 알림 취소"
                    center.contentDescription = "곧 내려요 알림 취소"
                }
                celebrating -> {
                    centerTitle.text = "교체 완료!"
                    centerSub.text = ""
                    center.contentDescription = "교체 완료! 자리 교체가 끝났어요"
                }
                standing -> {
                    centerTitle.text = "자리 찾는 중"
                    centerSub.text = if (offers.isEmpty()) "내릴 사람을 기다려요" else "자리를 찾았어요"
                    center.contentDescription = if (offers.isEmpty()) "자리 찾는 중. 같은 칸에서 곧 내릴 사람이 생기면 둘레에 프로필이 떠요"
                        else "곧 비는 자리를 찾았어요. 바로 연결해요"
                }
                else -> {
                    centerTitle.text = "곧 내려요"
                    centerSub.text = "같은 칸에 알리기"
                    center.contentDescription = "곧 내려요, 같은 칸에 알리기"
                }
            }

            val nearby = net?.nearby().orEmpty()
            val fakeCount = FakeCar.nearbyCount(this@MainActivity)
            // 오른쪽 위: 블루투스 마크 + 같은 칸 인원 숫자만 (블루투스가 꺼져 있으면 '–', 눌러서 켜기). 읽어 주는 말은 풀어서
            val count = when {
                SeatService.running && nearby.isNotEmpty() -> nearby.size
                fakeCount != null -> fakeCount
                SeatService.running -> 0
                else -> null
            }
            carCount.text = count?.toString() ?: "–"
            // 역명판 가운데 '내 좌석': 지금 고른 자리
            val mine = store.todaySeat?.location
            seatText.text = mine?.short() ?: "골라 주세요"
            navSeat.contentDescription = "내 좌석, ${mine?.sentence() ?: "고르지 않음"}. 눌러서 바꾸기"
            carCount.contentDescription = if (count != null) "같은 칸 ${count}명" else "블루투스 꺼짐. 눌러서 켜기"
            // 둘레의 프로필 (눌러서 연결). 서 있으면 프로필 없이 바로 연결.
            // 앉아 있어도 띄움: 착석 여부를 바꾸는 버튼이 없어서, 지난 교체로 '앉아 있음'이 된 채 알림을 못 보는 일이 없게
            showOffers(if (store.seat?.seated == false) emptyList() else offers)
            // 서 있으면 자리 알림이 오는 대로 바로 '갈게요' (배치 중이 아닐 때)
            if (standing && offers.isNotEmpty() && accepting == null && !autoAccepting) {
                autoAccepting = true
                val h = offers.first()
                ticker.post {
                    autoAccepting = false
                    if (store.handoff == null && store.seat?.seated == false) acceptOffer(h)
                }
            }

            val left = store.stopsLeft(now)
            val d = store.destination
            // 자리를 이어받는 사람(연결 중): 내 하차역 대신 상대(넘겨주는 사람)가 내릴 역을 보여 줌 (지나면 원래대로)
            val partnerStop = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED && it.role == Role.RECEIVER }
                ?.destStation?.takeIf { Line.stopsBetween(cur, it, clock.dir) >= 0 }
            // 역 목록은 지금 역이나 하차역이 바뀔 때만 다시 만듦
            val destStation = partnerStop ?: d?.station?.takeIf { left != null }
            if (stopsFor != listOf(cur, destStation, compact, choosing, partnerStop != null)) fillStops(cur, clock.dir, destStation, partnerStop != null)
            placeTrain()


            my.contentDescription = "메뉴, 마이 페이지. 내 포인트 ${store.points.points()}, 신뢰도 ${store.trust}"
        }
    }

    // 연결 전: '곧 내려요' + 역명판. 연결되면 버튼이 원래 크기로 줄며 링·메뉴가 안에서 밖으로 통통 튀어나옴
    // (역명판의 오늘의 룩·뉴스는 그 자리에서 링으로 올라가고, 끝나면 링 자리에서 다시 내려옴)
    private fun showMenus(show: Boolean) = with(binding) {
        if (menusShown == show) return@with
        val first = menusShown == null
        if (show) showChooser(false)  // 펼쳐 둔 채 연결되면 접음
        menusShown = show
        val items = ringItems()
        val pairs = navPairs()
        // 연결이 끝나면 링의 자리에서 역명판으로 내려옴 (링을 숨기기 전에 자리를 잼)
        val fromRing = if (!show && !first) pairs.map { (_, r) -> centerOnScreen(r) } else null
        (listOf(ring) + items + pairs.map { it.first }).forEach { v ->
            v.animate().cancel()
            v.translationX = 0f; v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f; v.alpha = 1f; v.rotationY = 0f
        }
        (listOf(ring) + items).forEach { it.isVisible = show }
        // 연결되면 링 메뉴 틀(menuBox)이 역명판 자리까지 화면 아래로 넓어지고 (틀이 커지면 fitMenu 가 링 크기를 맞춤),
        // 끊기면 다시 역명판 위까지
        menuBox.updateLayoutParams<ConstraintLayout.LayoutParams> {
            bottomToTop = if (show) ConstraintLayout.LayoutParams.UNSET else R.id.signboard
            bottomToBottom = if (show) ConstraintLayout.LayoutParams.PARENT_ID else ConstraintLayout.LayoutParams.UNSET
        }
        // 역명판: 동그란 두 아이콘(오늘의 룩·뉴스)은 링으로 날아갔다 돌아오고, 바깥 네모 틀은 화면 아래로 내려갔다 다시 올라옴
        pairs.forEach { (bottom, _) -> bottom.isInvisible = show }
        val away = maxOf(content.height - signboard.top, signboard.height).toFloat()  // 화면 밖으로 다 내려간 거리
        signboard.animate().cancel()
        when {
            first -> { signboard.translationY = if (show) away else 0f; signboard.isInvisible = show }
            show -> signboard.animate().translationY(away).spring(Spring.SMOOTH).withEndAction { signboard.isInvisible = true }.start()
            else -> {
                signboard.isInvisible = false
                signboard.translationY = away  // 아래에서 출발 (두 아이콘이 링에서 내려오는 위치는 이 출발점 기준으로 잼)
                signboard.animate().translationY(0f).spring(Spring.SMOOTH).start()
            }
        }
        val scale = if (show) 1f else CENTER_BIG
        fitMenu()  // 링 메뉴가 들어가게 (연결 전엔 가운데 버튼만)
        if (first) {
            center.scaleX = scale; center.scaleY = scale
        } else {
            center.animate().scaleX(scale).scaleY(scale).spring(Spring.BOUNCY).start()
            if (show) menu.doOnPreDraw { popOut(items) }
            // 링에서 내려오는 두 메뉴가 가운데 버튼 밑으로 지나가게: 내려오는 동안만 역명판을 아래 층으로
            signboard.translationZ = if (fromRing != null) -1f else 0f
            fromRing?.forEachIndexed { i, from ->
                moveFrom(pairs[i].first, from, menu.scaleX) { if (i == pairs.lastIndex) signboard.translationZ = 0f }
            }
        }
        // 3초 누르기가 어려운 경우(화면 읽기)를 위한 연결 해제 (확인 후)
        disconnectAction?.let { ViewCompat.removeAccessibilityAction(center, it) }
        disconnectAction = if (!show) null else ViewCompat.addAccessibilityAction(center, "연결 해제") { _, _ -> askDisconnect(); true }
        if (!show && !first) afterSwap()
    }

    // 자리 교체가 막 끝났으면: 넘겨준 사람·받은 사람에게 한 줄 인사
    private fun afterSwap() {
        val role = SwapDone.last ?: return
        SwapDone.last = null
        val giver = role == Role.GIVER
        val s = com.example.morningconnect.databinding.SheetSwapDoneBinding.inflate(layoutInflater)
        s.doneIcon.setImageResource(if (giver) R.drawable.ic_check else R.drawable.ic_seat)
        s.doneTitle.text = if (giver) "자리를 잘 넘겨줬어요" else "자리에 앉았어요"
        s.doneDesc.text = if (giver) "자리를 넘겨줬어요. 조심히 내리세요." else "편하게 앉아 가세요."
        s.doneOk.text = "확인"
        val d = com.google.android.material.bottomsheet.BottomSheetDialog(this).apply {
            setContentView(s.root)
            behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }
        s.doneOk.setOnClickListener { d.dismiss() }
        binding.root.post { if (!isFinishing) d.show() }
    }

    // 연결됐을 때: 가운데 '연결 완료' + 상대와의 대략 거리, 링의 상대 룩 · 교체 완료 버튼 상태
    private fun renderMatched(matched: Handoff) = with(binding) {
        matched.partnerAvatarLook?.let { l ->
            partnerAvatar.look = l
            partnerLook.contentDescription = "상대 룩, ${matched.partnerColorLook?.summary() ?: l.summary()}"
        }
        // 아래 줄은 상대와의 대략 거리 (블루투스 신호 세기, 2초마다 새로)
        val far = distanceText(if (FakeCar.isFake(matched)) FakeCar.distance(matched)
            else matched.partner?.let { SeatNetwork.instance.distance(it.device) })
        centerTitle.text = "연결 완료"
        centerSub.text = if (held && holdStart > 0) "계속 누르면 연결 해제" else far
        center.contentDescription = "연결 완료. 상대 거리 $far. 3초 길게 누르면 연결 해제"
        // 내가 누르면 초록. 상대도 누르면 연결이 끝나 링이 닫힘
        swap.setBackgroundResource(if (matched.swapped) R.drawable.circle_menu_done else R.drawable.circle_menu)
        swap.contentDescription = if (matched.swapped) "교체 완료 누름. 상대도 누르면 연결이 끝나요. 다시 누르면 취소" else "교체 완료. 둘 다 누르면 연결이 끝나요"
        // 채팅을 안 보는 사이 같은 칸 사람이 말했으면 빨간 점 (채팅을 열면 사라짐)
        val unread = (SeatNetwork.instance as? BleSeatNetwork)?.unreadTalk == true
        talk.setBackgroundResource(if (unread) R.drawable.circle_menu_dot else R.drawable.circle_menu)
        talk.contentDescription = if (unread) "채팅, 새 메시지" else "채팅"
    }

    // 가운데 버튼: 누르는 동안 10% 작게(눌리는 느낌). 연결됐을 때 3초 누르면 연결 해제 (둘레에 진행바), 짧게 누르면 그대로 클릭
    @SuppressLint("ClickableViewAccessibility")  // 클릭은 그대로 OnClickListener 로 감 (여기선 false)
    private fun holdToDisconnect() = binding.center.setOnTouchListener { _, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { held = false; press(true); if (menusShown == true) startHold() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { press(false); stopHold() }
        }
        false
    }

    private fun press(down: Boolean) {
        val s = (if (menusShown == true) 1f else CENTER_BIG) * (if (down) PRESSED else 1f)  // 연결 후 1배 · 연결 전 크게
        // 누를 때는 안 튕기게, 뗄 때는 통통
        binding.center.animate().scaleX(s).scaleY(s).setStartDelay(0)
            .run { if (down) spring(Spring.SNAPPY, PRESS_MS) else spring(Spring.BOUNCY, PRESS_MS + 50) }.start()
    }

    private fun startHold() {
        stopHold()
        binding.holdRing.max = HOLD_STEPS
        holdStart = SystemClock.uptimeMillis()
        ticker.post(holdTick)
    }

    private fun stopHold(): Unit = with(binding) {
        if (holdStart == 0L) return@with
        holdStart = 0L
        ticker.removeCallbacks(holdTick)
        holdRing.isVisible = false
        holdRing.progress = 0
        render()
    }

    private fun askDisconnect() {
        MaterialAlertDialogBuilder(this)
            .setTitle("연결을 해제할까요?")
            .setMessage("상대 폰도 함께 연결이 풀려요.")
            .setPositiveButton("해제하기") { _, _ -> disconnect() }
            .setNegativeButton("계속하기", null)
            .show()
    }

    private fun disconnect() {
        val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED } ?: return
        cancelMatch(this, h)
        binding.center.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        render()
    }

    private fun popOut(items: List<View>) = with(binding) {
        ring.scaleX = 0.6f; ring.scaleY = 0.6f; ring.alpha = 0f
        ring.animate().scaleX(1f).scaleY(1f).alpha(1f).spring(Spring.BOUNCY).start()
        // 각 메뉴를 조금씩 늦게 출발. 역명판에 있던 메뉴(오늘의 룩·뉴스)는 그 자리에서 링으로 올라옴
        val fromBottom = navPairs().associate { (bottom, ringItem) -> ringItem to bottom }
        items.forEachIndexed { i, v ->
            val bottom = fromBottom[v]
            if (bottom != null) moveFrom(v, centerOnScreen(bottom), 1f / menu.scaleX) else popFromCenter(v, i * 40L)
        }
    }

    // 교체 완료: 좌→우로 한 번 뒤집히며 뒷면이 나옴 (누름 = 초록, 취소 = 원래 흰 버튼). 반쯤(옆에서 보일 때) 배경을 바꿈
    private fun flipSwap(done: Boolean) = with(binding) {
        flip?.cancel()  // 튕기는 중에 또 누름
        flipping = true
        swap.cameraDistance = 3000 * resources.displayMetrics.density  // 원근을 조금 줘서 어느 쪽으로 뒤집히는지 보이게
        // 반 바퀴(0→180°)를 스프링으로: 끝에서 살짝 더 돌았다 돌아오며 멈춤
        var back = false
        flip = ValueAnimator.ofFloat(0f, 180f).spring(FLIP_BOUNCE, FLIP_MS).apply {
            addUpdateListener {
                val deg = it.animatedValue as Float
                // 90°(옆모습)를 넘으면 뒷면: 배경을 바꾸고 -90°부터 이어서 그림 (글자가 거울처럼 뒤집혀 보이지 않게)
                if (!back && deg >= 90f) {
                    back = true
                    swap.setBackgroundResource(if (done) R.drawable.circle_menu_done else R.drawable.circle_menu)
                }
                swap.rotationY = if (back) deg - 180f else deg
                // 뒷면이 다 보이면(처음 180°) 홈을 다시 그림: 둘 다 눌렀으면 이때 링이 닫힘. 남은 튕김은 그대로 이어짐
                if (flipping && deg >= 180f) { flipping = false; render() }
            }
            doOnEnd {
                swap.rotationY = 0f
                if (flipping) { flipping = false; render() }
            }
            start()
        }
    }

    // 링 6칸 (맨 위부터 시계 방향). 오늘의 룩·뉴스는 역명판 자리에서 링으로 옮겨 감
    private fun ringItems() = with(binding) { listOf(partnerLook, talk, game, myLook, swap, news) }

    // 역명판 메뉴 ↔ 링 버튼
    private fun navPairs() = with(binding) { listOf(look to myLook, navNews to news) }

    // 화면 위 가운데 좌표 (링의 크기·위치 조정까지 반영)
    private fun centerOnScreen(v: View): FloatArray {
        val p = IntArray(2).also(v::getLocationInWindow)
        val s = if (v.parent == binding.menu) binding.menu.scaleX else 1f
        return floatArrayOf(p[0] + v.width * s / 2, p[1] + v.height * s / 2)
    }

    // from(화면 좌표)에서 제자리로 통통 튀며 옮겨 옴. startScale: 출발할 때 크기 (자리마다 보이는 크기가 달라서)
    private fun moveFrom(v: View, from: FloatArray, startScale: Float, onEnd: () -> Unit = {}) {
        val to = centerOnScreen(v)
        val s = if (v.parent == binding.menu) binding.menu.scaleX else 1f
        v.translationX = (from[0] - to[0]) / s
        v.translationY = (from[1] - to[1]) / s
        v.scaleX = startScale; v.scaleY = startScale
        // 멈춘 채 출발해 길을 따라 옮겨 가고 도착할 때 살짝 튐
        v.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
            .setStartDelay(0).spring(Spring.BOUNCY).withEndAction(onEnd).start()
    }

    // 교체 완료!: 가운데 버튼을 초록으로 칠했다가 천천히 원래 흰색으로. 끝나면 문구도 원래대로
    private fun celebrate(ms: Long) {
        val bg = binding.center.background.mutate() as GradientDrawable  // 테두리는 그대로, 안쪽 색만
        celebrate = ValueAnimator.ofArgb(getColor(R.color.green), getColor(R.color.white)).apply {
            interpolator = SpringInterpolator(Spring.MS, Spring.SMOOTH)  // 색이라 안 튕기게. 모양만 쓰고 길이는 남은 시간에 맞춤
            duration = ms
            addUpdateListener { bg.setColor(it.animatedValue as Int) }
            doOnEnd { celebrate = null; render() }
            start()
        }
    }

    // 가운데 버튼 자리에서 시작해 제자리로 통통 튀어나옴 (둘레의 프로필)
    private fun popFromCenter(v: View, delay: Long) = with(binding) {
        v.translationX = toCenterX(v); v.translationY = toCenterY(v)
        v.scaleX = 0.3f; v.scaleY = 0.3f; v.alpha = 0f
        v.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
            .setStartDelay(delay).spring(Spring.BOUNCY).start()
    }

    // 반대로: 가운데 버튼으로 빨려 들어가며 사라지고, 끝나면 지움 (투명도가 0 아래로 넘치지 않게 안 튕김)
    private fun popIntoCenter(v: View) {
        v.animate().cancel()
        v.animate().translationX(toCenterX(v)).translationY(toCenterY(v)).scaleX(0.3f).scaleY(0.3f).alpha(0f)
            .setStartDelay(0).spring(Spring.SMOOTH)
            .withEndAction { binding.menu.removeView(v) }.start()
    }

    // 제자리(이동 전)에서 가운데 버튼 중심까지
    private fun toCenterX(v: View) = binding.center.let { it.left + it.width / 2f } - (v.left + v.width / 2f)
    private fun toCenterY(v: View) = binding.center.let { it.top + it.height / 2f } - (v.top + v.height / 2f)

    private fun showOffers(offers: List<Handoff>) {
        val ids = offers.map { it.id }
        if (ids == badges.keys.toList()) return
        // 사라진 사람은 가운데로 빨려 들어가고, 새로 뜬 사람만 링 메뉴처럼 가운데에서 튀어나옴
        (badges.keys - ids.toSet()).forEach { id -> badges.remove(id)?.let(::popIntoCenter) }
        val fresh = offers.filter { it.id !in badges }.map { h -> offerBadge(h).also { badges[h.id] = it } }
        binding.menu.setBadges(ids.map(badges::getValue))
        if (fresh.isNotEmpty()) binding.menu.doOnPreDraw { fresh.forEachIndexed { i, v -> popFromCenter(v, i * 40L) } }
    }

    // 프로필(오늘의 룩 캐릭터) + 파란 빛. 누르면 새 자리 알림 화면 → '갈게요'로 연결
    private fun offerBadge(h: Handoff): View {
        val b = ItemOfferBinding.inflate(layoutInflater, binding.menu, false)
        val look = h.partnerAvatarLook ?: Look.DEFAULT
        b.avatar.look = look
        b.avatar.contentDescription = "자리 알림. 같은 칸 자리가 곧 비어요. ${h.partnerColorLook?.summary() ?: look.summary()}. 눌러서 바로 연결"
        ViewCompat.setAccessibilityLiveRegion(b.avatar, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        b.avatar.setOnClickListener { acceptOffer(h) }
        val pulse = ObjectAnimator.ofPropertyValuesHolder(
            b.glow,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.8f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.8f, 1f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 1f, 0.5f),
        ).apply {
            interpolator = SpringInterpolator(Spring.MS, Spring.SMOOTH)  // 되풀이라 안 튕기게. 모양만 쓰고 길이는 그대로
            duration = 900; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
        }
        b.root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = pulse.start()
            override fun onViewDetachedFromWindow(v: View) = pulse.cancel()
        })
        return b.root
    }

    // 상대 룩: 연결된 상대의 옷차림을 크게 (서로 찾을 때)
    // 상대 룩: 연결된 상대의 오늘의 룩 (읽기 전용 색상 띠 + 색 이름 요약 크게)
    private fun showPartnerLook() {
        val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED } ?: return
        val avatar = h.partnerAvatarLook ?: return
        val colors = h.partnerColorLook
        val s = com.example.morningconnect.databinding.SheetPartnerLookBinding.inflate(layoutInflater)
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this).apply {
            setContentView(s.root)
            behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }
        s.role.text = if (h.role == Role.RECEIVER) "자리를 넘겨줄 분" else "자리를 받을 분"
        s.character.look = avatar
        // 오른쪽 부위 줄: 색 점 + "상의 / 회색" (색을 구별하기 어려운 분도 알 수 있게 글자로). 가방을 둘 들었으면 둘 다
        ColorStripLook.PARTS.forEachIndexed { i, name ->
            val c = colors?.color(i)
            val value = colors?.partLabel(i) ?: if (i >= ColorStripLook.BAG) "없음" else "선택 안 함"
            val more = if (i == ColorStripLook.BAG) colors?.bag2Label()?.let { "\n+ $it" } ?: "" else ""
            s.parts.addView(TextView(this).apply {
                text = android.text.SpannableStringBuilder().apply {
                    append(name, android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0)
                    append("\n$value$more")
                }
                textSize = 14f
                setTextColor(getColor(if (c != null) R.color.text_main else R.color.seat_sub))
                gravity = Gravity.CENTER_VERTICAL
                minHeight = 44.dp
                compoundDrawablePadding = 10.dp
                setCompoundDrawablesRelativeWithIntrinsicBounds(partDot(c), null, null, null)
            })
        }
        s.card.contentDescription = colors?.spoken() ?: avatar.summary()
        s.card.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        // TODO(동료 담당): 자리 받는 사람이 넘겨주는 분의 좌석 보기. 카드 아래(s.card 와 s.ok 사이)에 읽기 전용 좌석 배치도
        //   (SeatMap(interactive = false).select(seat)) 와 위치 문장(seat.sentence())을 붙이면 됨.
        //   좌석은 자리 알림(Offer.seat)으로 이미 받아 h.partnerSeatLocation 에 들어 있음
        s.ok.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    // 상대 룩 부위 색 점 (안 고른 부위는 점선 원)
    private fun partDot(c: Int?) = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.OVAL
        setSize(20.dp, 20.dp)
        if (c != null) { setColor(CLOTH_COLORS[c].argb); setStroke(1.dp, getColor(R.color.strip_border)) }
        else { setColor(android.graphics.Color.TRANSPARENT); setStroke(2.dp, getColor(R.color.strip_border), 4.dp.toFloat(), 3.dp.toFloat()) }
    }

    // 링 위 프로필을 누르면 바로 '갈게요' (새 자리 알림 화면 없이). 가장 먼저 누른 한 명만 연결
    private fun acceptOffer(h: Handoff) {
        if (accepting != null) return
        val accept = if (FakeCar.isFake(h)) FakeCar::accept else SeatNetwork.instance::accept
        accepting = accept(h) { ok ->
            accepting = null
            if (ok) {
                h.stage = Stage.MATCHED
                store.handoff = h.toJson()
            } else toast("다른 분이 먼저 '갈게요'를 눌렀어요")
            render()
        }
        render()
    }

    // 노선 카드 아래 자리('곧 내려요' 또는 연결 후 패널)가 모자라면 모자란 만큼만 카드 줄임 단계를 올림. 펼친 동안엔 판단하지 않음
    private fun shrinkBoardFor(height: Int, needDp: Int): Boolean {
        if (choosing || compact >= COMPACT_SAVE_DP.size) return false
        var lack = needDp.dp - height
        if (lack <= 0) return false
        var level = compact
        while (lack > 0 && level < COMPACT_SAVE_DP.size) lack -= COMPACT_SAVE_DP[level++].dp
        compact = level
        binding.menuBox.post { render() }  // 배치 중에는 뷰를 바꾸지 않음
        return true
    }

    // 하차역 고르기 (원래 방식): 노선 카드를 펼쳐 지금 역부터 종점까지 보여 주고, 누른 역을 하차역으로. 다시 접으면 원래 카드
    private fun showChooser(show: Boolean) = with(binding) {
        if (choosing == show) return@with
        // 연결 중에는 하차역 목록을 펼치지 않음 (자리를 주고받는 중엔 하차역을 바꾸지 않게)
        if (show && menusShown == true) return@with toast("연결 중에는 하차역을 바꿀 수 없어요")
        choosing = show
        fold?.end()
        if (!show) foldShot()
        pickerScroll.scrollTo(0, 0)
        // 버튼 틀은 접힌 카드 아래 자리에 고정 (줄어들지 않게). 아래 버튼들은 카드가 늘어난 만큼 통째로 내려감 (sizeScroll). 카드는 한 겹 위로
        menuBox.updateLayoutParams<ConstraintLayout.LayoutParams> {
            if (show && board.isLaidOut) { topToBottom = R.id.line; topMargin = board.bottom - line.bottom + 8.dp }
            else { topToBottom = R.id.board; topMargin = 8.dp }
        }
        board.animate().translationZ(if (show) 6f * resources.displayMetrics.density else 0f).spring(Spring.BOUNCY, BOARD_MS)
        animateBoard()
        render()
    }

    // 접을 때: 펼친 목록을 그림으로 떠서 목록 위에 덮어 두면, 카드가 줄며 아래 끝이 위로 올라오는 대로 가려짐.
    // 다 접혀 갈 때 그림이 흐려지며 접힌 줄(지금 역 · 다음 역 · 하차역)이 드러남
    private var fold: ValueAnimator? = null
    private fun foldShot() = with(binding) {
        val w = pickerScroll.width; val h = pickerScroll.height
        if (w == 0 || h == 0) return@with
        val shot = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(shot).apply { drawColor(getColor(R.color.white)); translate(0f, -pickerScroll.scrollY.toFloat()); pickerScroll.draw(this) }
        val d = BitmapDrawable(resources, shot).apply { setBounds(0, 0, w, h) }
        pickerScroll.overlay.add(d)
        fold = ValueAnimator.ofInt(255, 0).apply {
            startDelay = SpringInterpolator(BOARD_MS, Spring.BOUNCY).totalMs / 2
            duration = 180
            addUpdateListener { d.alpha = it.animatedValue as Int }
            doOnEnd { pickerScroll.overlay.remove(d); fold = null }
            start()
        }
    }

    // 카드는 늘고 줄며(펼치면 버튼 위로 덮음), 목록 안 줄들은 제자리 (카드가 늘어나며 아래 역이 드러남)
    private fun animateBoard() = TransitionManager.beginDelayedTransition(binding.content, TransitionSet()
        .setOrdering(TransitionSet.ORDERING_TOGETHER)
        .addTransition(ChangeBounds()).addTransition(Fade())
        .excludeChildren(binding.pickerScroll, true)
        // 튕김 있는 스프링: 펼칠 땐 조금 더 내려갔다, 접을 땐 조금 더 줄었다 제자리로
        .apply { SpringInterpolator(BOARD_MS, Spring.BOUNCY).let { setInterpolator(it).setDuration(it.totalMs) } })

    private enum class Row { PAST, NOW, NEXT, DEST, SET, AFTER }  // AFTER = 하차역 다음 역 (흐린 회색)

    /**
     * 노선 카드 줄을 채움 (A안): 지난 역 · 지금 역 · 다음 두 역 · 하차역.
     * - 하차역이 다음 두 역 안이면 그 역을 하차역 모양으로, 거기서 끝
     * - 사이에 안 보이는 역이 있으면 하차역 바로 앞 선은 점선 (중간 역은 하차역 줄을 눌러 펼친 목록에서)
     * - 하차역이 없으면 마지막 줄은 '하차역 설정하기 ›'
     */
    // partner: dest 가 내 하차역이 아니라 상대(넘겨주는 사람)가 내릴 역 (자리를 이어받는 사람의 연결 중)
    private fun fillStops(cur: Int, dir: Int, dest: Int?, partner: Boolean = false) = with(binding) {
        stopsFor = listOf(cur, dest, compact, choosing, partner)
        picker.removeAllViews()
        val ahead = Line.ahead(cur, dir)  // 종점까지 남은 역 수
        val left = dest?.let { Line.stopsBetween(cur, it, dir) }
        val hidden = if (left == null) 0 else (left - shownNext - 1).coerceAtLeast(0)  // 안 보이는 중간 역 수

        // 이전 역 (출발 종점이면 자리만 차지). 짧은 화면 1단계부터는 줄 자체를 뺌
        nowIndex = if (compact >= 1) 0 else 1
        if (compact >= 1) Unit
        else if (Line.ahead(cur, -dir) > 0) stopRow(Row.PAST, Line.step(cur, -1, dir), -1, top = RouteRail.Seg.NONE)
        else addRow(PAST_ROW_DP).root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO

        val nowTop = if (compact >= 1) RouteRail.Seg.NONE else RouteRail.Seg.SOLID  // 지난 역 줄이 없으면 위로 선 없음
        if (choosing) {
            // 원래 방식: 지금 역 다음부터 종점까지 모두 펼쳐 두고 눌러서 하차역으로 (지금 하차역은 '내릴 역')
            stopRow(Row.NOW, cur, 0, top = nowTop, bottom = if (ahead > 0) RouteRail.Seg.SOLID else RouteRail.Seg.NONE)
            for (i in 1..ahead) stopRow(Row.NEXT, Line.step(cur, i, dir), i, bottom = if (i < ahead) RouteRail.Seg.SOLID else RouteRail.Seg.NONE)
            alarmRow()
            closeRow()
            sizeScroll()
            pickerScroll.post { placeTrain() }
            return@with
        }
        if (left == 0) {  // 지금 역이 하차역
            stopRow(Row.NOW, cur, 0, top = nowTop, bottom = RouteRail.Seg.NONE)
        } else {
            val lastShown = minOf(shownNext, left ?: ahead)
            stopRow(Row.NOW, cur, 0, top = nowTop, bottom = if (lastShown > 0 || left == null && ahead > 0) RouteRail.Seg.SOLID else RouteRail.Seg.NONE)
            for (i in 1..lastShown) {
                val st = Line.step(cur, i, dir)
                if (st == dest) { stopRow(Row.DEST, st, i); break }
                val more = i < lastShown || left != null
                // 하차역까지 사이에 안 보이는 역이 있으면 마지막 다음 역 아래부터 점선
                val toHidden = i == lastShown && hidden > 0
                stopRow(Row.NEXT, st, i, bottom = if (!more) RouteRail.Seg.NONE else if (toHidden) RouteRail.Seg.DASH else RouteRail.Seg.SOLID)
            }
            if (left != null && left > shownNext) {
                stopRow(Row.DEST, dest, left, top = if (hidden > 0) RouteRail.Seg.DASH else RouteRail.Seg.SOLID)
            }
            if (dest == null) setRow()
        }
        if (dest != null && left != null && left <= shownNext) afterRows(dest, dir, left)
        sizeScroll()
        pickerScroll.post { placeTrain() }
    }

    // 하차역이 가까워 줄이 남으면 그 자리에 하차역 다음 역들을 흐린 회색으로 (카드 높이는 그대로, 종점까지만)
    private fun afterRows(dest: Int, dir: Int, left: Int) = with(binding) {
        val used = (0 until picker.childCount).sumOf { picker.getChildAt(it).layoutParams.height }
        val n = minOf((foldedDp().dp - used) / NEXT_ROW_DP.dp, Line.ahead(dest, dir))
        if (n <= 0) return@with
        picker.getChildAt(picker.childCount - 1).findViewById<RouteRail>(R.id.rail).apply { bottom = RouteRail.Seg.SOLID; dimBottom = true }
        for (k in 1..n) stopRow(Row.AFTER, Line.step(dest, k, dir), left + k, bottom = if (k < n) RouteRail.Seg.SOLID else RouteRail.Seg.NONE)
    }

    private fun partnerStop() = stopsFor?.getOrNull(4) == true

    private fun addRow(heightDp: Int) = ItemRouteBinding.inflate(layoutInflater, binding.picker, true).also {
        it.root.updateLayoutParams { height = heightDp.dp }
    }

    // 역 한 줄. i = 지금 역에서 몇 정거장 뒤 (-1 지난 역, 0 지금 역)
    private fun stopRow(
        type: Row, station: Int, i: Int,
        top: RouteRail.Seg = RouteRail.Seg.SOLID, bottom: RouteRail.Seg = RouteRail.Seg.SOLID,
    ) {
        val big = if (compact >= 2) COMPACT_ROW_DP else null
        val h = when (type) { Row.PAST -> PAST_ROW_DP; Row.NOW -> big ?: NOW_ROW_DP; Row.DEST -> big ?: DEST_ROW_DP; else -> NEXT_ROW_DP }
        val r = addRow(h)
        val name = Line.at(station).name
        r.name.text = name
        r.rail.top = top
        r.rail.bottom = if (type == Row.DEST) RouteRail.Seg.NONE else bottom
        when (type) {
            Row.PAST -> {
                r.rail.mark = RouteRail.Mark.PAST
                r.name.textSize = 14f; r.name.setTextColor(getColor(R.color.text_sub)); r.name.typeface = font(500)
            }
            Row.NOW -> {
                r.rail.mark = RouteRail.Mark.NOW
                r.name.textSize = 22f; r.name.typeface = font(800)
                val getOff = stopsFor?.get(1) == station
                r.right.text = if (!getOff) "지금" else if (partnerStop()) "상대가 내려요" else "지금 내리세요"
                if (getOff) { r.right.setTextColor(getColor(R.color.dest_text)); r.right.typeface = font(700) }
            }
            Row.NEXT -> {
                r.rail.mark = RouteRail.Mark.NEXT
                r.name.textSize = 15f; r.name.typeface = font(600)
                r.right.text = "${i}정거장"
                if (choosing && station == stopsFor?.get(1)) {  // 고르는 중: 지금 하차역 표시
                    r.right.text = "내릴 역"; r.right.setTextColor(getColor(R.color.dest_text)); r.right.typeface = font(700)
                }
            }
            Row.AFTER -> {
                r.rail.mark = RouteRail.Mark.NEXT
                r.rail.dim = true
                r.name.textSize = 15f; r.name.typeface = font(600); r.name.setTextColor(getColor(R.color.route_after_text))
                r.right.text = "${i}정거장"; r.right.setTextColor(getColor(R.color.route_after_text))
            }
            Row.DEST -> {
                r.rail.mark = RouteRail.Mark.DEST
                r.name.textSize = 20f; r.name.typeface = font(800)
                r.tag.isVisible = true
                r.right.text = "${i}정거장"
                r.right.textSize = 14f; r.right.setTextColor(getColor(R.color.dest_text)); r.right.typeface = font(700)
                // 줄 전체 배경: 카드 패딩 밖으로 좌우 12dp 늘림 (마커 칸 자리는 그대로)
                r.root.setBackgroundResource(R.drawable.row_dest)
                r.root.updateLayoutParams<LinearLayout.LayoutParams> { marginStart = -12.dp; marginEnd = -12.dp }
                r.root.setPadding(12.dp, 0, 12.dp, 0)
                if (partnerStop()) {  // 상대가 내릴 역: 보여 주기만 (내가 바꾸는 역이 아님)
                    r.tag.text = "상대가 내릴 역"
                    r.root.contentDescription = "상대가 내릴 역 $name, ${i}정거장 남음"
                    return
                }
                r.root.foreground = getDrawable(R.drawable.ripple_row_dest)
                r.root.setOnClickListener { showChooser(true) }  // 하차역 바꾸기: 카드를 펼쳐 다른 역 고르기
                r.root.contentDescription = "내릴 역 $name, ${i}정거장 남음. 눌러서 하차역 바꾸기"
                return
            }
            else -> {}
        }
        var desc = "$name, ${r.right.text}".trimEnd(',', ' ')
        r.root.background = getDrawable(R.drawable.ripple_row)
        // 펼쳐 있으면 그 역을 하차역으로. 길게 누르면 지금 위치를 이 역으로 맞춤
        if (choosing && type == Row.NEXT) {
            r.root.setOnClickListener { pickDestination(station) }
            desc += ". 눌러서 하차역으로 정하기"
        }
        r.root.contentDescription = desc
        r.root.setOnLongClickListener { askSetCurrent(station); true }
    }

    // 하차역을 아직 안 정했을 때 마지막 줄 (하차역 줄과 같은 높이라 하차역을 정해도 카드 크기가 그대로)
    private fun setRow() {
        val r = addRow(if (compact >= 2) COMPACT_ROW_DP else DEST_ROW_DP)
        r.name.text = "하차역 설정하기"
        r.name.textSize = 15f; r.name.typeface = font(700); r.name.setTextColor(getColor(R.color.line_color))
        r.right.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_chevron_small, 0)
        r.right.compoundDrawableTintList = getColorStateList(R.color.line_color)
        r.root.background = getDrawable(R.drawable.ripple_row)
        r.root.contentDescription = "하차역 설정하기"
        r.root.setOnClickListener { showChooser(true) }  // 카드를 펼쳐 역 고르기
    }

    // 하차역 고르는 중 맨 아래: 하차역 알림 화면 (몇 정거장 전에 알릴지 · 역 검색)
    private fun alarmRow() {
        val r = addRow(NEXT_ROW_DP)
        r.name.text = "하차역 알림 설정"
        r.name.textSize = 15f; r.name.typeface = font(700); r.name.setTextColor(getColor(R.color.line_color))
        r.right.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_chevron_small, 0)
        r.right.compoundDrawableTintList = getColorStateList(R.color.line_color)
        r.root.background = getDrawable(R.drawable.ripple_row)
        r.root.contentDescription = "하차역 알림 설정"
        r.root.setOnClickListener { open<DestinationActivity>() }
    }

    // 하차역 고르는 중 맨 아래: 고르지 않고 접기
    private fun closeRow() {
        val r = addRow(CLOSE_ROW_DP)
        r.rail.top = RouteRail.Seg.NONE; r.rail.bottom = RouteRail.Seg.NONE
        r.name.isVisible = false
        r.right.isVisible = false
        r.chip.isVisible = true
        r.chip.text = "접기"
        r.chip.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_chevron_up, 0)
        r.root.background = getDrawable(R.drawable.ripple_row)
        r.root.contentDescription = "하차역 고르기 접기"
        r.root.setOnClickListener { showChooser(false) }
    }

    // 굵기별 글꼴 (Medium 500 · SemiBold 600 · Bold 700 · ExtraBold 800). 기기에 없는 굵기는 가까운 것으로
    private fun font(weight: Int): android.graphics.Typeface =
        if (android.os.Build.VERSION.SDK_INT >= 28) android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, weight, false)
        else if (weight >= 700) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT

    // 접었을 땐 줄 전체 높이. 펼치면 아래 버튼들이 (최대 PICKER_MAX_DP 로 늘어난 만큼) 내려가고, 목록은 내려간 버튼 바로 위까지 (넘치면 스크롤)
    private var foldedHeight = 0
    private fun sizeScroll() = with(binding) {
        val w = (pickerScroll.width.takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels - 40.dp))
        picker.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val h = picker.measuredHeight
        val pads = board.paddingTop + board.paddingBottom
        // 화면 아래 끝에서 멈춤 (작은 화면)
        val room = if (content.height > board.top) content.height - board.top - pads - 16.dp else Int.MAX_VALUE
        val grown = if (choosing) minOf(h, PICKER_MAX_DP.dp, room) else maxOf(h, foldedDp().dp).also { foldedHeight = it }
        // '곧 내려요' 버튼 위 끝 (지금 내려가 있는 거리는 빼고, 화면 기준)
        val centerTop = if (!choosing || !center.isLaidOut) null else {
            val c = IntArray(2).also(center::getLocationOnScreen)
            val top = IntArray(2).also(content::getLocationOnScreen)
            c[1] - top[1] - menuBox.translationY.toInt()
        }
        // 아래 '곧 내려요'·표지판이 내려가는 거리: 버튼이 화면 아래에 CENTER_SHOWN 만큼만 걸치게 (나머지는 화면 밖).
        // 연결 중엔 표지판이 이미 화면 밖이라 그대로 (showMenus)
        val drop = if (!choosing) 0 else maxOf(grown - foldedHeight, centerTop?.let {
            content.height - it - (center.height * center.scaleY * menu.scaleY * CENTER_SHOWN).toInt()
        } ?: 0)
        // 펼친 목록은 내려간 '곧 내려요' 바로 위까지의 LIST_SCALE 만큼
        val height = if (centerTop == null) grown
            else minOf(h, room, ((centerTop + drop - board.top - pads - ABOVE_CENTER_DP.dp) * LIST_SCALE).toInt())
        pickerScroll.updateLayoutParams { this.height = height }
        listOfNotNull(menuBox, signboard.takeIf { menusShown != true })
            .forEach { it.animate().translationY(drop.toFloat()).spring(Spring.BOUNCY, BOARD_MS) }
    }

    // 접었을 때 카드 높이: 지난 역 · 지금 역 · 다음 역들 · 하차역 줄이 다 있을 때만큼.
    // 종점이나 하차역이 가까워 줄이 줄어도 카드 크기는 그대로 (빈 곳은 아래에)
    private fun foldedDp(): Int {
        val big = if (compact >= 2) COMPACT_ROW_DP else null
        return (if (compact >= 1) 0 else PAST_ROW_DP) + (big ?: NOW_ROW_DP) + shownNext * NEXT_ROW_DP + (big ?: DEST_ROW_DP)
    }

    // 내 위치 점: 지금 역 점에서 다음 역 점까지 얼마나 내려갔는지 (목록을 스크롤하면 같이 움직임).
    // 다음 줄이 하차역 설정이면 숨김
    private fun placeTrain() = with(binding) {
        val now = picker.getChildAt(nowIndex)
        val next = picker.getChildAt(nowIndex + 1)
        val nextIsStop = next?.findViewById<RouteRail>(R.id.rail)?.mark.let { it == RouteRail.Mark.NEXT || it == RouteRail.Mark.DEST }
        if (now == null || next == null || !nextIsStop) { train.isInvisible = true; return@with }
        val a = now.top + now.height / 2f
        val b = next.top + next.height / 2f
        val y = a + (b - a) * store.clock.progress() - pickerScroll.scrollY
        train.translationY = y - train.height / 2f
        train.isInvisible = now.height == 0 || y < 0 || y > pickerScroll.height
    }

    private fun pickDestination(station: Int) {
        val store = store
        val clock = store.clock
        if (station == clock.current()) {
            toast("지금 있는 역이에요")
            return
        }
        store.destination = Destination(station, store.alertBefore, clock.arrivalAt(station))
        ArrivalAlarm.schedule(this)
        showChooser(false)
    }

    private fun askSetCurrent(station: Int) {
        val name = Line.at(station).name
        MaterialAlertDialogBuilder(this)
            .setTitle("지금 ${name}역인가요?")
            .setMessage("열차 위치를 ${name}역으로 맞출게요.")
            .setPositiveButton("맞추기") { _, _ ->
                ArrivalAlarm.setClock(this, TrainClock(station, System.currentTimeMillis(), store.clock.dir))
                render()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    // 곧 내려요: 하차역이 있으면 바로 같은 칸에 알림 (없으면 하차역부터). 알리는 중이면 취소. 진행 중인 인계가 있으면 그 화면으로
    private fun onSendDown() {
        if (accepting != null) return  // '갈게요' 결과를 기다리는 중
        if (!SendDown.waiting && store.seat?.seated == false) return askSeatedNow()  // 서 있는 사람은 알릴 자리가 없음
        if (SendDown.waiting) {
            SendDown.cancel(this)
            render()
            return
        }
        val h = Handoff.fromJson(store.handoff)
        if (h != null && h.stage == Stage.MATCHED) return  // 연결 중엔 짧게 눌러도 아무 일 없음 (3초 누르면 해제, 상대 룩은 링 메뉴)
        if (store.stopsLeft() == null) return showChooser(true)  // 하차역부터: 노선 카드를 펼쳐 고름 (원래 방식)
        SendDown.start(this)
        render()
    }

    // 서 있음으로 되어 있을 때 가운데 원을 누르면: 그사이 앉았으면 착석 여부를 바꾸게 안내
    private fun askSeatedNow() {
        MaterialAlertDialogBuilder(this)
            .setTitle("지금은 서 있음으로 되어 있어요")
            .setMessage("같은 칸에서 곧 내릴 사람이 생기면 둘레에 프로필이 떠요. 그사이 자리에 앉았다면 착석 여부를 바꿔 주세요.")
            .setPositiveButton("착석 여부 바꾸기") { _, _ -> askSeat { render() } }
            .setNegativeButton("계속 기다리기", null)
            .show()
    }

    // 채팅·미니게임은 블루투스로 연결된 같은 칸 사람끼리만
    private fun nearbyOnly(name: String, verb: String, go: () -> Unit) {
        when {
            SeatService.running -> go()
            FakeCar.isFake(Handoff.fromJson(store.handoff)) -> go()  // 시뮬레이션 상대와 연결 중이면 블루투스 없이도 화면은 열어 봄
            !SeatService.hasBle(this) -> toast("이 폰은 블루투스를 지원하지 않아 ${name}을 쓸 수 없어요")
            else -> { toast("블루투스를 켜야 같은 칸 사람과 $verb 수 있어요"); startBle() }
        }
    }

    // 테스트 (디버그 빌드만): 왼쪽 아래 원을 누르면 위로 작은 원(방향 · 이전 역 · 다음 역)이 스프링으로 튀어나옴.
    // 열차 위치를 바로 옮겨 하차역 도착·지남, 자리 교체 질문 같은 걸 기다리지 않고 확인
    private fun testDial() = with(binding) {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return@with
        testDial.isVisible = true
        // 역명판 아래 빈 곳에 오게 내비게이션바 높이만큼 내림 (역명판 띠를 가리지 않게)
        ViewCompat.setOnApplyWindowInsetsListener(testDial) { v, insets ->
            v.translationY = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom.toFloat()
            insets
        }
        val dots = listOf(testLine, testDir, testPrev, testNext)
        var opened = false
        testFab.setOnClickListener {
            opened = !opened
            testFab.contentDescription = if (opened) "테스트 메뉴 닫기" else "테스트 메뉴"
            dots.forEach { v ->
                val fromFab = (testFab.top + testFab.height / 2f) - (v.top + v.height / 2f)  // 큰 원 자리에서 나와서 제자리로
                v.animate().cancel()
                if (opened) {
                    v.isVisible = true
                    v.translationY = fromFab; v.scaleX = 0.3f; v.scaleY = 0.3f; v.alpha = 0f
                    v.animate().translationY(0f).scaleX(1f).scaleY(1f).alpha(1f).spring(Spring.BOUNCY).start()
                } else {
                    v.animate().translationY(fromFab).scaleX(0.3f).scaleY(0.3f).alpha(0f).spring(Spring.SNAPPY)
                        .withEndAction { v.isInvisible = true }.start()
                }
            }
        }
        testLine.setOnClickListener { pickLine() }
        testDir.setOnClickListener { askDirection() }
        testPrev.setOnClickListener { moveTrain(-1) }
        testNext.setOnClickListener { moveTrain(1) }
    }

    // 테스트: 호선 바꾸기 (1~9호선). 새 호선의 첫 역에서 출발하고, 하차역·지나온 역은 지움. 화면을 새 호선 색으로 다시 그림.
    // 자리를 주고받는 중엔 못 바꿈 (역 번호가 호선마다 달라 상대와 어긋남)
    private fun pickLine() {
        if (store.handoff != null || SendDown.waiting) return toast("자리를 주고받는 중에는 호선을 바꿀 수 없어요")
        val lines = Line.all
        MaterialAlertDialogBuilder(this)
            .setTitle("몇 호선인가요?")
            .setItems(lines.map { "${it.number}호선 · ${it.stations.first().name} ↔ ${it.stations.last().name}" }.toTypedArray()) { _, i ->
                val n = lines[i].number
                if (n == Line.number) return@setItems
                store.lineNumber = n
                Line.select(n)
                store.clock = TrainClock(0, System.currentTimeMillis(), Line.FORWARD)
                store.destination = null
                store.passed = emptyList()
                ArrivalAlarm.cancel(this)
                recreate()
            }
            .show()
    }

    // 테스트: 열차를 진행 방향으로 stops 만큼 옮김 (-1 = 이전 역). 하차역에 닿으면 평소처럼 하차역 설정이 지워짐
    private fun moveTrain(stops: Int) {
        val c = store.clock
        ArrivalAlarm.setClock(this, TrainClock(Line.step(c.current(), stops, c.dir), System.currentTimeMillis(), c.dir))
        render()
    }

    private fun askDirection() {
        val clock = store.clock
        val other = -clock.dir
        MaterialAlertDialogBuilder(this)
            .setTitle("${Line.dirName(other)}으로 바꿀까요?")
            .setMessage("타고 있는 열차 방향을 바꾸면 하차역 설정이 지워져요.")
            .setPositiveButton("바꾸기") { _, _ ->
                store.clock = TrainClock(clock.current(), System.currentTimeMillis(), other)
                store.destination = null
                ArrivalAlarm.cancel(this)
                render()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    // onLaunch: 앱을 켤 때 자동으로 부른 것. 권한 설명은 처음 한 번만 띄우고, 그 뒤엔 기능을 쓰려 할 때만
    // 권한 설명 시트를 띄웠으면 true (끝나면 runAfterPermissions)
    private fun startBle(onLaunch: Boolean = false): Boolean {
        val missing = SeatService.missingPermissions(this)
        when {
            missing.isNotEmpty() -> {
                if (onLaunch && store.permissionsExplained) return false
                store.permissionsExplained = true
                // 왜 받는지 먼저 보여주고, '확인'을 눌러야 시스템 권한 창
                explainPermissions(onSkip = ::runAfterPermissions) {
                    blePermission.launch((missing + SeatService.permissions + StationTracker.PERMISSIONS).distinct().toTypedArray())
                }
                return true
            }
            !SeatService.bluetoothOn(this) -> enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            else -> {
                SeatService.start(this)
                render()
                // 블루투스 준비가 끝났는데 위치 권한만 없으면 한 번 물어봄 (GPS 로 지나는 역·방향 맞추기)
                if (!StationTracker.allowed(this) && !askedLocation) { askedLocation = true; locationPermission.launch(StationTracker.PERMISSIONS) }
            }
        }
        return false
    }

    // 블루투스를 못 쓰는 동안: 켜기, 또는 같은 칸 사람이 보낸 것처럼 체험
    private fun askBle() {
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("같은 칸 사람 찾기")
            .setMessage("블루투스로 가까운 사람을 찾아 자리 알림을 주고받아요. 앱을 닫아도 알림을 받을 수 있어요.\n\n블루투스 없이 받는 쪽 화면을 체험해 볼 수도 있어요.")
            .setNeutralButton("체험해 보기") { _, _ -> open<ReceiveActivity>() }
            .setNegativeButton("닫기", null)
        if (SeatService.hasBle(this)) dialog.setPositiveButton("블루투스 켜기") { _, _ -> startBle() }
        dialog.show()
    }
}
