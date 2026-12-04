package com.example.morningconnect

import android.annotation.SuppressLint
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.example.morningconnect.SeatMsg.Game.Companion.DONE
import com.example.morningconnect.SeatMsg.Game.Companion.OPEN
import com.example.morningconnect.SeatMsg.Game.Companion.PLAYING
import com.example.morningconnect.databinding.ActivityPlayBinding

/**
 * 미니게임 한 판: 기다리기 → 각자 풀기 → 결과.
 * 판 상태는 [BleSeatNetwork.game] 으로 광고하고, 이 화면을 닫으면 판에서 나간다.
 */
class PlayActivity : AppCompatActivity() {
    private lateinit var b: ActivityPlayBinding
    private lateinit var net: BleSeatNetwork
    private lateinit var kind: MiniGame
    private var stage = OPEN
    private var players = emptyList<Int>()      // 시작할 때 정해진 참가자
    private val finals = HashMap<Int, Int>()    // 끝낸 사람 점수 (나가도 남김)
    private var startedAt = 0L                  // 멈춘 동안은 그만큼 뒤로 밂
    private var pausedAt = 0L                   // 0 = 진행 중
    private var score = 0

    // 게임별 진행
    private var delays = emptyList<Long>()
    private val reactions = mutableListOf<Long>()
    private var greenAt = 0L
    private var questions = emptyList<String>()
    private var q = 0
    private var station = 0
    private var dir = Line.FORWARD
    private var secret = ""
    private val guesses = mutableListOf<String>()

