package com.example.morningconnect

import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import com.example.morningconnect.BleSeatNetwork.TalkLine
import com.example.morningconnect.databinding.ActivityTalkBinding
import com.example.morningconnect.databinding.ItemTalkBinding
import com.example.morningconnect.databinding.ItemTalkMeBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * 오픈톡: 블루투스로 연결된 같은 칸 사람끼리만 대화.
 * 서버 없이 [BleSeatNetwork] 광고로 주고받아서, 칸을 벗어나면 자연히 안 들리고 앱을 끄면 대화가 사라진다.
 */
class TalkActivity : AppCompatActivity() {
    private lateinit var binding: ActivityTalkBinding
    private var net: BleSeatNetwork? = null
    private var present: Set<Int>? = null  // 지난번에 본 같은 칸 사람 (들어오고 나감 안내용)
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
        setScreen(binding.root)

        with(binding) {
            header.set("오픈톡", "") { finish() }
            header.right.apply {
                setBackgroundResource(R.drawable.pill)
                setPadding(12.dp, 8.dp, 12.dp, 8.dp)
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.dot_green, 0, 0, 0)
                compoundDrawablePadding = 6.dp
                setTextColor(getColor(R.color.ink))
                setTypeface(null, Typeface.BOLD)
                maxLines = 1
                textSize = 13f
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 10, 13, 1, TypedValue.COMPLEX_UNIT_SP)
            }
            people.setOnClickListener { showPeople() }
            send.setOnClickListener { say(input.text.toString()) }
            input.setOnEditorActionListener { _, action, _ ->
                (action == EditorInfo.IME_ACTION_SEND).also { if (it) say(input.text.toString()) }
            }
            listOf(quick1, quick2).forEach { q -> q.setOnClickListener { say(q.text.toString()) } }
        }
    }

    override fun onResume() {
        super.onResume()
        tick.run()
    }

    override fun onPause() {
        ticker.removeCallbacks(tick)
        net?.onTalk = null
        net = null  // 돌아오면 그사이 온 말까지 다시 그림
        super.onPause()
    }

    private fun render() {
        // 블루투스를 껐다 켜면 network 가 바뀜
        val n = SeatNetwork.instance as? BleSeatNetwork
        if (n !== net) {
            net?.onTalk = null
            net = n
            n?.onTalk = ::add
            present = null
            showAll()
        }
        val nearby = n?.nearby().orEmpty().toSet()
        val store = store
        with(binding) {
            room.text = "${Line2.dirName(store.clock.dir)} · 같은 칸 ${nearby.size}명"

            val left = store.stopsLeft()
            val d = store.destination
            header.right.isVisible = left != null && d != null
            if (left != null && d != null) {
                header.right.text = if (left == 0) "지금 내리세요" else "${Line2.at(d.station).name}까지 ${left}정거장"
            }

            present?.let { before ->
                val here = Line2.at(store.clock.current()).name
                (nearby - before).size.takeIf { it > 0 }?.let { notice("$here · ${it}명이 들어왔어요") }
                (before - nearby).size.takeIf { it > 0 }?.let { notice("$here · ${it}명이 나갔어요") }
            }
            present = nearby

            // 연결된 사람이 있을 때만 말할 수 있음
            val why = when {
                n == null -> "블루투스를 켜야 대화할 수 있어요"
                !n.canTalk -> "이 폰은 오픈톡을 지원하지 않아요"
                nearby.isEmpty() -> "같은 칸에 연결된 사람이 없어요"
                else -> null
            }
            listOf(input, send, quick1, quick2).forEach {
                it.isEnabled = why == null
                it.alpha = if (why == null) 1f else 0.4f
            }
            input.hint = why ?: "같은 칸에 메시지 보내기"
        }
    }

    private fun say(text: String) {
        val n = net ?: return
        if (text.isBlank() || !binding.send.isEnabled) return
        n.say(text)
        binding.input.text = null
    }

    private fun showAll() {
        binding.lines.removeAllViews()
        net?.talk?.forEach(::add)
    }

    private fun add(line: TalkLine) {
        val n = net ?: return
        if (line.from in n.blocked) return
        val view = if (line.from == n.me) {
            ItemTalkMeBinding.inflate(layoutInflater, binding.lines, false).apply {
                name.text = "나 · ${line.look.nick}"
                text.text = line.text
            }.root
        } else {
            ItemTalkBinding.inflate(layoutInflater, binding.lines, false).apply {
                avatar.background = roundBox(line.look["상의"].argb, 18, getColor(R.color.ink), 2)
                name.text = line.look.nick
                if (isRude(line.text)) {
                    text.text = "부적절한 표현이 있어 가려진 메시지예요"
                    text.setBackgroundResource(R.drawable.bubble_hidden)
                    text.setTextColor(getColor(R.color.sub))
                    text.textSize = 14f
                    text.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_hidden, 0, 0, 0)
                    text.compoundDrawablePadding = 8.dp
                } else {
                    text.text = line.text
                }
                root.setOnLongClickListener { report(line); true }
            }.root
        }
        addLine(view)
    }

    // 사람이 들어오고 나감
    private fun notice(text: String) = addLine(TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(getColor(R.color.sub))
        background = roundBox(0x99FFFFFF.toInt(), 999)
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
            scroll.post { scroll.smoothScrollTo(0, lines.height) }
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
                toast("신고했어요")
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun showPeople() {
        val n = net
        val others = n?.nearby().orEmpty().map { id ->
            (n?.lookOf(id)?.nick ?: "이름 모를 승객") + if (id in n!!.blocked) " · 신고함" else ""
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("같은 칸 ${others.size}명")
            .setItems((listOf("나 · ${store.look.nick}") + others).toTypedArray(), null)
            .setPositiveButton("닫기", null)
            .show()
    }
}

// 오픈톡 이름: 상의로 부름 ("남색 코트")
private val Look.nick get() = this["상의"].label()

// shortcut: 짧은 금칙어 목록으로만 가림. 우회 표현이 늘면 서버 필터로 바꿔야 함
private val RUDE = listOf("씨발", "시발", "ㅅㅂ", "병신", "ㅂㅅ", "좆", "개새", "지랄", "닥쳐", "꺼져", "미친놈", "미친년")

// 띄어쓰기·기호를 끼워 넣어도 걸리게 글자만 보고 확인
fun isRude(text: String) = text.filter { it.isLetter() }.let { t -> RUDE.any { it in t } }
