package com.example.morningconnect

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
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
import android.view.animation.AnticipateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.animation.doOnEnd
import androidx.core.view.ViewCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import com.example.morningconnect.databinding.ActivityMainBinding
import com.example.morningconnect.databinding.ItemOfferBinding
import com.example.morningconnect.databinding.ItemStopBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

// 홈 (고정 화면): 왼쪽 위 메뉴(마이), 지금 역, 하차역, 돌릴 수 있는 원형 메뉴
class MainActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_SEND_DOWN = "sendDown"
        const val CENTER_BIG = 1.2f  // 연결 전 가운데 버튼 크기
        private const val MENU_DROP_DP = 28  // 원형 메뉴를 남는 공간 안에서 이만큼 아래로
        private const val BOARD_ANIM_MS = 320L  // 노선 카드 펼치기·접기
        private const val MOVE_MS = 400L  // 하단 버튼 ↔ 링 칸으로 옮겨 가기
        private const val CELEBRATE_MS = 2_500L  // 교체가 끝나면 가운데 버튼이 초록에서 원래 색으로 돌아오는 시간
        // 교체 완료 버튼 뒤집기 = 애플 UIView.animate(springDuration: 1.13, bounce: 0.4).
        // 뒷면까지 0.5초(예전 0.4초보다 20% 느리게), 그 뒤 약 17° 더 돌았다 돌아오며 멈춤 (bounce 0 = 안 튕김, 1에 가까울수록 많이)
        private const val FLIP_MS = 1130L
        private const val FLIP_BOUNCE = 0.4f
        private const val ROW_DP = 46           // item_stop 한 줄 높이
        private const val NOW_ROW_DP = 56       // 지금 역 줄 높이
        private const val COLLAPSED_DP = ROW_DP + NOW_ROW_DP + ROW_DP * 2  // 접었을 때: 이전·지금·다음 두 역
        private const val PICKER_MAX_DP = 300   // 펼쳤을 때 목록 높이 (넘치면 스크롤)
        const val PRESSED = 0.9f     // 누르는 동안 가운데 버튼 크기 (지금 크기 대비)
        const val HOLD_MS = 3_000L    // 연결됐어요를 이만큼 누르면 해제
        private const val HOLD_DELAY_MS = 150L  // 이보다 짧게 누르는 건 그냥 클릭
        private const val HOLD_STEPS = 1000
    }

    private lateinit var binding: ActivityMainBinding
    private val ticker = Handler(Looper.getMainLooper())
    private val badges = LinkedHashMap<String, View>()  // 링 위에 띄운 자리 알림 (세션 id → 프로필)
    private var accepting: SeatNetwork.Cancel? = null   // 링 위 프로필을 눌러 '갈게요' 보내는 중
    private var picking = false                          // 노선 카드를 펼쳐 하차역 고르는 중
    private var menuFitted = false                       // 원형 메뉴 크기를 한 번 맞췄는지 (그다음부터는 부드럽게)
    private var stopsFor: Pair<Int, Int?>? = null       // 역 목록을 만든 (지금 역, 하차역). 바뀌면 다시 만듦
    private var menusShown: Boolean? = null
    private var rotateActions: List<Int> = emptyList()
    private var disconnectAction: Int? = null
    private var holdStart = 0L                // 연결됐어요를 누르기 시작한 시각 (0 = 안 누름)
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
    private var celebrate: ValueAnimator? = null  // 교체 완료! 가운데 버튼 색 (초록 → 흰색)
    private var flip: ValueAnimator? = null
    private var flipping = false              // 교체 완료 버튼이 뒤집히는 중 (그동안은 홈을 다시 그리지 않음)
    private var held = false                  // 진행바가 돌기 시작했으면 손을 뗄 때 클릭(연결 화면 열기)으로 안 봄
    private val tick = object : Runnable {
        override fun run() {
            render()
            ticker.postDelayed(this, 2_000)
        }
    }

    // 같은 칸 찾기: 권한 → 블루투스 켜기 → 서비스 시작
    private val blePermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (SeatService.missingPermissions(this).isEmpty()) startBle() else toast("블루투스 권한이 있어야 같은 칸 사람을 찾을 수 있어요")
    }
    private val enableBt = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (SeatService.start(this)) render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setScreen(binding.root)

        with(binding) {
            dest.setOnClickListener { showPicker(!picking) }
            pickerSettings.setOnClickListener { open<DestinationActivity>() }
            // 접혀 있을 땐 목록을 끌어 올리지 못하게 (네 줄 고정), 펼치면 스크롤
            pickerScroll.setOnTouchListener { _, e -> !picking && e.actionMasked == MotionEvent.ACTION_MOVE }
            pickerScroll.setOnScrollChangeListener { _: View, _: Int, _: Int, _: Int, _: Int -> placeTrain() }
            center.setOnClickListener { if (held) held = false else onSendDown() }
            holdToDisconnect()
            look.setOnClickListener { open<LookActivity>() }
            myLook.setOnClickListener { open<LookActivity>() }
            partnerLook.setOnClickListener { showPartnerLook() }
            swap.setOnClickListener {
                if (flipping) return@setOnClickListener
                val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED } ?: return@setOnClickListener
                // 누르면 초록 뒷면으로, 초록일 때 다시 누르면 취소하고 원래 모양으로. 상대가 먼저 눌렀으면 다 뒤집힌 뒤 링이 닫힘
                if (h.swapped) cancelSwap(this@MainActivity, h) else pressSwap(this@MainActivity, h)
                flipSwap(done = h.swapped)
            }
            news.setOnClickListener { open<NewsActivity>() }
            navNews.setOnClickListener { open<NewsActivity>() }
            talk.setOnClickListener { nearbyOnly("오픈톡", "대화할") { open<TalkActivity>() } }
            game.setOnClickListener { nearbyOnly("미니게임", "게임할") { open<GameActivity>() } }
            my.setOnClickListener { open<MyActivity>() }
            // 마이 페이지로 가는 메뉴는 임시로 숨김 (이 줄만 지우면 다시 보임)
            my.isVisible = false
            line.setOnClickListener { askDirection() }
            carCount.setOnClickListener { if (!SeatService.running) askBle() }
            menu.setItems(ringItems())
            menuBox.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) fitMenu(r - l, b - t)
            }
        }
        if (savedInstanceState == null && SeatService.hasBle(this)) startBle()
        if (savedInstanceState == null) sendDownFrom(intent)
    }

    // 하차 알림의 '같은 칸에 알리기'
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sendDownFrom(intent)
    }

    private fun sendDownFrom(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_SEND_DOWN, false) && !SendDown.waiting) onSendDown()
        intent.removeExtra(EXTRA_SEND_DOWN)
    }

    // 원형 메뉴(400x400dp)를 남는 공간(폭·높이)에 맞게 줄임. 고정 화면이라 작은 폰에서도 스크롤 없이 다 보이게
    private fun fitMenu(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val scale = minOf(1f, (width - 4.dp).toFloat() / 400.dp, height.toFloat() / 400.dp)
        // 곧 내려요를 살짝 아래로 (남는 공간 안에서만)
        val drop = ((height - 400.dp * scale) / 2).coerceIn(0f, MENU_DROP_DP.dp.toFloat())
        val m = binding.menu
        if (!menuFitted) {
            m.scaleX = scale; m.scaleY = scale; m.translationY = drop
            menuFitted = true
        } else {
            // 노선 카드가 펼쳐지고 접힐 때 같은 속도로 따라감 (한 번에 튀지 않게)
            m.animate().scaleX(scale).scaleY(scale).translationY(drop)
                .setDuration(BOARD_ANIM_MS).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    override fun onResume() {
        super.onResume()
        SeatService.start(this)  // 알림에서 껐어도 앱을 다시 열면 켬 (권한·블루투스가 준비된 경우만)
        SeatService.onOfferInApp = { render() }  // 홈이 떠 있으면 알림 대신 링 위에 바로 띄움
        (SeatNetwork.instance as? BleSeatNetwork)?.onOfferGone = { render() }  // 취소되면 바로 사라지게
        SendDown.onMatched = { render() }
        SeatService.onPartnerChanged = { render() }
        tick.run()
    }

    override fun onDestroy() {
        accepting?.cancel()
        super.onDestroy()
    }

    override fun onPause() {
        stopHold()
        SeatService.onOfferInApp = null
        (SeatNetwork.instance as? BleSeatNetwork)?.onOfferGone = null
        SendDown.onMatched = null
        SeatService.onPartnerChanged = null
        ticker.removeCallbacks(tick)
        // 빛 애니메이션 멈춤 (돌아오면 다시 그림)
        badges.values.forEach(binding.menu::removeView)
        badges.clear()
        binding.menu.setBadges(emptyList())
        super.onPause()
    }

    private fun render() {
        if (flipping) return  // 뒤집기가 끝나면 다시 그림 (도중에 초록으로 바뀌거나 링이 닫히지 않게)
        val store = store
        val clock = store.clock
        val now = System.currentTimeMillis()
        val cur = clock.current(now)
        with(binding) {
            lineName.text = "호선 ${Line.dirName(clock.dir)}"
            // 곧 내려요를 알리고 기다리는 중: 가운데 버튼을 누르면 취소. 내릴 역을 지났거나 앱이 꺼졌다 켜졌으면 끝
            if (SendDown.waiting && store.stopsLeft(now) == null) SendDown.cancel(this@MainActivity)
            if (!SendDown.waiting && Handoff.fromJson(store.handoff)?.stage == Stage.WAITING) store.handoff = null
            val waiting = SendDown.waiting
            // 연결되면 홈에 남아 링 메뉴를 모두 보여 줌. 가운데 버튼은 3초 눌러 해제만
            val matched = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED }
            showMenus(matched != null)
            // 둘 다 교체 완료를 눌러 링이 닫힌 직후: 가운데 버튼이 초록 '교체 완료!'에서 원래대로
            val sinceSwap = SystemClock.elapsedRealtime() - SeatService.swapDoneAt
            val celebrating = matched == null && SeatService.swapDoneAt > 0 && sinceSwap in 0 until CELEBRATE_MS
            if (celebrating && celebrate == null) celebrate(CELEBRATE_MS - sinceSwap)
            // 아이콘: 곧 내려요 ↓ · 알리는 중 없음 · 연결됨 링크 · 교체 완료 체크
            centerIcon.isVisible = (!waiting && accepting == null) || matched != null
            centerIcon.setImageResource(
                when {
                    matched != null -> R.drawable.ic_link
                    celebrating -> R.drawable.ic_check
                    else -> R.drawable.ic_arrow_down
                }
            )
            when {
                matched != null -> {
                    matched.partner?.look?.let { l ->
                        partnerAvatar.look = l
                        partnerLook.contentDescription = "상대 룩, ${l.summary()}"
                    }
                    // 아래 줄은 상대와의 대략 거리 (블루투스 신호 세기, 2초마다 새로)
                    val far = distanceText(matched.partner?.let { SeatNetwork.instance.distance(it.device) })
                    centerTitle.text = "연결 완료"
                    centerSub.text = if (held && holdStart > 0) "계속 누르면 연결 해제" else far
                    center.contentDescription = "연결 완료. 상대 거리 $far. 3초 길게 누르면 연결 해제"
                    // 내가 누르면 초록. 상대도 누르면 연결이 끝나 링이 닫힘
                    swap.setBackgroundResource(if (matched.swapped) R.drawable.circle_menu_done else R.drawable.circle_menu)
                    swap.contentDescription = if (matched.swapped) "교체 완료 누름. 상대도 누르면 연결이 끝나요. 다시 누르면 취소" else "교체 완료. 둘 다 누르면 연결이 끝나요"
                }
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
                else -> {
                    centerTitle.text = "곧 내려요"
                    centerSub.text = "같은 칸에 알리기"
                    center.contentDescription = "곧 내려요, 같은 칸에 알리기"
                }
            }

            val net = SeatNetwork.instance as? BleSeatNetwork
            val nearby = net?.nearby().orEmpty()
            carCount.text = if (SeatService.running) "같은 칸 ${nearby.size}명" else "블루투스 꺼짐"
            // '곧 내려요'를 알린 사람은 링 위에 프로필 (이미 자리를 주고받는 중이면 안 띄움)
            val offers = if (store.handoff == null) net?.offers().orEmpty() else emptyList()
            showOffers(offers.map { it.second })

            val left = store.stopsLeft(now)
            val d = store.destination
            // 역 목록은 지금 역이나 하차역이 바뀔 때만 다시 만듦
            val destStation = d?.station?.takeIf { left != null }
            if (stopsFor != cur to destStation) fillStops(cur, clock.dir, destStation)
            placeTrain()

            // 펼쳐도 문구는 그대로, 화살표만 위로 (열림·닫힘)
            if (left == null || d == null) {
                destTitle.text = "하차역을 정해 주세요"
                destLeft.text = "알림 받기"
            } else {
                destTitle.text = "${Line.at(d.station).name}에서 내려요"
                destLeft.text = if (left == 0) "지금 내리세요" else "${left}정거장 남음"
            }
            dest.contentDescription = "${destTitle.text}, ${destLeft.text}" + if (picking) ", 역 목록 펼침. 내릴 역을 누르세요" else ""

            my.contentDescription = "메뉴, 마이 페이지. 내 포인트 ${store.points.points()}, 신뢰도 ${store.trust}"
        }
    }

    // 연결 전: 링·메뉴 없이 가운데 버튼만 20% 크게. 연결되면 버튼이 원래 크기로 줄며 링·메뉴가 안에서 밖으로 통통 튀어나옴
    private fun showMenus(show: Boolean) = with(binding) {
        if (menusShown == show) return@with
        val first = menusShown == null
        menusShown = show
        val items = ringItems()
        val pairs = navPairs()
        // 연결이 끝나면 링의 자리에서 하단으로 내려옴 (링을 숨기기 전에 자리를 잼)
        val fromRing = if (!show && !first) pairs.map { (_, r) -> centerOnScreen(r) } else null
        (listOf(ring) + items + pairs.map { it.first }).forEach { v ->
            v.animate().cancel()
            v.translationX = 0f; v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f; v.alpha = 1f; v.rotationY = 0f
        }
        (listOf(ring) + items).forEach { it.isVisible = show }
        pairs.forEach { (bottom, _) -> bottom.isInvisible = show }  // 하단 자리는 비워 둔 채 (레이아웃이 튀지 않게)
        val scale = if (show) 1f else CENTER_BIG
        if (first) {
            center.scaleX = scale; center.scaleY = scale
        } else {
            center.animate().scaleX(scale).scaleY(scale).setDuration(450).setInterpolator(OvershootInterpolator(2f)).start()
            if (show) menu.doOnPreDraw { popOut(items) }
            // 링에서 내려오는 하단 버튼이 가운데 버튼 밑으로 지나가게: 내려오는 동안만 하단 줄을 아래 층으로
            // (평소엔 위 층: 링 메뉴 영역이 하단 버튼 터치를 가로채지 않게. 도중에 다시 연결되면 위에서 바로 되돌림)
            bottomNav.translationZ = if (fromRing != null) -1f else 0f
            fromRing?.forEachIndexed { i, from ->
                moveFrom(pairs[i].first, from, menu.scaleX) { if (i == pairs.lastIndex) bottomNav.translationZ = 0f }
            }
        }
        // 드래그가 어려운 경우(화면 읽기 등)를 위한 돌리기 동작. 메뉴가 없으면 뺌
        rotateActions.forEach { ViewCompat.removeAccessibilityAction(menu, it) }
        rotateActions = if (!show) emptyList() else listOf(
            ViewCompat.addAccessibilityAction(menu, "메뉴를 시계 방향으로 돌리기") { _, _ -> menu.rotateBy(1); true },
            ViewCompat.addAccessibilityAction(menu, "메뉴를 반시계 방향으로 돌리기") { _, _ -> menu.rotateBy(-1); true },
        )
        // 3초 누르기가 어려운 경우(화면 읽기)를 위한 연결 해제 (확인 후)
        disconnectAction?.let { ViewCompat.removeAccessibilityAction(center, it) }
        disconnectAction = if (!show) null else ViewCompat.addAccessibilityAction(center, "연결 해제") { _, _ -> askDisconnect(); true }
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

    // 지금 크기(연결 전 1.2배 · 연결 후 1배)에서 10% 줄였다가, 떼면 살짝 튕기며 돌아옴
    private fun press(down: Boolean) {
        val s = (if (menusShown == true) 1f else CENTER_BIG) * (if (down) PRESSED else 1f)
        binding.center.animate().scaleX(s).scaleY(s).setStartDelay(0).setDuration(if (down) 100 else 250)
            .setInterpolator(if (down) DecelerateInterpolator() else OvershootInterpolator(3f)).start()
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
        ring.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(450).setInterpolator(OvershootInterpolator(1.4f)).start()
        // 각 메뉴를 조금씩 늦게 출발. 하단에 있던 메뉴(오늘의 룩·뉴스)는 그 자리에서 링으로 올라옴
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
        swap.cameraDistance = 3000 * resources.displayMetrics.density  // 원근을 조금 줘서 어느 쪽으로 뒤집히는지 보이게 (너무 가까우면 크게 일그러짐)
        // 반 바퀴(0→180°)를 스프링으로: 끝에서 살짝 더 돌았다 돌아오며 멈춤
        val spring = SpringInterpolator(FLIP_MS, FLIP_BOUNCE)
        var back = false
        flip = ValueAnimator.ofFloat(0f, 180f).apply {
            duration = spring.totalMs
            interpolator = spring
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

    // 교체 완료!: 가운데 버튼을 초록으로 칠했다가 천천히 원래 흰색으로. 끝나면 문구도 원래대로
    private fun celebrate(ms: Long) {
        val bg = binding.center.background.mutate() as GradientDrawable  // 테두리는 그대로, 안쪽 색만
        celebrate = ValueAnimator.ofArgb(getColor(R.color.green), getColor(R.color.white)).apply {
            duration = ms
            addUpdateListener { bg.setColor(it.animatedValue as Int) }
            doOnEnd { celebrate = null; render() }
            start()
        }
    }

    // 링 6칸 (맨 위부터 시계 방향). 오늘의 룩·뉴스는 하단 버튼 자리에서 링으로 옮겨 감
    private fun ringItems() = with(binding) { listOf(partnerLook, talk, game, myLook, swap, news) }

    // 하단 버튼 ↔ 링 버튼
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
        // 천천히 출발해 길을 따라 옮겨 가고 도착할 때만 살짝 튐 (Overshoot 는 처음 0.1초에 70%를 가 버려 순간이동처럼 보임)
        v.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
            .setStartDelay(0).setDuration(MOVE_MS).setInterpolator(PathInterpolator(0.45f, 0f, 0.25f, 1.2f)).withEndAction(onEnd).start()
    }

    // 가운데 버튼 자리에서 시작해 제자리로 통통 튀어나옴 (링 메뉴 · 링 위 프로필 공통)
    private fun popFromCenter(v: View, delay: Long) = with(binding) {
        v.translationX = toCenterX(v); v.translationY = toCenterY(v)
        v.scaleX = 0.3f; v.scaleY = 0.3f; v.alpha = 0f
        v.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
            .setStartDelay(delay).setDuration(550).setInterpolator(OvershootInterpolator(2.2f)).start()
    }

    // 반대로: 살짝 밖으로 당겼다가 가운데 버튼으로 빨려 들어가며 사라지고, 끝나면 지움
    private fun popIntoCenter(v: View) {
        v.animate().cancel()
        v.animate().translationX(toCenterX(v)).translationY(toCenterY(v)).scaleX(0.3f).scaleY(0.3f).alpha(0f)
            .setStartDelay(0).setDuration(450).setInterpolator(AnticipateInterpolator(2f))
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
        val look = h.partner?.look ?: Look.DEFAULT
        b.avatar.look = look
        b.avatar.contentDescription = "자리 알림. 같은 칸 자리가 곧 비어요. ${look.summary()}. 눌러서 바로 연결"
        ViewCompat.setAccessibilityLiveRegion(b.avatar, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        b.avatar.setOnClickListener { acceptOffer(h) }
        val pulse = ObjectAnimator.ofPropertyValuesHolder(
            b.glow,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.8f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.8f, 1f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 1f, 0.5f),
        ).apply { duration = 900; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE }
        b.root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = pulse.start()
            override fun onViewDetachedFromWindow(v: View) = pulse.cancel()
        })
        return b.root
    }

    // 상대 룩: 연결된 상대의 옷차림을 크게 (서로 찾을 때)
    private fun showPartnerLook() {
        val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED } ?: return
        val p = h.partner ?: return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(24.dp, 8.dp, 24.dp, 0)
        }
        box.addView(CharacterView(this).apply { look = p.look; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
            LinearLayout.LayoutParams(120.dp, 150.dp))
        box.addView(TextView(this).apply {
            text = p.look.summary()
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.ink))
            setPadding(0, 12.dp, 0, 0)
        })
        MaterialAlertDialogBuilder(this)
            .setTitle("상대 룩")
            .setMessage("이 옷차림의 분을 찾으세요.")
            .setView(box)
            .setPositiveButton("확인", null)
            .show()
    }

    // 링 위 프로필을 누르면 바로 '갈게요' (새 자리 알림 화면 없이). 가장 먼저 누른 한 명만 연결
    private fun acceptOffer(h: Handoff) {
        if (accepting != null) return
        accepting = SeatNetwork.instance.accept(h) { ok ->
            accepting = null
            if (ok) {
                h.stage = Stage.MATCHED
                store.handoff = h.toJson()
            } else toast("다른 분이 먼저 '갈게요'를 눌렀어요")
            render()
        }
        render()
    }

    // 하차역 고르기: 노선 카드를 그대로 아래로 늘려 다음 역들을 이어서 보여 줌 (화면 전환·내용 바뀜 없이 카드 높이만)
    private fun showPicker(show: Boolean) = with(binding) {
        if (picking == show) return@with
        picking = show
        if (!show) pickerScroll.scrollTo(0, 0)
        // 카드·아래 버튼은 같이 늘고 줄며, 목록 안 줄들은 제자리 (카드가 늘어나며 아래 역이 드러남)
        TransitionManager.beginDelayedTransition(content, TransitionSet()
            .setOrdering(TransitionSet.ORDERING_TOGETHER)
            .addTransition(ChangeBounds()).addTransition(Fade())
            .excludeChildren(pickerScroll, true)
            .setDuration(BOARD_ANIM_MS).setInterpolator(DecelerateInterpolator()))
        pickerScroll.updateLayoutParams { height = if (show) minOf(picker.height, PICKER_MAX_DP.dp) else COLLAPSED_DP.dp }
        pickerSettings.isVisible = show
        destArrow.animate().rotation(if (show) -90f else 0f).setDuration(BOARD_ANIM_MS)
        render()
    }

    // 이전 역부터 진행 방향으로 한 바퀴. 접었을 땐 처음 네 줄(이전·지금·다음 두 역)만 보임
    private fun fillStops(cur: Int, dir: Int, dest: Int?) = with(binding) {
        stopsFor = cur to dest
        picker.removeAllViews()
        val last = Line.ahead(cur, dir)  // 종점까지
        for (i in -1..last) {
            val station = Line.step(cur, i, dir)
            val s = Line.at(station)
            val r = ItemStopBinding.inflate(layoutInflater, picker, true)
            if (i == -1 && Line.ahead(cur, -dir) == 0) {
                // 출발 종점이라 이전 역 없음: 자리만 차지 (줄 높이 유지)
                r.dot.isInvisible = true; r.lineTop.isInvisible = true; r.lineBottom.isInvisible = true
                r.root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                continue
            }
            r.name.text = s.name
            r.lineTop.isInvisible = i == -1
            r.lineBottom.isInvisible = i == last
            r.left.text = when {
                i == 0 && station == dest -> "지금 내리세요"
                i == 0 -> "지금"
                station == dest -> "내려요"
                i > 0 -> "${i}정거장"
                else -> ""
            }
            if (station == dest) r.left.setTextColor(getColor(R.color.ink))
            r.destMark.isVisible = station == dest
            if (i == 0) {
                r.root.updateLayoutParams { height = NOW_ROW_DP.dp }
                r.dot.setBackgroundResource(R.drawable.station_now)
                r.dot.updateLayoutParams { width = 30.dp; height = 30.dp }
                r.name.textSize = 21.6f
            }
            r.root.contentDescription = "${s.name}, ${r.left.text}"
            // 접혀 있으면 펼치고, 펼쳐져 있으면 그 역을 하차역으로
            r.root.setOnClickListener { if (picking) pickDestination(station) else showPicker(true) }
            r.root.setOnLongClickListener { askSetCurrent(station); true }  // 지금 위치를 이 역으로 맞춤
        }
        pickerScroll.post { placeTrain() }
    }

    // 내 위치 점: 지금 역 점에서 다음 역 점까지 얼마나 내려갔는지 (목록을 스크롤하면 같이 움직임)
    private fun placeTrain() = with(binding) {
        val now = picker.getChildAt(1)
        val next = picker.getChildAt(2)
        if (now == null || next == null) { train.isInvisible = true; return@with }  // 종점: 다음 역 없음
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
        showPicker(false)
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
        if (SendDown.waiting) {
            SendDown.cancel(this)
            render()
            return
        }
        val h = Handoff.fromJson(store.handoff)
        if (h != null && h.stage == Stage.MATCHED) return  // 연결 중엔 짧게 눌러도 아무 일 없음 (3초 누르면 해제, 상대 룩은 링 메뉴)
        if (store.stopsLeft() == null) {
            toast("먼저 내릴 역을 정해 주세요")
            showPicker(true)
            return
        }
        SendDown.start(this)
        render()
    }

    // 오픈톡·미니게임은 블루투스로 연결된 같은 칸 사람끼리만
    private fun nearbyOnly(name: String, verb: String, go: () -> Unit) {
        when {
            SeatService.running -> go()
            !SeatService.hasBle(this) -> toast("이 폰은 블루투스를 지원하지 않아 ${name}을 쓸 수 없어요")
            else -> { toast("블루투스를 켜야 같은 칸 사람과 $verb 수 있어요"); startBle() }
        }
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

    private fun startBle() {
        val missing = SeatService.missingPermissions(this)
        when {
            missing.isNotEmpty() -> blePermission.launch((missing + SeatService.permissions).distinct().toTypedArray())
            !SeatService.bluetoothOn(this) -> enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            else -> { SeatService.start(this); render() }
        }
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

// 애플 UIView.animate(springDuration:bounce:) 와 같은 스프링 (SwiftUI Spring(duration:bounce:) 공식):
// 고유 진동 주기 = duration, 감쇠비 = 1 - bounce. 0 → 1 로 가며 bounce 만큼 넘쳤다 돌아와 멈춤. 0 < bounce < 1
class SpringInterpolator(durationMs: Long, bounce: Float) : TimeInterpolator {
    private val w = 2 * PI / (durationMs / 1000.0)
    private val z = 1.0 - bounce
    private val wd = w * sqrt(1 - z * z)
    val totalMs = (ln(200.0) / (z * w) * 1000).toLong()  // 흔들림이 0.5% 아래로 잦아들 때까지 (그 뒤는 눈에 안 보임)

    override fun getInterpolation(f: Float): Float {
        if (f >= 1f) return 1f
        val t = f * totalMs / 1000.0
        return (1 - exp(-z * w * t) * (cos(wd * t) + z * w / wd * sin(wd * t))).toFloat()
    }
}