    private val ticker = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            render()
            ticker.postDelayed(this, 1_000)
        }
    }
    private val turnGreen = Runnable {
        greenAt = SystemClock.uptimeMillis()
        board("지금!", R.color.green_dark, R.color.white)
    }

    @SuppressLint("ClickableViewAccessibility")  // 손 닿는 순간을 재고, 화면 읽기는 onClick 으로
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val n = SeatNetwork.instance as? BleSeatNetwork
        val g = n?.game ?: run { finish(); return }
        net = n
        kind = MiniGame.entries[g.kind]
        b = ActivityPlayBinding.inflate(layoutInflater)
        setScreen(b.root)

        b.header.set(kind.title, "") { finish() }
        b.header.showStopsLeft(store, R.drawable.dot_line)
        b.action.setOnClickListener { onAction() }
        b.submit.setOnClickListener { submit() }
        b.answer.setOnEditorActionListener { _, action, _ ->
            (action == EditorInfo.IME_ACTION_DONE).also { if (it) submit() }
        }
        b.skip.setOnClickListener { skip() }
        b.board.setOnTouchListener { _, e ->
            val mine = kind == MiniGame.REACTION && stage == PLAYING
            if (mine && e.actionMasked == MotionEvent.ACTION_DOWN) tap(e.eventTime)
            mine
        }
        b.board.setOnClickListener { if (kind == MiniGame.REACTION && stage == PLAYING) tap(SystemClock.uptimeMillis()) }
        if (kind == MiniGame.BASEBALL) {
            b.answer.inputType = InputType.TYPE_CLASS_NUMBER
            b.answer.filters = arrayOf(InputFilter.LengthFilter(3))
        }
        showWaiting()
    }

    override fun onResume() {
        super.onResume()
        SeatService.onOfferInApp = ::seatAlert
        tick.run()
    }

    override fun onPause() {
        SeatService.onOfferInApp = null
        ticker.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        ticker.removeCallbacksAndMessages(null)
        if (isFinishing && ::net.isInitialized) net.leaveGame()
        super.onDestroy()
    }

    private fun render() {
        val g = net.game
        if (g == null || SeatNetwork.instance !== net) {
            toast("블루투스가 꺼져 판에서 나갔어요")
            finish()
            return
        }
        val peers = net.roomPeers(g.room)
        peers.filter { it.phase == DONE }.forEach { finals[it.from] = it.score }
        val car = net.nearby().size + 1
        when (stage) {
            OPEN -> waiting(g, peers, car)
            PLAYING -> {
                val left = kind.limitMs - elapsed()
                if (left <= 0) return end(timeUpScore())
                b.header.right.isVisible = true
                b.header.right.text = "남은 %d:%02d".format(left / 60_000, left / 1000 % 60)
            }
            DONE -> results(peers)
        }
    }

    // ── 기다리기 ──

    private fun showWaiting() {
        board(kind.rule, R.color.white, R.color.text_main, 24f)
        b.answerRow.isVisible = false
        b.skip.isVisible = false
    }

    private fun waiting(g: SeatMsg.Game, peers: List<SeatMsg.Game>, car: Int) {
        if (g.isHost) net.refreshRoom()
        val me = net.game ?: g
        val host = if (me.isHost) me else peers.find { it.isHost }
        if (host == null) {
            finish()
            return
        }
        val list = host.players
        if (!me.isHost && host.phase != OPEN) {
            if (net.me in list) start(list) else { toast("이미 시작한 판이에요"); finish() }
            return
        }
        if (me.isHost && list.size >= kind.startTarget(car)) return start(list)

        val inside = net.me in list
        b.header.showStopsLeft(store, R.drawable.dot_line)
        b.status.put("${kind.title} · ${list.size}명 기다리는 중")
        b.note.put(when {
            inside -> kind.waitingText(list.size, car)
            list.size >= kind.maxPlayers -> "자리가 다 찼어요"
            else -> "들어가는 중…"
        })
        people(list.map { id -> name(id) + if (id == host.from) " · 방장" else "" })
        b.action.put(if (me.isHost) "지금 시작" else "나가기")
        b.action.isEnabled = !me.isHost || list.size >= 2
    }

    private fun onAction() {
        val g = net.game
        if (stage == OPEN && g?.isHost == true) start(g.players) else finish()
    }

    // ── 풀기 ──

    private fun start(list: List<Int>) {
        stage = PLAYING
        players = list
        net.updateGame(PLAYING)
        startedAt = SystemClock.elapsedRealtime()
        val seed = net.game?.seed ?: 0
        b.ranks.isVisible = false
        b.action.isVisible = false
        b.answerRow.isVisible = kind != MiniGame.REACTION
        b.skip.isVisible = kind == MiniGame.CHOSUNG || kind == MiniGame.STATIONS
        b.note.text = null
        when (kind) {
            MiniGame.REACTION -> { delays = reactionDelays(seed); nextRound() }
            MiniGame.CHOSUNG -> { questions = chosungQuestions(seed); question() }
            MiniGame.STATIONS -> { stationsStart(seed).let { (s, d) -> station = s; dir = d }; question() }
            MiniGame.BASEBALL -> { secret = baseballSecret(seed); question() }
        }
        render()
    }

    private fun elapsed() = (if (pausedAt != 0L) pausedAt else SystemClock.elapsedRealtime()) - startedAt

    private fun nextRound() {
        greenAt = 0L
        b.status.text = "${reactions.size + 1}/${MiniGame.REACTION_ROUNDS}번째 · 초록색이 되면 바로 누르세요"
        board("기다리세요…", R.color.home_line, R.color.text_main)
        ticker.postDelayed(turnGreen, delays[reactions.size])
    }

    private fun tap(at: Long) {
        if (pausedAt != 0L) return
        if (greenAt == 0L) {
            ticker.removeCallbacks(turnGreen)
            b.note.text = "너무 빨랐어요. 다시 할게요"
            return nextRound()
        }
        val ms = (at - greenAt).coerceAtLeast(0)
        reactions += ms
        b.note.text = "%.3f초".format(ms / 1000f)
        if (reactions.size == MiniGame.REACTION_ROUNDS) end(reactions.average().toInt()) else nextRound()
    }

    private fun question() {
        b.answer.text = null
        when (kind) {
            MiniGame.CHOSUNG -> {
                if (q >= questions.size) return end(score)
                board(chosung(questions[q]), R.color.white, R.color.text_main, 44f)
                b.status.text = "맞힌 역 ${score}개 · 초성을 보고 ${Line.number}호선 역 이름을 쓰세요"
                b.answer.hint = "역 이름"
            }
            MiniGame.STATIONS -> {
                board("${Line.at(station).name}\n다음 역은?", R.color.white, R.color.text_main, 30f)
                b.status.text = "${Line.dirName(dir)} · 이어 말한 역 ${score}개"
                b.answer.hint = "다음 역 이름"
            }
            MiniGame.BASEBALL -> {
                board(guesses.lastOrNull()?.let(::judgeText) ?: "? ? ?", R.color.white, R.color.text_main, 34f)
                b.status.text = "1~9 서로 다른 숫자 3개 · 자리까지 맞으면 S, 숫자만 맞으면 B"
                b.answer.hint = "숫자 3개"
                b.note.text = guesses.asReversed().joinToString("\n") { "$it → ${judgeText(it)}" }
            }
            MiniGame.REACTION -> Unit
        }
    }

    private fun judgeText(guess: String) = baseballJudge(secret, guess).let { (s, ball) ->
        if (s == 0 && ball == 0) "아웃" else "${s}S ${ball}B"
    }

    private fun submit() {
        if (stage != PLAYING || pausedAt != 0L) return
        val a = b.answer.text.toString().trim()
        if (a.isEmpty()) return
        when (kind) {
            MiniGame.CHOSUNG -> if (chosungCorrect(questions[q], a)) {
                score++; q++; question(); b.note.text = "정답! $a"
            } else b.note.text = "아니에요. 다시 써 보세요"
            MiniGame.STATIONS -> {
                val next = nextStation()
                if (a == Line.at(next).name) {
                    score++; station = next; question(); b.note.text = "정답!"
                } else b.note.text = "아니에요. 다시 써 보세요"
            }
            MiniGame.BASEBALL -> when {
                !baseballValid(a) -> b.note.text = "1~9 서로 다른 숫자 3개를 넣어 주세요"
                else -> {
                    guesses += a
                    if (a == secret) end(guesses.size) else question()
                }
            }
            MiniGame.REACTION -> Unit
        }
    }

    // 역 이름 이어 말하기의 다음 역. 종점에 닿으면 반대 방향으로 돌아 나옴 (모든 폰이 같은 순서)
    private fun nextStation(): Int {
        if (Line.ahead(station, dir) == 0) dir = -dir
        return Line.step(station, 1, dir)
    }

    private fun skip() {
        if (stage != PLAYING || pausedAt != 0L) return
        val answer = when (kind) {
            MiniGame.CHOSUNG -> questions[q++]
            MiniGame.STATIONS -> nextStation().also { station = it }.let { Line.at(it).name }
            else -> return
        }
        question()
        b.note.text = "정답은 '$answer'였어요"
    }

    // 시간이 다 됐을 때 점수
    private fun timeUpScore() = when (kind) {
        MiniGame.REACTION -> if (reactions.isEmpty()) MiniGame.FAIL else reactions.average().toInt()
        MiniGame.BASEBALL -> MiniGame.FAIL
        else -> score
    }

    private fun end(s: Int) {
        if (stage != PLAYING) return
        stage = DONE
        score = s
        ticker.removeCallbacks(turnGreen)
        net.updateGame(DONE, s)
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(b.answer.windowToken, 0)
        b.answerRow.isVisible = false
        b.skip.isVisible = false
        b.ranks.isVisible = true
        b.action.isVisible = true
        b.action.isEnabled = true
        b.action.text = "다른 게임 하기"
        b.header.showStopsLeft(store, R.drawable.dot_line)
        render()
    }

    // ── 결과 ──

    private fun results(peers: List<SeatMsg.Game>) {
        val seen = peers.map { it.from }.toSet()
        val playing = players.filter { it != net.me && it !in finals && it in seen }
        val done = (players.filter { it in finals } + net.me).distinct()
            .sortedWith(compareBy(kind.order) { if (it == net.me) score else finals.getValue(it) })
        board(
            (if (playing.isEmpty()) rankOf(done, net.me) else "내 기록") + "\n" + kind.scoreText(score),
            R.color.white, R.color.text_main, 30f,
        )
        b.status.put(if (playing.isEmpty()) "결과가 나왔어요" else "${playing.size}명이 아직 푸는 중이에요")
        b.note.put(null)
        val rows = done.map { id -> Triple(rankOf(done, id), name(id), kind.scoreText(scoreOf(id))) } +
            playing.map { Triple("·", name(it), "푸는 중") } +
            players.filter { it != net.me && it !in finals && it !in seen }.map { Triple("·", name(it), "나감") }
        rows(rows)
    }

    private fun scoreOf(id: Int) = if (id == net.me) score else finals.getValue(id)

    // 같은 점수는 같은 등수
    private fun rankOf(done: List<Int>, id: Int) = "${done.indexOfFirst { scoreOf(it) == scoreOf(id) } + 1}등"

    private fun people(names: List<String>) {
        b.ranks.isVisible = true
        rows(names.mapIndexed { i, who -> Triple("${i + 1}", who, "") })
    }

    // 바뀐 게 있을 때만 다시 그림 (1초마다 그리면 화면 읽기가 계속 알림을 받음)
    private var shown: List<Triple<String, String, String>>? = null
    private fun rows(list: List<Triple<String, String, String>>) {
        if (list == shown) return
        shown = list
        b.ranks.removeAllViews()
        list.forEach { (rank, who, what) -> row(rank, who, what) }
    }

    private fun TextView.put(s: CharSequence?) { if (text.toString() != s?.toString().orEmpty()) text = s }

    private fun row(left: String, who: String, right: String) {
        val line = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 44.dp
            contentDescription = "$left $who $right".trim()
        }
        fun text(t: String, lp: LinearLayout.LayoutParams, bold: Boolean, color: Int) = line.addView(TextView(this).apply {
            text = t
            textSize = 15f
            setTextColor(getColor(color))
            if (bold) setTypeface(null, Typeface.BOLD)
            importantForAccessibility = TextView.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, lp)
        text(left, LinearLayout.LayoutParams(44.dp, -2), true, R.color.line_color)
        text(who, LinearLayout.LayoutParams(0, -2, 1f), true, R.color.text_main)
        text(right, LinearLayout.LayoutParams(-2, -2), false, R.color.text_sub)
        b.ranks.addView(line)
    }

    private fun name(id: Int) = if (id == net.me) "나 · ${store.look.nick}" else net.lookOf(id)?.nick ?: "이름 모를 승객"

    private fun board(text: String, bg: Int, fg: Int, size: Float = 34f) {
        if (b.board.text.toString() == text && b.board.tag == bg) return
        b.board.tag = bg
        b.board.text = text
        b.board.textSize = size
        b.board.background = roundBox(getColor(bg), 20, getColor(R.color.home_line), 1)  // 홈 카드처럼 얇은 테두리
        b.board.setTextColor(getColor(fg))
    }

    // 자리 알림이 오면 게임을 멈추고 시트를 띄움. 닫으면 멈춘 만큼 시간을 돌려줌
    private fun seatAlert(h: Handoff) {
        val playing = stage == PLAYING
        if (playing) {
            if (pausedAt != 0L) return
            pausedAt = SystemClock.elapsedRealtime()
            ticker.removeCallbacks(turnGreen)
        }
        showSeatAlert(h) {
            if (playing) {
                startedAt += SystemClock.elapsedRealtime() - pausedAt
                pausedAt = 0L
                if (kind == MiniGame.REACTION) nextRound()
            }
        }
    }
}
