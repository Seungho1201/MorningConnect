package com.example.morningconnect

import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.example.morningconnect.databinding.ActivityNewsBinding
import com.example.morningconnect.databinding.SheetNewsMoreBinding
import com.example.morningconnect.databinding.SheetNewsTopicsBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

// 헤드라인 뉴스: 맨 위 '지금 많이 보는 뉴스'는 옆으로 넘겨 보고, 아래는 고른 관심 분야마다 한 줄씩
// (분야 안에서도 옆으로 밀어 봄). 기사를 누르면 원문이 Custom Tab 으로 열림. 이어폰으로 듣기 (하차역 알림이 오면 멈춤).
// 홈 왼쪽 화면 (홈을 오른쪽으로 밀면 옴, MainActivity). 다른 곳에서는 NewsActivity 로 따로 띄움
class NewsPage : Fragment(R.layout.activity_news) {
    private var _binding: ActivityNewsBinding? = null
    private val binding get() = _binding!!
    private val ctx get() = requireContext()
    private lateinit var repo: NewsRepo
    private val data = mutableMapOf<String, List<Headline>>()  // 분야 → 기사 (저장된 것 또는 새로 받은 것)
    private val failed = mutableSetOf<String>()                 // 마지막으로 받기에 실패한 분야
    private var loading = 0
    private var fetched = false  // 새 뉴스는 화면이 처음 보일 때 받음 (홈 옆에 끼워 둔 채로는 저장된 것만)
    private val topAdapter = TopAdapter()

    private val picks get() = repo.picks ?: NewsRepo.DEFAULT_PICKS
    private val topItems get() = data[NewsRepo.TOP].orEmpty().take(TOP_COUNT)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = ActivityNewsBinding.bind(view)
        view.pageSetup()
        repo = NewsRepo(ctx)

