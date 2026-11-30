package com.example.morningconnect

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import com.example.morningconnect.databinding.ActivityMainBinding
import com.example.morningconnect.databinding.ItemOfferBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

// 홈 (고정 화면): 왼쪽 위 메뉴(마이), 지금 역, 하차역, 돌릴 수 있는 원형 메뉴
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val ticker = Handler(Looper.getMainLooper())
    private var shownOffers: List<String>? = null   // 링 위에 띄운 자리 알림 (세션 id)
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
            center.setOnClickListener { onSendDown() }
            look.setOnClickListener { open<LookActivity>() }
            photo.setOnClickListener { open<PhotoActivity>() }
            news.setOnClickListener { open<NewsActivity>() }
            talk.setOnClickListener { nearbyOnly("오픈톡", "대화할") { open<TalkActivity>() } }
            game.setOnClickListener { nearbyOnly("미니게임", "게임할") { open<GameActivity>() } }
            my.setOnClickListener { open<MyActivity>() }
            line.setOnClickListener { askDirection() }
            carCount.setOnClickListener { if (SeatService.running) toast("블루투스로 같은 칸 사람을 찾고 있어요") else askBle() }
            menu.setItems(listOf(look, talk, game, news, photo))
            // 드래그가 어려운 경우(화면 읽기 등)를 위한 돌리기 동작
            ViewCompat.addAccessibilityAction(menu, "메뉴를 시계 방향으로 돌리기") { _, _ -> menu.rotateBy(1); true }
            ViewCompat.addAccessibilityAction(menu, "메뉴를 반시계 방향으로 돌리기") { _, _ -> menu.rotateBy(-1); true }
            menuBox.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) fitMenu(r - l, b - t)
            }
        }
        if (savedInstanceState == null && SeatService.hasBle(this)) startBle()
    }

    // 원형 메뉴(372x372dp)를 남는 공간(폭·높이)에 맞게 줄임. 고정 화면이라 작은 폰에서도 스크롤 없이 다 보이게
    private fun fitMenu(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val scale = minOf(1f, (width - 4.dp).toFloat() / 372.dp, height.toFloat() / 372.dp)
        binding.menu.scaleX = scale
        binding.menu.scaleY = scale
    }

    override fun onResume() {
        super.onResume()
        SeatService.start(this)  // 알림에서 껐어도 앱을 다시 열면 켬 (권한·블루투스가 준비된 경우만)
        SeatService.onOfferInApp = { render() }  // 홈이 떠 있으면 알림 대신 링 위에 바로 띄움
        tick.run()
    }

    override fun onPause() {
        SeatService.onOfferInApp = null
        ticker.removeCallbacks(tick)
        showOffers(emptyList())  // 빛 애니메이션 멈춤 (돌아오면 다시 그림)
        shownOffers = null
        super.onPause()
    }

    private fun render() {
        val store = store
        val clock = store.clock
        val now = System.currentTimeMillis()
        val cur = clock.current(now)
        with(binding) {
            lineName.text = "호선 ${Line2.dirName(clock.dir)}"
            val net = SeatNetwork.instance as? BleSeatNetwork
            val nearby = net?.nearby().orEmpty()
            carCount.text = if (SeatService.running) "같은 칸 ${nearby.size}명" else "블루투스 꺼짐"
            // '곧 내려요'를 알린 사람은 파란 점 대신 링 위에 프로필 (이미 자리를 주고받는 중이면 안 띄움)
            val offers = if (store.handoff == null) net?.offers().orEmpty() else emptyList()
            menu.nearby = nearby - offers.map { it.first }.toSet()
            showOffers(offers.map { it.second })

            val prev = Line2.at(Line2.step(cur, -1, clock.dir))
            val here = Line2.at(cur)
            val next = Line2.at(Line2.step(cur, 1, clock.dir))
            prevName.text = prev.name; prevRoman.text = prev.roman
            nowName.text = here.name; nowRoman.text = here.roman
            nextName.text = next.name; nextRoman.text = next.roman

            // 다음 역까지 얼마나 갔는지 (지금 역 점과 다음 역 점 사이)
            val span = content.width * 0.3f
            train.translationX = 17.dp + (span - 34.dp) * clock.progress(now) - 5.dp
            train.visibility = if (content.width == 0) View.INVISIBLE else View.VISIBLE

            val left = store.stopsLeft(now)
            val d = store.destination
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

    private fun showOffers(offers: List<Handoff>) {
        val ids = offers.map { it.id }
        if (ids == shownOffers) return
        shownOffers = ids
        binding.menu.setBadges(offers.map(::offerBadge))
    }

    // 프로필(오늘의 룩 캐릭터) + 파란 빛. 누르면 새 자리 알림 화면 → '갈게요'로 연결
    private fun offerBadge(h: Handoff): View {
        val b = ItemOfferBinding.inflate(layoutInflater, binding.menu, false)
        val look = h.partner?.look ?: Look.DEFAULT
        b.avatar.look = look
        b.avatar.contentDescription = "자리 알림. ${h.seat.doorLabel(h.car)} 자리가 곧 비어요. ${look.summary()}. 눌러서 보기"
        ViewCompat.setAccessibilityLiveRegion(b.avatar, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        b.avatar.setOnClickListener {
            open<ReceiveActivity> { putExtra(ReceiveActivity.EXTRA_HANDOFF, h.toJson().toString()) }
        }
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

    // 곧 내려요: 하차역이 있어야 같은 칸에 알릴 수 있음. 진행 중인 인계가 있으면 그 화면으로
    private fun onSendDown() {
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
        open<SendDownActivity>()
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
