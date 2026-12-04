package com.example.morningconnect

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.appcompat.app.AppCompatActivity
import com.example.morningconnect.BleSeatNetwork.TalkLine
import com.example.morningconnect.databinding.ActivityTalkBinding
import com.example.morningconnect.databinding.ItemTalkBinding
import com.example.morningconnect.databinding.ItemTalkMeBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 채팅: 블루투스로 연결된 같은 칸 사람끼리만 대화.
 * 서버 없이 [BleSeatNetwork] 광고로 주고받아서, 칸을 벗어나면 자연히 안 들리고 앱을 끄면 대화가 사라진다.
 */
class TalkActivity : AppCompatActivity() {
    private lateinit var binding: ActivityTalkBinding
    private var net: BleSeatNetwork? = null
    private var scrollAnim: ValueAnimator? = null  // 새 말로 내려가는 스크롤
    private var present: Set<Int>? = null  // 지난번에 본 같은 칸 사람 (들어오고 나감 안내용)
    private var lastLine: TalkLine? = null  // 바로 위 말 (같은 사람·같은 분이면 한 묶음)
    private var lastTime: TextView? = null  // 그 말의 시각 (묶이면 마지막 말에만 보임)
    private val clock = SimpleDateFormat("a h:mm", Locale.KOREA)  // 오후 3:05
    private val ticker = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            render()
            ticker.postDelayed(this, 2_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTalkBinding.inflate(layoutInflater)
        edgeToEdge()
        setContentView(binding.root)
        // 입력 줄은 화면 맨 아래까지 흰 줄: 내비게이션바·키보드 높이만큼 입력 줄 안쪽 아래 여백 (위·옆 여백은 화면 전체에)
        val barBottom = binding.inputBar.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, 0)
            binding.inputBar.updatePadding(bottom = barBottom + bars.bottom)
            insets
        }
        growFromRing(R.color.home_bg)

        with(binding) {
            header.set("채팅", "") { finishAfterTransition() }
            send.setOnClickListener { say(input.text.toString()) }
            quiet.setOnClickListener { net?.let { it.quiet = !it.quiet; render() } }
            quiet.roleButton()
            cover.setOnTouchListener { _, _ -> true }  // 덮개 아래를 못 누르게만 (눌러서 하는 일은 없어 화면 읽기에 버튼으로 안 읽힘)
            input.doAfterTextChanged { updateSend() }
            // 키보드가 올라와 대화 칸이 줄면 아래(새 말)가 그대로 보이게
            scroll.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
                if (oldBottom > bottom) scroll.scrollBy(0, oldBottom - bottom)
            }
            input.setOnEditorActionListener { _, action, _ ->
                (action == EditorInfo.IME_ACTION_SEND).also { if (it) say(input.text.toString()) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        SeatService.clearTalk(this)  // 보던 중이면 알림·빨간 점은 필요 없음
        (SeatNetwork.instance as? BleSeatNetwork)?.unreadTalk = false
        tick.run()
    }

    override fun onPause() {
        ticker.removeCallbacks(tick)
        net?.onTalk = null
        net?.onQuiet = null
        net = null  // 돌아오면 그사이 온 말까지 다시 그림
        super.onPause()
    }

    private fun render() {
        // 블루투스를 껐다 켜면 network 가 바뀜
        val n = SeatNetwork.instance as? BleSeatNetwork
        if (n !== net) {
            net?.onTalk = null
            net?.onQuiet = null
            net = n
            n?.onTalk = ::add
            n?.onQuiet = ::render  // 상대가 조용히 갈래요를 켜고 끄면 덮개를 바로
            present = null
            showAll()
        }
        val nearby = n?.nearby().orEmpty().toSet()
        val store = store
        with(binding) {
            header.showStopsLeft(store, R.drawable.dot_line)

            present?.let { before ->
                val here = Line.at(store.clock.current()).name
                (nearby - before).size.takeIf { it > 0 }?.let { notice("$here · ${it}명이 들어왔어요") }
                (before - nearby).size.takeIf { it > 0 }?.let { notice("$here · ${it}명이 나갔어요") }
            }
            present = nearby

            // 연결된 상대가 조용히 갈래요를 켰으면 회색 덮개 (내 조용히 갈래요 버튼은 덮개 위라 그대로 누를 수 있음)
            val partner = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED }?.partner?.device
            val partnerQuiet = partner != null && n?.isQuiet(partner) == true
            cover.isVisible = partnerQuiet
            quiet.isVisible = n?.canTalk == true && partner != null  // 연결된 상대가 있을 때만 (연결이 끝나면 자동으로 꺼짐)
            quiet.pillOn(n?.quiet == true)
            quiet.text = if (n?.quiet == true) "채팅 다시 하기" else "조용히 갈래요"
            ViewCompat.setStateDescription(quiet, if (n?.quiet == true) "켜짐" else "꺼짐")

            // 연결된 사람이 있을 때만 말할 수 있음
            val why = when {
                n == null -> "블루투스를 켜야 대화할 수 있어요"
                !n.canTalk -> "이 폰은 채팅을 지원하지 않아요"
                nearby.isEmpty() -> "같은 칸에 연결된 사람이 없어요"
                n.quiet -> "조용히 가는 중이에요"
                partnerQuiet -> "상대가 지금은 채팅을 원하지 않아요"
                else -> null
            }
            input.isEnabled = why == null
            input.alpha = if (why == null) 1f else 0.4f
            input.hint = why ?: "같은 칸에 메시지 보내기"
            updateSend()
        }
    }

    private fun say(text: String) {
        val n = net ?: return
        if (text.isBlank() || !binding.send.isEnabled) return
        n.say(text)
        binding.input.text = null
    }

    // 보내기는 말할 수 있고 입력칸에 글이 있을 때만 켜짐 (카카오톡처럼 비었으면 회색)
    private fun updateSend() {
        binding.send.isEnabled = binding.input.isEnabled && !binding.input.text.isNullOrBlank()
    }

    private fun showAll() {
        binding.lines.removeAllViews()
        lastLine = null; lastTime = null
        net?.talk?.forEach(::add)
    }

    private fun add(line: TalkLine) {
        val n = net ?: return
        if (line.from in n.blocked) return
        // 카카오톡처럼 같은 사람이 같은 분에 이어 말하면 한 묶음: 프로필·이름·꼬리는 첫 말에만, 시각은 마지막 말에만
        val prev = lastLine
        val joined = prev != null && prev.from == line.from && prev.at / 60_000 == line.at / 60_000
        if (joined) lastTime?.isVisible = false
        val time: TextView
        val view = if (line.from == n.me) {
            ItemTalkMeBinding.inflate(layoutInflater, binding.lines, false).apply {
                text.text = line.text
                text.background = Bubble(getColor(R.color.line_color), 0, mine = true, tail = !joined)
                time = this.time
            }.root
        } else {
            ItemTalkBinding.inflate(layoutInflater, binding.lines, false).apply {
                avatar.look = line.look  // 프로필 = 그 사람 오늘의 룩 캐릭터
                avatar.background = roundBox(getColor(R.color.line_soft), 15)
                avatar.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                avatar.isInvisible = joined
                name.isVisible = !joined
                name.text = line.look.nick
                if (isRude(line.text)) {
                    text.text = "부적절한 표현이 있어 가려진 메시지예요"
                    text.setBackgroundResource(R.drawable.bubble_hidden)
                    text.updatePadding(left = 12.dp)
                    (text.layoutParams as LinearLayout.LayoutParams).marginStart = Bubble.TAIL.dp  // 말풍선 몸통과 줄 맞춤
                    text.setTextColor(getColor(R.color.text_sub))
                    text.textSize = 14f
                    text.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_hidden, 0, 0, 0)
                    text.compoundDrawablePadding = 8.dp
                } else {
                    text.text = line.text
                    text.background = Bubble(getColor(R.color.white), getColor(R.color.home_line), mine = false, tail = !joined)
                }
                root.setOnLongClickListener { report(line); true }
                time = this.time
            }.root
        }
        time.text = clock.format(line.at)
        if (joined) view.updatePadding(top = 4.dp)
        lastLine = line; lastTime = time
        addLine(view)
    }

    // 사람이 들어오고 나감 (말 묶음은 여기서 끊김)
    private fun notice(text: String) = addLine(TextView(this).apply {
        lastLine = null; lastTime = null
        this.text = text
        textSize = 12f
        setTextColor(getColor(R.color.text_sub))
        background = roundBox(getColor(R.color.home_line), 999)
        setPadding(12.dp, 6.dp, 12.dp, 6.dp)
    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        topMargin = 7.dp
        bottomMargin = 7.dp
    })

    private fun addLine(view: android.view.View, lp: LinearLayout.LayoutParams? = null) {
        with(binding) {
            if (lp == null) lines.addView(view) else lines.addView(view, lp)
            if (lines.childCount > BleSeatNetwork.TALK_KEEP) lines.removeViewAt(0)
            scroll.post {
                // 맨 아래(새 말)까지 스프링으로 내려감
                val bottom = (lines.height + scroll.paddingTop + scroll.paddingBottom - scroll.height).coerceAtLeast(0)
                scrollAnim?.cancel()
                scrollAnim = ValueAnimator.ofInt(scroll.scrollY, bottom).spring(Spring.SMOOTH).apply {
                    addUpdateListener { scroll.scrollTo(0, it.animatedValue as Int) }
                    start()
                }
            }
        }
    }

    // shortcut: 서버가 없어 신고는 이 폰에서 그 사람 말을 가리기만 함. 서버가 생기면 신고를 보내야 함
    private fun report(line: TalkLine) {
        MaterialAlertDialogBuilder(this)
            .setTitle("${line.look.nick}님을 신고할까요?")
            .setMessage("신고하면 이 사람의 메시지가 더는 보이지 않아요.")
            .setPositiveButton("신고") { _, _ ->
                net?.blocked?.add(line.from)
                showAll()
            }
            .setNegativeButton("취소", null)
            .show()
    }

}

