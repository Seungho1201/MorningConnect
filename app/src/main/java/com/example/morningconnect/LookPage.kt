package com.example.morningconnect

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.core.view.children
import com.example.morningconnect.databinding.ActivityLookBinding
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

// 오늘의 룩: 같은 칸 사람에게 인상착의로 전달되는 옷차림
// 홈 오른쪽 화면 (홈을 왼쪽으로 밀면 옴, MainActivity). 다른 곳에서는 LookActivity 로 따로 띄움.
// 닫기(뒤로 가기·홈 쪽으로 밀기)는 띄운 곳이 leave() 로 물어보고 처리
class LookPage : Fragment(R.layout.activity_look) {
    private var _binding: ActivityLookBinding? = null
    private val binding get() = _binding!!
    private val ctx get() = requireContext()
    private lateinit var saved: Look
    private lateinit var look: Look
    private var tab = LookCatalog.categories.first()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = ActivityLookBinding.bind(view)
        view.pageSetup()

        saved = ctx.store.look
        look = savedInstanceState?.getString("look")?.let { Look.fromJson(JSONObject(it)) } ?: saved
        tab = savedInstanceState?.getString("tab") ?: tab

        binding.header.set("오늘의 룩", "같은 칸 사람만\n볼 수 있어요") { requireActivity().onBackPressedDispatcher.onBackPressed() }
        binding.save.setOnClickListener {
            ctx.store.look = look
            saved = look
            (activity as? PageHost)?.closePage()
        }

        LookCatalog.categories.forEach { cat ->
            binding.tabs.addView(TextView(ctx, null, 0, R.style.Pill).apply {
                text = cat
                minWidth = 64.dp
                textSize = 16f
                setOnClickListener { tab = cat; render() }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, 44.dp).apply { marginEnd = 8.dp })
        }

        CLOTH_COLORS.forEachIndexed { i, c ->
            binding.swatches.addView(View(ctx).apply {
                tag = i
                contentDescription = c.name
                isClickable = true
                isFocusable = true
                setOnClickListener { update { it.copy(color = i) } }
            }, GridLayout.LayoutParams(GridLayout.spec(i / 6), GridLayout.spec(i % 6, 1f)).apply {
                width = 0
                height = 50.dp
                setMargins(3.dp, 4.dp, 3.dp, 4.dp)
            })
        }
        render()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    // 다시 보일 때: 고치던 게 없으면 다른 데서 바꾼 룩으로 맞춤
    override fun onResume() {
        super.onResume()
        if (::look.isInitialized && look == saved && saved != ctx.store.look) { saved = ctx.store.look; look = saved; render() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::look.isInitialized) return
        outState.putString("look", look.toJson().toString())
        outState.putString("tab", tab)
    }

    private fun update(change: (Item) -> Item) {
        look = look.with(tab, change(look[tab]))
        render()
    }

    private fun render() {
        val cur = look[tab]
        binding.character.look = look
        binding.summary.text = look.summary()

        binding.tabs.children.forEach { (it as TextView).linePill(it.text == tab) }
        binding.colorLabel.text = "$tab 색상"

        binding.swatches.children.forEach { sw ->
            val i = sw.tag as Int
            val on = i == cur.color
            sw.isSelected = on
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(CLOTH_COLORS[i].argb)
                setStroke(1.dp, ctx.getColor(R.color.sign_border))
            }
            val ring = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(3.dp, if (on) ctx.getColor(R.color.line_color) else Color.TRANSPARENT)
            }
            sw.background = LayerDrawable(arrayOf(ring, InsetDrawable(dot, if (on) 6.dp else 2.dp)))
        }

        // 종류 칩 (가방·모자는 '없음' 포함)
        val kinds = LookCatalog.kinds.getValue(tab)
        if (binding.kinds.tag != tab) {
            binding.kinds.tag = tab
            binding.kinds.removeAllViews()
            kinds.forEach { k ->
                binding.kinds.addView(Chip(ctx).apply {
                    text = k
                    isCheckable = true
                    isCheckedIconVisible = false
                    chipStrokeWidth = 0f
                    textSize = 15f
                    chipMinHeight = 44.dp.toFloat()
                    shapeAppearanceModel = shapeAppearanceModel.withCornerSize(22.dp.toFloat())
                    chipStartPadding = 10.dp.toFloat(); chipEndPadding = 10.dp.toFloat()
                    chipBackgroundColor = ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(ctx.getColor(R.color.line_color), ctx.getColor(R.color.line_soft)),  // 고른 종류는 노선색
                    )
                    setTextColor(ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(Color.WHITE, ctx.getColor(R.color.text_main)),
                    ))
                    setOnClickListener { update { it.copy(kind = k) } }
                })
            }
        }
        binding.kinds.children.forEach { (it as Chip).isChecked = it.text == cur.kind }
    }

    // 이 화면을 떠날 때: 바꾼 룩이 있으면 저장할지 물어보고 then (계속 고르기면 stay)
    fun leave(stay: () -> Unit = {}, then: () -> Unit) {
        if (!::look.isInitialized || look == saved) { then(); return }
        MaterialAlertDialogBuilder(ctx)
            .setTitle("바꾼 룩을 저장할까요?")
            .setPositiveButton("저장") { _, _ -> ctx.store.look = look; saved = look; then() }
            .setNegativeButton("저장 안 함") { _, _ -> look = saved; render(); then() }
            .setNeutralButton("계속 고르기") { _, _ -> stay() }
            .setOnCancelListener { stay() }
            .show()
    }
}