        binding.header.set("헤드라인 뉴스", "") { requireActivity().onBackPressedDispatcher.onBackPressed() }
        binding.header.right.apply {
            setBackgroundResource(R.drawable.pill_line_soft)
            setPadding(12.dp, 8.dp, 12.dp, 8.dp)
            setTextColor(ctx.getColor(R.color.line_color))
            setTypeface(null, android.graphics.Typeface.BOLD)
            maxLines = 1
            textSize = 13f
            // 좁은 화면·큰 글씨에서는 알약 글자를 줄여 한 줄 유지
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 10, 13, 1, TypedValue.COMPLEX_UNIT_SP)
        }

        // 많이 보는 뉴스: 한 장씩 넘김 (옆 카드가 살짝 보이게)
        val lm = LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false)
        val snap = PagerSnapHelper()
        binding.top.layoutManager = lm
        binding.top.adapter = topAdapter
        snap.attachToRecyclerView(binding.top)
        binding.top.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) snap.findSnapView(lm)?.let { renderCount(lm.getPosition(it)) }
            }
        })

        binding.refresh.setColorSchemeColors(ctx.getColor(R.color.line_color))
        binding.refresh.setOnRefreshListener { load() }
        binding.listen.setOnClickListener { toggleListen() }
        binding.editTopics.setOnClickListener { showTopics(first = false) }

        (listOf(NewsRepo.TOP) + NewsRepo.TOPICS.map { it.key }).forEach { k ->
            repo.cached(k).takeIf { it.isNotEmpty() }?.let { data[k] = it }
        }
        render()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        if (!fetched) {
            fetched = true
            load()
            if (repo.picks == null) showTopics(first = true)
        }
        renderTimer()
        renderListen()
    }

    private fun renderTimer() {
        val left = ctx.store.stopsLeft()
        val d = ctx.store.destination
        binding.header.right.isVisible = left != null && d != null
        if (left != null && d != null) {
            binding.header.right.text = "${Line.at(d.station).name}까지 ${TrainClock.minutesFor(left)}분 분량"
        }
    }

    // 분야 여러 개를 한꺼번에 받음. 실패한 분야는 저장된 기사를 그대로 둠
    private fun load(keys: List<String> = listOf(NewsRepo.TOP) + picks) {
        if (keys.isEmpty()) return
        loading++
        binding.refresh.isRefreshing = true
        viewLifecycleOwner.lifecycleScope.launch {
            val results = keys.map { k -> async { k to runCatching { repo.fetch(k) } } }.awaitAll()
            loading--
            binding.refresh.isRefreshing = loading > 0
            results.forEach { (k, r) ->
                r.onSuccess { data[k] = it; failed -= k }.onFailure { failed += k }
            }
            render()
            if (results.any { (k, r) -> r.isFailure && data[k].orEmpty().isNotEmpty() }) {
                activity?.toast("새 뉴스를 다 불러오지 못해 저장된 뉴스를 함께 보여 줘요")
            }
        }
    }

    private fun render() {
        renderTop()
        renderSections()
    }

    private fun emptyText(key: String) =
        if (key in failed) "뉴스를 불러오지 못했어요\n신호가 잡히면 아래로 당겨 다시 불러와 주세요" else "불러오는 중…"

    // ---------- 지금 많이 보는 뉴스 ----------
    private fun renderTop() {
        val list = topItems
        binding.status.isVisible = list.isEmpty()
        binding.status.text = emptyText(NewsRepo.TOP)
        binding.top.isVisible = list.isNotEmpty()
        topAdapter.items = list
        topAdapter.notifyDataSetChanged()
        binding.top.scrollToPosition(0)
        renderCount(0)
    }

    private fun renderCount(pos: Int) {
        val n = topItems.size
        binding.topCount.isVisible = n > 1
        binding.topCount.text = "${pos + 1} / $n"
    }

    private inner class TopAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        var items = listOf<Headline>()
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : RecyclerView.ViewHolder(topCard()) {}
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val h = items[position]
            val card = holder.itemView as LinearLayout
            (card.getChildAt(0) as TextView).text = "TOP ${position + 1}"
            (card.getChildAt(1) as TextView).text = h.title
            (card.getChildAt(2) as TextView).text = meta(h)
            card.contentDescription = "많이 보는 뉴스 ${position + 1}위, ${h.title}, ${meta(h)}"
            card.setOnClickListener { openArticle(h.link) }
        }
    }

    // 노선색 큰 카드: TOP n · 제목 (세 줄까지) · 언론사 · 시간
    private fun topCard() = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(20.dp, 18.dp, 20.dp, 18.dp)
        background = ctx.getDrawable(R.drawable.card_line_fill)
        foreground = ripple()
        clipToOutline = true
        val width = resources.displayMetrics.widthPixels - 64.dp  // 다음 카드가 살짝 보이게
        layoutParams = RecyclerView.LayoutParams(width, 188.dp).apply { marginStart = 6.dp; marginEnd = 6.dp }
        addView(TextView(context).apply {
            textSize = 13f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ctx.getColor(R.color.line_pale))
        })
        addView(TextView(context).apply {
            textSize = 19f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ctx.getColor(R.color.white))
            maxLines = 3; ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(2.dp.toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = 8.dp })
        addView(TextView(context).apply {
            textSize = 13f; setTextColor(ctx.getColor(R.color.line_pale)); maxLines = 1
        })
    }

    // ---------- 관심 분야별 줄 ----------
    private fun renderSections() {
        binding.sections.removeAllViews()
        picks.map(NewsRepo::topic).forEach { binding.sections.addView(section(it)) }
    }

    // 💰 경제 ............ 더 보기
    // 한눈에 보는 돈의 흐름
    // [카드] [카드] [카드] → 옆으로 밀기
    private fun section(t: Topic) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 28.dp, 0, 0)
        val list = data[t.key].orEmpty()

        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(20.dp, 0, 8.dp, 0)
            addView(TextView(context, null, 0, R.style.Black).apply {
                text = "${t.emoji} ${t.key}"; textSize = 19f
                isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (list.size > SECTION_COUNT) addView(TextView(context).apply {
                text = "더 보기"; textSize = 14f; setTextColor(ctx.getColor(R.color.sub))
                gravity = Gravity.CENTER
                setPadding(12.dp, 0, 12.dp, 0)
                background = ripple()
                contentDescription = "${t.key} 뉴스 더 보기"
                setOnClickListener { showMore(t) }
            }, LinearLayout.LayoutParams(-2, 44.dp))
        }, LinearLayout.LayoutParams(-1, 44.dp))
        addView(TextView(context).apply {
            text = t.blurb; textSize = 14f; setTextColor(ctx.getColor(R.color.sub))
            setPadding(20.dp, 0, 20.dp, 0)
        })

        if (list.isEmpty()) {
            addView(TextView(context).apply {
                text = emptyText(t.key); textSize = 14f; gravity = Gravity.CENTER
                setTextColor(ctx.getColor(R.color.sub))
                background = ctx.getDrawable(R.drawable.card_route)
                setPadding(16.dp, 24.dp, 16.dp, 24.dp)
            }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(20.dp, 12.dp, 20.dp, 0) })
        } else {
            addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = false
                setPadding(20.dp, 0, 20.dp, 0)
                addView(LinearLayout(context).apply {
                    list.take(SECTION_COUNT).forEachIndexed { i, h ->
                        addView(sectionCard(h), LinearLayout.LayoutParams(220.dp, -2).apply { if (i > 0) marginStart = 12.dp })
                    }
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12.dp })
        }
    }

    // 사진 자리 (RSS 에 기사 이미지가 없어서 언론사 이름) · 제목 두 줄 · 언론사 · 시간
    private fun sectionCard(h: Headline) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        foreground = ripple()
        contentDescription = "${h.title}, ${meta(h)}"
        setOnClickListener { openArticle(h.link) }
        addView(TextView(context).apply {
            text = h.source.ifBlank { "뉴스" }
            gravity = Gravity.CENTER
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ctx.getColor(R.color.line_color))
            background = ctx.getDrawable(R.drawable.box_photo_line)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setPadding(12.dp, 0, 12.dp, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(-1, 124.dp))
        addView(TextView(context).apply {
            text = h.title; textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ctx.getColor(R.color.text_main))
            minLines = 2; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 12.dp, 0, 0)
        })
        addView(TextView(context).apply {
            text = meta(h); textSize = 13f; setTextColor(ctx.getColor(R.color.sub)); maxLines = 1
            setPadding(0, 6.dp, 0, 0)
        })
    }

    private fun showMore(t: Topic) {
        val s = SheetNewsMoreBinding.inflate(layoutInflater)
        val dialog = BottomSheetDialog(ctx).apply {
            setContentView(s.root)
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }
        s.title.text = "${t.emoji} ${t.key}"
        data[t.key].orEmpty().forEachIndexed { i, h ->
            if (i > 0) s.list.addView(View(ctx).apply { setBackgroundColor(ctx.getColor(R.color.home_line)) },
                LinearLayout.LayoutParams(-1, 1.dp))
            s.list.addView(row(h))
        }
        dialog.show()
    }

    private fun row(h: Headline) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 14.dp, 0, 14.dp)
        background = ctx.getDrawable(R.drawable.ripple_row)
        contentDescription = "${h.title}, ${meta(h)}"
        setOnClickListener { openArticle(h.link) }
        addView(TextView(context).apply { text = h.title; textSize = 16f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        addView(TextView(context).apply { text = meta(h); textSize = 13f; setTextColor(ctx.getColor(R.color.sub)); setPadding(0, 6.dp, 0, 0) })
    }

    // ---------- 관심 분야 고르기 ----------
    // 처음 들어오면 띄움. 고르지 않고 닫으면 기본 분야로 둠
    private fun showTopics(first: Boolean) {
        val s = SheetNewsTopicsBinding.inflate(layoutInflater)
        val chosen = (if (first) emptyList() else picks).toMutableSet()
        var saved = false
        val dialog = BottomSheetDialog(ctx).apply {
            setContentView(s.root)
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }

        fun refresh() {
            NewsRepo.TOPICS.forEachIndexed { i, t -> (s.grid.getChildAt(i) as TextView).linePill(t.key in chosen) }
            s.done.isEnabled = chosen.isNotEmpty()
            s.done.alpha = if (chosen.isEmpty()) 0.4f else 1f
            s.done.text = if (chosen.isEmpty()) "하나 이상 골라 주세요" else "${chosen.size}개 분야로 볼게요"
        }

        NewsRepo.TOPICS.forEachIndexed { i, t ->
            s.grid.addView(TextView(ctx).apply {
                text = "${t.emoji} ${t.key}"
                textSize = 15f
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (t.key in chosen) chosen -= t.key else chosen += t.key
                    refresh()
                }
            }, GridLayout.LayoutParams(GridLayout.spec(i / 3), GridLayout.spec(i % 3, 1f)).apply {
                width = 0
                height = 48.dp
                setMargins(4.dp, 4.dp, 4.dp, 4.dp)
            })
        }
        s.done.setOnClickListener {
            if (chosen.isEmpty()) return@setOnClickListener
            saved = true
            repo.picks = NewsRepo.TOPICS.map { it.key }.filter { it in chosen }
            dialog.dismiss()
        }
        dialog.setOnDismissListener {
            if (_binding == null) return@setOnDismissListener
            if (!saved && repo.picks == null) repo.picks = NewsRepo.DEFAULT_PICKS
            render()
            load(picks.filter { it !in data })  // 처음 고른 분야만 새로 받음
        }
        refresh()
        dialog.show()
    }

    private fun meta(h: Headline) = listOf(h.source, NewsRepo.ago(h.publishedAt)).filter { it.isNotBlank() }.joinToString(" · ")

    private fun ripple() = TypedValue().let {
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        ctx.getDrawable(it.resourceId)
    }

    // 원문은 Custom Tabs 로 앱 위에 띄움 (상단바는 지금 호선 색, 닫으면 바로 뉴스로 돌아옴).
    // Custom Tabs 를 못 쓰는 브라우저면 그 브라우저로 그냥 열림
    private fun openArticle(link: String) {
        val tab = CustomTabsIntent.Builder()
            .setDefaultColorSchemeParams(CustomTabColorSchemeParams.Builder()
                .setToolbarColor(ctx.getColor(R.color.line_color))
                .build())
            .setShowTitle(true)
            .setUrlBarHidingEnabled(true)
            .setShareState(CustomTabsIntent.SHARE_STATE_ON)
            .build()
        runCatching { tab.launchUrl(ctx, Uri.parse(link)) }
            .onFailure { activity?.toast("기사를 열 앱이 없어요") }
    }

    // ---------- 듣기 (많이 보는 뉴스를 읽음) ----------
    private fun toggleListen() {
        if (Speaker.isSpeaking(SPEAK_TAG)) { Speaker.stop(SPEAK_TAG); renderListen(); return }
        if (topItems.isEmpty()) { activity?.toast("들을 뉴스가 없어요"); return }
        if (Speaker.headsetConnected(ctx)) startListen()
        else MaterialAlertDialogBuilder(ctx)
            .setTitle("이어폰이 연결되어 있지 않아요")
            .setMessage("스피커로 들으면 주변 사람에게도 들려요.")
            .setPositiveButton("스피커로 듣기") { _, _ -> startListen() }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun startListen() {
        // 하차역까지 남은 시간만큼만 (헤드라인 하나에 약 8초)
        val items = topItems
        val minutes = ctx.store.stopsLeft()?.let(TrainClock::minutesFor)
        val count = if (minutes == null) items.size else (minutes * 60 / 8).coerceIn(1, items.size)
        val texts = listOf("지금 많이 보는 뉴스입니다.") +
            items.take(count).mapIndexed { i, h -> "${i + 1}위. ${h.title}. ${h.source}." }
        Speaker.say(ctx, texts, SPEAK_TAG, onDone = ::renderListen, onStopped = ::renderListen)
        renderListen()
    }

    private fun renderListen() {
        if (_binding == null) return
        val on = Speaker.isSpeaking(SPEAK_TAG)
        binding.play.setImageResource(if (on) R.drawable.ic_stop else R.drawable.ic_play)
        binding.listenTitle.text = if (on) "헤드라인 읽는 중 · 눌러서 멈추기" else "이어폰으로 헤드라인 듣기"
        binding.listen.contentDescription = binding.listenTitle.text
    }

    companion object {
        const val SPEAK_TAG = "news"
        private const val TOP_COUNT = 10
        private const val SECTION_COUNT = 8
    }
}
