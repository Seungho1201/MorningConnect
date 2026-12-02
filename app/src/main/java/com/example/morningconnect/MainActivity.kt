package com.example.morningconnect

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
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
import com.example.morningconnect.databinding.ItemRouteBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

// 홈 (고정 화면): 노선 카드 아래가 연결 전에는 '곧 내려요' + 역명판, 연결 후에는 기능별 패널(H안) + 자리 교체 완료 버튼
class MainActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_SEND_DOWN = "sendDown"
        const val EXTRA_ACCEPT = "accept"  // 실시간 알림의 '바로 연결': 이 자리 알림(세션 id)에 바로 '갈게요'
        const val CENTER_BIG = 190f / 168f  // 연결 전 가운데 버튼 크기 (168dp → 190dp)
        private const val CENTER_NEED_DP = 230  // 연결 전 가운데 버튼이 줄지 않으려면 필요한 높이 (190dp + 여유)
        private const val MATCHED_NEED_DP = 220 // 연결 후 패널이 스크롤 없이 상태 바·상대 카드까지는 보이려면 필요한 높이
        private const val MENU_DROP_DP = 28  // 원형 메뉴를 남는 공간 안에서 이만큼 아래로
        private const val PRESS_MS = 250L  // 가운데 버튼 누를 때 스프링 길이 (손에 바로 반응하게 기본 0.5초보다 짧게)
        private const val CELEBRATE_MS = 2_500L  // 교체가 끝나면 가운데 버튼이 초록에서 원래 색으로 돌아오는 시간
        // 노선 카드 줄 높이 (item_route). 지난 역·접힌 구간은 터치 영역 48dp 를 지키려고 48
        private const val PAST_ROW_DP = 48
        private const val NOW_ROW_DP = 60
        private const val NEXT_ROW_DP = 48
        private const val FOLD_ROW_DP = 48
        private const val DEST_ROW_DP = 60
        private const val SHOWN_NEXT = 2        // 접었을 때 보이는 다음 역 수
        // 세로가 짧은 화면: '곧 내려요'가 들어갈 높이가 모자라면 노선 카드를 단계별로 줄임 (큰 화면은 스펙 그대로)
        // 1단계 지난 역 줄 숨김(-48) · 2단계 지금 역·하차역 줄 60→52(-16) · 3단계 다음 역 1개만(-48). 터치 영역 48dp 는 그대로
        private val COMPACT_SAVE_DP = intArrayOf(48, 16, 48)
        private const val COMPACT_ROW_DP = 52
        private const val PICKER_MAX_DP = 420   // 펼쳤을 때 목록 높이 (넘치면 스크롤)
        const val PRESSED = 0.9f     // 누르는 동안 가운데 버튼 크기 (지금 크기 대비)
    }

    private lateinit var binding: ActivityMainBinding
    private val ticker = Handler(Looper.getMainLooper())
    private val badges = LinkedHashMap<String, View>()  // 링 위에 띄운 자리 알림 (세션 id → 프로필)
    private var accepting: SeatNetwork.Cancel? = null   // 링 위 프로필을 눌러 '갈게요' 보내는 중
    private var picking = false                          // 노선 카드를 펼쳐 하차역 고르는 중
    private var menuFitted = false                       // 원형 메뉴 크기를 한 번 맞췄는지 (그다음부터는 부드럽게)
    private var stopsFor: List<Any?>? = null  // 역 목록을 만든 (지금 역, 하차역, 펼침, 줄임 단계). 바뀌면 다시 만듦
    private var compact = 0                   // 노선 카드 줄임 단계 (0 = 스펙 그대로). 한 번 올리면 내리지 않음 (왔다 갔다 하지 않게)
    private var nowIndex = 1                  // 역 목록에서 지금 역 줄의 위치 (지난 역 줄을 숨기면 0)
    private val shownNext get() = if (compact >= 3) 1 else SHOWN_NEXT
    private var menusShown: Boolean? = null   // 연결 후 패널을 보여 주는 중인지 (null = 아직 한 번도 안 그림)
    private var autoAccepting = false         // 서 있을 때 자리 알림에 자동으로 '갈게요'를 보내기 직전
    private var statusPulse: ObjectAnimator? = null  // 연결 상태 점의 링이 천천히 커졌다 작아짐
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
    }
    // 받는 사람: 넘겨준 분의 QR 찍기 (지금 연결의 QR이면 자리 교체 완료)
    private val scanSwapQr = registerForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { r ->
        val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED } ?: return@registerForActivityResult
        when {
            r.contents == null -> {}  // 찍지 않고 닫음
            swapQrMatches(h, r.contents) -> { completeByQr(this, h); render() }
            else -> toast("이 연결의 QR이 아니에요. 자리 넘겨준 분의 QR을 찍어 주세요")
        }
    }
    private var qrSheet: com.google.android.material.bottomsheet.BottomSheetDialog? = null  // 넘겨주는 사람이 보여 주는 QR
    private val enableBt = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (SeatService.start(this)) render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setScreen(binding.root)

        with(binding) {
            pickerScroll.setOnScrollChangeListener { _: View, _: Int, _: Int, _: Int, _: Int -> placeTrain() }
            center.scaleX = CENTER_BIG; center.scaleY = CENTER_BIG  // 168dp 원을 190dp 로
            center.setOnClickListener { onSendDown() }
            pressFeedback()
            look.setOnClickListener { open<LookActivity>() }
            myLook.setOnClickListener { open<LookActivity>() }
            partnerLook.setOnClickListener { showPartnerLook() }
            swap.setOnClickListener { swapByQr() }
            status.setOnClickListener { askDisconnect() }  // 연결 해제는 상태 바를 눌러 확인 후
            news.setOnClickListener { open<NewsActivity>() }
            navNews.setOnClickListener { open<NewsActivity>() }
            talk.setOnClickListener { nearbyOnly("오픈톡", "대화할") { open<TalkActivity>() } }
            game.setOnClickListener { nearbyOnly("미니게임", "게임할") { open<GameActivity>() } }
            my.setOnClickListener { open<MyActivity>() }
            // 마이 페이지로 가는 메뉴는 임시로 숨김 (이 줄만 지우면 다시 보임)
            my.isVisible = false
            line.setOnClickListener { askDirection() }
            carCount.setOnClickListener { if (!SeatService.running) askBle() }
            seatChip.setOnClickListener { askSeat { render() } }
            menuBox.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) fitMenu(r - l, b - t)
            }
            // 연결 후 패널도 자리가 너무 좁으면 노선 카드를 줄임 (작은 화면). 나머지는 스크롤
            matchedScroll.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob ->
                if (b - t != ob - ot && b - t > 0) shrinkBoardFor(b - t, MATCHED_NEED_DP)
            }
            // 화면 바닥(root)이 자식을 잘라 내지 않아서, 스크롤한 내용이 노선 카드·주 버튼 위로 넘치지 않게 직접 자름
            matchedScroll.outlineProvider = android.view.ViewOutlineProvider.BOUNDS
            matchedScroll.clipToOutline = true
        }
        if (savedInstanceState == null && SeatService.hasBle(this)) startBle()
        if (savedInstanceState == null) fromNotification(intent)
        // 앱에 들어오면 먼저 지금 앉아 있는지 물어봄 (알림의 '같은 칸에 알리기'로 들어왔거나 이미 연결 중이면 묻지 않음)
        if (savedInstanceState == null && !SendDown.waiting && Handoff.fromJson(store.handoff)?.stage != Stage.MATCHED)
            binding.root.post { if (!isFinishing) askSeat { render() } }
    }

    // 하차 알림의 '같은 칸에 알리기'
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        fromNotification(intent)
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

    // 원형 메뉴(400x400dp)를 남는 공간(폭·높이)에 맞게 줄임. 고정 화면이라 작은 폰에서도 스크롤 없이 다 보이게
    private fun fitMenu(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (shrinkBoardFor(height, CENTER_NEED_DP)) return  // 카드를 줄이면 다시 배치된 뒤 이 함수가 또 불림
        // 가운데 버튼(190dp)만 들어가면 됨 (둘레의 프로필은 좁으면 같이 줄어듦)
        val scale = minOf(1f, (width - 4.dp).toFloat() / 400.dp, height.toFloat() / CENTER_NEED_DP.dp)
        // 곧 내려요를 살짝 아래로 (남는 공간 안에서만)
        val drop = ((height - 400.dp * scale) / 2).coerceIn(0f, MENU_DROP_DP.dp.toFloat())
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
        statusPulse?.cancel()
        statusPulse = null
        SeatService.onOfferInApp = null
        (SeatNetwork.instance as? BleSeatNetwork)?.onOfferGone = null
        SendDown.onMatched = null
        SeatService.onPartnerChanged = null
        ticker.removeCallbacksAndMessages(null)  // 2초마다 그리기 + 자동 '갈게요' 대기 (돌아오면 다시)
        autoAccepting = false
        // 빛 애니메이션 멈춤 (돌아오면 다시 그림)
        badges.values.forEach(binding.menu::removeView)
        badges.clear()
        binding.menu.setBadges(emptyList())
        super.onPause()
    }

    private fun render() {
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
            // 연결되면 노선 카드 아래가 기능별 패널로 바뀜 (곧 내려요·역명판은 숨김)
            val matched = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED }
            showMenus(matched != null)
            // 자리 교체가 막 끝남: 가운데 버튼이 초록 '교체 완료!'에서 원래대로
            val sinceSwap = SystemClock.elapsedRealtime() - SeatService.swapDoneAt
            val celebrating = matched == null && SeatService.swapDoneAt > 0 && sinceSwap in 0 until CELEBRATE_MS
            if (celebrating && celebrate == null) celebrate(CELEBRATE_MS - sinceSwap)
            centerIcon.isVisible = !waiting && accepting == null
            val net = SeatNetwork.instance as? BleSeatNetwork
            // '곧 내려요'를 알린 사람은 원 둘레에 프로필 (이미 자리를 주고받는 중이면 안 띄움)
            // 착석 시트에서 '서 있어요'를 골랐으면 가운데 원은 '곧 내려요'가 아니라 빈 자리를 기다리는 상태
            val standing = store.seat?.seated == false
            // 같은 칸에 실제 사람이 없으면 (디버그 빌드) 가짜 승객의 자리 알림도 함께
            val offers = if (store.handoff == null) net?.offers().orEmpty().map { it.second } +
                FakeCar.offers(this@MainActivity, standing) { render() } else emptyList()
            centerIcon.setImageResource(when {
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
            carCount.text = when {
                SeatService.running && nearby.isNotEmpty() -> "같은 칸 ${nearby.size}명"
                fakeCount != null -> "같은 칸 ${fakeCount}명"
                SeatService.running -> "같은 칸 0명"
                else -> "블루투스 꺼짐"
            }
            // 둘레의 프로필은 착석 여부를 아직 안 골랐을 때만 (눌러서 연결). 서 있으면 프로필 없이 바로 연결, 앉아 있으면 받을 일이 없음
            showOffers(if (store.seat == null) offers else emptyList())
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
            // 역 목록은 지금 역이나 하차역이 바뀔 때만 다시 만듦
            val destStation = d?.station?.takeIf { left != null }
            if (destStation == null) picking = false  // 하차역이 없으면 접힌 구간도 없음
            if (stopsFor != listOf(cur, destStation, picking, compact)) fillStops(cur, clock.dir, destStation)
            placeTrain()

            val seat = store.seat
            seatChip.text = seat?.label() ?: "앉아 계신가요?"
            seatChip.setCompoundDrawablesRelativeWithIntrinsicBounds(if (seat?.seated == false) R.drawable.ic_handle_small else R.drawable.ic_seat_small, 0, 0, 0)
            seatChip.contentDescription = "착석 여부, ${seatChip.text}. 눌러서 바꾸기"


            my.contentDescription = "메뉴, 마이 페이지. 내 포인트 ${store.points.points()}, 신뢰도 ${store.trust}"
        }
    }

    // 연결 전: '곧 내려요' + 역명판. 연결 후: 기능별 패널 + 맨 아래 자리 교체 완료 버튼 (화면이 바뀔 때 살짝 올라오며 나타남)
    private fun showMenus(show: Boolean) = with(binding) {
        if (menusShown == show) return@with
        val first = menusShown == null
        menusShown = show
        menuBox.isVisible = !show
        signboard.isVisible = !show
        seatChip.isVisible = !show
        matchedScroll.isVisible = show
        swapBar.isVisible = show
        if (show) matchedScroll.scrollTo(0, 0)
        if (!first) {
            val appear = if (show) listOf(matchedScroll, swapBar) else listOf(menuBox, signboard)
            appear.forEach { v ->
                v.animate().cancel()
                v.translationY = 24.dp.toFloat(); v.alpha = 0f
                v.animate().translationY(0f).alpha(1f).spring(Spring.SMOOTH).start()
            }
        }
        if (!show) { statusPulse?.cancel(); statusPulse = null }
        if (!show) { qrSheet?.dismiss(); qrSheet = null }  // 상대가 QR을 찍어 연결이 끝남
        if (!show && !first) afterSwap()
    }

    // 자리 교체가 막 끝났으면: 받은 사람은 앉은 위치를 고르게 착석 시트를 엶 ('앉아 있어요'가 골라진 채), 넘겨준 사람은 인사
    private fun afterSwap() {
        val role = SwapDone.last ?: return
        SwapDone.last = null
        val giver = role == Role.GIVER
        val s = com.example.morningconnect.databinding.SheetSwapDoneBinding.inflate(layoutInflater)
        s.doneIcon.setImageResource(if (giver) R.drawable.ic_check else R.drawable.ic_seat)
        s.doneTitle.text = if (giver) "자리를 잘 넘겨줬어요" else "자리에 앉았어요"
        s.doneDesc.text = if (giver) "자리를 넘겨줬어요. 조심히 내리세요." else "앉은 곳을 골라 두면 내릴 때 넘겨주기 쉬워요."
        s.doneOk.text = if (giver) "확인" else "앉은 곳 고르기"
        val d = com.google.android.material.bottomsheet.BottomSheetDialog(this).apply {
            setContentView(s.root)
            behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }
        s.doneOk.setOnClickListener {
            d.dismiss()
            if (!giver) askSeat { render() }  // 받은 사람: 앉은 곳 고르기
        }
        binding.root.post { if (!isFinishing) d.show() }
    }

    // 연결 후 패널 내용: 상태 바 거리 · 상대 룩 · 뉴스 설명 · 자리 교체 완료 버튼 상태
    private fun renderMatched(matched: Handoff) = with(binding) {
        if (statusPulse == null) statusPulse = ObjectAnimator.ofPropertyValuesHolder(
            statusRing,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 0.6f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.6f, 1f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 1f, 0.35f),
        ).apply { duration = 1_200; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; start() }

        // 상대와의 대략 거리 (블루투스 신호 세기, 2초마다 새로). 값이 없으면 '거리 재는 중'
        val far = distanceText(if (FakeCar.isFake(matched)) FakeCar.distance(matched)
            else matched.partner?.let { SeatNetwork.instance.distance(it.device) })
        statusFar.text = far
        status.contentDescription = "같은 칸 연결 완료, $far. 눌러서 연결 해제"

        // 내 역할: 앉아 있다가 '곧 내려요'로 연결됐으면 넘겨주는 사람, 서 있다가 '갈게요'로 연결됐으면 받는 사람
        val giver = matched.role == Role.GIVER
        partnerTitle.text = if (giver) "자리 받을 사람과" else "자리 넘겨줄 사람과"
        // 넘겨주는 사람은 착석 시트에서 고른 내 자리 위치를 함께 보여 줌 (상대를 맞이할 곳)
        val spot = store.seat?.takeIf { giver && it.seated && it.spotKnown }
        // 받는 사람: 넘겨줄 사람이 앉은 자리 (제목 오른쪽 + 작은 칸 그림)
        val partnerSpot = if (!giver) SeatSpot.fromCode(matched.partnerSpot) else null
        partnerSeatCard.isVisible = partnerSpot != null
        if (partnerSpot != null) {
            fillMiniCar(partnerCar, partnerSpot)
            partnerSeatText.text = "${SeatSpot.SIDES[partnerSpot.side]} 줄 · ${seatBlockName(partnerSpot.block)}"
            partnerSeatCard.contentDescription = "자리 넘겨줄 분이 앉은 곳, ${partnerSeatText.text}. 진행 방향 기준"
        }
        mySpot.isVisible = spot != null
        if (spot != null) {
            mySpot.text = "내 자리 · ${spot.where()}"
            mySpot.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_seat_small, 0, 0, 0)
            mySpot.contentDescription = "내 자리, ${SeatSpot.SIDES[spot.side]} 줄 ${seatBlockName(spot.block)}"
        }

        val look = matched.partner?.look
        partnerLook.contentDescription = (if (giver) "자리 받을 분의 룩" else "자리 넘겨줄 분의 룩") + (look?.let { ", ${it.summary()}" } ?: "")

        val dest = store.destination?.station?.takeIf { store.stopsLeft() != null }
        newsDesc.text = if (dest != null) "${Line.at(dest).name}까지 읽을거리" else "가는 동안 읽을거리"
        news.contentDescription = "뉴스, ${newsDesc.text}"

        // 내가 먼저 누르면 상대를 기다림 (둘 다 누르면 연결이 끝나 연결 전 화면으로)
        // 자리 교체 완료는 QR로: 넘겨주는 사람은 QR을 보여 주고, 받는 사람은 그 QR을 찍음
        swapIcon.setImageResource(R.drawable.ic_qr)
        swapText.text = when {
            giver && matched.swapped -> "QR 다시 보여 주기"
            giver -> "QR 보여 주고 교체 완료"
            else -> "QR 찍고 교체 완료"
        }
        swap.contentDescription = if (giver) "자리 교체 완료. QR을 보여 주면 자리 받을 분이 찍어요"
            else "자리 교체 완료. 자리 넘겨준 분의 QR을 찍어요"
    }

    // 가운데 버튼: 누르는 동안 10% 작게(눌리는 느낌), 떼면 살짝 튕기며 돌아옴. 클릭은 그대로 OnClickListener 로
    @SuppressLint("ClickableViewAccessibility")
    private fun pressFeedback() = binding.center.setOnTouchListener { _, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> press(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> press(false)
        }
        false
    }

    private fun press(down: Boolean) {
        val s = CENTER_BIG * (if (down) PRESSED else 1f)
        // 누를 때는 안 튕기게, 뗄 때는 통통
        binding.center.animate().scaleX(s).scaleY(s).setStartDelay(0)
            .run { if (down) spring(Spring.SNAPPY, PRESS_MS) else spring(Spring.BOUNCY, PRESS_MS + 50) }.start()
    }

    // 자리 교체 완료 (QR): 넘겨주는 사람은 QR을 보여 주고, 받는 사람은 카메라로 그 QR을 찍음. 잘못 누르는 일이 없어 확인 창은 없앰
    private fun swapByQr() {
        val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED } ?: return
        if (h.role == Role.GIVER) return showSwapQr(h)
        if (FakeCar.isFake(h)) {
            // 시뮬레이션: 가짜 상대의 QR은 카메라로 찍을 수 없어 찍는 척만 하고 완료
            val d = MaterialAlertDialogBuilder(this)
                .setTitle("QR 찍는 중")
                .setMessage("자리 넘겨준 분의 QR을 확인하고 있어요. (시뮬레이션)")
                .setCancelable(false)
                .show()
            FakeCar.scan { d.dismiss(); completeByQr(this, h); render() }
            return
        }
        scanSwapQr.launch(com.journeyapps.barcodescanner.ScanOptions()
            .setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
            .setPrompt("자리 넘겨준 분의 QR을 비춰 주세요")
            .setBeepEnabled(false)
            .setOrientationLocked(false))
    }

    // 넘겨주는 사람: QR 보여 주기. 보여 주는 순간 '나는 완료'로 상대에게 알리고, 상대가 찍으면 연결이 끝나며 시트도 닫힘
    private fun showSwapQr(h: Handoff) {
        if (!h.swapped) pressSwap(this, h)
        if (FakeCar.isFake(h)) FakeCar.partnerScansLater(this)  // 가짜 상대가 곧 찍음
        val s = com.example.morningconnect.databinding.SheetSwapQrBinding.inflate(layoutInflater)
        val size = 220.dp
        s.qr.setImageBitmap(com.journeyapps.barcodescanner.BarcodeEncoder()
            .encodeBitmap(swapQrText(h), com.google.zxing.BarcodeFormat.QR_CODE, size, size))
        qrSheet?.dismiss()
        qrSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this).apply {
            setContentView(s.root)
            behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
            setOnDismissListener { if (qrSheet === this) qrSheet = null }
            show()
        }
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
        binding.status.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        render()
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
        if (picking || compact >= COMPACT_SAVE_DP.size) return false
        var lack = needDp.dp - height
        if (lack <= 0) return false
        var level = compact
        while (lack > 0 && level < COMPACT_SAVE_DP.size) lack -= COMPACT_SAVE_DP[level++].dp
        compact = level
        binding.menuBox.post { render() }  // 배치 중에는 뷰를 바꾸지 않음
        return true
    }

    // 접힌 구간 펼치기·접기: 노선 카드가 그대로 아래로 늘어나 중간 역들이 이어서 보임 (길면 카드 안에서 스크롤)
    private fun showPicker(show: Boolean) = with(binding) {
        if (picking == show) return@with
        picking = show
        if (!show) pickerScroll.scrollTo(0, 0)
        TransitionManager.beginDelayedTransition(content, TransitionSet()
            .setOrdering(TransitionSet.ORDERING_TOGETHER)
            .addTransition(ChangeBounds()).addTransition(Fade())
            .excludeChildren(pickerScroll, true)
            .apply { SpringInterpolator(Spring.MS, Spring.SMOOTH).let { setInterpolator(it).setDuration(it.totalMs) } })
        render()
    }

    private enum class Row { PAST, NOW, NEXT, FOLD, DEST, SET }

    /**
     * 노선 카드 줄을 채움 (A안): 지난 역 · 지금 역 · 다음 두 역 · 접힌 구간(N개 역 펼치기) · 하차역.
     * - 하차역이 다음 두 역 안이면 접힌 구간 없이 그 역을 하차역 모양으로, 거기서 끝
     * - 접힌 구간이 없거나 펼쳤으면 하차역 바로 앞 선은 실선, 접혀 있으면 점선
     * - 하차역이 없으면 마지막 줄은 '하차역 설정하기 ›'
     */
    private fun fillStops(cur: Int, dir: Int, dest: Int?) = with(binding) {
        stopsFor = listOf(cur, dest, picking, compact)
        picker.removeAllViews()
        val ahead = Line.ahead(cur, dir)  // 종점까지 남은 역 수
        val left = dest?.let { Line.stopsBetween(cur, it, dir) }
        val hidden = if (left == null) 0 else (left - shownNext - 1).coerceAtLeast(0)  // 접힌 역 수 N

        // 이전 역 (출발 종점이면 자리만 차지). 짧은 화면 1단계부터는 줄 자체를 뺌
        nowIndex = if (compact >= 1) 0 else 1
        if (compact >= 1) Unit
        else if (Line.ahead(cur, -dir) > 0) stopRow(Row.PAST, Line.step(cur, -1, dir), -1, top = RouteRail.Seg.NONE)
        else addRow(PAST_ROW_DP).root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO

        val nowTop = if (compact >= 1) RouteRail.Seg.NONE else RouteRail.Seg.SOLID  // 지난 역 줄이 없으면 위로 선 없음
        if (left == 0) {  // 지금 역이 하차역
            stopRow(Row.NOW, cur, 0, top = nowTop, bottom = RouteRail.Seg.NONE)
        } else {
            val lastShown = minOf(shownNext, left ?: ahead)
            stopRow(Row.NOW, cur, 0, top = nowTop, bottom = if (lastShown > 0 || left == null && ahead > 0) RouteRail.Seg.SOLID else RouteRail.Seg.NONE)
            for (i in 1..lastShown) {
                val st = Line.step(cur, i, dir)
                if (st == dest) { stopRow(Row.DEST, st, i); break }
                val more = i < lastShown || left != null
                stopRow(Row.NEXT, st, i, bottom = if (more) RouteRail.Seg.SOLID else RouteRail.Seg.NONE)
            }
            if (left != null && left > shownNext) {
                if (hidden > 0) {
                    foldRow(hidden)
                    if (picking) for (i in shownNext + 1 until left) stopRow(Row.NEXT, Line.step(cur, i, dir), i)
                }
                val dashed = hidden > 0 && !picking
                stopRow(Row.DEST, dest, left, top = if (dashed) RouteRail.Seg.DASH else RouteRail.Seg.SOLID)
            }
            if (dest == null) setRow()
        }
        sizeScroll()
        pickerScroll.post { placeTrain() }
    }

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
                r.right.text = if (getOff) "지금 내리세요" else "지금"
                if (getOff) { r.right.setTextColor(getColor(R.color.dest_text)); r.right.typeface = font(700) }
            }
            Row.NEXT -> {
                r.rail.mark = RouteRail.Mark.NEXT
                r.name.textSize = 15f; r.name.typeface = font(600)
                r.right.text = "${i}정거장"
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
                r.root.foreground = getDrawable(R.drawable.ripple_row_dest)
                r.root.setOnClickListener { open<DestinationActivity>() }  // 하차역 바꾸기
                r.root.contentDescription = "내릴 역 $name, ${i}정거장 남음. 눌러서 하차역 바꾸기"
                return
            }
            else -> {}
        }
        var desc = "$name, ${r.right.text}".trimEnd(',', ' ')
        r.root.background = getDrawable(R.drawable.ripple_row)
        // 펼쳐 있으면 그 역을 하차역으로. 길게 누르면 지금 위치를 이 역으로 맞춤
        if (picking && type == Row.NEXT) {
            r.root.setOnClickListener { pickDestination(station) }
            desc += ". 눌러서 하차역으로 정하기"
        }
        r.root.contentDescription = desc
        r.root.setOnLongClickListener { askSetCurrent(station); true }
    }

    // 접힌 구간: 점선 + 'N개 역 펼치기 ⌄' (펼치면 실선 + '접기 ⌃'). 줄 전체가 버튼
    private fun foldRow(hidden: Int) {
        val r = addRow(FOLD_ROW_DP)
        val dash = if (picking) RouteRail.Seg.SOLID else RouteRail.Seg.DASH
        r.rail.top = dash; r.rail.bottom = dash
        r.name.isVisible = false
        r.right.isVisible = false
        r.chip.isVisible = true
        r.chip.text = if (picking) "접기" else "${hidden}개 역 펼치기"
        r.chip.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, if (picking) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down, 0)
        r.root.background = getDrawable(R.drawable.ripple_row)
        r.root.contentDescription = if (picking) "중간 역 ${hidden}개 접기" else "중간 역 ${hidden}개 펼치기"
        r.root.setOnClickListener { showPicker(!picking) }
    }

    // 하차역을 아직 안 정했을 때 마지막 줄
    private fun setRow() {
        val r = addRow(NEXT_ROW_DP)
        r.name.text = "하차역 설정하기"
        r.name.textSize = 15f; r.name.typeface = font(700); r.name.setTextColor(getColor(R.color.line_color))
        r.right.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_chevron_small, 0)
        r.right.compoundDrawableTintList = getColorStateList(R.color.line_color)
        r.root.background = getDrawable(R.drawable.ripple_row)
        r.root.contentDescription = "하차역 설정하기"
        r.root.setOnClickListener { open<DestinationActivity>() }
    }

    // 굵기별 글꼴 (Medium 500 · SemiBold 600 · Bold 700 · ExtraBold 800). 기기에 없는 굵기는 가까운 것으로
    private fun font(weight: Int): android.graphics.Typeface =
        if (android.os.Build.VERSION.SDK_INT >= 28) android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, weight, false)
        else if (weight >= 700) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT

    // 접었을 땐 줄 전체 높이, 펼쳤을 땐 최대 PICKER_MAX_DP (넘치면 스크롤)
    private fun sizeScroll() = with(binding) {
        val w = (pickerScroll.width.takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels - 40.dp))
        picker.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val h = picker.measuredHeight
        pickerScroll.updateLayoutParams { height = if (picking) minOf(h, PICKER_MAX_DP.dp) else h }
    }

    // 내 위치 점: 지금 역 점에서 다음 역 점까지 얼마나 내려갔는지 (목록을 스크롤하면 같이 움직임).
    // 다음 줄이 접힌 구간·하차역 설정이면 숨김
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
        if (!SendDown.waiting && store.seat?.seated == false) return askSeatedNow()  // 서 있는 사람은 알릴 자리가 없음
        if (SendDown.waiting) {
            SendDown.cancel(this)
            render()
            return
        }
        val h = Handoff.fromJson(store.handoff)
        if (h != null && h.stage == Stage.MATCHED) return  // 연결 중엔 짧게 눌러도 아무 일 없음 (3초 누르면 해제, 상대 룩은 링 메뉴)
        if (store.stopsLeft() == null) {
            toast("먼저 내릴 역을 정해 주세요")
            open<DestinationActivity>()
            return
        }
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

    // 오픈톡·미니게임은 블루투스로 연결된 같은 칸 사람끼리만
    private fun nearbyOnly(name: String, verb: String, go: () -> Unit) {
        when {
            SeatService.running -> go()
            FakeCar.isFake(Handoff.fromJson(store.handoff)) -> go()  // 시뮬레이션 상대와 연결 중이면 블루투스 없이도 화면은 열어 봄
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