// 카카오톡 같은 말풍선: 둥근 네모 + (묶음의 첫 말만) 위쪽 모서리에서 옆으로 뾰족 나온 꼬리. mine = 오른쪽 꼬리.
// 꼬리 자리(TAIL)는 꼬리가 없어도 비워 둬서 묶인 말풍선들이 한 줄로 맞음. stroke = 0 이면 테두리 없음
private class Bubble(private val fill: Int, private val stroke: Int, private val mine: Boolean, private val tail: Boolean) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.dp.toFloat() }
    private val path = Path()

    override fun onBoundsChange(b: Rect) {
        val s = if (stroke != 0) paint.strokeWidth / 2 else 0f  // 테두리가 잘리지 않게 안쪽으로
        val t = TAIL.dp.toFloat(); val r = 14.dp.toFloat(); val d = 1.dp.toFloat()
        val left = b.left + s + if (mine) 0f else t
        val right = b.right - s - if (mine) t else 0f
        val top = b.top + s
        path.reset()
        path.addRoundRect(left, top, right, b.bottom - s, r, r, Path.Direction.CW)
        if (!tail) return
        val side = if (mine) right else left  // 몸통 옆면
        val tip = if (mine) b.right - s else b.left + s  // 꼬리 끝
        val inward = if (mine) -r else r
        path.op(Path().apply {
            moveTo(side + inward, top)
            lineTo(tip, top)
            quadTo(side, top + 2 * d, side, top + 12 * d)  // 꼬리 끝에서 몸통 옆면으로 휘어 들어감
            lineTo(side + inward, top + 12 * d)
            close()
        }, Path.Op.UNION)
    }

    override fun draw(canvas: Canvas) {
        paint.style = Paint.Style.FILL; paint.color = fill
        canvas.drawPath(path, paint)
        if (stroke != 0) { paint.style = Paint.Style.STROKE; paint.color = stroke; canvas.drawPath(path, paint) }
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object { const val TAIL = 6 }  // dp
}

// shortcut: 짧은 금칙어 목록으로만 가림. 우회 표현이 늘면 서버 필터로 바꿔야 함
private val RUDE = listOf("씨발", "시발", "ㅅㅂ", "병신", "ㅂㅅ", "좆", "개새", "지랄", "닥쳐", "꺼져", "미친놈", "미친년")

// 띄어쓰기·기호를 끼워 넣어도 걸리게 글자만 보고 확인
fun isRude(text: String) = text.filter { it.isLetter() }.let { t -> RUDE.any { it in t } }
