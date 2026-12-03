package com.example.morningconnect

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.children
import androidx.fragment.app.Fragment
import com.example.morningconnect.databinding.ActivityLookBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

// 오늘의 룩: 아바타는 그대로, 고르는 건 상의·하의·신발·가방·모자 색만. 같은 칸 사람에게 전달됨. (좌석은 홈의 '내 좌석')
// 색을 고르면 다음 부위로 저절로 넘어감 (상의 → 하의 → 신발 → 가방 → 모자). 가방·모자는 안 고르면 없음.
// 홈 오른쪽 화면 (홈을 왼쪽으로 밀면 옴, MainActivity). 다른 곳에서는 LookActivity 로 따로 띄움.
// 닫기(뒤로 가기·홈 쪽으로 밀기)는 띄운 곳이 leave() 로 물어보고 처리
class LookPage : Fragment(R.layout.activity_look) {
    private var _binding: ActivityLookBinding? = null
    private val binding get() = _binding!!
    private val ctx get() = requireContext()

    // 저장된 값과 고치는 중인 값 (다르면 떠날 때 저장할지 물어봄)
    private lateinit var savedLook: ColorStripLook
    private lateinit var look: ColorStripLook
    private var part = ColorStripLook.TOP  // 지금 고르는 부위

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        _binding = ActivityLookBinding.bind(view)
        view.pageSetup()

        loadSaved()
        look = savedInstanceState?.getString("look")?.let { ColorStripLook.fromJson(JSONObject(it)) } ?: savedLook
        part = savedInstanceState?.getInt("part") ?: firstUnpicked()

        binding.header.set("오늘의 룩", "같은 칸 사람만\n볼 수 있어요") { requireActivity().onBackPressedDispatcher.onBackPressed() }
        // 오른쪽 부위 줄: 상의 / 하의 / 신발 + 고른 색 (누르면 그 부위로)
        ColorStripLook.PARTS.forEachIndexed { i, _ ->
            binding.parts.addView(TextView(ctx).apply {
                minHeight = 48.dp
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(12.dp, 4.dp, 8.dp, 4.dp)
                compoundDrawablePadding = 8.dp
                background = ctx.getDrawable(R.drawable.ripple_row)
                setOnClickListener { part = i; render() }
            })
        }

