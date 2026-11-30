package com.example.morningconnect

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.AnticipateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.ViewCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import com.example.morningconnect.databinding.ActivityMainBinding
import com.example.morningconnect.databinding.ItemOfferBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

// 홈 (고정 화면): 왼쪽 위 메뉴(마이), 지금 역, 하차역, 돌릴 수 있는 원형 메뉴
class MainActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_SEND_DOWN = "sendDown"
        const val CENTER_BIG = 1.2f  // 연결 전 가운데 버튼 크기
        const val PRESSED = 0.9f     // 누르는 동안 가운데 버튼 크기 (지금 크기 대비)
        const val HOLD_MS = 3_000L    // 연결됐어요를 이만큼 누르면 해제
        private const val HOLD_DELAY_MS = 150L  // 이보다 짧게 누르는 건 그냥 클릭
        private const val HOLD_STEPS = 1000
    }

    private lateinit var binding: ActivityMainBinding
    private val ticker = Handler(Looper.getMainLooper())
    private val badges = LinkedHashMap<String, View>()  // 링 위에 띄운 자리 알림 (세션 id → 프로필)
    private var accepting: SeatNetwork.Cancel? = null   // 링 위 프로필을 눌러 '갈게요' 보내는 중
    private var menusShown: Boolean? = null
    private val debuggable get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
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
            dest.setOnClickListener { open<DestinationActivity>() }
            center.setOnClickListener { if (held) held = false else onSendDown() }
            holdToDisconnect()
            look.setOnClickListener { open<LookActivity>() }
            photo.setOnClickListener { open<PhotoActivity>() }
            news.setOnClickListener { open<NewsActivity>() }
            talk.setOnClickListener { nearbyOnly("오픈톡", "대화할") { open<TalkActivity>() } }
            game.setOnClickListener { nearbyOnly("미니게임", "게임할") { open<GameActivity>() } }
            my.setOnClickListener { open<MyActivity>() }
            line.setOnClickListener { askDirection() }
            // 테스트용: 신뢰도·포인트 변화 없이 이 폰만 연결을 끊음 (상대 폰은 따로 눌러야 함)
            testReset.setOnClickListener {
                Handoff.fromJson(store.handoff)?.let { if (it.stage in MatchActivity.ACTIVE) SeatNetwork.instance.leave(it) else SeatNetwork.instance.end(it) }
                SendDown.cancel(this@MainActivity)
                toast("연결을 해제했어요 (테스트)")
                render()
            }
            carCount.setOnClickListener { if (SeatService.running) toast("블루투스로 같은 칸 사람을 찾고 있어요") else askBle() }
            menu.setItems(listOf(look, talk, game, news, photo))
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
        binding.menu.scaleX = scale
        binding.menu.scaleY = scale
    }

    override fun onResume() {
        super.onResume()
        SeatService.start(this)  // 알림에서 껐어도 앱을 다시 열면 켬 (권한·블루투스가 준비된 경우만)
        SeatService.onOfferInApp = { render() }  // 홈이 떠 있으면 알림 대신 링 위에 바로 띄움
        (SeatNetwork.instance as? BleSeatNetwork)?.onOfferGone = { render() }  // 취소되면 바로 사라지게
        SendDown.onMatched = { render() }
        SeatService.onPartnerLeft = { toast("상대가 연결을 해제했어요"); render() }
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
        SeatService.onPartnerLeft = null
        ticker.removeCallbacks(tick)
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
            lineName.text = "호선 ${Line2.dirName(clock.dir)}"
            // 곧 내려요를 알리고 기다리는 중: 가운데 버튼을 누르면 취소. 내릴 역을 지났거나 앱이 꺼졌다 켜졌으면 끝
            if (SendDown.waiting && store.stopsLeft(now) == null) SendDown.cancel(this@MainActivity)
            if (!SendDown.waiting && Handoff.fromJson(store.handoff)?.stage == Stage.WAITING) store.handoff = null
            val waiting = SendDown.waiting
            // 연결되면 홈에 남아 링 메뉴를 모두 보여 줌. 같은 색·번호 화면은 가운데 버튼으로
            val matched = Handoff.fromJson(store.handoff)?.takeIf { it.stage in listOf(Stage.MATCHED, Stage.CONFIRMED) }
            showMenus(matched != null)
            // 아이콘: 곧 내려요 ↓ · 알리는 중 없음 · 연결됨 링크
            centerIcon.isVisible = (!waiting && accepting == null) || matched != null
            centerIcon.setImageResource(if (matched != null) R.drawable.ic_link else R.drawable.ic_arrow_down)
            testReset.isVisible = debuggable && (matched != null || waiting)
            when {
                matched != null -> {
                    centerTitle.text = "연결됐어요"
                    centerSub.text = if (held && holdStart > 0) "계속 누르면 연결 해제" else "번호 ${matched.number} · 눌러서 보기"
                    center.contentDescription = "연결됐어요, 번호 ${matched.number}. 눌러서 서로 찾기, 3초 길게 누르면 연결 해제"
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

            val prev = Line2.at(Line2.step(cur, -1, clock.dir))
            val here = Line2.at(cur)
            val next = Line2.at(Line2.step(cur, 1, clock.dir))
            prevName.text = prev.name; prevRoman.text = prev.roman
            nowName.text = here.name; nowRoman.text = here.roman
            nextName.text = next.name; nextRoman.text = next.roman

            // 내 위치: 지금 역 점에서 다음 역 점까지 얼마나 내려갔는지
            val span = (stopNext.y + stopNext.height / 2f) - (stopNow.y + stopNow.height / 2f)
            train.translationY = span * clock.progress(now)
            train.isInvisible = stopNext.height == 0

            val left = store.stopsLeft(now)
            val d = store.destination
            // 하차역이 지금·다음 역이면 그 줄에 '내려요'
            val destRow = when (d?.station?.takeIf { left != null }) {
                cur -> nowName
                Line2.step(cur, 1, clock.dir) -> nextName
                else -> null
            }
            destChip.isVisible = destRow != null
            if (destRow != null && (destChip.layoutParams as ConstraintLayout.LayoutParams).topToTop != destRow.id) {
                destChip.updateLayoutParams<ConstraintLayout.LayoutParams> { topToTop = destRow.id; bottomToBottom = destRow.id }
            }
            if (left == null || d == null) {
                destTitle.text = "하차역을 정해 주세요"
                destLeft.text = "알림 받기"
            } else {
                destTitle.text = "${Line2.at(d.station).name}에서 내려요"
                destLeft.text = if (left == 0) "지금 내리세요" else "${left}정거장 남음"
            }
            dest.contentDescription = "${destTitle.text}, ${destLeft.text}"

            my.contentDescription = "메뉴, 마이 페이지. 내 포인트 ${store.points.points()}, 신뢰도 ${store.trust}"
        }
    }

    // 연결 전: 링·메뉴 없이 가운데 버튼만 20% 크게. 연결되면 버튼이 원래 크기로 줄며 링·메뉴가 안에서 밖으로 통통 튀어나옴
    private fun showMenus(show: Boolean) = with(binding) {
        if (menusShown == show) return@with
        val first = menusShown == null
        menusShown = show
        val items = listOf(look, talk, game, news, photo)
        (listOf(ring) + items).forEach { v ->
            v.animate().cancel()
            v.translationX = 0f; v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f; v.alpha = 1f
            v.isVisible = show
        }
        val scale = if (show) 1f else CENTER_BIG
        if (first) {
            center.scaleX = scale; center.scaleY = scale
        } else {
            center.animate().scaleX(scale).scaleY(scale).setDuration(450).setInterpolator(OvershootInterpolator(2f)).start()
            if (show) menu.doOnPreDraw { popOut(items) }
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
            .setMessage("약속을 지키지 않은 것으로 기록되어 신뢰도가 내려가요.")
            .setPositiveButton("해제하기") { _, _ -> disconnect() }
            .setNegativeButton("계속하기", null)
            .show()
    }

    private fun disconnect() {
        val h = Handoff.fromJson(store.handoff)?.takeIf { it.stage in MatchActivity.ACTIVE } ?: return
        cancelMatch(this, h)
        binding.center.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        toast("연결을 해제했어요. 약속 불이행으로 신뢰도가 내려가요")
        render()
    }

    private fun popOut(items: List<View>) = with(binding) {
        ring.scaleX = 0.6f; ring.scaleY = 0.6f; ring.alpha = 0f
        ring.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(450).setInterpolator(OvershootInterpolator(1.4f)).start()
        // 각 메뉴를 조금씩 늦게 출발
        items.forEachIndexed { i, v -> popFromCenter(v, i * 40L) }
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

    // 링 위 프로필을 누르면 바로 '갈게요' (새 자리 알림 화면 없이). 가장 먼저 누른 한 명만 연결
    private fun acceptOffer(h: Handoff) {
        if (accepting != null) return
        if (store.points < Store.TRANSFER) {
            toast("포인트가 부족해요. 자리를 받으려면 ${Store.TRANSFER}P가 필요해요")
            return
        }
        accepting = SeatNetwork.instance.accept(h) { ok ->
            accepting = null
            if (ok) {
                h.stage = Stage.MATCHED
                store.handoff = h.toJson()
                toast("연결됐어요. 자리를 받으면 ${Store.TRANSFER}P가 상대에게 가요")
            } else toast("다른 분이 먼저 '갈게요'를 눌렀어요")
            render()
        }
        render()
    }

    // 곧 내려요: 하차역이 있으면 바로 같은 칸에 알림 (없으면 하차역부터). 알리는 중이면 취소. 진행 중인 인계가 있으면 그 화면으로
    private fun onSendDown() {
        if (accepting != null) return  // '갈게요' 결과를 기다리는 중
        if (SendDown.waiting) {
            SendDown.cancel(this)
            toast("알림을 취소했어요")
            render()
            return
        }
        val h = Handoff.fromJson(store.handoff)
        if (h != null && h.stage in listOf(Stage.MATCHED, Stage.CONFIRMED)) {
            open<MatchActivity>()
            return
        }
        if (store.stopsLeft() == null) {
            toast("먼저 내릴 역을 정해 주세요")
            open<DestinationActivity>()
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
            .setTitle("${Line2.dirName(other)}으로 바꿀까요?")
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