        ColorStripLook.PARTS.forEachIndexed { i, name ->
            binding.tabs.addView(TextView(ctx).apply {
                text = name
                textSize = 16f
                gravity = android.view.Gravity.CENTER
                setOnClickListener { part = i; render() }
            }, LinearLayout.LayoutParams(0, 48.dp, 1f).apply { if (i > 0) marginStart = 8.dp })
        }
        CLOTH_COLORS.forEachIndexed { i, _ ->
            binding.swatches.addView(View(ctx).apply {
                tag = i
                isClickable = true
                isFocusable = true
                setOnClickListener { pick(i) }
            }, GridLayout.LayoutParams(GridLayout.spec(i / 6), GridLayout.spec(i % 6, 1f)).apply {
                width = 48.dp  // 동그라미가 찌그러지지 않게 정사각형, 터치 영역 48dp
                height = 48.dp
                setGravity(android.view.Gravity.CENTER)
                setMargins(2.dp, 4.dp, 2.dp, 4.dp)
            })
        }
        binding.save.setOnClickListener {
            save()
            (activity as? PageHost)?.closePage()
        }
        render()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    // 다시 보일 때: 고치던 게 없으면 다른 데서 바꾼 값(첫 화면의 좌석 고르기 등)으로 맞춤
    override fun onResume() {
        super.onResume()
        if (!::look.isInitialized || changed()) return
        loadSaved(); look = savedLook; render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::look.isInitialized) return
        outState.putString("look", look.toJson().toString())
        outState.putInt("part", part)
    }

    private fun loadSaved() {
        val store = ctx.store
        savedLook = store.colorLook  // 처음이면 예전 오늘의 룩(아바타)의 색에서 옮겨 옴
    }

    private fun changed() = look.copy(updatedAt = 0) != savedLook.copy(updatedAt = 0)

    private fun firstUnpicked() = ColorStripLook.PARTS.indices.firstOrNull { look.color(it) == null } ?: ColorStripLook.TOP

    // 색 고르기: 바로 띠에 반영, 다음 부위로 (신발에서 멈춤). 같은 색을 다시 누르면 해제
    private fun pick(color: Int) {
        if (look.color(part) == color) {
            look = look.with(part, null)
        } else {
            look = look.with(part, color)
            if (part < ColorStripLook.PARTS.lastIndex) part++  // 상의 → 하의 → 신발 → 가방 → 모자
        }
        render()
    }

    private fun render() {
        if (_binding == null) return
        binding.character.look = look.toAvatarLook()
        binding.parts.children.forEachIndexed { i, v ->
            val c = look.color(i)
            (v as TextView).text = android.text.SpannableStringBuilder().apply {
                append(ColorStripLook.PARTS[i], android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0)
                append("\n")
                append(c?.let { ColorStripLook.SHORT_NAMES[it] } ?: if (i >= ColorStripLook.BAG) "없음" else "선택 안 함")
            }
            v.textSize = 14f
            v.setTextColor(ctx.getColor(if (i == part) R.color.seat_accent else R.color.seat_sub))
            v.setCompoundDrawablesRelativeWithIntrinsicBounds(partDot(c), null, null, null)
            v.isSelected = i == part
            v.contentDescription = "${ColorStripLook.PARTS[i]} ${c?.let { ColorStripLook.SHORT_NAMES[it] } ?: "선택 안 함"}. 눌러서 ${ColorStripLook.PARTS[i]} 색 고르기"
        }
        binding.summary.text = look.summary().ifEmpty { "색을 고르면 여기에 보여요" }
        binding.summary.setTextColor(ctx.getColor(if (look.isEmpty) R.color.seat_sub else R.color.text_main))

        binding.tabs.children.forEachIndexed { i, v ->
            val c = look.color(i)
            (v as TextView).linePill(i == part)
            v.contentDescription = "${ColorStripLook.PARTS[i]} 탭, ${c?.let { ColorStripLook.SHORT_NAMES[it] } ?: "선택 안 함"}"
        }
        binding.colorLabel.text = "${ColorStripLook.PARTS[part]} 색"
        val picked = look.color(part)
        binding.swatches.children.forEach { sw ->
            val i = sw.tag as Int
            val on = i == picked
            sw.isSelected = on
            sw.contentDescription = ColorStripLook.SHORT_NAMES[i] + if (on) ", 선택됨. 다시 누르면 해제" else ""
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(CLOTH_COLORS[i].argb)
                setStroke(1.dp, ctx.getColor(R.color.strip_border))
            }
            val ring = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(3.dp, if (on) ctx.getColor(R.color.seat_accent) else Color.TRANSPARENT)
            }
            sw.background = LayerDrawable(arrayOf(ring, InsetDrawable(dot, if (on) 6.dp else 3.dp)))
        }

        binding.save.isEnabled = !look.isEmpty  // 색 하나 이상
    }

    // 부위 줄의 색 동그라미 (안 고르면 점선 빈 원)
    private fun partDot(c: Int?) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setSize(20.dp, 20.dp)
        if (c != null) { setColor(CLOTH_COLORS[c].argb); setStroke(1.dp, ctx.getColor(R.color.strip_border)) }
        else { setColor(Color.TRANSPARENT); setStroke(2.dp, ctx.getColor(R.color.strip_border), 4.dp.toFloat(), 3.dp.toFloat()) }
    }

    // 저장: 색상 띠 + 아바타 모델의 색(오픈톡 이름 등) + 내 자리 (좌석을 비웠으면 지움)
    private fun save() {
        val store = ctx.store
        val stamped = look.copy(updatedAt = System.currentTimeMillis())
        store.colorLook = stamped
        store.look = stamped.toAvatarLook()  // 아바타도 고른 색만으로 (종류·가방·모자 없음): 같은 칸 사람에게 이렇게 보임
        look = stamped; savedLook = stamped
    }

    // 이 화면을 떠날 때: 바꾼 게 있으면 저장할지 물어보고 then (계속 고르기면 stay). 색이 하나도 없으면 저장은 없음
    fun leave(stay: () -> Unit = {}, then: () -> Unit) {
        if (!::look.isInitialized || !changed()) { then(); return }
        val canSave = !look.isEmpty
        MaterialAlertDialogBuilder(ctx)
            .setTitle(if (canSave) "바꾼 오늘의 룩을 저장할까요?" else "옷 색을 하나도 고르지 않았어요")
            .apply {
                if (canSave) setPositiveButton("저장") { _, _ -> save(); then() }
                setNegativeButton("저장 안 함") { _, _ -> look = savedLook; render(); then() }
                setNeutralButton("계속 고르기") { _, _ -> stay() }
            }
            .setOnCancelListener { stay() }
            .show()
    }
}

// 내 좌석 저장 (첫 화면 · 홈의 내 좌석). null 이면 지움
fun saveSeat(context: android.content.Context, seat: SeatLocation?) {
    val store = context.store
    store.todaySeat = seat?.let { TodaySeat(it, store.lookSummary) }
    store.seat = seat?.let { SeatSpot(seated = true, side = it.side.ordinal, block = it.section) }
}
